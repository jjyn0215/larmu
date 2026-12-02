package app.larmu.shared

import app.larmu.shared.domain.ActionGate
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.ExecutionReporting
import app.larmu.shared.domain.FanOutPlanner
import app.larmu.shared.domain.GroupReach
import app.larmu.shared.domain.MemberActionGate
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.Participation
import app.larmu.shared.protocol.AckBatchResult
import app.larmu.shared.protocol.OccurrenceReach
import app.larmu.shared.protocol.ProtocolJson
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** PRD 7.3 실행 보고 and the hold's group reach (개정 10): the heartbeat, the report order, who a group action would reach. */
class ExecutionReportingTest {
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val me = "11111111-1111-4111-8111-111111111111"
    private val other = "22222222-2222-4222-8222-222222222222"
    private val third = "33333333-3333-4333-8333-333333333333"
    private val now = Instant.parse("2026-12-02T22:00:05Z")

    @Test fun theHeartbeatKeepsTheServersEvidenceFresh() {
        assertTrue(ExecutionReporting.HEARTBEAT < MemberActionGate.RINGING_EVIDENCE_MAX_AGE)
        assertTrue(ExecutionReporting.ANSWER_TIMEOUT < ExecutionReporting.HEARTBEAT, "a beat's answer is settled before the next beat")
        assertTrue(GroupReach.MAX_AGE >= ExecutionReporting.HEARTBEAT + ExecutionReporting.ANSWER_TIMEOUT,
            "an answered beat is replaced before the last answer ages out (an unanswered one drops it at once)")
    }

    @Test fun reportsOfOneProcessAlwaysGoUpAndANewProcessContinuesAbove() {
        val first = ExecutionReporting.nextSeq(0, now)
        assertEquals(now.toEpochMilliseconds(), first)
        assertEquals(first + 1, ExecutionReporting.nextSeq(first, now), "the same millisecond")
        assertEquals(first + 1, ExecutionReporting.nextSeq(first, now - 5.seconds), "a clock set back")
        assertEquals((now + 20.seconds).toEpochMilliseconds(), ExecutionReporting.nextSeq(0, now + 20.seconds), "a new process later")
    }

    private fun mine(dismiss: ActionScope = ActionScope.CONSENTED_GROUP, snooze: ActionScope = ActionScope.SELF_DEVICES) =
        Participation(alarm, me, true, 1, 3, dismissScope = dismiss, snoozeScope = snooze, allowRemoteDismiss = dismiss == ActionScope.CONSENTED_GROUP,
            allowRemoteSnooze = snooze == ActionScope.CONSENTED_GROUP)

    private fun actor(p: Participation = mine(), active: Boolean = true) = FanOutPlanner.Actor(me, p, active, false)

    private fun candidate(user: String, dismiss: Boolean = true, snooze: Boolean = false, optedIn: Boolean = true, epoch: Long = 4,
                          current: Long? = 4, active: Boolean = true, own: OwnKind = OwnKind.NONE) =
        FanOutPlanner.Candidate(Participation(alarm, user, optedIn, 1, epoch, allowRemoteDismiss = dismiss, allowRemoteSnooze = snooze),
            active, current, OwnState(kind = own), ActionGate(), null)

    @Test fun aGroupActionReachesAnotherMemberWhoAllowsIt() {
        assertTrue(FanOutPlanner.reaches(actor(), AlarmScope.GROUP, ActionType.DISMISS, listOf(candidate(other))))
        assertFalse(FanOutPlanner.reaches(actor(), AlarmScope.GROUP, ActionType.SNOOZE, listOf(candidate(other))), "my snooze stays mine")
        assertTrue(FanOutPlanner.reaches(actor(mine(snooze = ActionScope.CONSENTED_GROUP)), AlarmScope.GROUP, ActionType.SNOOZE,
            listOf(candidate(other, snooze = true))), "whether they ring now is judged when the snooze comes")
    }

    @Test fun noOneElseWhoWouldTakeItReachesNoOne() {
        val nobody = listOf(
            candidate(other, dismiss = false),                // no consent
            candidate(third, optedIn = false),                 // not taking part
            candidate("44444444-4444-4444-8444-444444444444", current = 5), // left and joined again since
            candidate("55555555-5555-4555-8555-555555555555", active = false),
            candidate("66666666-6666-4666-8666-666666666666", own = OwnKind.DISMISSED), // dismissed already: never again
        )
        assertFalse(FanOutPlanner.reaches(actor(), AlarmScope.GROUP, ActionType.DISMISS, nobody))
        assertFalse(FanOutPlanner.reaches(actor(), AlarmScope.GROUP, ActionType.DISMISS, emptyList()))
        // Myself among the candidates is not someone else.
        assertFalse(FanOutPlanner.reaches(actor(), AlarmScope.GROUP, ActionType.DISMISS, listOf(candidate(me))))
    }

    @Test fun anActorWhoMayNotSendItLearnsOnlyNo() {
        val others = listOf(candidate(other, dismiss = true, snooze = true))
        assertFalse(FanOutPlanner.reaches(actor(mine(dismiss = ActionScope.SELF_DEVICES)), AlarmScope.GROUP, ActionType.DISMISS, others))
        assertFalse(FanOutPlanner.reaches(actor(active = false), AlarmScope.GROUP, ActionType.DISMISS, others))
        assertFalse(FanOutPlanner.reaches(actor(mine().copy(optedIn = false)), AlarmScope.GROUP, ActionType.DISMISS, others))
        assertFalse(FanOutPlanner.reaches(actor(), AlarmScope.PERSONAL, ActionType.DISMISS, others))
    }

    @Test fun aFreshNoSendsTheScreensGroupActionToMyDevicesAtOnce() {
        val no = GroupReach(dismiss = false, snooze = true, at = now)
        assertEquals(ActionScope.SELF_DEVICES, GroupReach.scope(ActionScope.CONSENTED_GROUP, ActionType.DISMISS, no, now + 10.seconds))
        assertEquals(ActionScope.CONSENTED_GROUP, GroupReach.scope(ActionScope.CONSENTED_GROUP, ActionType.SNOOZE, no, now + 10.seconds))
        assertEquals(ActionScope.SELF_DEVICES, GroupReach.scope(ActionScope.SELF_DEVICES, ActionType.SNOOZE, no, now), "never widened")
    }

    @Test fun withoutAFreshAnswerTheGroupActionIsHeldAsBefore() {
        val no = GroupReach(dismiss = false, snooze = false, at = now)
        assertEquals(ActionScope.CONSENTED_GROUP, GroupReach.scope(ActionScope.CONSENTED_GROUP, ActionType.DISMISS, null, now), "offline, older server")
        assertEquals(ActionScope.CONSENTED_GROUP, GroupReach.scope(ActionScope.CONSENTED_GROUP, ActionType.DISMISS, no, now + GroupReach.MAX_AGE + 1.seconds))
        assertEquals(ActionScope.CONSENTED_GROUP, GroupReach.scope(ActionScope.CONSENTED_GROUP, ActionType.DISMISS, no, now - 1.seconds), "a clock set back")
        assertEquals(ActionScope.SELF_DEVICES, GroupReach.scope(ActionScope.CONSENTED_GROUP, ActionType.DISMISS, no, now + GroupReach.MAX_AGE))
    }

    @Test fun theAnswerOfAnOlderServerHasNoReachAndANewOneOmitsItWhenEmpty() {
        val old = ProtocolJson.tolerant.decodeFromString(AckBatchResult.serializer(), """{"acks":0,"executions":1,"ignored":0,"alarms":0}""")
        assertNull(old.reach)
        assertEquals("""{"acks":0,"executions":1,"ignored":0,"alarms":0}""", ProtocolJson.strict.encodeToString(AckBatchResult.serializer(), old))
        val text = ProtocolJson.strict.encodeToString(AckBatchResult.serializer(), old.copy(reach = listOf(OccurrenceReach("occ", dismiss = true, snooze = false))))
        assertEquals("""{"acks":0,"executions":1,"ignored":0,"alarms":0,"reach":[{"occurrenceId":"occ","dismiss":true,"snooze":false}]}""", text)
    }
}
