package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.shared.protocol.AckBatch
import app.larmu.shared.protocol.AckBatchResult
import app.larmu.shared.protocol.ActionResponse
import app.larmu.shared.protocol.ExecutionReport
import app.larmu.shared.protocol.ExecutionStatus
import app.larmu.shared.protocol.OccurrenceReach
import app.larmu.shared.protocol.ProtocolJson
import io.ktor.http.HttpStatusCode.Companion.OK
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.Instant

/**
 * PRD 7.3 실행 보고 as the Android app sends it (ringing-report): RINGING when a ring starts and every 20 s while it rings, then how
 * it ended — the server sends a dismiss or snooze made elsewhere as a HIGH STOP/SNOOZE only to a device whose RINGING report is
 * fresh (≤30 s), NORMAL state otherwise. The answer to a RINGING report of a group occurrence says whether a group action of the
 * reporter would reach anyone else (개정 10 보류 정확도), booleans only.
 */
class RingingReportTest {
    /** Pushes queued for [deviceId] about [occurrence]: (event type, priority). */
    private fun TestEnv.outbox(deviceId: String, occurrence: String): List<Pair<String, String>> = db.blockingTx {
        sqlQuery("""SELECT e.type, o.priority FROM delivery_outbox o JOIN sync_events e ON e.event_id = o.event_id
                    WHERE o.device_id = ? AND e.occurrence_id = ? ORDER BY o.id""", UUID.fromString(deviceId), UUID.fromString(occurrence)) {
            it.getString(1) to it.getString(2)
        }
    }

    /** A report body as the app encodes it (ProtocolJson.strict, the app's ExecutionReport). */
    private suspend fun Actor.report(alarmId: String, status: ExecutionStatus, seq: Long, cycle: String = "cycle-$subject", at: Instant? = null): AckBatchResult {
        val report = ExecutionReport(occurrenceId(alarmId), alarmId, 1, FIRST_PLANNED, status, seq, cycle,
            startedAt = FIRST_PLANNED + 1.seconds, stoppedAt = at.takeIf { status != ExecutionStatus.RINGING },
            reason = if (status == ExecutionStatus.RINGING) null else "DISMISS")
        val body = ProtocolJson.strict.encodeToString(AckBatch.serializer(), AckBatch(executions = listOf(report)))
        return post("/sync/acks", body, idem = null).expect(OK).decode()
    }

    private fun TestEnv.row(deviceId: String, occurrence: String): Pair<String, Long> = db.blockingTx {
        sqlQuery("SELECT status, execution_seq FROM device_executions WHERE device_id = ? AND occurrence_id = ?",
            UUID.fromString(deviceId), UUID.fromString(occurrence)) { it.getString(1) to it.getLong(2) }.single()
    }

    @Test fun theHeartbeatKeepsTheOtherPhoneOnTheHighStop() = TestEnv().use { env ->
        env.http {
            val phone = user("ann")
            val other = login("ann", installation = "install-ann-2")
            val alarm = phone.personalAlarm()
            val occurrence = occurrenceId(alarm)
            env.clock.current = FIRST_PLANNED + 2.seconds
            other.report(alarm, ExecutionStatus.RINGING, seq = 1_000)
            env.clock.current = FIRST_PLANNED + 22.seconds
            other.report(alarm, ExecutionStatus.RINGING, seq = 2_000)
            // 23 s after the last beat (43 s after the first): still ringing as far as the server knows.
            env.clock.current = FIRST_PLANNED + 45.seconds
            phone.act(alarm, "DISMISS", at = env.clock.now()).expect(OK)
            assertEquals(listOf("STOP_OCCURRENCE" to "HIGH"), env.outbox(other.deviceId, occurrence))
        }
    }

    @Test fun withoutTheHeartbeatTheStartAloneGoesStale() = TestEnv().use { env ->
        env.http {
            val phone = user("ann")
            val other = login("ann", installation = "install-ann-2")
            val alarm = phone.personalAlarm()
            val occurrence = occurrenceId(alarm)
            env.clock.current = FIRST_PLANNED + 2.seconds
            other.report(alarm, ExecutionStatus.RINGING, seq = 1_000)
            env.clock.current = FIRST_PLANNED + 45.seconds
            phone.act(alarm, "DISMISS", at = env.clock.now()).expect(OK)
            assertEquals(listOf("MEMBER_STATE_CHANGED" to "NORMAL"), env.outbox(other.deviceId, occurrence))
        }
    }

    @Test fun aStopReportEndsItAndALateBeatDoesNotRingAgain() = TestEnv().use { env ->
        env.http {
            val phone = user("ann")
            val other = login("ann", installation = "install-ann-2")
            val alarm = phone.personalAlarm()
            val occurrence = occurrenceId(alarm)
            env.clock.current = FIRST_PLANNED + 2.seconds
            other.report(alarm, ExecutionStatus.RINGING, seq = 1_000)
            env.clock.current = FIRST_PLANNED + 5.seconds
            other.report(alarm, ExecutionStatus.STOPPED, seq = 3_000, at = env.clock.now())
            // A beat sent before the stop that arrives after it (lower seq): kept out.
            other.report(alarm, ExecutionStatus.RINGING, seq = 2_000)
            assertEquals("STOPPED" to 3_000L, env.row(other.deviceId, occurrence))
            env.clock.current = FIRST_PLANNED + 8.seconds
            phone.act(alarm, "DISMISS", at = env.clock.now()).expect(OK)
            assertEquals(listOf("MEMBER_STATE_CHANGED" to "NORMAL"), env.outbox(other.deviceId, occurrence))
        }
    }

    @Test fun aGroupDismissIsHighOnlyToTheMembersDeviceThatRings() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val bobTablet = login("bob", installation = "install-bob-2")
            val g = owner.createGroup(); bob.join(owner.invite(g))
            val alarm = owner.groupAlarm(g)
            owner.participate(alarm).expect(OK); bob.participate(alarm).expect(OK)
            val occurrence = occurrenceId(alarm)
            env.clock.current = FIRST_PLANNED + 3.seconds
            bob.report(alarm, ExecutionStatus.RINGING, seq = 1_000)
            env.clock.current = FIRST_PLANNED + 6.seconds
            val r = owner.act(alarm, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(OK).decode<ActionResponse>()
            assertEquals(1, r.fanOut.targeted)
            assertEquals(listOf("STOP_OCCURRENCE" to "HIGH"), env.outbox(bob.deviceId, occurrence))
            assertEquals(listOf("STOP_OCCURRENCE" to "NORMAL"), env.outbox(bobTablet.deviceId, occurrence), "no report: state recovery")
        }
    }

    @Test fun theRingingAnswerSaysWhetherAGroupActionWouldReachAnyone() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob"); val cat = user("cat")
            val g = owner.createGroup(); val t = owner.invite(g); bob.join(t); cat.join(t)
            val alarm = owner.groupAlarm(g)
            val occurrence = occurrenceId(alarm)
            owner.participate(alarm).expect(OK)
            // cat takes part without letting others dismiss or snooze for her.
            cat.participate(alarm, dismiss = false, snooze = false, groupScope = false).expect(OK)
            env.clock.current = FIRST_PLANNED + 2.seconds
            assertEquals(listOf(OccurrenceReach(occurrence, dismiss = false, snooze = false)), owner.report(alarm, ExecutionStatus.RINGING, 1_000).reach,
                "no one else allows it: the screen sends to my devices at once")
            bob.participate(alarm, dismiss = true, snooze = false).expect(OK)
            env.clock.current = FIRST_PLANNED + 22.seconds
            val answer = owner.post("/sync/acks", ProtocolJson.strict.encodeToString(AckBatch.serializer(), AckBatch(executions = listOf(
                ExecutionReport(occurrence, alarm, 1, FIRST_PLANNED, ExecutionStatus.RINGING, 2_000, "cycle-own")))), idem = null).expect(OK)
            assertEquals(listOf(OccurrenceReach(occurrence, dismiss = true, snooze = false)), answer.decode<AckBatchResult>().reach)
            assertFalse(bob.userId in answer.body || cat.userId in answer.body || "\"targeted\"" in answer.body, "who or how many is not told: ${answer.body}")
            // Bob dismissed his own: a group dismiss can no longer reach him.
            bob.act(alarm, "DISMISS", at = env.clock.now()).expect(OK)
            env.clock.current = FIRST_PLANNED + 42.seconds
            assertEquals(listOf(OccurrenceReach(occurrence, dismiss = false, snooze = false)), owner.report(alarm, ExecutionStatus.RINGING, 3_000).reach)
        }
    }

    @Test fun onlyAMemberWhoMaySendItLearnsAnything() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob"); val cat = user("cat"); val dan = user("dan")
            val g = owner.createGroup(); val t = owner.invite(g); bob.join(t); cat.join(t); dan.join(t)
            val alarm = owner.groupAlarm(g)
            val occurrence = occurrenceId(alarm)
            owner.participate(alarm).expect(OK); bob.participate(alarm).expect(OK)
            cat.participate(alarm, dismiss = false, snooze = false, groupScope = false).expect(OK)
            val mine = owner.personalAlarm() // made before its first occurrence, like the group alarm
            env.clock.current = FIRST_PLANNED + 2.seconds
            // Taking part without consent of her own: a group action of hers would be refused, so the answer is no.
            assertEquals(listOf(OccurrenceReach(occurrence, dismiss = false, snooze = false)), cat.report(alarm, ExecutionStatus.RINGING, 1_000).reach)
            // Not taking part: nothing at all.
            assertNull(dan.report(alarm, ExecutionStatus.RINGING, 1_000).reach)
            // A stop report and a personal alarm: nothing either.
            assertNull(owner.report(alarm, ExecutionStatus.STOPPED, 1_000, at = env.clock.now()).reach)
            val personal = owner.report(mine, ExecutionStatus.RINGING, 1_000)
            assertEquals(1, personal.executions)
            assertNull(personal.reach)
            assertTrue(owner.post("/sync/acks", """{"acks":[]}""", idem = null).expect(OK).body.let { "reach" !in it }, "an older app's answer is as before")
        }
    }

    private suspend fun Http.consentingPair(): Triple<Actor, Actor, String> {
        val owner = user("own"); val bob = user("bob")
        val g = owner.createGroup(); bob.join(owner.invite(g))
        val alarm = owner.groupAlarm(g)
        owner.participate(alarm).expect(OK); bob.participate(alarm).expect(OK)
        return Triple(owner, bob, alarm)
    }

    /** A group snooze reaches a member only on fresh RINGING evidence: the app's heartbeat is that evidence, its cycle the effect's. */
    @Test fun aGroupSnoozeTakesTheHeartbeatAsItsEvidence() = TestEnv().use { env ->
        env.http {
            val (owner, bob, alarm) = consentingPair()
            val occurrence = occurrenceId(alarm)
            env.clock.current = FIRST_PLANNED + 2.seconds
            bob.report(alarm, ExecutionStatus.RINGING, seq = 1_000, cycle = "cycle-bob-a")
            env.clock.current = FIRST_PLANNED + 22.seconds
            bob.report(alarm, ExecutionStatus.RINGING, seq = 2_000, cycle = "cycle-bob-a")
            env.clock.current = FIRST_PLANNED + 45.seconds
            val r = owner.act(alarm, "SNOOZE", "CONSENTED_GROUP", at = env.clock.now()).expect(OK).decode<ActionResponse>()
            assertEquals(1, r.fanOut.targeted)
            assertEquals(listOf("SNOOZE_OCCURRENCE" to "HIGH"), env.outbox(bob.deviceId, occurrence))
            val cycle = env.db.blockingTx { sqlQuery("SELECT ringing_cycle_id FROM remote_effects WHERE target_user_id = ?", UUID.fromString(bob.userId)) { it.getString(1) } }
            assertEquals(listOf("cycle-bob-a"), cycle, "the effect is for the ring the heartbeat named")
        }
    }

    @Test fun withoutTheHeartbeatAGroupSnoozeFindsNoRing() = TestEnv().use { env ->
        env.http {
            val (owner, bob, alarm) = consentingPair()
            env.clock.current = FIRST_PLANNED + 2.seconds
            bob.report(alarm, ExecutionStatus.RINGING, seq = 1_000)
            env.clock.current = FIRST_PLANNED + 45.seconds
            val r = owner.act(alarm, "SNOOZE", "CONSENTED_GROUP", at = env.clock.now()).expect(OK).decode<ActionResponse>()
            assertEquals(0, r.fanOut.targeted)
            assertEquals(1, r.fanOut.skipped)
        }
    }

    /**
     * Review: no asking about the others outside the occurrence — a report ahead of its time (beyond the clock skew) is not taken at
     * all, and nothing is answered after the occurrence closed (a late report is still recorded).
     */
    @Test fun noReachOutsideTheOccurrencesOpenWindow() = TestEnv().use { env ->
        env.http {
            val (owner, _, alarm) = consentingPair()
            val occurrence = occurrenceId(alarm)
            env.clock.current = FIRST_PLANNED - 6.minutes
            val early = owner.report(alarm, ExecutionStatus.RINGING, 1_000)
            assertEquals(0, early.executions)
            assertNull(early.reach)
            env.clock.current = FIRST_PLANNED - 4.minutes // a clock up to 5 minutes ahead may ring this early
            assertEquals(listOf(OccurrenceReach(occurrence, dismiss = true, snooze = true)), owner.report(alarm, ExecutionStatus.RINGING, 2_000).reach)
            env.clock.current = FIRST_PLANNED + 60.minutes
            val late = owner.report(alarm, ExecutionStatus.RINGING, 3_000)
            assertEquals(1, late.executions)
            assertNull(late.reach)
        }
    }

    /** A member back in the group without taking part again is asked about nothing: the participation is of an earlier membership. */
    @Test fun noReachForAParticipationOfAnEarlierMembership() = TestEnv().use { env ->
        env.http {
            val (owner, bob, alarm) = consentingPair()
            val g = env.db.blockingTx { sqlQuery("SELECT group_id FROM alarms WHERE id = ?", UUID.fromString(alarm)) { it.getObject(1, UUID::class.java) }.single() }
            bob.delete("/groups/$g/members/me").expect(io.ktor.http.HttpStatusCode.NoContent)
            bob.join(owner.invite(g.toString())).expect(OK)
            env.clock.current = FIRST_PLANNED + 2.seconds
            assertNull(bob.report(alarm, ExecutionStatus.RINGING, 1_000).reach)
        }
    }

    /** At most [app.larmu.server.service.REACH_PER_MINUTE] answers a minute: asking faster gets none (the phone holds as before). */
    @Test fun reachAnswersAreLimitedPerMinute() = TestEnv().use { env ->
        env.http {
            val (owner, _, alarm) = consentingPair()
            env.clock.current = FIRST_PLANNED + 2.seconds
            val answers = (1..app.larmu.server.service.REACH_PER_MINUTE + 1).map { owner.report(alarm, ExecutionStatus.RINGING, it * 1_000L).reach }
            assertTrue(answers.dropLast(1).all { it != null })
            assertNull(answers.last())
            env.clock.current = FIRST_PLANNED + 63.seconds
            assertTrue(owner.report(alarm, ExecutionStatus.RINGING, 100_000).reach != null, "a minute later again")
        }
    }
}
