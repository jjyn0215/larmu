package app.larmu.engine

import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.Outcome
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * I3-3: the engine rings two namespaces, never mixed — this install's local one (alarms made before sign-in that stayed on this
 * device) and the signed-in account's (`account:<userId>`, its alarms from the sync). Every entry point finds the namespace of
 * its alarm or occurrence; the Direct Boot copy holds both. Signing in starts the account's namespace (another account still
 * there is ended first: A→B), ending it stops its rings and reservations here — not a dismissal — and keeps what is queued for
 * the same account's next login (everything goes for a deleted one). The local alarms keep ringing throughout.
 */
class EngineAccountTest {
    private val seoul = TimeZone.of("Asia/Seoul")
    private fun kst(text: String): Instant = LocalDateTime.parse(text).toInstant(seoul)
    private val rig = EngineRig(kst("2026-10-20T06:00"))
    private val daily = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 20))
    private val atEight = daily.copy(localTime = LocalTime(8, 0))
    private val userA = "00000000-0000-4000-8000-0000000000aa"
    private val userB = "00000000-0000-4000-8000-0000000000bb"
    private val groupAlarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val nsA = EngineCore.accountNs(userA)

    @AfterTest fun close() = rig.close()

    private fun occ(alarmId: String, local: String) = OccurrenceId.of(alarmId, 1, kst(local))

    /** What the sync (I3-4) will store: a group alarm of account A this member joined, remote dismiss allowed. */
    private fun accountAlarm(user: String = userA): String {
        val ns = EngineCore.accountNs(user)
        val group = AlarmDefinition(groupAlarm, AlarmScope.GROUP, null, "99999999-9999-4999-8999-999999999999", "Study", 1, ScheduleVersion(1, kst("2026-10-01T00:00"), atEight))
        assertEquals(Outcome.APPLIED, rig.ledger.applyAlarmUpsert(ns, "e1", group))
        rig.ledger.saveConsent(ns, LocalConsent(Participation(groupAlarm, user, true, 2, 3, allowRemoteDismiss = true, dismissConsentEpoch = 1)))
        rig.core.reconcileAll("SYNC")
        return groupAlarm
    }

    private fun fire(occurrenceId: String) { rig.os.armed.remove(occurrenceId); rig.core.onTrigger(occurrenceId, TriggerKind.PLANNED) }

    @Test fun localAndAccountAlarmsRingSideBySide() {
        val local = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily))!!
        assertTrue(rig.core.signIn(userA, "android-1", 1))
        val group = accountAlarm()
        assertEquals(setOf(occ(local, "2026-10-20T07:00"), occ(local, "2026-10-21T07:00"), occ(group, "2026-10-20T08:00"), occ(group, "2026-10-21T08:00")),
            rig.os.armed.keys, "both namespaces armed here")
        assertEquals(listOf(local, group), rig.core.alarmSummaries()!!.map { it.definition.id }, "the list holds both")
        assertEquals(nsA, rig.core.accountNamespace())
        assertEquals(4, rig.de.snapshot.entries.size, "the Direct Boot copy holds both")
        // Each entry point finds its namespace: the account's group alarm rings, is dismissed, the action queued in the account's.
        rig.advance(kst("2026-10-20T08:00") - rig.clock.now)
        val today = occ(group, "2026-10-20T08:00")
        fire(today)
        assertTrue(rig.ringing.active.containsKey(today))
        assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.DISMISS))
        assertEquals(MemberStatus.DISMISSED, rig.ledger.loadMember(nsA, today, userA)!!.status(rig.clock.now))
        assertEquals(1, rig.ledger.outboxCount(nsA, "PENDING"), "sent with the account's session")
        assertEquals(0, rig.ledger.outboxCount(rig.session().ns, "PENDING"), "nothing in the local namespace")
    }

    @Test fun endingTheAccountStopsItsRingsHereAndKeepsTheLocalAlarms() {
        val local = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily))!!
        rig.core.signIn(userA, "android-1", 1)
        val group = accountAlarm()
        rig.advance(kst("2026-10-20T08:00") - rig.clock.now)
        val ringing = occ(group, "2026-10-20T08:00")
        fire(ringing)
        rig.core.revokeConsent(group, setOf(ActionType.DISMISS)) // a revocation still queued at logout
        assertTrue(rig.core.endAccount(nsA))
        assertTrue(rig.ringing.active.isEmpty(), "its ring ends here")
        assertNull(rig.ledger.loadMember(nsA, ringing, userA), "no dismissal recorded for it: the namespace is gone")
        assertTrue(rig.os.armed.isNotEmpty() && rig.os.armed.values.all { it.first.alarmId == local }, "only the local alarm stays armed")
        assertTrue(rig.de.snapshot.entries.all { it.alarmId == local } && rig.de.snapshot.isCancelled(occ(group, "2026-10-21T08:00")),
            "the Direct Boot copy forgets it and marks it cancelled")
        assertNull(rig.core.accountNamespace())
        assertEquals(1L, rig.ledger.logoutWarning(nsA).revocations, "the revocation waits for the same account's next login")
        rig.core.reconcileAll("FOREGROUND")
        assertTrue(rig.os.armed.values.all { it.first.alarmId == local }, "nothing of it comes back")
    }

    @Test fun signingInAsAnotherAccountEndsTheFirstNeverMixed() {
        rig.core.signIn(userA, "android-1", 1)
        accountAlarm(userA)
        rig.core.revokeConsent(groupAlarm, setOf(ActionType.DISMISS))
        assertEquals(2, rig.os.armed.size)
        assertTrue(rig.core.signIn(userB, "android-1", 1))
        assertEquals(EngineCore.accountNs(userB), rig.core.accountNamespace())
        assertTrue(rig.os.armed.isEmpty(), "A's alarms do not ring for B")
        assertTrue(rig.core.alarmSummaries()!!.isEmpty(), "nor show")
        assertEquals(1L, rig.ledger.logoutWarning(nsA).revocations, "A's queued revocation stays A's")
        assertEquals(0L, rig.ledger.logoutWarning(EngineCore.accountNs(userB)).revocations, "and never B's")
    }

    @Test fun aDeletedAccountLeavesNothingQueued() {
        rig.core.signIn(userA, "android-1", 1)
        accountAlarm()
        rig.core.revokeConsent(groupAlarm, setOf(ActionType.DISMISS))
        rig.core.endAccount(nsA, keepQueued = false)
        assertEquals(0L, rig.ledger.logoutWarning(nsA).revocations)
        assertFalse(rig.ledger.optOutPending(nsA, groupAlarm))
    }

    /** Before the first unlock an own action on the account's ring is journaled in DE and merged into the account's namespace after. */
    @Test fun aDirectBootActionMergesIntoItsNamespace() {
        rig.core.signIn(userA, "android-1", 1)
        val group = accountAlarm()
        rig.reboot()
        rig.env.unlocked = false
        rig.restart()
        rig.advance(kst("2026-10-20T08:00") - rig.clock.now)
        val today = occ(group, "2026-10-20T08:00")
        fire(today)
        assertTrue(rig.ringing.active.containsKey(today), "rings from the DE copy")
        assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE))
        rig.env.unlocked = true
        rig.core.reconcileAll("USER_UNLOCKED")
        assertEquals(MemberStatus.SNOOZED, rig.ledger.loadMember(nsA, today, userA)!!.status(rig.clock.now))
        assertEquals(1, rig.ledger.outboxCount(nsA, "PENDING"))
    }

    @Test fun signingInAgainWithTheSameSessionChangesNothing() {
        rig.core.signIn(userA, "android-1", 1)
        accountAlarm()
        val reconciles = rig.events("RECONCILE").size
        rig.core.signIn(userA, "android-1", 1)
        assertEquals(reconciles, rig.events("RECONCILE").size)
        rig.core.signIn(userA, "android-1", 2) // a renewal: the new epoch
        assertEquals(2L, rig.ledger.session(nsA)!!.session_epoch)
        assertEquals(2, rig.os.armed.size)
    }

    /** I3-3 review M1: 이 기기 데이터 삭제 signed in removes this install's local alarms only; the account's stay and ring. */
    @Test fun deletingThisDevicesDataSignedInLeavesTheAccount() {
        val local = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily))!!
        rig.core.signIn(userA, "android-1", 1)
        val group = accountAlarm()
        assertTrue(rig.core.deleteLocalData())
        assertEquals(listOf(group), rig.core.alarmSummaries()!!.map { it.definition.id }, "the account's alarm stays")
        assertTrue(rig.os.armed.isNotEmpty() && rig.os.armed.values.all { it.first.alarmId == group }, "and rings; the local one is gone")
        assertEquals(nsA, rig.core.accountNamespace(), "still signed in")
        assertNull(rig.ledger.loadRecord(rig.session().ns, local))
    }
}
