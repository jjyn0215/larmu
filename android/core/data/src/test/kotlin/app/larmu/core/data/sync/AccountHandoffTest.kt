package app.larmu.core.data.sync

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.Owner
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.account.IdTokenSource
import app.larmu.core.data.account.MemorySessionStore
import app.larmu.core.data.account.Session
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.sync.SyncFixtures.ALARM
import app.larmu.core.data.sync.SyncFixtures.ALARM2
import app.larmu.core.data.sync.SyncFixtures.DEVICE
import app.larmu.core.data.sync.SyncFixtures.GROUP
import app.larmu.core.data.sync.SyncFixtures.KEY
import app.larmu.core.data.sync.SyncFixtures.T0
import app.larmu.core.data.sync.SyncFixtures.USER
import app.larmu.core.data.sync.SyncFixtures.definition
import app.larmu.core.data.sync.SyncFixtures.envelope
import app.larmu.core.data.sync.SyncFixtures.group
import app.larmu.core.data.sync.SyncFixtures.participation
import app.larmu.core.data.sync.SyncFixtures.snapshot
import app.larmu.core.data.sync.SyncFixtures.snapshotAlarm
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.plan.Occurrence
import app.larmu.core.logic.protocol.Body
import app.larmu.core.logic.protocol.EffectDto
import app.larmu.core.logic.protocol.MemberStateChangedBody
import app.larmu.core.logic.protocol.MessageType
import app.larmu.core.logic.protocol.OwnStateDto
import app.larmu.core.logic.protocol.RemoteEffectRevokedBody
import app.larmu.core.logic.protocol.StopOccurrenceBody
import app.larmu.core.logic.ring.OccurrenceStatus
import app.larmu.core.logic.ring.OwnKind
import dagger.Lazy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The account ledger's deliveries reaching the alarm core's occurrence ledger (R3-2b, ADR 0045): in order with this device's
 * own events, judged by the member reducer with the consent at the time, the verdict as the event's ACK, held until released.
 */
@RunWith(RobolectricTestRunner::class)
class AccountHandoffTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val ledger = AccountLedger(Lazy { db })
    private val store = MemorySessionStore()
    private val occurrences = RoomLedgerStore(Lazy { db })
    private val alarms = AccountAlarms(Lazy { db }, store)
    private val handoff = AccountHandoff(Lazy { db }, occurrences, alarms)

    @Before
    fun signIn() = runTest {
        store.save(Session("t1", USER, DEVICE, "1", "2027-03-30T00:00:00Z", IdTokenSource.DEV, "alice", "Alice", null, true, "g1"))
        ledger.open(KEY)
    }

    @After
    fun close() = db.close()

    /** Alice's personal alarm ALARM and the group alarm ALARM2 she takes part in at epoch 3, remote dismisses allowed or not. */
    private suspend fun family(allowDismiss: Boolean = true) {
        val groupAlarm = snapshotAlarm(
            definition(id = ALARM2, groupId = GROUP),
            participation = participation(id = ALARM2).copy(membershipEpoch = 3, allowRemoteDismiss = allowDismiss),
            membershipEpoch = 3,
        )
        assertTrue(ledger.replace(KEY, snapshot(cursor = 10, alarms = listOf(snapshotAlarm(), groupAlarm), groups = listOf(group(epoch = 3)))))
    }

    /** The alarm's first occurrence after T0 (07:00 in Seoul on 1 January). */
    private suspend fun first(alarmId: String): Occurrence = AccountHandoff.window(alarms.planned(alarmId, KEY)!!.first, T0).first()

    private suspend fun page(body: Body, seq: Long, revision: Long = 1, groupId: String? = null, epoch: Long? = null) =
        assertTrue(ledger.take(KEY, listOf(PageItem.Apply(envelope(body, seq, revision = revision, groupId = groupId, membershipEpoch = epoch), body)), seq, T0))

    private fun state(o: Occurrence, revision: Long, kind: OwnKind = OwnKind.DISMISSED) = OwnStateDto(o.id, kind, null, 0, 0, revision, T0, null)

    private fun dismiss(o: Occurrence, id: String) =
        EffectDto(id, "0aaaaaaa-0000-4000-8000-000000000009", o.id, ActionType.DISMISS, 0, T0.plusSeconds(600))

    private fun stop(o: Occurrence, effect: EffectDto) = StopOccurrenceBody(MessageType.STOP_OCCURRENCE, ALARM2, o.id, 1, null, effect)

    private suspend fun acks() = ledger.allAcks().map { listOf(it.eventId, it.status, it.appliedRevision?.toString(), it.reason, it.held.toString()) }

    @Test
    fun aConfirmedStateBecomesTheOccurrencesEventAfterThisDevicesOwnWithTheVerdictHeld() = runTest {
        family()
        val o = first(ALARM)
        // The alarm core holds the occurrence already and rang it here.
        occurrences.ensure(o.id, ALARM, o.scheduleVersion, o.plannedAt, T0, Owner(USER, null))
        occurrences.append(o.id, MemberEvent.RingStarted("c1", T0))
        page(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, state(o, 1)), seq = 11, revision = 4)
        assertEquals("the inbox waits for the alarm core", 1, ledger.inbox().size)
        assertTrue(ledger.pendingAcks(10).isEmpty())

        assertEquals(1, handoff.drain(T0))

        val entry = occurrences.entry(o.id)!!
        assertEquals(listOf(MemberEvent.RingStarted::class, MemberEvent.ServerState::class), entry.events.map { it::class })
        assertEquals(OwnKind.DISMISSED, entry.member()!!.ownKind)
        assertTrue(ledger.inbox().isEmpty())
        assertFalse(handoff.pending())
        assertEquals(listOf(listOf("eeeeeeee-0000-4000-8000-000000000011", "APPLIED", "4", null, "true")), acks())
        assertTrue("held until the alarm core's pass", ledger.pendingAcks(10).isEmpty())

        assertEquals(1, handoff.release())
        assertEquals(listOf("APPLIED"), ledger.pendingAcks(10).map { it.status })
        assertFalse(ledger.awaitsCore())
    }

    @Test
    fun anOccurrenceNotHeldYetIsMadeFromThePlanWithThePersonAndTheirEpoch() = runTest {
        family()
        val o = first(ALARM2)
        page(stop(o, dismiss(o, "effe0000-0000-4000-8000-000000000001")), seq = 11, revision = 2, groupId = GROUP, epoch = 3)

        handoff.drain(T0)

        val entry = occurrences.entry(o.id)!!
        assertEquals(listOf(ALARM2, o.plannedAt.toString(), o.scheduleVersion.toString()), listOf(entry.alarmId, entry.plannedAt.toString(), entry.scheduleVersion.toString()))
        assertEquals(Owner(USER, 3), entry.owner)
        val member = entry.member()!!
        assertEquals("judged with the consent then: allowed", true, member.effectApplied("effe0000-0000-4000-8000-000000000001"))
        assertEquals(OccurrenceStatus.DISMISSED, member.status(T0))
        assertEquals(listOf("APPLIED", "2"), acks().single().subList(1, 3))
    }

    @Test
    fun anEffectRefusedForItsConsentIsKeptForItsCountsOnceAndAcknowledgedStale() = runTest {
        family(allowDismiss = false)
        val o = first(ALARM2)
        val effect = dismiss(o, "effe0000-0000-4000-8000-000000000002")
        page(stop(o, effect), seq = 11, groupId = GROUP, epoch = 3)

        handoff.drain(T0)

        val entry = occurrences.entry(o.id)!!
        assertEquals(listOf(MemberEvent.Effect::class), entry.events.map { it::class })
        assertEquals(false, entry.member()!!.effectApplied(effect.effectId))
        assertEquals(OccurrenceStatus.SCHEDULED, entry.member()!!.status(T0))
        assertEquals(listOf("STALE", null, "CONSENT_OFF"), acks().single().subList(1, 4))

        // A snapshot gives the same effect again (another event ID): the reducer knows it, nothing is added, no ACK.
        assertTrue(ledger.replace(KEY, snapshot(cursor = 12, alarms = listOf(snapshotAlarm(
            definition(id = ALARM2, groupId = GROUP),
            participation = participation(id = ALARM2).copy(membershipEpoch = 3), effects = listOf(effect), membershipEpoch = 3,
        )), groups = listOf(group(epoch = 3)))))
        handoff.drain(T0)
        assertEquals(1, occurrences.entry(o.id)!!.events.size)
        assertEquals(1, ledger.allAcks().size)
    }

    @Test
    fun anEffectRevokedBeforeItCameIsRefusedButCountedOnce() = runTest {
        family()
        val o = first(ALARM2)
        val effect = dismiss(o, "effe0000-0000-4000-8000-000000000003")
        // The revocation comes first: the ledger cannot name its alarm, so the alarm core hears of it with the effect.
        page(RemoteEffectRevokedBody(MessageType.REMOTE_EFFECT_REVOKED, o.id, listOf(effect.effectId)), seq = 11, groupId = GROUP, epoch = 3)
        assertTrue(ledger.inbox().isEmpty())
        page(stop(o, effect), seq = 12, groupId = GROUP, epoch = 3)
        assertEquals(listOf(AccountLedger.Delivery.REVOKED, AccountLedger.Delivery.EFFECT), ledger.inbox().map { it.kind })

        handoff.drain(T0)

        val entry = occurrences.entry(o.id)!!
        assertEquals(listOf(MemberEvent.EffectRevoked::class, MemberEvent.Effect::class), entry.events.map { it::class })
        assertEquals(OccurrenceStatus.SCHEDULED, entry.member()!!.status(T0))
        val stopAck = acks().last()
        assertEquals("the effect is the command's verdict", listOf("STALE", null, "REVOKED", "true"), stopAck.subList(1, 5))
        assertEquals("the revocation: the ledger's own", listOf("APPLIED", "true"), acks().first().let { listOf(it[1], it[4]) })

        // The same effect again (a snapshot): refused again, written once.
        assertTrue(ledger.replace(KEY, snapshot(cursor = 13, alarms = listOf(snapshotAlarm(
            definition(id = ALARM2, groupId = GROUP),
            participation = participation(id = ALARM2).copy(membershipEpoch = 3), effects = listOf(effect), membershipEpoch = 3,
        )), groups = listOf(group(epoch = 3)))))
        handoff.drain(T0)
        assertEquals(2, occurrences.entry(o.id)!!.events.size)
    }

    @Test
    fun aStateOfAnotherMembershipIsRefusedByTheReducerAndAcknowledgedStale() = runTest {
        family()
        val o = first(ALARM2)
        // The account ledger takes it (the receiver's epoch check is the sync's); the member reducer holds epoch 3.
        page(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM2, state(o, 1)), seq = 11, groupId = GROUP, epoch = 2)

        handoff.drain(T0)

        assertTrue(occurrences.entry(o.id)!!.events.isEmpty())
        assertEquals(listOf("STALE", null, "MEMBERSHIP_EPOCH"), acks().single().subList(1, 4))
    }

    @Test
    fun aDeliveryWhoseOccurrenceIsNotInThePlanNearNowIsNotTaken() = runTest {
        family()
        val far = AccountHandoff.window(alarms.planned(ALARM, KEY)!!.first, T0.plusSeconds(10 * 86_400L)).first()
        page(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, state(far, 1)), seq = 11)

        assertEquals(1, handoff.drain(T0))

        assertNull(occurrences.entry(far.id))
        assertEquals(listOf("STALE", null, AccountHandoff.UNKNOWN_OCCURRENCE), acks().single().subList(1, 4))
        assertTrue(ledger.inbox().isEmpty())
    }

    @Test
    fun aSnapshotsOwnStateReachesTheAlarmCoreWithoutAnAck() = runTest {
        assertTrue(ledger.replace(KEY, snapshot(cursor = 1, alarms = listOf(snapshotAlarm()))))
        val o = first(ALARM)
        assertTrue(ledger.replace(KEY, snapshot(cursor = 10, alarms = listOf(snapshotAlarm(ownStates = listOf(state(o, 2, OwnKind.SNOOZED).copy(snoozeUntil = T0.plusSeconds(300))))))))
        assertEquals(listOf("snapshot:state:${o.id}:2"), ledger.inbox().map { it.eventId })

        handoff.drain(T0)

        val member = occurrences.entry(o.id)!!.member()!!
        assertEquals(OwnKind.SNOOZED, member.ownKind)
        assertTrue(ledger.allAcks().isEmpty())

        // The next snapshot gives it again: the same event ID, nothing new.
        assertTrue(ledger.replace(KEY, snapshot(cursor = 11, alarms = listOf(snapshotAlarm(ownStates = listOf(state(o, 2, OwnKind.SNOOZED).copy(snoozeUntil = T0.plusSeconds(300))))))))
        handoff.drain(T0)
        assertEquals(1, occurrences.entry(o.id)!!.events.size)
    }

    @Test
    fun withoutTheLedgersAccountTheDeliveriesGo() = runTest {
        family()
        val o = first(ALARM)
        page(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, state(o, 1)), seq = 11)
        db.account().clearSync()

        assertEquals(0, handoff.drain(T0))

        assertTrue(ledger.inbox().isEmpty())
        assertNull(occurrences.entry(o.id))
        assertTrue(ledger.allAcks().isEmpty())
    }
}
