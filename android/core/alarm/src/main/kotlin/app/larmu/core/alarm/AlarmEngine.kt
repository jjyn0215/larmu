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
 * What one reconcile did with the OS. [failed]: occurrences AlarmManager refused (예약 실패); [inexact]: something that stays
 * registered is known to be held only inexactly: asked without the exact permission, or that permission went since (limited,
 * ADR 0016).
 */
data class ReconcileReport(
    val armed: List<String> = emptyList(),
    val disarmed: List<String> = emptyList(),
    val failed: List<String> = emptyList(),
    val inexact: Boolean = false,
)

/** A trigger the receiver is handling: its occurrence and the moment it was asked for (null: the trigger does not tell). */
data class DeliveredTrigger(val occurrenceId: String, val at: Instant?)

/**
 * Brings the alarms, this device's ledger and AlarmManager together (PRD 6.3.2·6.3.6·6.3.9, ADR 0016): for every alarm the
 * decisions of `Reconciler` (`:core:logic`), applied — register the next two occurrences and the current snooze, cancel what
 * the plan no longer makes (a tombstone, never registered again), record the missed and the finished, and drop every OS
 * reservation nothing wants any more.
 *
 * Idempotent and serialized: it runs after every edit, at app start, at every trigger and (part 2) at boot, clock change and
 * periodic check. A registered occurrence is written to the ledger before the OS is asked, so a later change of the rule
 * finds it and cancels it.
 *
 * AlarmManager cannot be asked what it holds, and asking again replaces an alarm: the new trigger goes at least 5 seconds
 * out, and one being delivered comes twice. So a reservation this boot (`BOOT_COUNT`) asked for, whose trigger has not come,
 * stands until there is proof that AlarmManager no longer holds it (PRD 6.3.10 재실행 복구), and only what the proof tells of
 * is asked again:
 * - The sentinel job ([OsAlarms.sentinelPresent]) scheduled this boot is gone: everything. A force-stop cancels it with every
 *   alarm, before Android 15 too, when the PendingIntents outlive the alarms; disabling or uninstalling the app cancels it as
 *   well, and a reboot drops it (a reservation of another boot is asked again anyway). It is read at the first pass of a
 *   process (a force-stop ends the process) and scheduled again only after a pass that asked for everything. The boot it
 *   was scheduled in is written down ([LedgerStore.sentinelBoot]), and a refusal clears that: a sentinel that never stood
 *   this boot, or that JobScheduler does not tell of, proves nothing.
 * - Its PendingIntent is gone ([OsAlarms.isArmed]; Android 15+ cancels them at a force-stop).
 * - An alarm clock still to come that is not the next alarm clock, nor anything before it ([OsAlarms.nextAlarmClock]): only
 *   alarm clocks show there, so this tells nothing of an inexact reservation, nor of an alarm clock the next one is not later
 *   than.
 * - An alarm clock more than [NEAR] past whose trigger was not recorded: an alarm clock comes on time (an inexact one may come
 *   late).
 * Then it is asked as the plan says, a trigger about to come too: there is nothing to replace. Without proof it stands while
 * its record matches the plan; a different record (kind, moment, an inexact one with the exact permission back) is asked
 * again, except within [NEAR] of its trigger, either side: it is about to come or being delivered. Moments are wall-clock
 * times, as AlarmManager's are; nothing is remembered by its time, so a clock set back hides no force-stop.
 *
 * The exact permission not being there ([OsAlarms.exactAllowed]) is no proof (ADR 0035). On API 31–32 it is so once the user
 * revoked it, which cancels the app's exact alarms, and also once only the battery exemption that stood in for it went,
 * which cancels nothing; nothing tells the two apart, and another app's earlier alarm clock keeps ours from showing as the
 * next one. So nothing is replaced for it. The inexact alarm has a PendingIntent of its own, and where the permission can be
 * revoked it was asked with the alarm clock ([ReservationApi.BOTH]): no revocation cancels it, so the reservation stands by
 * it, and only its record is rewritten ([ReservationApi.INEXACT], shown as limited). An alarm clock asked alone gets the
 * inexact alarm beside it, its trigger about to come too: adding one replaces nothing. An alarm clock that is still held
 * rings on time either way, and with the permission back the inexact record differs from the plan: the alarm clock is asked
 * again as above.
 *
 * The receiver tells which trigger came and the moment it was asked for ([reconcileAll] `delivered`): that is recorded on the
 * reservation asked for that moment, and the ring it was for (a late or resumed ring due now, or that moment again) is never
 * asked again, by this process or a later one, after a reboot or a force-stop. The other alarm of a pair comes for the same
 * moment and finds it recorded; a trigger that left before the occurrence was asked for a later moment (a snooze) is not that
 * reservation's, and leaves it as it is.
 */
@Singleton
class AlarmEngine @Inject constructor(
    private val alarms: AlarmRepository,
    private val ledger: LedgerStore,
    private val os: OsAlarms,
    private val clock: Clock,
    private val log: EngineLog,
) {
    private val mutex = Mutex()

    /** Whether a pass of this process has read the sentinel (guarded by [mutex]); no force-stop comes after: it ends the process. */
    private var sentinelRead = false

    /** What the sentinel job tells the first pass of a process. */
    private enum class Sentinel {
        /** It is there: no force-stop since it was scheduled, after a pass that asked for everything. */
        STANDING,

        /**
         * It was scheduled this boot and is gone: a force-stop took the alarms with it. Disabling the app takes it too, and may
         * leave the alarms: they are asked again all the same.
         */
        GONE,

        /** It is not there and was not scheduled this boot (refused, or not yet): it proves nothing. */
        UNSET,

        /** JobScheduler did not answer: it proves nothing. */
        UNKNOWN,
    }

    /** [delivered]: the trigger the receiver is handling. */
    suspend fun reconcileAll(cause: String, delivered: DeliveredTrigger? = null): ReconcileReport = mutex.withLock {
        val boot = os.bootCount()
        val sentinel = if (sentinelRead) Sentinel.STANDING else readSentinel(boot)
        val report = Pass(cause, delivered, boot, sentinel).run()
        if (sentinel == Sentinel.GONE || sentinel == Sentinel.UNSET) {
            // Only after the pass: while it is missing everything is asked again, so it stands again only once everything was.
            // A refusal clears the record: its absence then proves nothing.
            val ok = os.armSentinel()
            ledger.setSentinelBoot(if (ok) boot else null)
            log.event("SENTINEL_ARMED", "cause" to cause, "ok" to ok)
        }
        if (sentinel != Sentinel.UNKNOWN) sentinelRead = true
        report
    }

    private suspend fun readSentinel(boot: Int?): Sentinel {
        val present = os.sentinelPresent() ?: return Sentinel.UNKNOWN
        val scheduledThisBoot = boot != null && ledger.sentinelBoot() == boot
        return when {
            present -> {
                // Scheduled, but the process ended before that was written down.
                if (!scheduledThisBoot && boot != null) ledger.setSentinelBoot(boot)
                Sentinel.STANDING
            }
            scheduledThisBoot -> Sentinel.GONE
            else -> Sentinel.UNSET
        }
    }

    companion object {
        /** A trigger this close to now, either side, may be about to come or being delivered: not replaced without proof. */
        val NEAR: Duration = Duration.ofMinutes(1)

        /**
         * How far a trigger must be ahead of the reading of the next alarm clock for its absence there to prove it gone: one
         * this close might have been let go to the receiver as it was read.
         */
        val SLACK: Duration = Duration.ofSeconds(5)
    }

    private class Arm(val id: String, val alarmId: String, val key: OccurrenceKey, val kind: TriggerKind, val at: Instant, val until: Instant?)

    private inner class Pass(private val cause: String, private val trigger: DeliveredTrigger?, private val boot: Int?, private val sentinel: Sentinel) {
        private val now = clock.instant()
        private val exact = os.exactAllowed()
        /** The occurrence whose trigger the receiver is handling. */
        private val delivered = trigger?.occurrenceId
        private lateinit var held: Map<String, Reservation>
        private val wanted = mutableSetOf<String>()
        /** How each reservation that stays is held (the OS may answer inexactly though the check said exact). */
        private val asked = mutableMapOf<String, ReservationApi>()
        private val armed = mutableListOf<String>()
        private val failed = mutableListOf<String>()
        private val disarmed = mutableListOf<String>()

        suspend fun run(): ReconcileReport {
            if (trigger?.at != null && ledger.markDelivered(trigger.occurrenceId, trigger.at, now)) {
                log.event("DELIVERED", "cause" to cause, "occurrenceId" to delivered, "at" to trigger.at.toString())
            }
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
            val inexact = asked.values.any { !it.exact }
            log.event(
                "RECONCILED", "cause" to cause, "armed" to armed.size, "disarmed" to disarmed.size, "failed" to failed.size, "exact" to exact,
                "inexact" to inexact, "sentinel" to sentinel.name, "delivered" to delivered,
            )
            return ReconcileReport(armed, disarmed, failed, inexact)
        }

        /** Asked for in this boot and its trigger not come yet. */
        private fun Reservation.standing(): Boolean = boot != null && bootCount == boot && deliveredAt == null

        /** The next alarm clock of any app (null: none) and when it was read; read when an alarm clock of ours first needs it. */
        private val nextAlarmClock: Pair<Instant?, Instant> by lazy { os.nextAlarmClock() to clock.instant() }

        /**
         * Whether AlarmManager no longer holds an alarm clock of ours due [at]: still to come when the next alarm clock was read
         * (by more than [SLACK]: it cannot be on its way to the receiver), and that is later, or there is none. AlarmManager
         * shows the earliest alarm clock it holds, so it would show this one or one before it.
         */
        private fun alarmClockGone(at: Instant): Boolean {
            val (next, readAt) = nextAlarmClock
            return at.isAfter(readAt.plus(SLACK)) && (next == null || next.isAfter(at))
        }

        private suspend fun apply(arm: Arm) {
            wanted += arm.id
            val existing = held[arm.id]
            if (existing?.deliveredAt != null || arm.id == delivered) {
                // Its trigger came: a ring due now, or that moment again, is the one it was for (part 2 rings it at the trigger).
                val came = if (existing?.deliveredAt != null) existing.triggerAt else now
                if (arm.kind == TriggerKind.LATE || arm.kind == TriggerKind.RESUME || !arm.at.isAfter(came)) {
                    log.event("KEPT_DELIVERED", "cause" to cause, "occurrenceId" to arm.id, "kind" to arm.kind.name)
                    return
                }
            }
            if (existing != null && existing.standing()) {
                val why = whyAskAgain(existing, arm)
                if (why == null) {
                    asked[arm.id] = if (existing.api == ReservationApi.BOTH && !exact) inexactOfThePair(existing) else existing.api
                    return
                }
                log.event("REARM", "cause" to cause, "occurrenceId" to arm.id, "why" to why)
            }
            ledger.ensure(arm.id, arm.alarmId, arm.key.version, arm.key.plannedAt, now)
            // The record is for this very trigger: its alarm clock, if AlarmManager still holds it, is the one asked for now, and
            // an inexact alarm goes beside it. An alarm clock of any other moment does not stay.
            val beside = existing != null && existing.kind == arm.kind && existing.triggerAt == arm.at
            val got = os.arm(arm.id, arm.alarmId, arm.kind, arm.at, beside)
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

        /**
         * The pair's alarm clock may have gone with the exact permission; its inexact alarm has not. Nothing is asked: the record
         * tells of the inexact alarm from now on, so the alarm clock is asked again once the permission is back.
         */
        private suspend fun inexactOfThePair(existing: Reservation): ReservationApi {
            ledger.putReservation(existing.copy(api = ReservationApi.INEXACT))
            log.event("EXACT_NOT_ALLOWED", "cause" to cause, "occurrenceId" to existing.occurrenceId, "stands" to ReservationApi.INEXACT.name)
            return ReservationApi.INEXACT
        }

        /** Why [existing] (standing) is asked again for [arm]; null: it stands. */
        private fun whyAskAgain(existing: Reservation, arm: Arm): String? {
            if (sentinel == Sentinel.GONE) return "SENTINEL_GONE"
            // Without the exact permission a pair stands by its inexact alarm, which no revocation cancels.
            val api = if (existing.api == ReservationApi.BOTH && !exact) ReservationApi.INEXACT else existing.api
            if (!os.isArmed(arm.id, api)) return "PENDING_INTENT_GONE"
            val past = existing.triggerAt.isBefore(now.minus(NEAR))
            if (api.exact) {
                if (alarmClockGone(existing.triggerAt)) return "NEXT_ALARM_CLOCK_LATE"
                if (past) return "TRIGGER_PAST"
                // An alarm clock alone, and whether it went with the permission cannot be told: the inexact alarm is asked beside
                // it, which replaces nothing, so its trigger about to come is no reason to wait.
                if (!exact && existing.kind == arm.kind && existing.triggerAt == arm.at) return "EXACT_NOT_ALLOWED"
            }
            val same = existing.kind == arm.kind && api.exact == exact &&
                // A late or resumed ring is due from when it was asked: asking again would only push it back.
                (existing.triggerAt == arm.at || arm.kind == TriggerKind.LATE || arm.kind == TriggerKind.RESUME)
            if (same) return null
            if (!past && !existing.triggerAt.isAfter(now.plus(NEAR))) {
                // About to come or being delivered: asking again would put it 5 seconds out or deliver it twice.
                log.event("KEPT_DUE", "cause" to cause, "occurrenceId" to arm.id, "why" to "CHANGED")
                return null
            }
            return "CHANGED"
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
