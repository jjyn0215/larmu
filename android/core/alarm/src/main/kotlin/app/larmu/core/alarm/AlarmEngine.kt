package app.larmu.core.alarm

import app.larmu.core.data.AlarmRepository
import app.larmu.core.data.LedgerEntry
import app.larmu.core.data.LedgerStore
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.Reservation
import app.larmu.core.data.ReservationApi
import app.larmu.core.data.TriggerKind
import app.larmu.core.logic.ApplyResult
import app.larmu.core.logic.plan.OccurrenceIds
import app.larmu.core.logic.ring.OccurrenceKey
import app.larmu.core.logic.ring.ReconcileAction
import app.larmu.core.logic.ring.Reconciler
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What one reconcile did with the OS. [failed]: occurrences AlarmManager refused (예약 실패); [inexact]: what stays registered
 * was asked without the exact permission (limited, ADR 0016).
 */
data class ReconcileReport(
    val armed: List<String> = emptyList(),
    val disarmed: List<String> = emptyList(),
    val failed: List<String> = emptyList(),
    val inexact: Boolean = false,
)

/**
 * Brings the alarms, this device's ledger and AlarmManager together (PRD 6.3.2·6.3.6·6.3.9, ADR 0016): for every alarm the
 * decisions of `Reconciler` (`:core:logic`), applied — register the next two occurrences and the current snooze, cancel what
 * the plan no longer makes (a tombstone, never registered again), record the missed and the finished, and drop every OS
 * reservation nothing wants any more.
 *
 * Idempotent and serialized: it runs after every edit, at app start and (part 2) at every trigger, boot, clock change and
 * periodic check. A registered occurrence is written to the ledger before the OS is asked, so a later change of the rule
 * finds it and cancels it.
 *
 * A reservation this boot (`BOOT_COUNT`) already asked for with the same kind, moment and API is not asked again, except:
 * - its PendingIntent is gone ([OsAlarms.isArmed], `FLAG_NO_CREATE`; it sees that a PendingIntent exists, not that
 *   AlarmManager holds the alarm). Android 15+ cancels them on a force-stop, so there is nothing to replace.
 * - the first pass after a force-stop ([ProcessExits], API 30+; before Android 15 the PendingIntent outlives the alarm a
 *   force-stop dropped) or, on Android 10, which keeps no exit reasons, the first pass of every process (PRD 6.3.10 재실행 복구).
 *   Asking again replaces the alarm, and AlarmManager puts a new trigger at least 5 seconds out: so a reservation whose
 *   trigger is past or within [NEAR] is left alone there.
 * A trigger the receiver just delivered ([reconcileAll] `delivered`) is not asked again for a moment already due.
 */
@Singleton
class AlarmEngine @Inject constructor(
    private val alarms: AlarmRepository,
    private val ledger: LedgerStore,
    private val os: OsAlarms,
    private val clock: Clock,
    private val log: EngineLog,
    private val exits: ProcessExits,
) {
    private val mutex = Mutex()

    /** Whether a pass already ran in this process (guarded by [mutex]). */
    private var processChecked = false

    /** [delivered]: the occurrence whose trigger the receiver is handling. */
    suspend fun reconcileAll(cause: String, delivered: String? = null): ReconcileReport = mutex.withLock {
        val previous = if (processChecked) null else exits.previous()
        val suspect = when (previous) {
            is PreviousExit.ForceStopped -> "FORCE_STOPPED"
            PreviousExit.Unknown -> "EXIT_UNKNOWN"
            PreviousExit.Kept, null -> null
        }
        val report = Pass(cause, delivered, suspect).run()
        if (previous is PreviousExit.ForceStopped) exits.handled(previous)
        processChecked = true
        report
    }

    companion object {
        /** A trigger this close is not replaced on suspicion alone: AlarmManager would put it at least 5 seconds out. */
        val NEAR: Duration = Duration.ofMinutes(1)
    }

    private class Arm(val id: String, val alarmId: String, val key: OccurrenceKey, val kind: TriggerKind, val at: Instant, val until: Instant?)

    /** [suspect]: why the alarms this boot asked for may be gone though their PendingIntents are there (null: they are not). */
    private inner class Pass(private val cause: String, private val delivered: String?, private val suspect: String?) {
        private val now = clock.instant()
        private val boot = os.bootCount()
        private val exact = os.exactAllowed()
        private val api = if (exact) ReservationApi.ALARM_CLOCK else ReservationApi.INEXACT
        private lateinit var held: Map<String, Reservation>
        private val wanted = mutableSetOf<String>()
        /** How each reservation that stays was actually asked (the OS may answer inexactly though the check said exact). */
        private val asked = mutableMapOf<String, ReservationApi>()
        private val armed = mutableListOf<String>()
        private val failed = mutableListOf<String>()
        private val disarmed = mutableListOf<String>()

        suspend fun run(): ReconcileReport {
            held = ledger.reservations().associateBy { it.occurrenceId }
            for (alarm in alarms.allForReconcile()) {
                val entries = ledger.entries(alarm.id)
                val byKey = entries.associateBy { OccurrenceKey(it.scheduleVersion, it.plannedAt) }
                val arms = mutableListOf<Arm>()
                Reconciler.reconcile(alarm.id, alarm.plan(), entries.map { it.toLedgerOccurrence() }, now).forEach { (key, decision) ->
                    val id = OccurrenceIds.occurrenceId(alarm.id, key.version, key.plannedAt)
                    val entry = byKey[key]
                    fun arm(kind: TriggerKind) {
                        arms += Arm(id, alarm.id, key, kind, checkNotNull(decision.at) { "${decision.action} without a moment" }, decision.until)
                    }
                    when (decision.action) {
                        ReconcileAction.REGISTER -> arm(TriggerKind.PLANNED)
                        ReconcileAction.REGISTER_SNOOZE -> arm(TriggerKind.SNOOZE)
                        ReconcileAction.LATE_RING -> arm(TriggerKind.LATE)
                        ReconcileAction.RESUME_RING -> arm(TriggerKind.RESUME)
                        ReconcileAction.CANCEL -> {
                            os.disarm(id)
                            ledger.transaction {
                                ledger.ensure(id, alarm.id, key.version, key.plannedAt, now)
                                ledger.cancel(id, decision.reason ?: "CANCELLED", now)
                            }
                            log.event("OCCURRENCE_CANCELLED", "cause" to cause, "occurrenceId" to id, "reason" to decision.reason)
                        }
                        ReconcileAction.MARK_MISSED -> {
                            record(id, alarm.id, key, entry, MemberEvent.RecoveryMissed(now))
                            ledger.finalize(id, now)
                            log.event("OCCURRENCE_MISSED", "cause" to cause, "occurrenceId" to id)
                        }
                        ReconcileAction.TIME_OUT -> {
                            val cycle = entry?.events?.filterIsInstance<MemberEvent.RingStarted>()?.lastOrNull()?.cycleId
                            if (cycle != null) record(id, alarm.id, key, entry, MemberEvent.RingTimedOut(cycle, now))
                            log.event("RING_TIMED_OUT", "cause" to cause, "occurrenceId" to id)
                        }
                        ReconcileAction.FINALIZE -> if (entry != null && !entry.finalized) ledger.finalize(id, now)
                        ReconcileAction.NONE -> Unit
                    }
                }
                arms.forEach { apply(it) }
            }
            held.values.filter { it.occurrenceId !in wanted }.forEach {
                os.disarm(it.occurrenceId)
                ledger.dropReservation(it.occurrenceId)
                disarmed += it.occurrenceId
                log.event("DISARMED", "cause" to cause, "occurrenceId" to it.occurrenceId)
            }
            val inexact = asked.values.any { it == ReservationApi.INEXACT }
            log.event(
                "RECONCILED", "cause" to cause, "armed" to armed.size, "disarmed" to disarmed.size, "failed" to failed.size, "exact" to exact,
                "inexact" to inexact, "suspect" to suspect, "delivered" to delivered,
            )
            return ReconcileReport(armed, disarmed, failed, inexact)
        }

        private suspend fun apply(arm: Arm) {
            wanted += arm.id
            val existing = held[arm.id]
            if (arm.id == delivered && !arm.at.isAfter(now)) {
                // That delivery was this trigger: asking again for a moment already due would deliver it twice.
                existing?.let { asked[arm.id] = it.api }
                log.event("KEPT_DELIVERED", "cause" to cause, "occurrenceId" to arm.id, "kind" to arm.kind.name)
                return
            }
            // A late or resumed ring is asked once (while its PendingIntent is there): its trigger is due now, asking again would
            // only push it back.
            val sameMoment = existing?.triggerAt == arm.at || arm.kind == TriggerKind.LATE || arm.kind == TriggerKind.RESUME
            if (existing != null && boot != null && existing.bootCount == boot && existing.api == api && existing.kind == arm.kind && sameMoment) {
                val why = when {
                    !os.isArmed(arm.id) -> "PENDING_INTENT_GONE"
                    suspect == null -> null
                    arm.at.isAfter(now.plus(NEAR)) -> suspect
                    else -> {
                        log.event("KEPT_NEAR", "cause" to cause, "occurrenceId" to arm.id, "suspect" to suspect)
                        null
                    }
                }
                if (why == null) {
                    asked[arm.id] = existing.api
                    return
                }
                log.event("REARM", "cause" to cause, "occurrenceId" to arm.id, "why" to why)
            }
            ledger.ensure(arm.id, arm.alarmId, arm.key.version, arm.key.plannedAt, now)
            val got = os.arm(arm.id, arm.alarmId, arm.kind, arm.at)
            if (got == null) {
                failed += arm.id
                ledger.dropReservation(arm.id)
                log.event("ARM_FAILED", "cause" to cause, "occurrenceId" to arm.id, "kind" to arm.kind.name)
                return
            }
            armed += arm.id
            asked[arm.id] = got
            ledger.putReservation(Reservation(arm.id, arm.alarmId, arm.kind, arm.at, arm.until, got, boot, now))
            log.event("ARMED", "cause" to cause, "occurrenceId" to arm.id, "kind" to arm.kind.name, "at" to arm.at.toString(), "api" to got.name, "boot" to boot)
        }

        /** Records [event] when the occurrence's member state takes it; a refused one is not written, so a replay stays the same. */
        private suspend fun record(id: String, alarmId: String, key: OccurrenceKey, entry: LedgerEntry?, event: MemberEvent) {
            ledger.transaction {
                ledger.ensure(id, alarmId, key.version, key.plannedAt, now)
                val member = (entry ?: ledger.entry(id))?.memberOrNew() ?: return@transaction
                if (event.applyTo(member).result == ApplyResult.APPLIED) ledger.append(id, event)
            }
        }
    }
}
