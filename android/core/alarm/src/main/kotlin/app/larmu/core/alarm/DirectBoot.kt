package app.larmu.core.alarm

import android.content.Context
import android.os.UserManager
import android.util.AtomicFile
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.LedgerEntry
import app.larmu.core.data.LedgerStore
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.Reservation
import app.larmu.core.data.ReservationApi
import app.larmu.core.data.RingMode
import app.larmu.core.data.TriggerKind
import app.larmu.core.logic.ActionType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Whether credential-encrypted storage can be read: the user unlocked the device since it booted (Direct Boot until then). */
fun interface UserUnlock {
    fun unlocked(): Boolean

    companion object {
        /** Always unlocked (tests that never boot locked). */
        val ALWAYS = UserUnlock { true }
    }
}

@Singleton
class AndroidUserUnlock @Inject constructor(@ApplicationContext private val context: Context) : UserUnlock {
    override fun unlocked(): Boolean = context.getSystemService(UserManager::class.java).isUserUnlocked
}

/**
 * The Direct Boot copy (PRD 6.3.7, ADR 0041): what the alarm core needs to ring before the first unlock, in device-protected
 * storage, while the ledger (Room) lives in credential-encrypted storage that cannot be read until then.
 *
 * Written from the ledger by every pass ([AlarmEngine.reconcileAll]) and, in the ledger's own transaction, by every trigger,
 * answer and timeout that changes an occurrence: the occurrences a pass asks for or leaves deferred, those ringing here or
 * left to a trigger, each with its events, the reservations of those, and how each alarm rings. No title, no rule: before the
 * first unlock the copy is judged pinned (`Reconciler`: nothing generated, nothing cancelled as outside the plan), and what it
 * no longer holds (an alarm deleted or switched off, an occurrence dismissed or over) does not ring then. Before the first
 * unlock it is the alarm core's ledger ([DirectBootLedger]), and what is written to it then ([unmerged]) is merged into the
 * ledger once the device is unlocked, in the alarm core, before anything else reads the ledger.
 */
@Serializable
data class DirectBootCopy(
    val version: Int = VERSION,
    val alarms: List<CopyAlarm> = emptyList(),
    val entries: List<CopyEntry> = emptyList(),
    val reservations: List<CopyReservation> = emptyList(),
    /** The boot the sentinel job was scheduled in by a pass before the first unlock; a copy from the ledger tells none. */
    val sentinelBoot: Int? = null,
    /** Written to before the first unlock and not merged into the ledger since. */
    val unmerged: Boolean = false,
) {
    companion object {
        const val VERSION = 1
    }
}

/** How an alarm rings, without its title. */
@Serializable
data class CopyAlarm(val id: String, val snoozeMinutes: Int, val soundId: String, val ringMode: RingMode) {
    fun settings(): AlarmSettings = AlarmSettings(snoozeMinutes, soundId, ringMode)

    companion object {
        fun of(id: String, settings: AlarmSettings) = CopyAlarm(id, settings.snoozeMinutes, settings.soundId, settings.ringMode)
    }
}

@Serializable
data class CopyEntry(
    val occurrenceId: String,
    val alarmId: String,
    val scheduleVersion: Long,
    val plannedAtMs: Long,
    val cancelled: Boolean = false,
    val cancelReason: String? = null,
    val finalized: Boolean = false,
    val events: List<CopyEvent> = emptyList(),
) {
    fun entry() = LedgerEntry(
        occurrenceId, alarmId, scheduleVersion, Instant.ofEpochMilli(plannedAtMs), cancelled, cancelReason, finalized, events.map { it.event() },
    )

    companion object {
        fun of(e: LedgerEntry) = CopyEntry(
            e.occurrenceId, e.alarmId, e.scheduleVersion, e.plannedAt.toEpochMilli(), e.cancelled, e.cancelReason, e.finalized, e.events.map(CopyEvent::of),
        )
    }
}

@Serializable
data class CopyEvent(
    val type: String,
    val atMs: Long,
    val cycleId: String? = null,
    val actionId: String? = null,
    val actionType: ActionType? = null,
    val snoozeMinutes: Int? = null,
) {
    fun event(): MemberEvent {
        val at = Instant.ofEpochMilli(atMs)
        return when (type) {
            RING_STARTED -> MemberEvent.RingStarted(checkNotNull(cycleId), at)
            RING_TIMED_OUT -> MemberEvent.RingTimedOut(checkNotNull(cycleId), at)
            RECOVERY_MISSED -> MemberEvent.RecoveryMissed(at)
            LOCAL_ACTION -> MemberEvent.LocalAction(checkNotNull(actionId), checkNotNull(actionType), snoozeMinutes, at)
            DISMISSED_HERE -> MemberEvent.DismissedHere(at)
            else -> error("unknown occurrence event $type")
        }
    }

    companion object {
        const val RING_STARTED = "RING_STARTED"
        const val RING_TIMED_OUT = "RING_TIMED_OUT"
        const val RECOVERY_MISSED = "RECOVERY_MISSED"
        const val LOCAL_ACTION = "LOCAL_ACTION"
        const val DISMISSED_HERE = "DISMISSED_HERE"

        fun of(e: MemberEvent): CopyEvent {
            val at = e.at.toEpochMilli()
            return when (e) {
                is MemberEvent.RingStarted -> CopyEvent(RING_STARTED, at, cycleId = e.cycleId)
                is MemberEvent.RingTimedOut -> CopyEvent(RING_TIMED_OUT, at, cycleId = e.cycleId)
                is MemberEvent.RecoveryMissed -> CopyEvent(RECOVERY_MISSED, at)
                is MemberEvent.LocalAction -> CopyEvent(LOCAL_ACTION, at, actionId = e.actionId, actionType = e.type, snoozeMinutes = e.snoozeMinutes)
                is MemberEvent.DismissedHere -> CopyEvent(DISMISSED_HERE, at)
            }
        }
    }
}

@Serializable
data class CopyReservation(
    val occurrenceId: String,
    val alarmId: String,
    val kind: TriggerKind,
    val triggerAtMs: Long,
    val untilMs: Long? = null,
    val api: ReservationApi,
    val bootCount: Int? = null,
    val registeredAtMs: Long,
    val deliveredAtMs: Long? = null,
) {
    fun reservation() = Reservation(
        occurrenceId, alarmId, kind, Instant.ofEpochMilli(triggerAtMs), untilMs?.let(Instant::ofEpochMilli), api, bootCount,
        Instant.ofEpochMilli(registeredAtMs), deliveredAtMs?.let(Instant::ofEpochMilli),
    )

    companion object {
        fun of(r: Reservation) = CopyReservation(
            r.occurrenceId, r.alarmId, r.kind, r.triggerAt.toEpochMilli(), r.until?.toEpochMilli(), r.api, r.bootCount, r.registeredAt.toEpochMilli(),
            r.deliveredAt?.toEpochMilli(),
        )
    }
}

/** Where the copy is kept (device-protected storage on the device, memory in tests). */
interface DirectBootStore {
    /** The copy as last written; null: none was. Throws when it cannot be read. */
    fun read(): DirectBootCopy?

    /** Replaces the copy, whole or not at all. */
    fun write(copy: DirectBootCopy)
}

/**
 * The copy in one file of device-protected storage ([FILE_NAME], `AtomicFile`: written whole or not at all, and synced). A
 * name of its own: the old app's copy (`engine-direct-boot.json`) is of another shape (taking it over is R5's).
 */
@Singleton
class AtomicFileDirectBootStore @Inject constructor(@ApplicationContext private val context: Context) : DirectBootStore {
    // Device-protected storage: readable before the first unlock. Reached when first read or written, not when built.
    private val file by lazy { AtomicFile(File(context.createDeviceProtectedStorageContext().filesDir, FILE_NAME)) }

    override fun read(): DirectBootCopy? {
        val bytes = try {
            file.readFully()
        } catch (_: FileNotFoundException) {
            return null
        }
        return CODEC.decodeFromString(DirectBootCopy.serializer(), bytes.decodeToString())
    }

    override fun write(copy: DirectBootCopy) {
        val out = file.startWrite()
        try {
            out.write(CODEC.encodeToString(DirectBootCopy.serializer(), copy).encodeToByteArray())
            file.finishWrite(out)
        } catch (error: IOException) {
            file.failWrite(out)
            throw error
        }
    }

    companion object {
        const val FILE_NAME = "alarm-direct-boot-v1.json"
        val CODEC = Json { ignoreUnknownKeys = true }
    }
}

/** The copy in memory: tests. */
class MemoryDirectBootStore(var copy: DirectBootCopy? = null) : DirectBootStore {
    override fun read(): DirectBootCopy? = copy

    override fun write(copy: DirectBootCopy) {
        this.copy = copy
    }
}

/**
 * The copy as the alarm core's ledger before the first unlock ([LedgerStore], judged as the ledger is), and the copy the
 * passes write after it. It is read once, then kept in memory; every write outside a transaction is in the store before it
 * returns, and a transaction's at its end (all or nothing), as the ledger's are. A copy that cannot be read is an empty one:
 * the ledger stays the record, and only what would ring before the first unlock is lost until a pass writes it again.
 *
 * Used under the alarm core's lock only. Written to while [journaling] (before the first unlock), the copy is [DirectBootCopy.unmerged].
 */
class DirectBootLedger(private val store: DirectBootStore, private val log: EngineLog) : LedgerStore {
    private var state: State? = null
    private var depth = 0
    private val observed = MutableStateFlow<List<Reservation>>(emptyList())

    /** Set by the alarm core while it reads the copy for the ledger (before the first unlock): what is written is to be merged. */
    @Volatile
    var journaling = false

    private class State(
        val alarms: LinkedHashMap<String, CopyAlarm>,
        val entries: LinkedHashMap<String, LedgerEntry>,
        val reservations: LinkedHashMap<String, Reservation>,
        var sentinelBoot: Int?,
        var unmerged: Boolean,
    ) {
        fun copy() = State(LinkedHashMap(alarms), LinkedHashMap(entries), LinkedHashMap(reservations), sentinelBoot, unmerged)

        fun toCopy() = DirectBootCopy(
            alarms = alarms.values.toList(),
            entries = entries.values.map(CopyEntry::of),
            reservations = reservations.values.map(CopyReservation::of),
            sentinelBoot = sentinelBoot,
            unmerged = unmerged,
        )

        companion object {
            fun of(copy: DirectBootCopy) = State(
                copy.alarms.associateByTo(LinkedHashMap()) { it.id },
                copy.entries.associateTo(LinkedHashMap()) { it.occurrenceId to it.entry() },
                copy.reservations.associateTo(LinkedHashMap()) { it.occurrenceId to it.reservation() },
                copy.sentinelBoot,
                copy.unmerged,
            )
        }
    }

    private fun state(): State = state ?: load().also { state = it }

    private fun load(): State {
        val copy = try {
            store.read()
        } catch (error: Exception) {
            log.event("DIRECT_BOOT_UNREADABLE", "error" to error.javaClass.simpleName)
            null
        }
        if (copy != null && copy.version != DirectBootCopy.VERSION) log.event("DIRECT_BOOT_UNREADABLE", "version" to copy.version)
        return State.of(copy?.takeIf { it.version == DirectBootCopy.VERSION } ?: DirectBootCopy())
    }

    /**
     * Applies [change] to the copy, and writes it to the store unless inside a transaction (that writes at its end). Should the
     * write fail the change is undone. A change that changes nothing writes nothing.
     */
    private fun change(change: State.() -> Boolean) {
        val s = state()
        if (depth > 0) {
            if (s.change() && journaling) s.unmerged = true
            return
        }
        val before = s.copy()
        if (!s.change()) return
        if (journaling) s.unmerged = true
        try {
            persist(s)
        } catch (error: Throwable) {
            state = before
            throw error
        }
    }

    private fun persist(s: State) {
        store.write(s.toCopy())
        observed.value = s.reservations.values.sortedWith(RESERVATION_ORDER)
    }

    // ---- What the alarm core reads besides the ledger.

    fun alarm(id: String): CopyAlarm? = state().alarms[id]

    fun alarms(): List<CopyAlarm> = state().alarms.values.toList()

    /** Whether the copy holds what was written before the first unlock and is not merged into the ledger yet. */
    fun unmerged(): Boolean = state().unmerged

    /** The copy as it is. */
    fun snapshot(): DirectBootCopy = state().toCopy()

    /** Replaces the copy with [copy] (written from the ledger by a pass); nothing written when it is the same. */
    fun replace(copy: DirectBootCopy) {
        check(depth == 0) { "a copy replaced inside a transaction" }
        val next = State.of(copy)
        val s = state()
        if (next.toCopy() == s.toCopy()) return
        persist(next)
        state = next
    }

    /** What was written before the first unlock is in the ledger: the copy stays as it is, not to be merged again. */
    fun merged() {
        change { (unmerged).also { unmerged = false } }
    }

    /**
     * [entry] and its [reservation] (null: none) as the ledger has them now, with how its alarm rings ([alarm]): put in the
     * copy, in the place of what it held of that occurrence (an answer, a ring started, a timeout).
     */
    fun refresh(entry: LedgerEntry, reservation: Reservation?, alarm: CopyAlarm) {
        change {
            var changed = false
            if (alarms[alarm.id] != alarm) { alarms[alarm.id] = alarm; changed = true }
            if (entries[entry.occurrenceId] != entry) { entries[entry.occurrenceId] = entry; changed = true }
            val held = reservations[entry.occurrenceId]
            if (held != reservation) {
                if (reservation == null) reservations.remove(entry.occurrenceId) else reservations[entry.occurrenceId] = reservation
                changed = true
            }
            changed
        }
    }

    // ---- LedgerStore.

    override suspend fun entries(alarmId: String): List<LedgerEntry> =
        state().entries.values.filter { it.alarmId == alarmId }.sortedWith(compareBy({ it.plannedAt }, { it.occurrenceId }))

    override suspend fun entry(occurrenceId: String): LedgerEntry? = state().entries[occurrenceId]

    override suspend fun ensure(occurrenceId: String, alarmId: String, scheduleVersion: Long, plannedAt: Instant, at: Instant) = change {
        if (occurrenceId in entries) return@change false
        entries[occurrenceId] = LedgerEntry(occurrenceId, alarmId, scheduleVersion, plannedAt, false, null, false, emptyList())
        true
    }

    override suspend fun cancel(occurrenceId: String, reason: String, at: Instant) = change {
        val e = entries[occurrenceId]?.takeIf { !it.cancelled } ?: return@change false
        entries[occurrenceId] = e.copy(cancelled = true, cancelReason = reason)
        true
    }

    override suspend fun finalize(occurrenceId: String, at: Instant) = change {
        val e = entries[occurrenceId]?.takeIf { !it.finalized } ?: return@change false
        entries[occurrenceId] = e.copy(finalized = true)
        true
    }

    override suspend fun append(occurrenceId: String, event: MemberEvent) = change {
        val e = checkNotNull(entries[occurrenceId]) { "an event of an occurrence the copy does not hold" }
        entries[occurrenceId] = e.copy(events = e.events + event)
        true
    }

    override suspend fun reservations(): List<Reservation> = state().reservations.values.sortedWith(RESERVATION_ORDER)

    override suspend fun reservation(occurrenceId: String): Reservation? = state().reservations[occurrenceId]

    override fun observeReservations(): Flow<List<Reservation>> = observed.asStateFlow()

    override suspend fun putReservation(reservation: Reservation) = change {
        (reservations[reservation.occurrenceId] != reservation).also { if (it) reservations[reservation.occurrenceId] = reservation }
    }

    override suspend fun dropReservation(occurrenceId: String) = change { reservations.remove(occurrenceId) != null }

    override suspend fun markDelivered(occurrenceId: String, triggerAt: Instant, at: Instant): Boolean {
        var marked = false
        change {
            val r = reservations[occurrenceId]?.takeIf { it.triggerAt == triggerAt && it.deliveredAt == null } ?: return@change false
            reservations[occurrenceId] = r.copy(deliveredAt = at)
            true.also { marked = true }
        }
        return marked
    }

    override suspend fun markDue(occurrenceId: String, at: Instant): Boolean {
        var marked = false
        change {
            val r = reservations[occurrenceId]?.takeIf { !it.triggerAt.isAfter(at) && it.deliveredAt == null } ?: return@change false
            reservations[occurrenceId] = r.copy(deliveredAt = at)
            true.also { marked = true }
        }
        return marked
    }

    override suspend fun sentinelBoot(): Int? = state().sentinelBoot

    override suspend fun setSentinelBoot(boot: Int?) = change { (sentinelBoot != boot).also { sentinelBoot = boot } }

    /** One transaction: what [block] writes is in the store at its end, or none of it (an exception undoes it). */
    override suspend fun <T> transaction(block: suspend () -> T): T {
        val start = if (depth == 0) state().copy() else null
        depth++
        try {
            val result = block()
            if (start != null) {
                val s = state()
                if (s.toCopy() != start.toCopy()) persist(s)
            }
            return result
        } catch (error: Throwable) {
            if (start != null) state = start
            throw error
        } finally {
            depth--
        }
    }

    private companion object {
        val RESERVATION_ORDER: Comparator<Reservation> = compareBy({ it.triggerAt }, { it.occurrenceId })
    }
}

/**
 * The alarm core's Direct Boot side: whether the device is unlocked, the copy, and the ledger the alarm core reads while it is
 * not ([ledger]: the copy itself, or a view of it in tests).
 */
class DirectBoot(val unlock: UserUnlock, val copy: DirectBootLedger, val ledger: LedgerStore = copy) {
    companion object {
        /** Always unlocked, the copy in memory (tests that never boot locked). */
        fun unlocked(log: EngineLog = NoEngineLog): DirectBoot = DirectBoot(UserUnlock.ALWAYS, DirectBootLedger(MemoryDirectBootStore(), log))
    }
}

/** Logs nothing (a default for tests). */
object NoEngineLog : EngineLog {
    override fun event(name: String, vararg fields: Pair<String, Any?>) = Unit
}
