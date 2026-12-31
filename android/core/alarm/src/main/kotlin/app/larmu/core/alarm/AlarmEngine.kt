package app.larmu.core.alarm

import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.alarm.ring.RingAction
import app.larmu.core.alarm.ring.RingController
import app.larmu.core.data.AlarmRepository
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.LedgerEntry
import app.larmu.core.data.LocalAlarm
import app.larmu.core.data.LedgerStore
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.Owner
import app.larmu.core.data.Reservation
import app.larmu.core.data.ReservationApi
import app.larmu.core.data.TriggerKind
import app.larmu.core.data.sync.AccountRing
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.ApplyResult
import app.larmu.core.logic.plan.AlarmPlan
import app.larmu.core.logic.plan.OccurrenceIds
import app.larmu.core.logic.ring.OccurrenceKey
import app.larmu.core.logic.ring.ReconcileAction
import app.larmu.core.logic.ring.MemberReducer
import app.larmu.core.logic.ring.OccurrenceStatus
import app.larmu.core.logic.ring.Reconciler
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What one reconcile did with the OS. [armed]: occurrences an alarm was set for; [failed]: occurrences AlarmManager holds no
 * alarm for that the record can tell of, because it refused (예약 실패); [inexact]: something that stays registered is known to
 * be held only inexactly: asked without the exact permission, or that permission went since (limited, ADR 0016).
 */
data class ReconcileReport(
    val armed: List<String> = emptyList(),
    val disarmed: List<String> = emptyList(),
    val failed: List<String> = emptyList(),
    val inexact: Boolean = false,
    /** Planned occurrences beyond [ReservationBudget.planned]: in the plan, not in AlarmManager, asked once nearer (no failure). */
    val deferred: List<String> = emptyList(),
    /**
     * When to look again ([Rechecks]): the pass left a reservation whose moment came as it was, its trigger not recorded,
     * while an alarm of it may still come; this is when that doubt ends. Null: no such doubt.
     */
    val recheckAt: Instant? = null,
)

/**
 * A trigger the receiver is handling: its occurrence, the moment it was asked for (null: the trigger does not tell), when it
 * reached this process ([receivedAt], read as the receiver took it in; null: when the alarm core gets it), and its [ticket]
 * among the triggers in hand ([Arrivals.arrive]; null: not taken in yet, and the alarm core takes it in). Whether it is due is
 * judged as of [receivedAt], not once a pass ahead of it lets it in; the end of the ring it would start, by the clock as it is
 * handled ([AlarmEngine.onTrigger]).
 */
data class DeliveredTrigger(val occurrenceId: String, val at: Instant?, val receivedAt: Instant? = null, val ticket: Long? = null)

/** What a trigger leads to ([AlarmEngine.onTrigger]): decided by the occurrence's state now, never by what the trigger tells. */
sealed interface TriggerOutcome {
    /** A ring to start: a new cycle the ledger now records, or one it recorded before that no process here rings ([Ring.resumed]). */
    data class Start(val ring: Ring) : TriggerOutcome

    /** The occurrence's ring is under way here already: the other alarm of a pair, a late ring asked meanwhile, … */
    data class AlreadyRinging(val occurrenceId: String) : TriggerOutcome

    /** Nothing rings: [why] is what the occurrence's state calls for instead (a decision of `Reconciler`, or a code). */
    data class NoRing(val why: String) : TriggerOutcome
}

/** What became of an answer to a ring ([AlarmEngine.act]). */
sealed interface ActOutcome {
    /** Recorded; [snoozeUntil]: when a snooze ends. */
    data class Applied(val snoozeUntil: Instant?) : ActOutcome

    /** Not recorded: [reason] is the member reducer's (`SNOOZE_LIMIT`, `TERMINAL`, …) or `STALE_CYCLE`, `UNKNOWN_OCCURRENCE`. */
    data class Refused(val reason: String) : ActOutcome
}

/**
 * Brings the alarms, this device's ledger and AlarmManager together (PRD 6.3.2·6.3.6·6.3.9, ADR 0016): for every alarm the
 * decisions of `Reconciler` (`:core:logic`), applied — register the next two occurrences and the current snooze, cancel what
 * the plan no longer makes (a tombstone, never registered again), record the missed and the finished, and drop every OS
 * reservation nothing wants any more.
 *
 * Idempotent and serialized: it runs after every edit, at app start, after triggers and answers to rings ([Reconciles]), at
 * recovery (boot, update, clock and time zone changes, the exact permission given) and periodically (ADR 0040). A registered
 * occurrence is written to the ledger before the OS is asked, so a later change of the rule finds it and cancels it. Before
 * the first unlock it reads the Direct Boot copy for the ledger, judged the same way (ADR 0041, [openBook]).
 *
 * An occurrence has up to two alarms in AlarmManager, the alarm clock and the inexact alarm ([OsAlarm]), each with a
 * PendingIntent of its own (PRD 6.3.3, ADR 0035). Its record tells which of them stand ([ReservationApi]): asked this boot
 * (`BOOT_COUNT`) for the trigger the plan wants, and that trigger not come. AlarmManager cannot be asked what it holds, and
 * asking again replaces an alarm: the new trigger goes at least 5 seconds out, and one being delivered comes twice. So each
 * alarm is judged by itself (PRD 6.3.10 재실행 복구): one that stands is neither asked again nor cancelled, and one that does
 * not is asked alone.
 * - The alarm clock, when the exact permission is there ([OsAlarms.exactAllowed]). One the record tells of stands until there
 *   is proof that AlarmManager no longer holds it; then it is asked again, its trigger about to come too: there is nothing to
 *   replace. One the record does not tell of is asked as well, but within [NEAR] of its trigger, either side, only with that
 *   proof: it may be held all the same (below), and about to come or being delivered. The proof is any of:
 *   - Its PendingIntent is gone ([OsAlarms.isArmed]; Android 15+ cancels them at a force-stop, and the system lets one go
 *     once nothing holds it).
 *   - It came, and nothing records its trigger nor tells that it is on its way here (below): an alarm clock comes on time,
 *     and AlarmManager lets it go then while its PendingIntent may outlive it (a trigger taken by a process that ended
 *     before recording it).
 *   - It is still to come and is not the next alarm clock, nor anything before it ([OsAlarms.nextAlarmClock]): only alarm
 *     clocks show there, the earliest of any app, so this tells nothing of an inexact alarm, nor of an alarm clock the next
 *     one is not later than.
 * - The inexact alarm, wanted when no alarm clock stands for the occurrence (no permission, or AlarmManager refused it), and
 *   beside the alarm clock where the pair is kept (below). One the record tells of stands while its PendingIntent is there.
 *   A wanted one that does not stand is asked, at any time: that replaces nothing, and the alarm clock is not touched.
 *
 * The occurrence is asked anew as the plan says when the record tells of nothing that could stand for the trigger the plan
 * wants (below). Once an alarm is set for that trigger, one that is not is cancelled: it would come for a moment nothing
 * waits for. When AlarmManager takes none (its limit, further down), nothing is cancelled: it refuses before it removes
 * anything, so the alarms it held are as they were, each still telling the trigger it was asked for. A record of this boot
 * whose trigger has not come then stays, telling of those of its alarms that may still stand (judged as above; an alarm
 * clock more than [NEAR] past does not, nor anything after a force-stop), and every pass asks anew. The cases:
 * - There is none of this boot, or its trigger came and the plan wants a later one.
 * - The sentinel job ([OsAlarms.sentinelPresent]) scheduled this boot is gone. A force-stop cancels it with every alarm,
 *   before Android 15 too, when the PendingIntents outlive the alarms; disabling or uninstalling the app cancels it as well,
 *   and a reboot drops it. It is read at the first pass of a process (a force-stop ends the process) and scheduled again only
 *   after a pass that asked for everything. The boot it was scheduled in is written down ([LedgerStore.sentinelBoot]), and a
 *   refusal clears that: a sentinel that never stood this boot, or that JobScheduler does not tell of, proves nothing.
 * - Its alarm clock came and the trigger was not recorded: an alarm clock comes on time (an inexact alarm may come late), at
 *   its moment or, asked closer, [FUTURITY] after AlarmManager took the request ([Reservation.firesBy]), and AlarmManager may
 *   hold it [SLACK] more: until then nothing is known, and the pass says when to look again ([ReconcileReport.recheckAt]).
 *   Then, until [NEAR] past its moment, triggers of the same moment coming to this process tell that this one is on its way
 *   to it too ([momentsHere]: AlarmManager hands every alarm of a moment over at once, and the process gets them one at a
 *   time), until [SLACK] after the last of them came or was handled here; without that (a new process before any of them,
 *   or the rest of a moment come and this one not: it went with a process that ended before recording it) its PendingIntent
 *   proves nothing. Asked anew while still on its way, its trigger comes all the same (sent with the extras it had) and rings
 *   once; only the alarm asked anew is spare. A late or resumed ring is not asked over a PendingIntent that is there once a
 *   trigger asked now could no longer ring it (`TOO_LATE`). So no wait lasts past the last moment a recheck could still ask
 *   anew in time, [RECHECK_LAG] before that guard begins, nor ends before the alarm's own moment: near the end of a window the
 *   alarm clock counts as come from then on (one AlarmManager still holds is asked again, a few seconds later and still in
 *   time), and the pass that could still ask does.
 * - It is of another trigger than the plan wants (kind, moment; a late or resumed ring is due from when it was asked, so its
 *   moment is kept). Within [NEAR] of the recorded trigger, either side, this waits unless both alarms are proven gone: that
 *   trigger is about to come or being delivered.
 * Moments are wall-clock times, as AlarmManager's are; nothing is remembered by its time, so a clock set back hides no
 * force-stop.
 *
 * The exact permission not being there is no proof (ADR 0035). On API 31–32 it is so once the user revoked it, which cancels
 * the app's exact alarms, and also once only the battery exemption that stood in for it went, which cancels nothing; nothing
 * tells the two apart, and another app's earlier alarm clock keeps ours from showing as the next one. So without it the
 * record tells of the inexact alarm only (shown as limited), which is asked if it is not there, and the alarm clock is left
 * as it is: one still held rings on time. With the permission back that alarm clock is one the record does not tell of.
 *
 * Where the permission can be revoked ([OsAlarms.exactRevocable]) a revocation with no pass after it must not leave the app
 * without a trigger: the first inexact alarm that comes runs a pass, which asks the inexact alarm for every other occurrence.
 * So the pair is kept for the earliest occurrence more than [NEAR] away (asked that far ahead, an inexact alarm has a window,
 * and only an alarm without one goes with the exact alarms) and for every occurrence up to [PAIR_AHEAD] after it: those are
 * due before that pass may run, an inexact alarm coming up to an hour late by AlarmManager's window. A later occurrence has
 * its alarm clock alone: held back beyond that hour (a battery restriction), the pass comes too late for one due by then.
 *
 * AlarmManager lets one app hold 500 alarms and refuses the next, a replacement too ([Asked.REFUSED]). So the alarm core keeps
 * within a budget below that ([ReservationBudget], ADR 0037): the rings under way (snoozes, late and resumed rings) first, then
 * the planned occurrences nearest first up to [ReservationBudget.planned]. The rest is deferred: kept in the plan, its alarms
 * cancelled (unless its trigger is within [NEAR]), and asked by a later pass once nearer. Every trigger runs a pass, and a
 * deferred occurrence is later than every one asked, so it is asked before it is due as long as those passes run. A ring under
 * way that needs more room than is left takes the place of the farthest planned occurrences.
 * Should AlarmManager refuse all the same (alarms the records do not count), the alarm it was to replace is still held, for
 * the trigger it was asked for. An occurrence without an alarm the record can tell of is recorded as [ReservationApi.FAILED]
 * and reported (예약 실패), and every pass asks for it again.
 *
 * A trigger is handled by [onTrigger]: the moment it was asked for is recorded on the reservation asked for that moment, and
 * the occurrence's state as of when the trigger reached this process decides whether it rings, while the ring's end is judged
 * by the clock as it is handled (one over by then starts nothing); a ring it starts is recorded before it rings, in the same
 * transaction as the delivery, and the reservation whose trigger is not after now with it, and is in [ActiveRings] before the
 * alarm core takes anything else. From when it reached the process until it is handled the trigger is in hand ([Arrivals]):
 * no pass touches its occurrence, and none begins. That moment again (the clock set back) is never
 * asked again, by this process or a later one, after a reboot or a force-stop; a late ring is asked while one is due and
 * none is recorded, so a delivery that rang nothing does not keep it from ringing. The other alarm of a pair comes for the
 * same moment and finds it recorded; a trigger that left before the occurrence was asked for a later moment (a snooze) is not
 * that reservation's, and leaves it as it is. A ring the ledger records as started, unanswered, and that no process here
 * rings (its process ended, a reboot) is asked again as a resumed ring until its deadline; one that rings here is not
 * ([ActiveRings]).
 */
@Singleton
class AlarmEngine @Inject constructor(
    alarms: AlarmRepository,
    ledger: LedgerStore,
    private val os: OsAlarms,
    private val clock: Clock,
    private val log: EngineLog,
    private val budget: ReservationBudget = ReservationBudget.DEFAULT,
    private val rings: ActiveRings = ActiveRings(),
    private val rechecks: Rechecks = Rechecks.NONE,
    private val arrivals: Arrivals = Arrivals(clock),
    private val directBoot: DirectBoot = DirectBoot.unlocked(log),
    private val accounts: AccountBook = AccountBook.None,
) {
    private val mutex = Mutex()

    private val repository = alarms
    private val records = ledger

    /**
     * The ledger and its alarms: credential-encrypted storage, once the device is unlocked. The local alarms and the account
     * alarms that ring here ([AccountBook], R3-2b, ADR 0045); an account alarm with a local one's ID is the local one's until
     * the import moves it (R3-4).
     */
    private val ledgerBook = Book(
        ledger, pinned = false,
        alarms = {
            val local = repository.allForReconcile().map { it.read() }
            val ids = local.mapTo(HashSet()) { it.id }
            local + accounts.rings().filter { it.id !in ids }.map { it.read() }
        },
        alarm = { id -> repository.alarm(id)?.read() ?: accounts.ring(id)?.read() },
    )

    /** The Direct Boot copy, before the first unlock (ADR 0041): judged pinned, its alarms without rule or title. */
    private val copyBook = Book(
        directBoot.ledger, pinned = true,
        alarms = { directBoot.copy.alarms().map { it.read() } }, alarm = { directBoot.copy.alarm(it)?.read() },
    )

    /** What the call of the alarm core under way reads ([openBook], guarded by [mutex]). */
    private var book: Book = ledgerBook

    /** The ledger of the call under way: the ledger, or the copy before the first unlock. */
    private val ledger: LedgerStore get() = book.ledger

    /** Whether a call found the device unlocked and merged what the copy took, since the last call that found it locked ([openBook]; [mutex]). */
    private var mergeLooked = false

    /**
     * Whether the call under way took what the account ledger left for the alarm core ([takeInbox]; [mutex]): false, what
     * waits may end an occurrence it judges ([dismissedWaiting]). True before the first unlock: the inbox is not reached then.
     */
    private var inboxTaken = true

    /** How many merges of the copy in a row failed in this process ([merge]; [mutex]). */
    private var mergeFailures = 0

    /** Since when the Direct Boot copy has not been written, in this process ([copyRetry]; [mutex]); null: it was, last time. */
    private var copyFailingSince: Instant? = null

    /** Whether a pass of this process has read the sentinel (guarded by [mutex]); no force-stop comes after: it ends the process. */
    private var sentinelRead = false

    /**
     * The moments of the triggers this process has received ([onTrigger]), each with when one of it last came or was handled
     * here, for its passes: AlarmManager hands every alarm due at a moment over at once and the process gets them one at a
     * time, each once the receiver of the one before is done, so while they keep coming the rest of that moment are on their
     * way here. Once none has come or been handled for [SLACK] they are not: a process started for the triggers of a moment
     * after the one before ended taking one of them gets the rest of it, not that one. A new process knows of none.
     */
    private val momentsHere = ConcurrentHashMap<Instant, Instant>()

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

    /**
     * The reconcile: one pass over every alarm ([Pass]). It begins only once no trigger is in hand ([lockAfterTriggers]), and
     * leaves an occurrence whose trigger came meanwhile to that trigger ([Pass.leftToTrigger]).
     */
    suspend fun reconcileAll(cause: String): ReconcileReport = checkNotNull(reconcile(cause, account = false))

    /**
     * Account sync's call (R3-2b, ADR 0045; [app.larmu.core.data.sync.AccountCore]): with the alarm core taken as for a pass, the
     * deliveries the account ledger took go into the occurrence ledger ([AccountBook.drain], as every call takes them first:
     * [openBook]), then the pass, then the ACKs held for it go ([AccountBook.release]). False — what waits stays, the ACKs held
     * — when the device is locked (the account ledger is in credential-encrypted storage: not reached then) or it failed.
     */
    suspend fun takeAccount(cause: String): Boolean = try {
        reconcile(cause, account = true) != null
    } catch (error: Exception) {
        RingController.failedUnlessCancelled(error)
        log.event("ACCOUNT_NOT_TAKEN", "cause" to cause, "error" to error.javaClass.simpleName)
        false
    }

    private suspend fun reconcile(cause: String, account: Boolean): ReconcileReport? {
        lockAfterTriggers()
        try {
            openBook(cause, strictInbox = account)
            if (account && book.pinned) return null
            val started = System.nanoTime()
            val boot = os.bootCount()
            val sentinel = if (sentinelRead) Sentinel.STANDING else readSentinel(boot)
            val pass = Pass(cause, boot, sentinel, started)
            val report = pass.run()
            if (sentinel == Sentinel.GONE || sentinel == Sentinel.UNSET) {
                // Only after the pass: while it is missing everything is asked again, so it stands again only once everything was.
                // A refusal clears the record: its absence then proves nothing.
                val ok = os.armSentinel()
                ledger.setSentinelBoot(if (ok) boot else null)
                log.event("SENTINEL_ARMED", "cause" to cause, "ok" to ok)
            }
            if (sentinel != Sentinel.UNKNOWN) sentinelRead = true
            // Before the first unlock the copy is the ledger, written as the pass went (and again here should the store not have
            // confirmed it); after it, written from the ledger.
            copyRetry(if (book.pinned) directBoot.copy.flush() else copy(pass))
            report.recheckAt?.let(rechecks::at)
            if (account) accounts.release()
            return report
        } catch (error: Throwable) {
            // A pass that fails writes no copy. Before the first unlock nothing is judged without the copy (not read), and a copy
            // the store has not taken is still to be written: either way a pass soon tries again (ADR 0041). Not at once for a
            // merge that failed: the ledger is what failed.
            if (error is CopyUnreadable || copyFailingSince != null || directBoot.copy.unsynced) copyRetry(written = false, merging = false)
            throw error
        } finally {
            mutex.unlock()
        }
    }

    /**
     * Takes the alarm core for a pass once no trigger is in hand ([Arrivals]): a trigger waits behind the pass under way only,
     * not behind the passes asked for meanwhile. That is for its ring to start soon; that a pass does not close an occurrence
     * ahead of its trigger is [Pass.leftToTrigger]'s.
     */
    private suspend fun lockAfterTriggers() {
        while (true) {
            arrivals.awaitNone()
            mutex.lock()
            if (arrivals.none()) return
            mutex.unlock()
        }
    }

    /**
     * The trigger of [trigger]'s occurrence came (PRD 6.3.3·6.3.4): records it on the reservation of the moment it tells, then
     * decides from the occurrence's state now whether it rings, whatever kind or moment the trigger tells (a reservation left
     * by a refused replacement comes with the old ones, ADR 0035). Due (its moment or its snooze's end, up to 10 minutes late)
     * it starts a new cycle, recorded in the ledger before it rings (`RING_STARTED`), and the reservation of the occurrence
     * whose trigger is not after now is recorded as delivered: the ring it was for is under way, also when its trigger left
     * with the extras of the alarm it replaced. The delivery and the ring are written in one transaction, so no delivery is
     * left without the ring it started. Ringing per the ledger and not here (the process ended), the same cycle rings again.
     * Anything else rings nothing: the reconcile that follows does what the state calls for.
     *
     * Only this occurrence's alarm is read: the full reconcile runs after it ([Reconciles]), so a burst of triggers is not held
     * back behind one reconcile each. Its moment is noted first and once it is handled ([momentsHere]): the rest of that
     * moment are on their way here.
     *
     * Whether it is due is judged as of when the trigger reached this process ([DeliveredTrigger.receivedAt]), not when it is
     * handled: a pass under way holds the alarm core for as long as it reads every alarm (seconds with hundreds), and a late
     * ring it asked near the end of its window may come meanwhile. The ring's end is not: a ring over by the clock as it is
     * handled starts nothing (`RING_OVER`; a resumed ring whose deadline passed while its trigger waited is over, and the pass
     * after records it run out). From when it came until it is handled the trigger is in hand ([Arrivals]; taken in here when
     * the receiver did not): the pass under way leaves its occurrence to it ([Pass.leftToTrigger]), and no pass begins
     * ([lockAfterTriggers]). [waiting] is called before it waits, so the receiver can end its broadcast and the next trigger
     * reach the process (AlarmManager hands a process its triggers one at a time, each once the receiver before is done); the
     * other alarm of a pair may then wait beside it, and finds the ring this one started in [ActiveRings] ([handle]).
     */
    suspend fun onTrigger(trigger: DeliveredTrigger, waiting: () -> Unit = {}): TriggerOutcome {
        // In hand: taken in by the receiver as it came, or now, before when it came is read.
        val taken = trigger.takeIf { it.ticket != null }
            ?: arrivals.arrive(trigger.occurrenceId, trigger.at).let { it.copy(receivedAt = trigger.receivedAt ?: it.receivedAt) }
        // Before the lock: a pass running meanwhile knows the rest of this moment is on its way here. Again once handled: the
        // next of it comes then.
        trigger.at?.let(::hadHere)
        try {
            if (!mutex.tryLock()) {
                waiting()
                mutex.lock()
            }
            try {
                openBook("TRIGGER")
                return handle(taken, checkNotNull(taken.receivedAt))
            } finally {
                // Out of hand before the alarm core is free: what takes it next finds the ring it started recorded and ringing.
                arrivals.leave(taken)
                mutex.unlock()
            }
        } finally {
            arrivals.leave(taken)
            trigger.at?.let(::hadHere)
        }
    }

    /** A trigger of [moment] came to this process or was handled here now ([momentsHere]). */
    private fun hadHere(moment: Instant) {
        momentsHere.merge(moment, clock.instant()) { before, now -> maxOf(before, now) }
    }

    /** Whether triggers of [moment] are still coming to this process at [now]: one came or was handled here at most [SLACK] before. */
    private fun comingHere(moment: Instant, now: Instant): Boolean = momentsHere[moment]?.plus(SLACK)?.isBefore(now) == false

    /**
     * [trigger] judged as of [now], when it reached this process; the end of the ring it would start by the clock as it is
     * handled ([over]), before it is recorded and again after. The ring it starts is put in [ActiveRings] before the alarm core
     * is free: a trigger of the same cycle handled right after (the other alarm of a pair, both waiting behind a pass) finds it
     * ringing, also before the ring controller has started it.
     */
    private suspend fun handle(trigger: DeliveredTrigger, now: Instant): TriggerOutcome {
        val id = trigger.occurrenceId
        var delivered = false
        var due = false
        var copied: Boolean? = null
        // Read before the transaction: it reads the account ledger in a transaction of its own, and a read that failed inside
        // this one would roll back the ring it records.
        val dismissed = dismissedWaiting(id, now)
        // One transaction: the delivery and the ring it starts are written together or not at all. A process that ends before
        // it commits leaves the reservation as it was, its trigger not recorded: the alarm clock came, and the next process's
        // reconcile asks the late ring (an inexact alarm may still be to come: it is kept within NEAR).
        val outcome = ledger.transaction {
            var read: BookAlarm? = null
            run judged@{
            delivered = trigger.at != null && ledger.markDelivered(id, trigger.at, now)
            val first = ledger.entry(id) ?: return@judged TriggerOutcome.NoRing("UNKNOWN_OCCURRENCE")
            val alarm = book.alarm(first.alarmId)?.also { read = it } ?: return@judged TriggerOutcome.NoRing("UNKNOWN_ALARM")
            val entries = claimed(alarm, ledger.entries(alarm.id), now)
            // Left out: another owner's the alarm may not ring ([claimed]).
            val entry = entries.firstOrNull { it.occurrenceId == id } ?: return@judged TriggerOutcome.NoRing(OTHER_OWNER)
            val key = OccurrenceKey(entry.scheduleVersion, entry.plannedAt)
            val decision = Reconciler.reconcile(
                alarm.id, alarm.plan, entries.map { it.toLedgerOccurrence() }, now, ringableFrom = alarm.ringableFrom, pinned = book.pinned,
            )[key]
                ?: return@judged TriggerOutcome.NoRing("NOT_PLANNED")
            when (decision.action) {
                ReconcileAction.LATE_RING -> {
                    val until = checkNotNull(decision.until)
                    if (over(until)) return@judged TriggerOutcome.NoRing(RING_OVER)
                    if (dismissed) return@judged TriggerOutcome.NoRing(DISMISSAL_WAITING)
                    val cycle = UUID.randomUUID().toString()
                    val member = entry.memberOrNew()
                    val started = MemberEvent.RingStarted(cycle, now)
                    if (started.applyTo(member).result != ApplyResult.APPLIED) return@judged TriggerOutcome.NoRing("RING_REFUSED")
                    ledger.append(id, started)
                    due = ledger.markDue(id, now)
                    TriggerOutcome.Start(ring(alarm, entry, cycle, member, now, until, resumed = false, now))
                }
                ReconcileAction.RESUME_RING -> {
                    val cycle = currentCycle(entry)
                    val until = checkNotNull(decision.until)
                    when {
                        rings.isActive(id, cycle) -> TriggerOutcome.AlreadyRinging(id)
                        // Its deadline passed while the trigger waited: the cycle is over, and the pass after records it run out.
                        over(until) -> TriggerOutcome.NoRing(RING_OVER)
                        dismissed -> TriggerOutcome.NoRing(DISMISSAL_WAITING)
                        else -> {
                            val member = entry.memberOrNew()
                            due = ledger.markDue(id, now)
                            TriggerOutcome.Start(ring(alarm, entry, checkNotNull(cycle), member, member.ringStartedAt() ?: now, until, resumed = true, now))
                        }
                    }
                }
                else -> TriggerOutcome.NoRing(decision.action.name)
            }
            }.also { judged ->
                // In the same transaction: the copy is never behind what the ledger commits of a ring (ADR 0041).
                val alarm = read
                if (!book.pinned && alarm != null && (delivered || due || judged is TriggerOutcome.Start)) copied = refreshCopy(id, alarm)
            }
        }
        // Ringing here before the alarm core takes the next trigger. Not once its end came while it was recorded (a slow write):
        // it starts nothing, and the pass after records it run out.
        val result = if (outcome is TriggerOutcome.Start) {
            if (over(outcome.ring.until)) TriggerOutcome.NoRing(RING_OVER) else outcome.also { rings.put(it.ring) }
        } else {
            outcome
        }
        afterCopy(copied)
        if (delivered) log.event("DELIVERED", "cause" to "TRIGGER", "occurrenceId" to id, "at" to trigger.at.toString())
        if (due) log.event("DELIVERED", "cause" to "RING_STARTED", "occurrenceId" to id)
        return result
    }

    /**
     * Whether a ring that ends at [until] is over by the clock now: a trigger due when it came that waited past the end of the
     * ring it would start (a late ring's window, a resumed ring's deadline) starts nothing.
     */
    private fun over(until: Instant): Boolean = !clock.instant().isBefore(until)

    /**
     * The person answers the ring of [occurrenceId] (its [cycleId]; null: whatever cycle rings) on this device: a snooze for the
     * alarm's snooze length, or a dismissal, recorded when the member reducer takes it (PRD 6.4). An answer to a cycle that is
     * no longer the latest is refused (`STALE_CYCLE`). The snooze's reservation is the reconcile's.
     */
    suspend fun act(occurrenceId: String, cycleId: String?, action: RingAction): ActOutcome = mutex.withLock {
        openBook("ACT")
        val now = clock.instant()
        val entry = ledger.entry(occurrenceId) ?: return@withLock ActOutcome.Refused("UNKNOWN_OCCURRENCE")
        if (cycleId != null && currentCycle(entry) != cycleId) return@withLock ActOutcome.Refused("STALE_CYCLE")
        val alarm = book.alarm(entry.alarmId)
        val minutes = alarm?.settings?.snoozeMinutes ?: AlarmRules.DEFAULT_SNOOZE_MINUTES
        val event = when (action) {
            RingAction.SNOOZE -> MemberEvent.LocalAction(UUID.randomUUID().toString(), ActionType.SNOOZE, minutes, now)
            RingAction.DISMISS -> MemberEvent.LocalAction(UUID.randomUUID().toString(), ActionType.DISMISS, null, now)
        }
        var copied: Boolean? = null
        ledger.transaction {
            val member = checkNotNull(ledger.entry(occurrenceId)).memberOrNew()
            val outcome = event.applyTo(member)
            if (outcome.result == ApplyResult.APPLIED) {
                ledger.append(occurrenceId, event)
                if (!book.pinned && alarm != null) copied = refreshCopy(occurrenceId, alarm)
                ActOutcome.Applied(if (action == RingAction.SNOOZE) now.plus(Duration.ofMinutes(minutes.toLong())) else null)
            } else {
                ActOutcome.Refused(outcome.reason ?: outcome.result.name)
            }
        }.also { afterCopy(copied) }
    }

    /** The ring [cycleId] of [occurrenceId] ran out unanswered: missed, not dismissed. False when the ledger did not take it. */
    suspend fun timedOut(occurrenceId: String, cycleId: String): Boolean = mutex.withLock {
        openBook("TIMED_OUT")
        var copied: Boolean? = null
        ledger.transaction {
            val entry = ledger.entry(occurrenceId) ?: return@transaction false
            val member = entry.memberOrNew()
            val event = MemberEvent.RingTimedOut(cycleId, clock.instant())
            (event.applyTo(member).result == ApplyResult.APPLIED).also { applied ->
                if (!applied) return@also
                ledger.append(occurrenceId, event)
                if (!book.pinned) book.alarm(entry.alarmId)?.let { copied = refreshCopy(occurrenceId, it) }
            }
        }.also { afterCopy(copied) }
    }

    /** The cycle of the latest ring the ledger recorded for the occurrence (the current one while it rings), of its owner's. */
    private fun currentCycle(entry: LedgerEntry): String? = entry.memberEvents.filterIsInstance<MemberEvent.RingStarted>().lastOrNull()?.cycleId

    /**
     * [alarm]'s entries as its owner's, the ones it judges (R3-2b reviews, ADR 0045 decision 3). The ledger keys an occurrence
     * by its ID alone, so an entry may be another owner's: another person's (another account's before this sign-in, or a local
     * alarm's), or its person's at an older membership epoch (they left the group and came back). One the alarm may still ring
     * ([mayRing]) becomes the alarm's before it is judged ([LedgerStore.changeOwner]): the state it rings by is its person's, at
     * their epoch, and the end marks go with the change — a tombstone or an end the other owner's state made is not this
     * owner's (the reconcile makes them again from this owner's state and plan). One it may not ring stays the other owner's as
     * it is and is left out. Not before the first unlock: the copy's alarms name no owner, and the copy's entries are the
     * ledger's as a pass left them.
     */
    private suspend fun claimed(alarm: BookAlarm, entries: List<LedgerEntry>, now: Instant): List<LedgerEntry> {
        if (book.pinned) return entries
        val others = entries.filter { alarm.owner.supersedes(it.owner) }
        if (others.isEmpty()) return entries
        val (taken, left) = others.partition { mayRing(alarm, it, now) }
        if (taken.isNotEmpty()) {
            ledger.transaction { for (e in taken) ledger.changeOwner(e.occurrenceId, alarm.owner, now) }
            log.event("OCCURRENCES_CLAIMED", "alarmId" to alarm.id, "occurrences" to taken.size)
        }
        val leftOut = left.mapTo(HashSet()) { it.occurrenceId }
        return (if (taken.isEmpty()) entries else ledger.entries(alarm.id)).filter { it.occurrenceId !in leftOut }
    }

    /**
     * Whether [alarm] may still ring [entry], another owner's ([claimed]): it is open (a closed one rings nothing, whoever's),
     * and — another person's — one a fresh device of the alarm's person would make (S1-d9: after [BookAlarm.ringableFrom], or
     * ahead): the person who opted in after its moment has no ring of it, whoever rang it here. The same person's at an older
     * epoch goes on at the new one, its state with it (as the server's: R3-2b review).
     */
    private fun mayRing(alarm: BookAlarm, entry: LedgerEntry, now: Instant): Boolean {
        if (!now.isBefore(AlarmRules.expiresAt(entry.plannedAt))) return false
        if (alarm.owner.person == entry.owner.person) return true
        val bound = alarm.ringableFrom ?: return true
        return entry.plannedAt.isAfter(bound) || entry.plannedAt.isAfter(now)
    }

    private fun ring(alarm: BookAlarm, entry: LedgerEntry, cycle: String, member: MemberReducer, startedAt: Instant, until: Instant, resumed: Boolean, now: Instant) =
        Ring(
            occurrenceId = entry.occurrenceId,
            alarmId = alarm.id,
            cycleId = cycle,
            title = alarm.title,
            plannedAt = entry.plannedAt,
            startedAt = startedAt,
            until = until,
            mode = alarm.settings.ringMode,
            soundId = alarm.settings.soundId,
            snoozeMinutes = alarm.settings.snoozeMinutes,
            snoozesLeft = (AlarmRules.TOTAL_SNOOZE_LIMIT - member.totalSnoozeCount()).coerceAtLeast(0),
            canSnooze = member.status(now) == OccurrenceStatus.RINGING && member.canSnooze(now, alarm.settings.snoozeMinutes),
            resumed = resumed,
        )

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

    /**
     * Chooses what this call of the alarm core reads, under its lock (ADR 0041): the ledger once the device is unlocked, the
     * Direct Boot copy before the first unlock (judged as the ledger is, pinned). The first call of a process, or after one that
     * found the device locked, that finds it unlocked merges into the ledger what the copy took before ([merge]): every call
     * after it reads the ledger only, so each trigger is judged by the copy before the merge or by the ledger after it, never by
     * both. A copy that cannot be read is merged by the first call that reads it; the ledger goes on meanwhile.
     */
    private suspend fun openBook(cause: String, strictInbox: Boolean = false) {
        if (!directBoot.unlock.unlocked()) {
            directBoot.copy.journaling = true
            book = copyBook
            // What it writes is merged by the first call that finds the device unlocked, whatever this process merged before.
            mergeLooked = false
            inboxTaken = true
            return
        }
        directBoot.copy.journaling = false
        book = ledgerBook
        if (!mergeLooked) mergeLooked = merge()
        inboxTaken = false // until taken: so it stays when account sync's call fails
        inboxTaken = takeInbox(cause, strictInbox)
    }

    /**
     * What the account ledger took for the alarm core and it has not taken yet ([AccountBook.drain], R3-2b review), into the
     * ledger first by every call that reads it — a trigger, an answer, a pass — so none judges an occurrence without what the
     * account ledger committed before it: a process that ended between a page and the pass sync asked for leaves its deliveries,
     * and the next process's first call may be a trigger. The ACKs they make stay held until a pass of account sync's
     * ([takeAccount]: it runs one at its start while any are held). A failure leaves them waiting: account sync's call fails
     * ([strict]); a trigger, an answer or a pass of its own goes on without them (logged), but a trigger does not start a ring
     * they end ([dismissedWaiting], ADR 0045 decision 4). True when taken.
     */
    private suspend fun takeInbox(cause: String, strict: Boolean): Boolean = try {
        val taken = accounts.drain(clock.instant())
        if (taken > 0) log.event("ACCOUNT_TAKEN", "cause" to cause, "deliveries" to taken)
        true
    } catch (error: Exception) {
        RingController.failedUnlessCancelled(error)
        if (strict) throw error
        log.event("ACCOUNT_NOT_TAKEN", "cause" to cause, "error" to error.javaClass.simpleName)
        false
    }

    /**
     * Whether a dismissal the account ledger committed for [occurrenceId] waits in its inbox, when this call could not take it
     * ([inboxTaken]; R3-2b review, ADR 0045 decision 4): read without writing ([AccountBook.dismisses]). A trigger does not start
     * a ring a dismissal already ended — a dismissal is final, so nothing rings after it to be missed for honouring it. Anything
     * else waiting (a snooze, an effect refused) leaves the trigger as the ledger has it: what it would put off is armed by a
     * pass that cannot take it either. When the inbox cannot be read, nothing is known to end it: it rings (fail-open, ADR 0016).
     */
    private suspend fun dismissedWaiting(occurrenceId: String, now: Instant): Boolean {
        if (inboxTaken || book.pinned) return false
        val entry = ledger.entry(occurrenceId) ?: return false
        return try {
            accounts.dismisses(entry, now).also { if (it) log.event("DISMISSAL_WAITING", "occurrenceId" to occurrenceId) }
        } catch (error: Exception) {
            RingController.failedUnlessCancelled(error)
            log.event("ACCOUNT_NOT_READ", "occurrenceId" to occurrenceId, "error" to error.javaClass.simpleName)
            false
        }
    }

    /**
     * What the copy took before the first unlock ([DirectBootCopy.unmerged]), into the ledger in one transaction: each
     * occurrence's events the ledger does not hold yet, in order, those its member state takes (a ring started, an answer, a
     * timeout, a miss: a replay or one the ledger came to by itself is not taken again); its tombstone and end; the reservations
     * of a boot the ledger holds none of (what a pass before the unlock asked, with the deliveries of its triggers); the
     * sentinel's boot. So a pass after it finds the rings started then as rung, and the alarms asked then as standing. Then the
     * copy is marked merged; a process that ends before that (or a copy whose mark is not confirmed) merges again, which takes
     * nothing twice. Rings started from the copy take their alarm's title.
     *
     * Only what fits the ledger is merged (ADR 0041): an occurrence of an alarm the ledger holds (a local alarm, or an account
     * alarm that rings here: R3-2b), the one the ledger holds of that
     * ID if any, and the reservations of those, of their alarm; the rest is dropped, and the ledger goes by what it holds. An
     * event older than the latest the ledger holds of its occurrence is not taken either: the ledger went on without it (a copy
     * merged late). A broken copy is empty once read ([DirectBootLedger] sets it aside): nothing to merge.
     *
     * False: the copy could not be read, so nothing is merged yet and nothing written over it; the ledger goes on, and the next
     * call reads it again. Should the ledger fail to write, this call fails and the next merges again; failing [MERGE_ATTEMPTS]
     * times in this process, the copy is given up (set aside) so the ledger recovers without it.
     */
    private suspend fun merge(): Boolean {
        val unmerged = try {
            directBoot.copy.unmerged()
        } catch (error: CopyUnreadable) {
            log.event("DIRECT_BOOT_NOT_MERGED", "why" to "UNREADABLE")
            return false
        }
        if (!unmerged) return true
        val taken = directBoot.copy.snapshot()
        val now = clock.instant()
        var events = 0
        var reservations = 0
        var dropped = 0
        try {
            records.transaction {
                val kept = mutableMapOf<String, String>()
                for (copied in taken.entries) {
                    val plannedAt = Instant.ofEpochMilli(copied.plannedAtMs)
                    val held = records.entry(copied.occurrenceId)
                    val fits = ledgerBook.alarm(copied.alarmId) != null &&
                        (held == null || held.alarmId == copied.alarmId && held.scheduleVersion == copied.scheduleVersion && held.plannedAt == plannedAt)
                    if (!fits) {
                        dropped++
                        continue
                    }
                    kept[copied.occurrenceId] = copied.alarmId
                    records.ensure(copied.occurrenceId, copied.alarmId, copied.scheduleVersion, plannedAt, now, Owner(copied.person, copied.membershipEpoch))
                    val entry = held ?: checkNotNull(records.entry(copied.occurrenceId))
                    val member = entry.memberOrNew()
                    val known = entry.events.toSet()
                    val latest = entry.events.maxOfOrNull { it.at }
                    val copiedEntry = copied.entry()
                    for (event in copiedEntry.events) {
                        if (event in known || latest != null && event.at.isBefore(latest)) continue
                        if (event.applyTo(member).result != ApplyResult.APPLIED) continue
                        records.append(copied.occurrenceId, event)
                        events++
                    }
                    // End marks are their owner's (ADR 0045 decision 3): a copy written before the ledger's occurrence became
                    // another owner's (its write not taken, then a locked reboot) carries the old owner's, which are not taken.
                    if (copiedEntry.owner == entry.owner) {
                        if (copied.cancelled && !entry.cancelled) records.cancel(copied.occurrenceId, copied.cancelReason ?: "CANCELLED", now)
                        if (copied.finalized && !entry.finalized) records.finalize(copied.occurrenceId, now)
                    }
                }
                for (copied in taken.reservations.map { it.reservation() }) {
                    if (kept[copied.occurrenceId] != copied.alarmId) {
                        dropped++
                        continue
                    }
                    val held = records.reservation(copied.occurrenceId)
                    if (held != null && held.bootCount == copied.bootCount) continue
                    records.putReservation(copied)
                    reservations++
                }
                taken.sentinelBoot?.let { if (records.sentinelBoot() != it) records.setSentinelBoot(it) }
            }
        } catch (error: Exception) {
            RingController.failedUnlessCancelled(error)
            mergeFailures++
            log.event("DIRECT_BOOT_NOT_MERGED", "why" to "FAILED", "error" to error.javaClass.simpleName, "failures" to mergeFailures)
            if (mergeFailures < MERGE_ATTEMPTS) throw error
            // It fails whatever the ledger: what it holds goes in no more, and the ledger recovers without it.
            directBoot.copy.giveUp()
            mergeFailures = 0
            return true
        }
        mergeFailures = 0
        // In the ledger all the same: the next process merges again, which takes nothing twice, and a pass's copy ends it.
        val marked = directBoot.copy.merged()
        if (!marked) log.event("DIRECT_BOOT_NOT_WRITTEN", "why" to "MERGED")
        copyRetry(marked)
        log.event("DIRECT_BOOT_MERGED", "entries" to taken.entries.size, "events" to events, "reservations" to reservations, "dropped" to dropped)
        for (ring in rings.rings.value) {
            if (ring.title != null || ring.failOpen) continue
            ledgerBook.alarm(ring.alarmId)?.title?.let { rings.retitle(ring.occurrenceId, ring.cycleId, it) }
        }
        return true
    }

    /**
     * Writes the Direct Boot copy from the ledger after [pass] (ADR 0041), replacing it: what the pass leaves to ring
     * ([Pass.copy]). True once the store holds it. A failure is logged and changes nothing else: the ledger stays the record,
     * and a pass soon writes it again ([copyRetry]).
     */
    private suspend fun copy(pass: Pass): Boolean {
        val started = System.nanoTime()
        return try {
            val copy = pass.copy(ledger.reservations())
            val written = directBoot.copy.replace(copy)
            log.event(
                if (written) "DIRECT_BOOT_COPIED" else "DIRECT_BOOT_NOT_WRITTEN", "entries" to copy.entries.size,
                "tookMs" to (System.nanoTime() - started) / 1_000_000, "why" to if (!written && directBoot.copy.awaitsMerge) UNMERGED else null,
            )
            written
        } catch (error: Exception) {
            RingController.failedUnlessCancelled(error)
            log.event("DIRECT_BOOT_NOT_WRITTEN", "error" to error.javaClass.simpleName)
            false
        }
    }

    /**
     * Puts [occurrenceId] as the ledger has it now in the Direct Boot copy, with its reservation and how [alarm] rings: called in
     * the ledger's transaction that changed it (a ring started, a delivery, an answer, a timeout), so the copy is never behind
     * what the ledger commits. True once the store holds it; a failure is logged and changes nothing else ([afterCopy]).
     */
    private suspend fun refreshCopy(occurrenceId: String, alarm: BookAlarm): Boolean = try {
        val entry = ledger.entry(occurrenceId)
        (entry == null || directBoot.copy.refresh(entry, ledger.reservation(occurrenceId), CopyAlarm.of(alarm.id, alarm.settings))).also {
            if (!it) log.event("DIRECT_BOOT_NOT_WRITTEN", "occurrenceId" to occurrenceId, "why" to if (directBoot.copy.awaitsMerge) UNMERGED else null)
        }
    } catch (error: Exception) {
        RingController.failedUnlessCancelled(error)
        log.event("DIRECT_BOOT_NOT_WRITTEN", "occurrenceId" to occurrenceId, "error" to error.javaClass.simpleName)
        false
    }

    /**
     * After a trigger, an answer or a timeout: before the first unlock the copy is its ledger, and the store confirmed what it
     * wrote or not ([DirectBootLedger.unsynced]); after it, [written] tells of the copy it refreshed (null: none).
     */
    private fun afterCopy(written: Boolean?) {
        if (book.pinned) copyRetry(!directBoot.copy.unsynced) else written?.let(::copyRetry)
    }

    /**
     * After a write of the Direct Boot copy ([written]: whether the store holds it now). One not written (not confirmed, or the
     * copy not read) is written again by a pass [COPY_RETRY] after it, then as long after as it has been failing, at most
     * [COPY_RETRY_MAX] apart, while the process lives and runs (ADR 0041): until then a reboot that stays locked, or a process
     * that ends before the first unlock, finds the copy as the store holds it. A process after this one writes it with its
     * first pass.
     *
     * One held for the merge ([merging]: [DirectBootLedger.awaitsMerge], the merge of this call could not read the copy and a
     * read after it did) is the store's as it is: the next call merges it, then writes the copy. Asked for at once, for until
     * then the ledger goes on without what the copy took before the unlock.
     */
    private fun copyRetry(written: Boolean, merging: Boolean = directBoot.copy.awaitsMerge) {
        val now = clock.instant()
        if (written) {
            copyFailingSince = null
            return
        }
        if (merging) {
            log.event("DIRECT_BOOT_RETRY", "inMs" to 0L, "why" to UNMERGED)
            rechecks.at(now)
            return
        }
        val since = copyFailingSince ?: now.also { copyFailingSince = it }
        val wait = Duration.between(since, now).coerceIn(COPY_RETRY, COPY_RETRY_MAX)
        log.event("DIRECT_BOOT_RETRY", "inMs" to wait.toMillis())
        rechecks.at(now.plus(wait))
    }

    /** What a call of the alarm core reads: a ledger, judged [pinned] or not, and its alarms. */
    private class Book(
        val ledger: LedgerStore,
        val pinned: Boolean,
        val alarms: suspend () -> List<BookAlarm>,
        val alarm: suspend (String) -> BookAlarm?,
    )

    /**
     * An alarm as the alarm core reads it; from the Direct Boot copy without its rule ([plan]) or [title]. [owner]: whose
     * occurrences it makes (an account alarm's person, R3-2b); [ringableFrom]: the bound of the due occurrences it makes
     * (`Reconciler`; an account alarm's, R3-2b).
     */
    private class BookAlarm(
        val id: String,
        val plan: AlarmPlan?,
        val title: String?,
        val settings: AlarmSettings,
        val owner: Owner = Owner.LOCAL,
        val ringableFrom: Instant? = null,
    )

    private fun LocalAlarm.read() = BookAlarm(id, plan(), title, settings)

    private fun AccountRing.read() = BookAlarm(id, plan, title, settings, owner, ringableFrom)

    private fun CopyAlarm.read() = BookAlarm(id, plan = null, title = null, settings = settings())

    companion object {
        /** A trigger this close to now, either side, may be about to come or being delivered: not replaced without proof. */
        val NEAR: Duration = Duration.ofMinutes(1)

        /**
         * How far after it takes a request AlarmManager puts a trigger asked closer than that (AOSP `min_futurity`, counted from
         * when its service reads the request): an alarm clock asked so close may not have come before then.
         */
        val FUTURITY: Duration = Duration.ofSeconds(5)

        /**
         * How far AlarmManager's own timing may stray from what the alarm core reckons with: an alarm clock may still be held
         * this long after the latest moment it comes ([Reservation.firesBy]), and a trigger must be this far ahead of a reading
         * of the next alarm clock for its absence there to prove it gone (one this close might have been let go as it was read).
         */
        val SLACK: Duration = Duration.ofSeconds(5)

        /**
         * How long after a recheck's moment its pass may take to reach an occurrence ([Reconciles.QUIET_MS], then the pass: one
         * over 600 alarms took 1.4 to 2.8 seconds on redroid): a wait ends this long before the last moment a late or resumed
         * ring may still be asked over an alarm that is there, so the recheck it leaves still asks in time.
         */
        val RECHECK_LAG: Duration = Duration.ofSeconds(5)

        /**
         * How long after the earliest occurrence the pair is kept: AlarmManager lets an inexact alarm come up to an hour after
         * its moment, and the pass it runs needs time before the next occurrence that waits for it.
         */
        val PAIR_AHEAD: Duration = Duration.ofHours(2)

        /** Why a trigger due when it came rings nothing: the ring it would start was over by the time it was handled. */
        const val RING_OVER = "RING_OVER"

        /** Why a trigger rings nothing: its occurrence is another owner's that its alarm may not ring ([claimed], ADR 0045). */
        const val OTHER_OWNER = "OTHER_OWNER"

        /** Why a trigger rings nothing: a dismissal of it waits in the account's inbox, not taken yet ([dismissedWaiting], ADR 0045). */
        const val DISMISSAL_WAITING = "DISMISSAL_WAITING"

        /** How soon a pass writes again a Direct Boot copy the store did not take ([copyRetry], ADR 0041). */
        val COPY_RETRY: Duration = Duration.ofSeconds(5)

        /** How far apart those passes may be at most, while it keeps failing. */
        val COPY_RETRY_MAX: Duration = Duration.ofMinutes(1)

        /** How many merges of the copy in a row may fail in a process before it is given up ([merge]). */
        const val MERGE_ATTEMPTS = 2

        /** Why the Direct Boot copy is not written: held for the merge ([DirectBootLedger.awaitsMerge], ADR 0041). */
        const val UNMERGED = "UNMERGED"
    }

    /**
     * An occurrence to ask for: [kind] at [at] (a late or resumed ring: due from then). [dueAt] tells, for a late or resumed
     * ring, whether a trigger handled at a moment would still ring it (the plan's decision then), null for the others.
     */
    private class Arm(
        val id: String,
        val alarmId: String,
        val key: OccurrenceKey,
        val kind: TriggerKind,
        val at: Instant,
        val until: Instant?,
        val owner: Owner,
        val dueAt: ((Instant) -> Boolean)? = null,
    )

    private inner class Pass(
        private val cause: String,
        private val boot: Int?,
        private val sentinel: Sentinel,
        private val started: Long,
    ) {
        private val now = clock.instant()
        private val exact = os.exactAllowed()
        private val revocable = os.exactRevocable()
        private lateinit var held: Map<String, Reservation>
        /** Up to when an occurrence has the inexact alarm beside its alarm clock. */
        private lateinit var pairUntil: Instant
        /** The alarms each reservation that stays is known by. */
        private val stays = mutableMapOf<String, ReservationApi>()
        private val armed = mutableListOf<String>()
        private val failed = mutableListOf<String>()
        private val disarmed = mutableListOf<String>()
        private val deferred = mutableListOf<String>()
        /** Kept occurrences whose alarm asked anew found no room: they keep what stands ([withinBudget]). */
        private val keepOnly = mutableMapOf<String, ReservationApi>()

        /**
         * Occurrences whose ring is under way in this process: nothing is asked, and the reservation of the trigger that started
         * it stays as it is, as one whose trigger came does ([cameAlready]): the other alarm of a pair may still come for it
         * (it rings already) and run a pass, and counts.
         */
        private val ringingHere = mutableSetOf<String>()

        /**
         * Occurrences with a trigger in hand ([Arrivals]), left to it as they are: nothing recorded, asked or cancelled for them,
         * and their reservations stay, counted as those of [ringingHere] are. The pass that trigger asks for takes them up.
         */
        private val leftToTriggers = mutableSetOf<String>()

        /** The earliest end of a doubt this pass left as it was ([doubt]); null: none. */
        private var recheckAt: Instant? = null

        /** The last moment a trigger would still ring each late or resumed ring this pass judges ([deadline]). */
        private val deadlines = mutableMapOf<String, Instant>()

        /** What the pass read and judged, for the Direct Boot copy ([copy]): the entries and alarms, the occurrences to ask. */
        private val loaded = mutableMapOf<String, LedgerEntry>()
        private val read = mutableListOf<BookAlarm>()
        private var judged: List<Arm> = emptyList()

        /**
         * The Direct Boot copy of what this pass leaves ([AlarmEngine.copy]): every occurrence it asks for or defers, rings here
         * or left to a trigger, with its entry as the pass read it (none yet: one the plan makes, not asked before), its
         * reservation in [reservations] (read once the pass is done), and how its alarm rings.
         */
        fun copy(reservations: List<Reservation>): DirectBootCopy {
            val arms = judged.associateBy { it.id }
            val ids = LinkedHashSet<String>().apply { addAll(arms.keys); addAll(ringingHere); addAll(leftToTriggers) }
            val entries = ids.mapNotNull { id ->
                loaded[id] ?: arms[id]?.let {
                    LedgerEntry(it.id, it.alarmId, it.key.version, it.key.plannedAt, false, null, false, emptyList(), it.owner.person, it.owner.membershipEpoch)
                }
            }
            val alarmIds = entries.mapTo(mutableSetOf()) { it.alarmId }
            return DirectBootCopy(
                alarms = read.filter { it.id in alarmIds }.map { CopyAlarm.of(it.id, it.settings) },
                entries = entries.map(CopyEntry::of),
                reservations = reservations.filter { it.occurrenceId in ids }.map(CopyReservation::of),
            )
        }

        suspend fun run(): ReconcileReport {
            held = ledger.reservations().associateBy { it.occurrenceId }
            val arms = mutableListOf<Arm>()
            val pinned = book.pinned
            for (alarm in book.alarms()) {
                val entries = claimed(alarm, ledger.entries(alarm.id), now)
                entries.associateByTo(loaded) { it.occurrenceId }
                read += alarm
                val byKey = entries.associateBy { OccurrenceKey(it.scheduleVersion, it.plannedAt) }
                val plan = alarm.plan
                val occurrences = entries.map { it.toLedgerOccurrence() }
                Reconciler.reconcile(alarm.id, plan, occurrences, now, ringableFrom = alarm.ringableFrom, pinned = pinned).forEach { (key, decision) ->
                    val id = OccurrenceIds.occurrenceId(alarm.id, key.version, key.plannedAt)
                    if (leftToTrigger(id)) return@forEach
                    val entry = byKey[key]
                    fun arm(kind: TriggerKind, dueAt: ((Instant) -> Boolean)? = null) {
                        arms += Arm(id, alarm.id, key, kind, checkNotNull(decision.at) { "${decision.action} without a moment" }, decision.until, alarm.owner, dueAt)
                    }
                    // Whether a trigger handled at a moment would still ring it: the plan's decision then, on this ledger.
                    fun dueAt(action: ReconcileAction): (Instant) -> Boolean = { at ->
                        Reconciler.reconcile(alarm.id, plan, occurrences, at, ringableFrom = alarm.ringableFrom, pinned = pinned)[key]?.action == action
                    }
                    when (decision.action) {
                        ReconcileAction.REGISTER -> arm(TriggerKind.PLANNED)
                        ReconcileAction.REGISTER_SNOOZE -> arm(TriggerKind.SNOOZE)
                        ReconcileAction.LATE_RING -> arm(TriggerKind.LATE, dueAt(ReconcileAction.LATE_RING))
                        ReconcileAction.RESUME_RING -> if (entry != null && rings.isActive(id, currentCycle(entry))) {
                            // It rings here: nothing to ask (the ring's own timer ends it), and its reservation stays as it is.
                            ringingHere += id
                            log.event("RINGING_HERE", "cause" to cause, "occurrenceId" to id)
                        } else {
                            arm(TriggerKind.RESUME, dueAt(ReconcileAction.RESUME_RING))
                        }
                        ReconcileAction.CANCEL -> {
                            os.disarm(id)
                            ledger.transaction {
                                ledger.ensure(id, alarm.id, key.version, key.plannedAt, now, alarm.owner)
                                ledger.cancel(id, decision.reason ?: "CANCELLED", now)
                            }
                            log.event("OCCURRENCE_CANCELLED", "cause" to cause, "occurrenceId" to id, "reason" to decision.reason)
                        }
                        ReconcileAction.MARK_MISSED -> {
                            record(id, alarm, key, entry, MemberEvent.RecoveryMissed(now))
                            ledger.finalize(id, now)
                            log.event("OCCURRENCE_MISSED", "cause" to cause, "occurrenceId" to id)
                        }
                        ReconcileAction.TIME_OUT -> {
                            val cycle = entry?.memberEvents?.filterIsInstance<MemberEvent.RingStarted>()?.lastOrNull()?.cycleId
                            if (cycle != null) record(id, alarm, key, entry, MemberEvent.RingTimedOut(cycle, now))
                            log.event("RING_TIMED_OUT", "cause" to cause, "occurrenceId" to id)
                        }
                        ReconcileAction.FINALIZE -> if (entry != null && !entry.finalized) ledger.finalize(id, now)
                        ReconcileAction.NONE -> Unit
                    }
                }
            }
            arms.sortWith(compareBy({ it.at }, { it.id }))
            judged = arms.toList()
            pairUntil = (arms.firstOrNull { it.at.isAfter(now.plus(NEAR)) }?.at ?: now).plus(PAIR_AHEAD)
            val (asked, beyond) = withinBudget(arms)
            beyond.mapTo(deferred) { it.id }
            // What nothing wants and what is deferred go first, then what stands or came, the rings under way, and the planned
            // occurrences nearest first.
            val wanted = asked.mapTo(mutableSetOf()) { it.id } + ringingHere + leftToTriggers
            val deferredIds = deferred.toSet()
            held.values.filter { it.occurrenceId !in wanted }.forEach {
                os.disarm(it.occurrenceId)
                if (it.occurrenceId in deferredIds) {
                    // Still planned: a delivery it records stays, so the ring it was for is never asked again.
                    if (it.deliveredAt == null) ledger.dropReservation(it.occurrenceId)
                    log.event("DEFERRED_DISARMED", "cause" to cause, "occurrenceId" to it.occurrenceId, "delivered" to (it.deliveredAt != null))
                } else {
                    ledger.dropReservation(it.occurrenceId)
                    disarmed += it.occurrenceId
                    log.event("DISARMED", "cause" to cause, "occurrenceId" to it.occurrenceId)
                }
            }
            if (deferred.isNotEmpty()) {
                log.event("DEFERRED", "cause" to cause, "count" to deferred.size, "from" to beyond.first { it.id in deferredIds }.at.toString())
            }
            asked.forEach { apply(it) }
            val inexact = stays.values.any { !it.alarmClock }
            log.event(
                "RECONCILED", "cause" to cause, "armed" to armed.size, "disarmed" to disarmed.size, "failed" to failed.size, "deferred" to deferred.size,
                "exact" to exact, "inexact" to inexact, "sentinel" to sentinel.name, "recheckAt" to recheckAt?.toString(),
                "tookMs" to (System.nanoTime() - started) / 1_000_000,
            )
            return ReconcileReport(armed, disarmed, failed, inexact, deferred, recheckAt)
        }

        /**
         * Splits [arms] (nearest first) into those asked, in the order they are asked, and those beyond the budget (ADR 0037).
         *
         * First what stands or came whatever the budget, counted before anything is chosen: the reservation of a ring under way
         * here ([ringingHere]), an occurrence whose trigger came (nothing is asked, and its record keeps the delivery) and the alarms that may stand of one about to come or being
         * delivered ([mayStand]: cancelling could lose them, asking again puts them 5 seconds out). What such an occurrence
         * would ask anew beside them comes next, within the total. One whose alarms are proved gone is chosen as any other:
         * asked anew within the budget, nearest first, a moment at a time. Then the rings under way, within
         * [ReservationBudget.total]. Then the planned occurrences a moment at a time, nearest first, while a moment's all fit
         * both [ReservationBudget.planned] and what is left of the total; the first moment that does not fit ends them. So a
         * deferred occurrence is later than every planned one asked, and a planned trigger still to come before it runs the pass
         * that asks it. Only the earliest moment has none before it: it takes what is left of the total, beyond the planned
         * budget, and what does not fit even so is asked by the pass of its first trigger, late.
         */
        private fun withinBudget(arms: List<Arm>): Pair<List<Arm>, List<Arm>> {
            val asked = mutableListOf<Arm>()
            val beyond = mutableListOf<Arm>()
            // The reservations of rings under way here and of occurrences left to a trigger stay, and what AlarmManager may still
            // hold of them counts.
            var used = (ringingHere + leftToTriggers).sumOf { id -> held[id]?.let(::keptCount) ?: 0 }
            var plannedUsed = 0
            fun admit(arm: Arm, cost: Int) {
                asked += arm
                used += cost
                if (arm.kind == TriggerKind.PLANNED) plannedUsed += cost
            }
            val standing = arms.mapNotNull { arm -> mayStand(arm)?.let { arm.id to it } }.toMap()
            val (fixed, chosen) = arms.partition { cameAlready(it) || it.id in standing }
            val more = mutableListOf<Pair<Arm, Int>>()
            for (arm in fixed) {
                val kept = standing[arm.id]?.takeUnless { cameAlready(arm) }
                if (kept == null) {
                    admit(arm, cost(arm))
                } else {
                    val stand = listOf(kept.alarmClock, kept.inexact).count { it }
                    admit(arm, stand)
                    if (cost(arm) > stand) more += arm to cost(arm) - stand
                }
            }
            // What a kept occurrence would ask beside what stands (an alarm clock gone beside an inexact alarm that stands) is
            // asked anew: within the total, nearest first. Without room it keeps what stands.
            for ((arm, extra) in more) {
                if (used + extra <= budget.total) {
                    used += extra
                    if (arm.kind == TriggerKind.PLANNED) plannedUsed += extra
                } else {
                    keepOnly[arm.id] = standing.getValue(arm.id)
                }
            }
            val (underWay, planned) = chosen.partition { it.kind != TriggerKind.PLANNED }
            for (arm in underWay) {
                val cost = cost(arm)
                if (used + cost <= budget.total) admit(arm, cost) else beyond += arm
            }
            // The earliest planned trigger still to come, of those standing or of those to choose.
            val earliest = (fixed.filter { it.kind == TriggerKind.PLANNED && !cameAlready(it) } + planned).minOfOrNull { it.at }
            var ended = false
            for (moment in planned.groupBy { it.at }.values) {
                val costs = moment.map { it to cost(it) }
                val all = costs.sumOf { it.second }
                when {
                    ended -> beyond += moment
                    plannedUsed + all <= budget.planned && used + all <= budget.total -> costs.forEach { (arm, cost) -> admit(arm, cost) }
                    moment.first().at == earliest -> {
                        ended = true
                        costs.forEach { (arm, cost) -> if (used + cost <= budget.total) admit(arm, cost) else beyond += arm }
                    }
                    else -> {
                        ended = true
                        beyond += moment
                    }
                }
            }
            return asked to beyond
        }

        /**
         * How many alarms of a reservation left as it is AlarmManager may still hold: of one whose trigger came, the other alarm
         * of a pair (it may still be on its way); of one still to come, those its record tells of.
         */
        private fun keptCount(record: Reservation): Int = when {
            record.deliveredAt != null -> if (record.api == ReservationApi.BOTH) 1 else 0
            else -> listOf(record.api.alarmClock, record.api.inexact).count { it }
        }

        /**
         * How many alarms of [arm] AlarmManager may hold once the pass has handled it, each of its two alarms counted when it
         * may stand. Its trigger came: nothing is asked, but the other alarm of a pair may still be on its way. Otherwise the
         * alarm clock where it is asked or kept (the exact permission), or may be left as it was (API 31–32 without the
         * permission, which takes back alarm clocks or not: ADR 0035), or its record tells of it; the inexact alarm where it is
         * asked (instead of an alarm clock, or beside it in the pair) or its record tells of it (one kept beside an alarm clock
         * asked again once the permission came back).
         */
        private fun cost(arm: Arm): Int {
            val existing = held[arm.id]
            if (cameAlready(arm)) return existing?.let(::keptCount) ?: 0
            val record = existing?.api?.takeIf { existing.standing() }
            val alarmClock = exact || revocable || record?.alarmClock == true
            val inexact = !exact || (revocable && !arm.at.isAfter(pairUntil)) || record?.inexact == true
            return listOf(alarmClock, inexact).count { it }
        }

        /**
         * The alarms of [arm] that may stand and are kept whatever the budget: its record is of this boot, its trigger not come
         * and within [NEAR], and nothing proves them gone (the sentinel, the PendingIntent, the next alarm clock). Null: none,
         * and what the occurrence needs is asked anew within the budget.
         */
        private fun mayStand(arm: Arm): ReservationApi? {
            val record = held[arm.id]?.takeIf { it.standing() && it.near() } ?: return null
            if (sentinel == Sentinel.GONE) return null
            return ReservationApi.of(alarmClock = alarmClockGone(record, arm) == null, inexact = !inexactGone(record, arm))
                .takeUnless { it == ReservationApi.FAILED }
        }

        /**
         * Its trigger came for the moment [arm] wants (that moment again: the clock was set back, PRD 6.3.9): the ring it was
         * for is the one [onTrigger] started then, and nothing is asked.
         *
         * A late or resumed ring is due from now, and never came by the record: the ledger records a ring in the same
         * transaction as the delivery, and the plan calls none due once one is recorded (a resumed ring is that ring again,
         * asked until its deadline while no process here rings it, `RINGING_HERE`). So a delivery on record with a late ring due
         * is one whose ring is not under way (a trigger the state did not call due when it came; a snooze answered, and the
         * process gone before the snooze was asked), and the late ring is asked.
         */
        private fun cameAlready(arm: Arm): Boolean {
            val existing = held[arm.id] ?: return false
            if (existing.deliveredAt == null || arm.kind == TriggerKind.LATE || arm.kind == TriggerKind.RESUME) return false
            return !arm.at.isAfter(existing.triggerAt)
        }

        /** Asked for in this boot and its trigger not come yet. */
        private fun Reservation.standing(): Boolean = boot != null && bootCount == boot && deliveredAt == null

        /**
         * Its trigger may be about to come or being delivered: from [NEAR] before its moment to [NEAR] after the latest moment
         * AlarmManager lets it come ([firesBy]: its moment, or [FUTURITY] after it took a request asked closer than that).
         */
        private fun Reservation.near(): Boolean = !now.isBefore(triggerAt.minus(NEAR)) && !now.isAfter(firesBy().plus(NEAR))

        /** The next alarm clock of any app (null: none) and when it was read; read when an alarm clock of ours first needs it. */
        private val nextAlarmClock: Pair<Instant?, Instant> by lazy { os.nextAlarmClock() to clock.instant() }

        /**
         * Why AlarmManager is known not to hold the alarm clock of [record]; null: it may hold it. Its PendingIntent gone, or it
         * came ([alarmClockCame]). The next alarm clock tells of one still to come when that was read (by more than [SLACK]: it
         * cannot be on its way to the receiver): AlarmManager shows the earliest alarm clock it holds, so it would show this one
         * or one before it.
         */
        private fun alarmClockGone(record: Reservation, arm: Arm): String? {
            if (!os.isArmed(OsAlarm.ALARM_CLOCK, record.occurrenceId)) return "PENDING_INTENT_GONE"
            alarmClockCame(record, arm)?.let { return it }
            val (next, readAt) = nextAlarmClock
            val toCome = record.triggerAt.isAfter(readAt.plus(SLACK))
            return if (toCome && (next == null || next.isAfter(record.triggerAt))) "NEXT_ALARM_CLOCK_LATE" else null
        }

        /**
         * Why the alarm clock of [record] (its trigger not recorded) is known to have come and not to be on its way here; null:
         * it may be still to come or on its way. An alarm clock comes on time, by [firesBy] at the latest: its moment or, asked
         * closer than [FUTURITY], that long after AlarmManager took the request ([Reservation.registeredAt] is read once the
         * call returned, so not before). AlarmManager lets it go then, and its PendingIntent may outlive it. Until [SLACK] after
         * that it may still hold it (its own delay): nothing is known yet. Then, until [NEAR] past its moment, triggers of the
         * same moment still coming to this process tell that it is on its way here ([comingHere]); without that, its
         * PendingIntent still there, its trigger went to a process that ended before recording it, and the PendingIntent proves
         * nothing (`TRIGGER_CAME`; `TRIGGER_PAST` beyond [NEAR]). One whose PendingIntent is gone may have gone before it came
         * (`PENDING_INTENT_GONE`: the inexact alarm beside it may still come). Neither wait lasts past [lastWait], for the ring
         * [arm] asks: waiting longer could only end where nothing may be asked any more.
         */
        private fun alarmClockCame(record: Reservation, arm: Arm): String? {
            val firesBy = record.firesBy()
            if (now.isBefore(firesBy)) return null
            val mayWait by lazy { mayWait(record, arm) }
            return when {
                now.isBefore(firesBy.plus(SLACK)) && mayWait -> null
                record.triggerAt.isBefore(now.minus(NEAR)) -> "TRIGGER_PAST"
                comingHere(record.triggerAt, now) && mayWait -> null
                !os.isArmed(OsAlarm.ALARM_CLOCK, record.occurrenceId) -> null
                else -> "TRIGGER_CAME"
            }
        }

        /**
         * Whether AlarmManager is known not to hold an inexact alarm of [record]: it tells of none, or the PendingIntent is gone,
         * or it is of a late or resumed ring and [NEAR] past [firesBy] (not past [lastWait], for the ring [arm] asks). Such a
         * one was asked at or after its moment, which leaves it no window (AOSP: none under 10 seconds ahead), so it is let go
         * then unless held back (Doze, standby): one held back is held back as long when asked again, and one that came to a
         * process that ended before recording it is not lost. An inexact alarm asked ahead may come up to an hour late (its
         * window): only its PendingIntent tells.
         */
        private fun inexactGone(record: Reservation, arm: Arm): Boolean {
            if (!record.api.inexact || !os.isArmed(OsAlarm.INEXACT, record.occurrenceId)) return true
            if (record.kind != TriggerKind.LATE && record.kind != TriggerKind.RESUME) return false
            return now.isAfter(record.firesBy().plus(NEAR)) || !mayWait(record, arm)
        }

        /**
         * The last moment a wait for [record]'s alarms may last, for the ring [arm] asks ([alarmClockCame], [inexactGone]): a
         * recheck then still reaches the occurrence ([RECHECK_LAG]) before a late or resumed ring may no longer be asked over
         * an alarm that is there ([FUTURITY] and [SLACK] before the last moment a trigger would still ring it, `TOO_LATE`). Never
         * before [firesBy]: until then the alarm is still to come, and a pass then would ask again one AlarmManager is about to
         * let go. Null: the trigger the plan wants is not a late or resumed ring, which has no such end.
         */
        private fun lastWait(record: Reservation, arm: Arm): Instant? =
            deadline(arm)?.let { maxOf(record.firesBy(), it.minus(RECHECK_LAG).minus(FUTURITY).minus(SLACK)) }

        /**
         * Whether a wait for [record]'s alarms may go on now ([lastWait] not come), told by one decision of the plan: its
         * alarm still to come, or a recheck after it could still ask in time. That is read as it is judged, not as the pass
         * began, like the deadline guard: a pass that took long to get here leaves a recheck that much less.
         */
        private fun mayWait(record: Reservation, arm: Arm): Boolean {
            val due = arm.dueAt ?: return true
            if (now.isBefore(record.firesBy())) return true
            val judged = maxOf(now, this@AlarmEngine.clock.instant())
            return due(judged.plus(RECHECK_LAG).plus(FUTURITY).plus(SLACK))
        }

        /** When a wait ending at [end] ends: then, or at [lastWait] when that comes first (sought only then, [deadline]). */
        private fun waitEnd(end: Instant, record: Reservation, arm: Arm): Instant {
            val due = arm.dueAt ?: return end
            if (due(end.plus(RECHECK_LAG).plus(FUTURITY).plus(SLACK))) return end
            return lastWait(record, arm)?.takeIf { it.isBefore(end) } ?: end
        }

        /**
         * The last moment a trigger handled would still ring [arm], to the millisecond: the end of its late ring window or its
         * ring's deadline, from the plan's decision then ([Arm.dueAt]). Null: not a late or resumed ring. It is due now, and
         * nothing of an occurrence rings once it closes ([AlarmRules.OCCURRENCE_LIFETIME] after its moment, which is past).
         */
        private fun deadline(arm: Arm): Instant? {
            val due = arm.dueAt ?: return null
            return deadlines.getOrPut(arm.id) {
                var lo = now
                var hi = now.plus(AlarmRules.OCCURRENCE_LIFETIME)
                while (Duration.between(lo, hi).toMillis() > 1) {
                    val mid = lo.plusMillis(Duration.between(lo, hi).toMillis() / 2)
                    if (due(mid)) lo = mid else hi = mid
                }
                lo
            }
        }

        /**
         * The alarms of [record] AlarmManager may still hold once it took nothing for the trigger the occurrence was asked anew
         * for ([why]): judged as those of a record that stands are. An alarm clock that came is not held ([alarmClockCame]),
         * and after a force-stop nothing is.
         */
        private fun stillHeld(record: Reservation, why: String?, arm: Arm): ReservationApi = ReservationApi.of(
            alarmClock = exact && why == "CHANGED" && record.api.alarmClock && alarmClockGone(record, arm) == null,
            inexact = why != "SENTINEL_GONE" && !inexactGone(record, arm),
        )

        /**
         * Whether the alarm clock of [record] (of this boot, its trigger not recorded), if AlarmManager still holds it, rings
         * what [arm] asks for at [at] when it comes: it is of that very trigger, or the ring asked is a late or resumed one still
         * due when it comes ([Reservation.firesBy] or now, whichever is later). A trigger rings what the occurrence's state says,
         * whatever moment it tells (ADR 0038 decision 1). Asked anew and refused, with the inexact alarm taken instead, such an
         * alarm clock is not cancelled: near the end of a window it may be the one alarm still coming in time (ADR 0038 decision
         * 10, which takes one AlarmManager may still hold for come and asks it again), and after a force-stop it may be one a
         * pass asked since (the sentinel not back yet).
         */
        private fun ringsAsAsked(record: Reservation, at: Instant, arm: Arm): Boolean =
            record.api.alarmClock && (record.triggerAt == at || arm.dueAt?.invoke(maxOf(now, record.firesBy())) == true)

        /** Why [record] (of this boot, its trigger not come) is asked anew as the plan says; null: it is of the trigger [arm] wants. */
        private fun whyAnew(record: Reservation, arm: Arm): String? {
            if (sentinel == Sentinel.GONE) return "SENTINEL_GONE"
            // Its alarm clock came, its trigger not recorded: nothing of it stands for the occurrence.
            if (exact && record.api.alarmClock) alarmClockCame(record, arm)?.let { return it }
            return when {
                record.kind != arm.kind -> "CHANGED"
                // A late or resumed ring is due from when it was asked: asking again would only push it back.
                record.triggerAt != arm.at && arm.kind != TriggerKind.LATE && arm.kind != TriggerKind.RESUME -> "CHANGED"
                else -> null
            }
        }

        private suspend fun apply(arm: Arm) {
            // A trigger of it came since the pass took it up: left to that trigger, its alarms as they are.
            if (leftToTrigger(arm.id)) return
            val existing = held[arm.id]
            if (cameAlready(arm)) {
                log.event("KEPT_DELIVERED", "cause" to cause, "occurrenceId" to arm.id, "kind" to arm.kind.name)
                return
            }
            keepOnly[arm.id]?.let {
                // About to come with what stands, and no room left to ask what is missing beside it: kept as it is.
                log.event("KEPT_DUE", "cause" to cause, "occurrenceId" to arm.id, "why" to "BUDGET")
                stands(arm.id, it)
                existing?.let { doubt(it, arm) }
                return
            }
            // The record that may tell of alarms AlarmManager holds: of this boot, its trigger not come.
            val record = existing?.takeIf { it.standing() }
            val why = record?.let { whyAnew(it, arm) }
            if (record != null && why == "CHANGED" && record.near() && !(alarmClockGone(record, arm) != null && inexactGone(record, arm))) {
                // Asked for another trigger, which is about to come or being delivered: asking anew would put it 5 seconds out
                // or deliver it twice.
                log.event("KEPT_DUE", "cause" to cause, "occurrenceId" to arm.id, "why" to why)
                stands(arm.id, record.api)
                doubt(record, arm)
                return
            }
            // A late or resumed ring that a trigger asked now could reach only once it is due no longer: it would ring nothing,
            // and asked over a PendingIntent that is there it could only take the place of an alarm that may still come in time.
            // Read by the clock as it is judged, and again right before AlarmManager is asked ([ask]): the ledger is written
            // first, and that may take seconds.
            fun tooLate() = arm.dueAt?.invoke(this@AlarmEngine.clock.instant().plus(FUTURITY).plus(SLACK)) == false
            fun overOneThere(alarm: OsAlarm) = arm.dueAt != null && os.isArmed(alarm, arm.id) && tooLate()
            // The record is of this very trigger: each of its alarms is judged by itself, and none is cancelled.
            val told = record?.takeIf { why == null }
            if (told == null && OsAlarm.entries.any(::overOneThere)) {
                log.event("KEPT_DUE", "cause" to cause, "occurrenceId" to arm.id, "why" to "TOO_LATE", "anew" to why)
                if (record != null) stands(arm.id, record.api)
                return
            }
            if (why != null) log.event("REARM", "cause" to cause, "occurrenceId" to arm.id, "why" to why)
            val at = told?.triggerAt ?: arm.at
            var clock = false
            var inexact = false
            var askClock = exact
            if (told != null) {
                inexact = !inexactGone(told, arm)
                if (exact) {
                    val gone = alarmClockGone(told, arm)
                    clock = told.api.alarmClock && gone == null
                    // One the record does not tell of may be held all the same (it was asked before the permission went).
                    askClock = !clock && (gone != null || !told.near()) && !overOneThere(OsAlarm.ALARM_CLOCK)
                    val what = if (askClock) "REARM" else "KEPT_DUE"
                    if (!clock) log.event(what, "cause" to cause, "occurrenceId" to arm.id, "alarm" to OsAlarm.ALARM_CLOCK.name, "why" to (gone ?: "NOT_ON_RECORD"))
                } else if (told.api.alarmClock) {
                    // Whether it went with the permission cannot be told: the record no longer tells of it, and it is left as it is.
                    log.event("EXACT_NOT_ALLOWED", "cause" to cause, "occurrenceId" to arm.id)
                }
            }
            val set = mutableListOf<String>()
            var inLedger = false
            /** When AlarmManager last took a request of this pass for the occurrence: read once the call returned. */
            var askedAt: Instant? = null
            /**
             * Asks AlarmManager for [alarm]: whether it took the request, or null when it was not asked, the deadline guard
             * closed by then. That is read again right before the call: writing the ledger before it, or a request before
             * (the alarm clock, then the inexact alarm), may have taken seconds, and asked then a late or resumed ring could
             * only take the place of an alarm there that may still come in time. Asked anew and nothing taken yet, a request
             * goes over both alarms there, as the guard before it: once it is taken the other one is cancelled.
             */
            suspend fun ask(alarm: OsAlarm): Boolean? {
                // Before the OS is asked: a later change of the rule finds the occurrence and cancels it.
                if (!inLedger) ledger.ensure(arm.id, arm.alarmId, arm.key.version, arm.key.plannedAt, now, arm.owner)
                inLedger = true
                if ((if (told == null && set.isEmpty()) OsAlarm.entries else listOf(alarm)).any(::overOneThere)) return null
                val asked = os.arm(alarm, arm.id, arm.alarmId, arm.kind, at)
                if (asked == Asked.SET) {
                    // Not before AlarmManager read the request: a trigger asked closer than FUTURITY comes that long after it.
                    askedAt = this@AlarmEngine.clock.instant()
                    set += alarm.name
                } else {
                    log.event("ALARM_NOT_SET", "cause" to cause, "occurrenceId" to arm.id, "alarm" to alarm.name, "asked" to asked.name)
                }
                return asked == Asked.SET
            }
            /**
             * The guard closed before [alarm] was asked. Asked anew and nothing taken yet: what is there stays as it is, as
             * when the guard closes before the requests. Otherwise only that request is left out.
             */
            fun lateAsking(alarm: OsAlarm): Boolean {
                if (told == null && set.isEmpty()) {
                    log.event("KEPT_DUE", "cause" to cause, "occurrenceId" to arm.id, "why" to "TOO_LATE", "anew" to why, "asking" to alarm.name)
                    if (record != null) stands(arm.id, record.api)
                    return true
                }
                log.event("KEPT_DUE", "cause" to cause, "occurrenceId" to arm.id, "alarm" to alarm.name, "why" to "TOO_LATE", "asking" to alarm.name)
                return false
            }
            if (askClock) {
                val asked = ask(OsAlarm.ALARM_CLOCK)
                if (asked == null && lateAsking(OsAlarm.ALARM_CLOCK)) return
                clock = asked == true
            }
            // The inexact alarm: instead of an alarm clock that does not stand, and beside it where the pair is kept.
            val paired = revocable && !arm.at.isAfter(pairUntil)
            if (!inexact && (!clock || paired)) {
                if (told != null && overOneThere(OsAlarm.INEXACT)) {
                    log.event("KEPT_DUE", "cause" to cause, "occurrenceId" to arm.id, "alarm" to OsAlarm.INEXACT.name, "why" to "TOO_LATE")
                } else {
                    if (told != null) {
                        val gone = when {
                            !told.api.inexact -> "NOT_ON_RECORD"
                            !os.isArmed(OsAlarm.INEXACT, arm.id) -> "PENDING_INTENT_GONE"
                            // A late or resumed ring's, NEAR past the latest it comes or near the end of its window (inexactGone).
                            now.isAfter(told.firesBy().plus(NEAR)) -> "TRIGGER_PAST"
                            else -> "TRIGGER_CAME"
                        }
                        log.event("REARM", "cause" to cause, "occurrenceId" to arm.id, "alarm" to OsAlarm.INEXACT.name, "why" to gone)
                    }
                    val asked = ask(OsAlarm.INEXACT)
                    if (asked == null && lateAsking(OsAlarm.INEXACT)) return
                    inexact = asked == true
                }
            }
            val api = ReservationApi.of(alarmClock = clock, inexact = inexact)
            if (told == null && api != ReservationApi.FAILED) {
                // Asked anew and taken: the occurrence is of the new trigger, and an alarm of another moment does not stay. An
                // alarm clock AlarmManager would not replace is as it was, though: one that still rings what is asked stays.
                if (!clock && !(askClock && record != null && ringsAsAsked(record, at, arm))) os.cancel(OsAlarm.ALARM_CLOCK, arm.id)
                if (!inexact) os.cancel(OsAlarm.INEXACT, arm.id)
            }
            if (told == null && api == ReservationApi.FAILED && record != null) {
                // AlarmManager took nothing for the new trigger. It refuses before it removes anything: what it held for the
                // record's trigger is as it was and comes telling that trigger. So the record stays, and nothing is cancelled.
                val kept = stillHeld(record, why, arm)
                val left = if (kept != record.api) record.copy(api = kept).also { ledger.putReservation(it) } else record
                log.event("KEPT_REFUSED", "cause" to cause, "occurrenceId" to arm.id, "why" to why, "api" to kept.name)
                stands(arm.id, kept)
                doubt(left, arm)
                return
            }
            val written = when {
                told == null -> Reservation(arm.id, arm.alarmId, arm.kind, arm.at, arm.until, api, boot, askedAt ?: now).also { ledger.putReservation(it) }
                // Asked again: an alarm clock asked this close to its moment comes FUTURITY after AlarmManager took it (firesBy).
                api != told.api || set.isNotEmpty() -> told.copy(api = api, registeredAt = askedAt ?: told.registeredAt).also { ledger.putReservation(it) }
                else -> told
            }
            if (set.isNotEmpty()) {
                armed += arm.id
                log.event(
                    "ARMED", "cause" to cause, "occurrenceId" to arm.id, "kind" to arm.kind.name, "at" to at.toString(), "set" to set.joinToString("+"),
                    "api" to api.name, "boot" to boot,
                )
            }
            if (api == ReservationApi.FAILED) log.event("ARM_FAILED", "cause" to cause, "occurrenceId" to arm.id, "kind" to arm.kind.name)
            stands(arm.id, api)
            doubt(written, arm)
        }

        /**
         * [record] stays as this pass leaves it, its moment come and its trigger not recorded, while an alarm of it may still
         * come: looked at again once the first judgment of it may turn ([ReconcileReport.recheckAt]). Of an alarm clock,
         * [SLACK] past the latest it comes and past the last trigger of its moment here ([alarmClockCame]), and [NEAR] past its
         * moment (`TRIGGER_PAST`); of either, [NEAR] past the latest it comes ([near], [inexactGone]). A wait ends at
         * [lastWait] at the latest, for the ring [arm] asks. So a trigger that went to a process which ended before recording it
         * is asked anew by this process (while it lives), not only by the next trigger or start, and in time. One still to come
         * runs a pass with its own trigger.
         */
        private fun doubt(record: Reservation, arm: Arm) {
            if (record.api == ReservationApi.FAILED || record.deliveredAt != null || record.triggerAt.isAfter(now)) return
            val lateOrResumed = record.kind == TriggerKind.LATE || record.kind == TriggerKind.RESUME
            val turns = listOfNotNull(
                record.firesBy().plus(SLACK).takeIf { record.api.alarmClock }?.let { waitEnd(it, record, arm) },
                momentsHere[record.triggerAt]?.plus(SLACK)?.takeIf { record.api.alarmClock }?.let { waitEnd(it, record, arm) },
                record.triggerAt.plus(NEAR).takeIf { record.api.alarmClock },
                record.firesBy().plus(NEAR),
                record.firesBy().plus(NEAR).takeIf { record.api.inexact && lateOrResumed }?.let { waitEnd(it, record, arm) },
            )
            // Just after each: the judgments compare with the moment itself on one side or the other.
            val next = turns.map { it.plusMillis(1) }.filter { it.isAfter(now) }.minOrNull() ?: return
            if (recheckAt?.isAfter(next) != false) recheckAt = next
        }

        /**
         * Whether [id] has a trigger in hand ([leftToTriggers]): read as the pass takes the occurrence up and again as it begins
         * to write it and ask for it ([apply]). Whatever the pass would write of it comes after its clock was read ([now]), so a
         * trigger that came in time, before anything was closed by that clock, was in hand by then: one taken in later came later
         * still (the receiver takes it in before it reads when it came, [Arrivals.arrive]), past what the pass judged over. A
         * clock put back between the two aside. One taken in while [apply] writes the ledger and asks is not looked at again: the
         * occurrence may get one alarm more or its record changed (closing it, a miss or a timeout, is written as it is judged),
         * and its trigger still rings it once, by its state; its batch reconcile takes the alarm asked up.
         */
        private fun leftToTrigger(id: String): Boolean {
            if (id in leftToTriggers) return true
            if (!arrivals.inHand(id)) return false
            leftToTriggers += id
            log.event("LEFT_TO_TRIGGER", "cause" to cause, "occurrenceId" to id)
            return true
        }

        /** What stays of [occurrenceId] after this pass: the alarms its record tells of, or that there is none (예약 실패). */
        private fun stands(occurrenceId: String, api: ReservationApi) {
            if (api == ReservationApi.FAILED) failed += occurrenceId else stays[occurrenceId] = api
        }

        /** Records [event] when the occurrence's member state takes it; a refused one is not written, so a replay stays the same. */
        private suspend fun record(id: String, alarm: BookAlarm, key: OccurrenceKey, entry: LedgerEntry?, event: MemberEvent) {
            ledger.transaction {
                ledger.ensure(id, alarm.id, key.version, key.plannedAt, now, alarm.owner)
                val member = (entry ?: ledger.entry(id))?.memberOrNew() ?: return@transaction
                if (event.applyTo(member).result == ApplyResult.APPLIED) ledger.append(id, event)
            }
        }
    }
}

/**
 * The latest moment AlarmManager lets an alarm clock of this reservation come, should it hold one: its moment, or
 * [AlarmEngine.FUTURITY] after AlarmManager took the request when that was asked closer (AOSP `min_futurity`, counted from
 * when its service read the request: [Reservation.registeredAt] is read after the call returned, so not before). Wall-clock
 * time, as AlarmManager keeps an RTC alarm's: a clock put back since lets it come when the clock reaches its moment again, one
 * put forward past it lets it come at once.
 */
internal fun Reservation.firesBy(): Instant = maxOf(triggerAt, registeredAt.plus(AlarmEngine.FUTURITY))
