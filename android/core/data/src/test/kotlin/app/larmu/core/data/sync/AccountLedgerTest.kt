package app.larmu.core.data.sync

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.sync.SyncFixtures.ALARM
import app.larmu.core.data.sync.SyncFixtures.ALARM2
import app.larmu.core.data.sync.SyncFixtures.DEVICE
import app.larmu.core.data.sync.SyncFixtures.KEY
import app.larmu.core.data.sync.SyncFixtures.OCCURRENCE
import app.larmu.core.data.sync.SyncFixtures.OTHER_DEVICE
import app.larmu.core.data.sync.SyncFixtures.T0
import app.larmu.core.data.sync.SyncFixtures.USER
import app.larmu.core.data.sync.SyncFixtures.binding
import app.larmu.core.data.sync.SyncFixtures.definition
import app.larmu.core.data.sync.SyncFixtures.effect
import app.larmu.core.data.sync.SyncFixtures.envelope
import app.larmu.core.data.sync.SyncFixtures.group
import app.larmu.core.data.sync.SyncFixtures.ownState
import app.larmu.core.data.sync.SyncFixtures.participation
import app.larmu.core.data.sync.SyncFixtures.schedule
import app.larmu.core.data.sync.SyncFixtures.snapshot
import app.larmu.core.data.sync.SyncFixtures.snapshotAlarm
import app.larmu.core.data.net.TombstoneDto
import app.larmu.core.logic.ApplyResult
import app.larmu.core.logic.protocol.AckReason
import app.larmu.core.logic.protocol.AckStatus
import app.larmu.core.logic.protocol.AlarmDeleteBody
import app.larmu.core.logic.protocol.AlarmUpsertBody
import app.larmu.core.logic.protocol.Body
import app.larmu.core.logic.protocol.MemberStateChangedBody
import app.larmu.core.logic.protocol.MessageType
import app.larmu.core.logic.protocol.ParticipationChangedBody
import app.larmu.core.logic.protocol.RemoteEffectRevokedBody
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.protocol.EffectDto
import app.larmu.core.logic.protocol.OwnStateDto
import app.larmu.core.logic.protocol.SessionRevokedBody
import app.larmu.core.logic.protocol.SharingChangedBody
import app.larmu.core.logic.protocol.SnoozeOccurrenceBody
import app.larmu.core.logic.protocol.StopOccurrenceBody
import app.larmu.core.logic.ring.OwnKind
import dagger.Lazy
import java.time.Duration
import java.time.LocalTime
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The account ledger (R3-2, ADR 0044): the snapshot replacing it, each kind's own revision guard, tombstones, a page whole. */
@RunWith(RobolectricTestRunner::class)
class AccountLedgerTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val ledger = AccountLedger(Lazy { db })

    @After
    fun close() = db.close()

    private suspend fun apply(body: Body, seq: Long = 1) = ledger.apply(KEY, envelope(body, seq), body, T0)

    private fun upsert(revision: Long, schedule: app.larmu.core.logic.protocol.ScheduleDto = schedule(), title: String = "Wake") =
        AlarmUpsertBody(MessageType.ALARM_UPSERT, definition(revision, schedule, title), participation(), null, emptyList(), emptyList())

    @Test
    fun aSnapshotReplacesTheLedgerAndGivesTheCursor() = runTest {
        assertNull(ledger.open(KEY))
        apply(upsert(1, title = "Old"))

        val alarm = snapshotAlarm(
            binding = binding(), ownStates = listOf(ownState(3)), effects = listOf(effect("effe0000-0000-4000-8000-000000000001")),
        )
        val other = snapshotAlarm(definition(id = ALARM2), participation = participation(id = ALARM2), binding = binding(device = OTHER_DEVICE, id = ALARM2))
        val tomb = TombstoneDto("aaaaaaaa-0000-4000-8000-000000000009", 4, T0, T0)
        assertTrue(ledger.replace(KEY, snapshot(cursor = 41, alarms = listOf(alarm, other), tombstones = listOf(tomb), groups = listOf(group()))))

        val view = ledger.view()
        assertEquals(listOf(ALARM, ALARM2, tomb.alarmId), view.alarms.map { it.alarmId })
        assertEquals("Wake", view.alarms[0].title)
        assertEquals(T0.toEpochMilli(), view.alarms[2].deletedAt)
        assertNull(view.alarms[2].title)
        assertEquals(listOf(ALARM, ALARM2), view.participations.map { it.alarmId })
        assertEquals("only this device's binding", listOf(DEVICE), view.bindings.map { it.deviceId })
        assertEquals(listOf(OCCURRENCE), view.ownStates.map { it.occurrenceId })
        assertEquals(1, view.effects.size)
        assertEquals(mapOf(SyncFixtures.GROUP to 1L), ledger.membershipEpochs())
        assertEquals(41L, ledger.state()!!.cursor)
        assertEquals(41L, ledger.open(KEY))
    }

    @Test
    fun anotherAccountOrDeviceWipesTheLedgerAndItsAcks() = runTest {
        ledger.open(KEY)
        ledger.replace(KEY, snapshot(cursor = 7, alarms = listOf(snapshotAlarm())))
        ledger.take(KEY, listOf(PageItem.Ack("eeeeeeee-0000-4000-8000-000000000001", AckStatus.STALE, AckReason.EXPIRED, 8)), 8, T0)

        assertNull(ledger.open(LedgerKey(USER, OTHER_DEVICE)))

        assertTrue(ledger.view().alarms.isEmpty())
        assertTrue(ledger.pendingAcks(10).isEmpty())
        assertFalse("the old key no longer owns it", ledger.take(KEY, emptyList(), 9, T0))
        assertFalse(ledger.replace(KEY, snapshot(cursor = 9)))
    }

    @Test
    fun aDefinitionAppliesOnlyWithANewerRevision() = runTest {
        ledger.open(KEY)
        assertEquals(ApplyResult.APPLIED, apply(upsert(2, title = "Two")))
        assertEquals(ApplyResult.DUPLICATE, apply(upsert(2, title = "Two again")))
        assertEquals(ApplyResult.STALE, apply(upsert(1, title = "One")))
        assertEquals("Two", ledger.view().alarms.single().title)

        val v2 = schedule(version = 2, effectiveAt = T0.plusSeconds(60), time = LocalTime.of(8, 0))
        assertEquals(ApplyResult.APPLIED, apply(upsert(3, v2, "Three")))
        assertEquals(listOf(1L, 2L), ledger.view().versions.map { it.version })
        assertEquals(480, ledger.view().versions[1].localMinute)
    }

    @Test
    fun versionsOutOfOrderRefuseTheWholeDefinition() = runTest {
        ledger.open(KEY)
        apply(upsert(1, schedule(version = 2, effectiveAt = T0)))
        val earlier = schedule(version = 3, effectiveAt = T0.minusSeconds(60))

        assertEquals(ApplyResult.REJECTED, apply(upsert(2, earlier, "Late")))

        val view = ledger.view()
        assertEquals(1L, view.alarms.single().revision)
        assertEquals(listOf(2L), view.versions.map { it.version })
    }

    @Test
    fun versionsWhoseWindowClosedAnHourAgoGo() = runTest {
        ledger.open(KEY)
        val now = T0.plus(Duration.ofHours(3))
        val v1 = schedule(1, T0)
        val v2 = schedule(2, T0.plus(Duration.ofMinutes(90)))
        val v3 = schedule(3, now.minus(Duration.ofMinutes(30)))
        ledger.apply(KEY, envelope(upsert(1, v1), 1), upsert(1, v1), now)
        ledger.apply(KEY, envelope(upsert(2, v2), 2), upsert(2, v2), now)
        ledger.apply(KEY, envelope(upsert(3, v3), 3), upsert(3, v3), now)

        // v1's window ended at v2 (90 minutes after T0, 90 minutes before now): it owns no open occurrence. v2's ends at v3,
        // 30 minutes ago: still within the hour an occurrence stays open.
        assertEquals(listOf(2L, 3L), ledger.view().versions.map { it.version })
    }

    @Test
    fun aDeleteLeavesATombstoneNothingBringsBack() = runTest {
        ledger.open(KEY)
        apply(AlarmUpsertBody(MessageType.ALARM_UPSERT, definition(1), participation(), binding(), listOf(ownState(1)), listOf(effect("effe0000-0000-4000-8000-000000000001"))))

        assertEquals(ApplyResult.STALE, apply(AlarmDeleteBody(MessageType.ALARM_DELETE, ALARM, 1, T0, T0)))
        assertEquals(ApplyResult.APPLIED, apply(AlarmDeleteBody(MessageType.ALARM_DELETE, ALARM, 2, T0, T0)))
        assertEquals(ApplyResult.DUPLICATE, apply(AlarmDeleteBody(MessageType.ALARM_DELETE, ALARM, 3, T0, T0)))
        assertEquals(ApplyResult.STALE, apply(upsert(9)))
        assertEquals(ApplyResult.STALE, apply(ParticipationChangedBody(MessageType.PARTICIPATION_CHANGED, participation(5), binding(5))))
        assertEquals(ApplyResult.STALE, apply(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, ownState(5))))

        val view = ledger.view()
        val tomb = view.alarms.single()
        assertEquals(2L, tomb.revision)
        assertNull(tomb.title)
        assertEquals(T0.toEpochMilli(), tomb.deletedAt)
        assertTrue(view.versions.isEmpty() && view.participations.isEmpty() && view.bindings.isEmpty())
        assertTrue(view.ownStates.isEmpty() && view.effects.isEmpty())
    }

    @Test
    fun eachMemberKeepsItsOwnRevision() = runTest {
        ledger.open(KEY)
        apply(upsert(3))
        assertEquals(ApplyResult.APPLIED, apply(ParticipationChangedBody(MessageType.PARTICIPATION_CHANGED, participation(4, snooze = 10), binding(2))))

        // A stale definition does not hold back the newer members it carries, nor do they make it apply.
        val old = AlarmUpsertBody(MessageType.ALARM_UPSERT, definition(2, title = "Older"), participation(6, snooze = 15), binding(3, enabled = false), listOf(ownState(1)), emptyList())
        assertEquals(ApplyResult.STALE, apply(old))
        assertEquals(ApplyResult.STALE, apply(ParticipationChangedBody(MessageType.PARTICIPATION_CHANGED, participation(5, snooze = 5))))
        assertEquals(ApplyResult.DUPLICATE, apply(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, ownState(1))))
        assertEquals(ApplyResult.APPLIED, apply(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, ownState(2))))
        assertEquals(ApplyResult.STALE, apply(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, ownState(1))))

        val view = ledger.view()
        assertEquals("Wake", view.alarms.single().title)
        assertEquals(6L to 15, view.participations.single().let { it.revision to it.snoozeMinutes })
        assertEquals(3L to false, view.bindings.single().let { it.revision to it.enabled })
        assertEquals(2L, view.ownStates.single().revision)
    }

    @Test
    fun anotherPersonsParticipationOrAnotherDevicesBindingIsNotKept() = runTest {
        ledger.open(KEY)
        apply(upsert(1))
        val someoneElse = participation(9, user = "44444444-4444-4444-8444-444444444444")
        assertEquals(ApplyResult.STALE, apply(ParticipationChangedBody(MessageType.PARTICIPATION_CHANGED, someoneElse, binding(9, device = OTHER_DEVICE))))

        val view = ledger.view()
        assertEquals(1L, view.participations.single().revision)
        assertTrue(view.bindings.isEmpty())
    }

    @Test
    fun anEffectStaysAsItFirstCameAndARevocationBeforeItIsKept() = runTest {
        ledger.open(KEY)
        apply(upsert(1))
        val first = "effe0000-0000-4000-8000-000000000001"
        val second = "effe0000-0000-4000-8000-000000000002"
        assertEquals(ApplyResult.APPLIED, apply(StopOccurrenceBody(MessageType.STOP_OCCURRENCE, ALARM, OCCURRENCE, 1, null, effect(first))))
        assertEquals(ApplyResult.DUPLICATE, apply(StopOccurrenceBody(MessageType.STOP_OCCURRENCE, ALARM, OCCURRENCE, 1, null, effect(first))))

        assertEquals(ApplyResult.APPLIED, apply(RemoteEffectRevokedBody(MessageType.REMOTE_EFFECT_REVOKED, OCCURRENCE, listOf(first, second))))
        assertEquals(ApplyResult.DUPLICATE, apply(RemoteEffectRevokedBody(MessageType.REMOTE_EFFECT_REVOKED, OCCURRENCE, listOf(second))))
        assertEquals(ApplyResult.APPLIED, apply(StopOccurrenceBody(MessageType.STOP_OCCURRENCE, ALARM, OCCURRENCE, 1, null, effect(second))))

        val effects = ledger.view().effects
        assertEquals(listOf(first, second), effects.map { it.effectId })
        assertTrue("both revoked, the late one too", effects.all { it.revoked })
        assertEquals("DISMISS", effects[1].type)
        assertEquals(ALARM, effects[1].alarmId)
    }

    private fun remoteSnooze(memberRevision: Long, count: Int, effectId: String = "effe0000-0000-4000-8000-0000000000a1") = SnoozeOccurrenceBody(
        MessageType.SNOOZE_OCCURRENCE, ALARM, OCCURRENCE, memberRevision, actionRevision = count.toLong(), snoozeUntil = T0.plusSeconds(300),
        snoozeCount = count, remoteSnoozeCount = count, ringingCycleId = "cycle-1",
        effect = EffectDto(effectId, "0aaaaaaa-0000-4000-8000-0000000000a1", OCCURRENCE, ActionType.SNOOZE, 1, T0.plusSeconds(120),
            snoozeUntil = T0.plusSeconds(300), snoozeCount = count, remoteSnoozeCount = count, ringingCycleId = "cycle-1"),
    )

    private fun own(kind: OwnKind, revision: Long, ownSnoozes: Int, remote: Int, at: java.time.Instant? = T0) =
        OwnStateDto(OCCURRENCE, kind, if (kind == OwnKind.SNOOZED) T0.plusSeconds(600) else null, ownSnoozes, remote, revision, at, null)

    /** What a snapshot of [alarm] gives in a fresh ledger: the view a ledger built from the events must equal. */
    private suspend fun snapshotView(alarm: app.larmu.core.data.net.SnapshotAlarmDto): AccountView {
        val other = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
        try {
            val fresh = AccountLedger(Lazy { other })
            fresh.open(KEY)
            fresh.replace(KEY, snapshot(cursor = 1, alarms = listOf(alarm)))
            return fresh.view()
        } finally {
            other.close()
        }
    }

    @Test
    fun aRemoteSnoozeGivesTheOwnStateTheServersCountAsASnapshotHasIt() = runTest {
        // Go's projection (alarms.go openOwnStates): the member's row — made NONE at revision 0 when the action locked it — with
        // the gate's remote count; the event carries the count in its body and no own state (R3-2a review).
        ledger.open(KEY)
        ledger.replace(KEY, snapshot(cursor = 1, alarms = listOf(snapshotAlarm())))
        val snooze = remoteSnooze(memberRevision = 0, count = 1)
        assertEquals(ApplyResult.APPLIED, apply(snooze))

        val built = ledger.view()
        val state = built.ownStates.single()
        assertEquals(listOf("NONE", "0", "0", "1"), listOf(state.kind, state.revision.toString(), state.ownSnoozeCount.toString(), state.remoteSnoozeCount.toString()))
        assertEquals(built, snapshotView(snapshotAlarm(ownStates = listOf(own(OwnKind.NONE, 0, 0, 1, at = null)), effects = listOf(snooze.effect!!))))

        // The same event again changes nothing; a second remote snooze raises the count.
        assertEquals(ApplyResult.DUPLICATE, apply(snooze))
        assertEquals(ApplyResult.APPLIED, apply(remoteSnooze(memberRevision = 0, count = 2, effectId = "effe0000-0000-4000-8000-0000000000a2")))
        assertEquals(2, ledger.view().ownStates.single().remoteSnoozeCount)
    }

    @Test
    fun aRemoteSnoozeRaisesTheCountOfAnOwnStateHeldAndNotItsRevision() = runTest {
        ledger.open(KEY)
        ledger.replace(KEY, snapshot(cursor = 1, alarms = listOf(snapshotAlarm(ownStates = listOf(own(OwnKind.SNOOZED, 2, 1, 0))))))
        val snooze = remoteSnooze(memberRevision = 2, count = 1)

        assertEquals(ApplyResult.APPLIED, apply(snooze))

        assertEquals(
            ledger.view(),
            snapshotView(snapshotAlarm(ownStates = listOf(own(OwnKind.SNOOZED, 2, 1, 1)), effects = listOf(snooze.effect!!))),
        )
    }

    @Test
    fun aRemoteSnoozeOverAnOwnStateNotHeldMakesNothingUp() = runTest {
        // Revision 3 is a state this ledger never got (this device's own action: R3-4 writes its answer): its kind is unknown.
        ledger.open(KEY)
        ledger.replace(KEY, snapshot(cursor = 1, alarms = listOf(snapshotAlarm())))

        apply(remoteSnooze(memberRevision = 3, count = 1))

        val view = ledger.view()
        assertTrue(view.ownStates.isEmpty())
        assertEquals(1, view.effects.size)
    }

    @Test
    fun anOwnStateOfAnyRevisionRaisesTheRemoteCountAndNoneLowersIt() = runTest {
        // The count is the server gate's, which only grows, apart from the row's revision (R3-2 step 1 second review): a remote
        // snooze read late is left out of the page, and the next own state carries its count at the revision held.
        ledger.open(KEY)
        ledger.replace(KEY, snapshot(cursor = 1, alarms = listOf(snapshotAlarm(ownStates = listOf(own(OwnKind.SNOOZED, 2, 1, 0))))))

        val edit = AlarmUpsertBody(MessageType.ALARM_UPSERT, definition(2), participation(), null, listOf(own(OwnKind.SNOOZED, 2, 1, 1)), emptyList())
        assertEquals(ApplyResult.APPLIED, apply(edit))
        assertEquals(1, ledger.view().ownStates.single().remoteSnoozeCount)

        // A stale state may carry a count read later than the one held; it changes nothing else.
        assertEquals(ApplyResult.APPLIED, apply(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, own(OwnKind.NONE, 1, 0, 2))))
        // A newer state read before the last remote snooze committed keeps the count held.
        assertEquals(ApplyResult.APPLIED, apply(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, own(OwnKind.DISMISSED, 3, 1, 1))))
        assertEquals(ApplyResult.DUPLICATE, apply(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, own(OwnKind.DISMISSED, 3, 1, 2))))

        val built = ledger.view()
        assertEquals(built, snapshotView(snapshotAlarm(definition(2), ownStates = listOf(own(OwnKind.DISMISSED, 3, 1, 2)))))
    }

    @Test
    fun aRemoteSnoozeLeftOutOnExpiryLeavesTheCountBelowTheSnapshotsUntilTheNextOwnState() = runTest {
        // The first remote snooze is in the snapshot (its effect expired since: a snapshot gives valid ones only); the second one's
        // command expired before this device read it, so the page left it out and moved on. The ledger agrees with the server's
        // snapshot (ADR 0044 decision 9) but is not equal to it, until an edit's own state brings the count.
        ledger.open(KEY)
        ledger.replace(KEY, snapshot(cursor = 1, alarms = listOf(snapshotAlarm(ownStates = listOf(own(OwnKind.NONE, 0, 0, 1, at = null))))))
        assertTrue(ledger.take(KEY, emptyList(), 2, T0))

        val server = snapshotView(snapshotAlarm(ownStates = listOf(own(OwnKind.NONE, 0, 0, 2, at = null))))
        val built = ledger.view()
        assertEquals(1, built.ownStates.single().remoteSnoozeCount)
        assertTrue(built != server)
        assertNull(disagreement(built, server))
        assertTrue("never more than the server", disagreement(server, built) != null)

        apply(AlarmUpsertBody(MessageType.ALARM_UPSERT, definition(1), participation(), null, listOf(own(OwnKind.NONE, 0, 0, 2, at = null)), emptyList()), seq = 3)
        assertEquals(server, ledger.view())
    }

    @Test
    fun aBlankOwnStateIsNoRowAsNoEventEverCarriesOne() = runTest {
        // The server keeps NONE/0 rows for every member an action locked (a fan-out candidate skipped too): a snapshot carries
        // them, no event does.
        ledger.open(KEY)
        ledger.replace(KEY, snapshot(cursor = 1, alarms = listOf(snapshotAlarm(ownStates = listOf(own(OwnKind.NONE, 0, 0, 0, at = null))))))
        assertTrue(ledger.view().ownStates.isEmpty())

        assertEquals(ApplyResult.DUPLICATE, apply(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, own(OwnKind.NONE, 0, 0, 0, at = null))))
        assertTrue(ledger.view().ownStates.isEmpty())
    }

    @Test
    fun theSharingToggleOfAKnownGroupMovesWithItsRevision() = runTest {
        ledger.open(KEY)
        ledger.replace(KEY, snapshot(cursor = 1, groups = listOf(group(shareRevision = 2))))

        assertEquals(ApplyResult.STALE, apply(SharingChangedBody(MessageType.SHARING_CHANGED, SyncFixtures.GROUP, false, 1)))
        assertEquals(ApplyResult.APPLIED, apply(SharingChangedBody(MessageType.SHARING_CHANGED, SyncFixtures.GROUP, false, 3)))
        assertEquals(ApplyResult.STALE, apply(SharingChangedBody(MessageType.SHARING_CHANGED, "99999999-0000-4000-8000-000000000002", false, 9)))

        val g = ledger.view().groups.single()
        assertEquals(false to 3L, g.shareResponse to g.shareRevision)
    }

    @Test
    fun aPageIsTakenWithItsAcksAndCursorInOneGo() = runTest {
        ledger.open(KEY)
        val body = upsert(1)
        val ok = envelope(body, 5)
        val items = listOf(PageItem.Apply(ok, body), PageItem.Ack("eeeeeeee-0000-4000-8000-000000000006", AckStatus.FAILED, AckReason.MALFORMED, 6))

        assertTrue(ledger.take(KEY, items, 6, T0))

        // The upsert's APPLIED waits for the alarm core's pass (held, R3-2b); the codec's FAILED goes at once.
        assertEquals(listOf("eeeeeeee-0000-4000-8000-000000000006" to "FAILED"), ledger.pendingAcks(10).map { it.eventId to it.status })
        val held = ledger.allAcks()
        assertEquals(listOf(ok.eventId to "APPLIED", "eeeeeeee-0000-4000-8000-000000000006" to "FAILED"), held.map { it.eventId to it.status })
        assertEquals("the envelope's revision", listOf(1L, null), held.map { it.appliedRevision })
        assertEquals(listOf(true, false), held.map { it.held })
        assertEquals(listOf(null, "MALFORMED"), held.map { it.reason })
        assertTrue(ledger.awaitsCore())
        db.account().releaseAcks()
        val acks = ledger.pendingAcks(10)
        assertEquals(listOf(ok.eventId to "APPLIED", "eeeeeeee-0000-4000-8000-000000000006" to "FAILED"), acks.map { it.eventId to it.status })
        assertEquals(6L, ledger.state()!!.cursor)
        assertEquals(1, ledger.view().alarms.size)

        val other = LedgerKey(USER, OTHER_DEVICE)
        assertTrue("another key sees none of them", ledger.pendingAcks(other, 10).isEmpty())
        assertFalse("nor removes them", ledger.dropAcks(other, listOf(ok.eventId)))
        assertEquals(2, ledger.pendingAcks(KEY, 10).size)
        assertTrue(ledger.dropAcks(KEY, listOf(ok.eventId)))
        assertEquals(1, ledger.pendingAcks(10).size)
        assertTrue(ledger.take(KEY, emptyList(), null, T0))
        assertNull("a snapshot is next", ledger.open(KEY))
    }

    @Test
    fun aPagesOccurrenceDeliveriesWaitForTheAlarmCoreWithTheVerdictOnTheirRow() = runTest {
        ledger.open(KEY)
        ledger.replace(KEY, snapshot(cursor = 1, alarms = listOf(snapshotAlarm())))
        val eff = "effe0000-0000-4000-8000-000000000009"
        fun item(body: Body, seq: Long, revision: Long = 1) = PageItem.Apply(envelope(body, seq, revision = revision), body)
        val items = listOf(
            item(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, ownState(2)), 2, revision = 5),
            item(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, ownState(1)), 3),
            item(StopOccurrenceBody(MessageType.STOP_OCCURRENCE, ALARM, OCCURRENCE, 3, ownState(3), effect(eff)), 4, revision = 6),
            item(SessionRevokedBody(MessageType.SESSION_REVOKED, 1), 5),
        )

        assertTrue(ledger.take(KEY, items, 5, T0))

        // Each delivery the alarm core takes in order; the one whose judgment is the event's ACK carries it (a command's effect).
        assertEquals(
            listOf(
                listOf("eeeeeeee-0000-4000-8000-000000000002", "STATE", "true", "5"),
                listOf("eeeeeeee-0000-4000-8000-000000000004", "STATE", "false", "6"),
                listOf("eeeeeeee-0000-4000-8000-000000000004", "EFFECT", "true", "6"),
            ),
            ledger.inbox().map { listOf(it.eventId, it.kind, it.ack.toString(), it.appliedRevision.toString()) },
        )
        assertEquals(listOf(OCCURRENCE), ledger.inbox().map { it.occurrenceId }.distinct())
        // The others are the ledger's: the older state STALE at once, the revoked session RECEIVED at once.
        assertEquals(
            listOf(listOf("eeeeeeee-0000-4000-8000-000000000003", "STALE", "STALE", "false"), listOf("eeeeeeee-0000-4000-8000-000000000005", "RECEIVED", null, "false")),
            ledger.allAcks().map { listOf(it.eventId, it.status, it.reason, it.held.toString()) },
        )
        assertTrue(ledger.awaitsCore())
    }

    @Test
    fun anotherAccountsDeliveriesNeverReachTheAlarmCore() = runTest {
        ledger.open(KEY)
        ledger.replace(KEY, snapshot(cursor = 1, alarms = listOf(snapshotAlarm(ownStates = listOf(ownState(2))))))
        assertEquals(1, ledger.inbox().size)

        assertNull(ledger.open(LedgerKey(USER, OTHER_DEVICE)))

        assertTrue(ledger.inbox().isEmpty())
        assertFalse(ledger.awaitsCore())
    }
}
