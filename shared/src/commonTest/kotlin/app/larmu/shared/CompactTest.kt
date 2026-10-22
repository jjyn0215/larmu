package app.larmu.shared

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.CompactOccurrence
import app.larmu.shared.domain.CompactPhase
import app.larmu.shared.domain.LedgerEntry
import app.larmu.shared.domain.MemberEvent
import app.larmu.shared.domain.MemberOccurrence
import app.larmu.shared.domain.MemberReducer
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.OccurrencePlanner
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.PlannedOccurrence
import app.larmu.shared.domain.ReceiverConsent
import app.larmu.shared.domain.ReconcileAction
import app.larmu.shared.domain.Reconciler
import app.larmu.shared.domain.RemoteEffect
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleTimeline
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Direct Boot copy (PRD 6.3.7): a seeded copy must be judged exactly like its source by the shared reducer/reconciler. */
class CompactTest {
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val user = "11111111-1111-4111-8111-111111111111"
    private fun t(s: String) = Instant.parse("2026-10-13T${s}Z")
    private val planned = t("07:00:00")
    private val occurrence = PlannedOccurrence(OccurrenceId.of(alarm, 1, planned), alarm, 1, planned, LocalDate(2026, 10, 13))
    private val timeline = ScheduleTimeline(alarm, listOf(ScheduleVersion(1, Instant.parse("2026-10-01T00:00:00Z"),
        ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Africa/Abidjan", LocalDate(2026, 10, 1)))))

    private fun member(vararg events: MemberEvent) =
        MemberReducer.reduceAll(MemberOccurrence(occurrence.id, user, planned, null), events.toList()).first

    private fun ring(cycle: String, at: String) = MemberEvent.RingStarted(cycle, t(at))
    private fun snooze(id: String, at: String, minutes: Int) = MemberEvent.LocalAction(id, ActionType.SNOOZE, ActionScope.SELF_DEVICES, t(at), minutes)

    private val histories: Map<String, MemberOccurrence?> = mapOf(
        "untouched" to null,
        "ringing" to member(ring("c1", "07:00:00")),
        "snoozed" to member(ring("c1", "07:00:00"), snooze("a1", "07:01:00", 5)),
        "ringing-after-snooze" to member(ring("c1", "07:00:00"), snooze("a1", "07:01:00", 5), ring("c2", "07:06:00")),
        "snoozed-twice" to member(ring("c1", "07:00:00"), snooze("a1", "07:01:00", 5), ring("c2", "07:06:00"), snooze("a2", "07:07:00", 10)),
        "limit-reached-ringing" to member(ring("c1", "07:00:00"), snooze("a1", "07:01:00", 5), ring("c2", "07:06:00"), snooze("a2", "07:06:30", 5),
            ring("c3", "07:11:30"), snooze("a3", "07:12:00", 5), ring("c4", "07:17:00")),
        "confirmed-snooze-from-other-device" to member(MemberEvent.ServerState("s1", null,
            OwnState(OwnKind.SNOOZED, t("07:20:00"), 1, 0, 3, t("07:10:00"), "x1"), t("07:10:30"))),
        "snooze-learned-after-due" to member(MemberEvent.ServerState("s1", null,
            OwnState(OwnKind.SNOOZED, t("07:05:00"), 1, 0, 3, t("07:00:30"), "x1"), t("07:06:00"))),
        "remote-snooze-applied" to member(ring("c1", "07:00:00"), MemberEvent.EffectDelivered("e1",
            RemoteEffect("f1", "o1", occurrence.id, user, ActionType.SNOOZE, 2, null, t("07:02:00"), t("07:10:00"), 1, 1, "c1"),
            ReceiverConsent(true, 2, false, null), t("07:01:00"))),
        "dismissed" to member(ring("c1", "07:00:00"), MemberEvent.LocalAction("d1", ActionType.DISMISS, ActionScope.SELF_DEVICES, t("07:02:00"))),
        "timed-out" to member(ring("c1", "07:00:00"), MemberEvent.RingTimedOut("c1", t("07:10:00"))),
    )

    private val times = listOf("06:59:00", "07:00:00", "07:00:30", "07:03:00", "07:08:00", "07:12:00", "07:18:00", "07:25:00", "07:59:59", "08:00:00", "08:30:00").map(::t)

    private fun followUps(m: MemberOccurrence, at: Instant): List<MemberEvent> = listOfNotNull(
        m.currentRing?.let { MemberEvent.RingTimedOut(it.cycleId, at) },
        MemberEvent.LocalAction("f-dismiss", ActionType.DISMISS, ActionScope.SELF_DEVICES, at),
        MemberEvent.LocalAction("f-snooze", ActionType.SNOOZE, ActionScope.SELF_DEVICES, at, 5),
        MemberEvent.RingStarted("f-ring", at),
        MemberEvent.RecoveryMissed(at),
    )

    private fun view(m: MemberOccurrence, at: Instant): String {
        val decision = Reconciler.reconcilePinned(listOf(LedgerEntry(occurrence, member = m)), at).single()
        return "status=${m.status(at)} next=${m.nextRingAt(at)} ring=${m.currentRing?.cycleId}@${m.currentRing?.at} total=${m.totalSnoozeCount} " +
            "snooze5=${m.canSnooze(at, 5)} snooze15=${m.canSnooze(at, 15)} decision=${decision.action}/${decision.at}/${decision.ringUntil}"
    }

    @Test fun seededCopyIsJudgedLikeItsSource() {
        var checked = 0
        histories.forEach { (name, source) ->
            times.forEach { copiedAt ->
                val compact = CompactOccurrence.of(occurrence, source, copiedAt)
                val sourceState = source ?: MemberOccurrence(occurrence.id, user, planned, null)
                if (sourceState.status(copiedAt).isTerminal) {
                    assertNull(compact, "$name@$copiedAt terminal must not be copied")
                    return@forEach
                }
                val seed = assertNotNull(compact, "$name@$copiedAt").seed("direct-boot")
                times.filter { it >= copiedAt }.forEach { later ->
                    assertEquals(view(sourceState, later), view(seed, later), "$name copied@$copiedAt judged@$later")
                    followUps(sourceState, later).forEach { event ->
                        val a = MemberReducer.reduce(sourceState, event)
                        val b = MemberReducer.reduce(seed, event)
                        assertEquals("${a.outcome}/${a.reason}/${a.state.status(later)}/${a.state.nextRingAt(later)}",
                            "${b.outcome}/${b.reason}/${b.state.status(later)}/${b.state.nextRingAt(later)}", "$name copied@$copiedAt $event")
                    }
                    checked++
                }
            }
        }
        assertEquals(true, checked > 100, "checked $checked")
    }

    @Test fun pinnedDecisionEqualsFullReconcileForTheCopiedEntry() {
        histories.forEach { (name, source) ->
            times.forEach { now ->
                val full = Reconciler.reconcile(timeline, listOf(LedgerEntry(occurrence, member = source)), now).single { it.occurrence.id == occurrence.id }
                val pinned = Reconciler.reconcilePinned(listOf(LedgerEntry(occurrence, member = source)), now).single()
                assertEquals(full, pinned, "$name@$now")
            }
        }
    }

    @Test fun pinnedNeverGeneratesNorCancelsOutOfPlan() {
        val now = t("06:00:00")
        val tomorrow = OccurrencePlanner.next(timeline, planned, 1).single()
        val ledger = listOf(LedgerEntry(occurrence), LedgerEntry(tomorrow))
        assertEquals(listOf(ReconcileAction.REGISTER, ReconcileAction.REGISTER), Reconciler.reconcilePinned(ledger, now).map { it.action })
        // Without a rule the normal reconcile treats the same entries as out of plan.
        assertEquals(listOf(ReconcileAction.CANCEL, ReconcileAction.CANCEL), Reconciler.reconcile(null, ledger, now).map { it.action })
        assertEquals(listOf(ReconcileAction.LATE_RING, ReconcileAction.REGISTER), Reconciler.reconcilePinned(ledger, t("07:04:00")).map { it.action })
        assertEquals(listOf(ReconcileAction.MARK_MISSED, ReconcileAction.REGISTER), Reconciler.reconcilePinned(ledger, t("07:11:00")).map { it.action })
        assertEquals(listOf(ReconcileAction.FINALIZE, ReconcileAction.REGISTER), Reconciler.reconcilePinned(ledger, t("08:00:00")).map { it.action })
    }

    @Test fun invalidCopiesAreRejected() {
        assertFailsWith<IllegalArgumentException> { CompactOccurrence(occurrence, CompactPhase.RINGING) }
        assertFailsWith<IllegalArgumentException> { CompactOccurrence(occurrence, CompactPhase.SNOOZED, snoozeUntil = t("07:05:00")) }
        assertFailsWith<IllegalArgumentException> { CompactOccurrence(occurrence, CompactPhase.SCHEDULED, totalSnoozes = 4) }
    }
}
