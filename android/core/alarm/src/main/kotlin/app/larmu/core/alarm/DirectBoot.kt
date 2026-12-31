package app.larmu.core.alarm

import android.content.Context
import android.os.UserManager
import android.util.AtomicFile
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.LedgerEntry
import app.larmu.core.data.LedgerStore
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.MemberEventPayloads
import app.larmu.core.data.Owner
import app.larmu.core.data.Reservation
import app.larmu.core.data.ReservationApi
import app.larmu.core.data.RingMode
import app.larmu.core.data.TriggerKind
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.plan.OccurrenceIds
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
    /** An account occurrence's person and membership epoch (R3-2b); null for a local alarm's. */
    val person: String? = null,
    val membershipEpoch: Long? = null,
) {
    fun entry() = LedgerEntry(
        occurrenceId, alarmId, scheduleVersion, Instant.ofEpochMilli(plannedAtMs), cancelled, cancelReason, finalized, events.map { it.event() },
        person, membershipEpoch,
    )

    companion object {
        fun of(e: LedgerEntry) = CopyEntry(
            e.occurrenceId, e.alarmId, e.scheduleVersion, e.plannedAt.toEpochMilli(), e.cancelled, e.cancelReason, e.finalized, e.events.map(CopyEvent::of),
            e.person, e.membershipEpoch,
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
    /** An account delivery's content (R3-2b), as the ledger keeps it ([MemberEventPayloads]). */
    val payload: String? = null,
) {
    fun event(): MemberEvent {
        val at = Instant.ofEpochMilli(atMs)
        return when (type) {
            RING_STARTED -> MemberEvent.RingStarted(checkNotNull(cycleId), at)
            RING_TIMED_OUT -> MemberEvent.RingTimedOut(checkNotNull(cycleId), at)
            RECOVERY_MISSED -> MemberEvent.RecoveryMissed(at)
            LOCAL_ACTION -> MemberEvent.LocalAction(checkNotNull(actionId), checkNotNull(actionType), snoozeMinutes, at)
            DISMISSED_HERE -> MemberEvent.DismissedHere(at)
            else -> MemberEventPayloads.decode(type, payload, at) ?: error("unknown occurrence event $type")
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
                is MemberEvent.ServerState, is MemberEvent.Effect, is MemberEvent.EffectRevoked, is MemberEvent.OwnerChanged ->
                    CopyEvent(checkNotNull(MemberEventPayloads.typeOf(e)), at, payload = MemberEventPayloads.encode(e))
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
    /**
     * The copy as last written; null: none was. Throws [IOException] when it could not be read this time, anything else when
     * what it read is not a copy.
     */
    fun read(): DirectBootCopy?

    /**
     * Replaces the copy, whole or not at all: it returns only once a read gets [copy] back. Otherwise it throws an [IOException]:
     * [CopyNotReplaced] when the store kept what it held (a read gets that), [CopyNotConfirmed] when the read that was to tell
     * failed (it holds [copy] or what it held, ADR 0041).
     */
    fun write(copy: DirectBootCopy)

    /** Sets the copy aside, broken (ADR 0041): no read gets it again, and the next write starts a new one. */
    fun quarantine()
}

/** A write of the copy the store did not take: it holds what it held (a read gets that). */
class CopyNotReplaced(cause: Throwable? = null) : IOException("the copy was not replaced", cause)

/** A write of the copy no read could confirm: the store holds it, or what it held. */
class CopyNotConfirmed(cause: Throwable) : IOException("the copy written could not be read back", cause)

/** The copy could not be read this time (an I/O error): nothing is judged by it, and nothing written over it (ADR 0041). */
class CopyUnreadable(cause: Throwable) : IOException("the Direct Boot copy could not be read", cause)

/**
 * The copy in one file of device-protected storage ([FILE_NAME], `AtomicFile`: written whole or not at all, and synced). A
 * name of its own: the old app's copy (`engine-direct-boot.json`) is of another shape (taking it over is R5's).
 *
 * `AtomicFile.finishWrite` logs a sync or a rename that failed and returns as if it had written: a write is read back, and is
 * one only when the read gets what was written (ADR 0041). The read gets the old copy (or none) when the rename failed: not
 * replaced; a read that fails tells nothing (not confirmed). A broken copy is set aside as [BROKEN_NAME] (the last one only).
 * A file that is there and does not open (`FileNotFoundException` is also what an open refused throws) is not read, not none.
 */
@Singleton
class AtomicFileDirectBootStore internal constructor(open: () -> AtomicFile) : DirectBootStore {
    @Inject
    constructor(@ApplicationContext context: Context) : this({ AtomicFile(File(context.createDeviceProtectedStorageContext().filesDir, FILE_NAME)) })

    // Device-protected storage: readable before the first unlock. Reached when first read or written, not when built.
    private val file by lazy(open)

    override fun read(): DirectBootCopy? {
        val bytes = try {
            file.readFully()
        } catch (error: FileNotFoundException) {
            // Not opened: none only when there is no file; one there that could not be opened was not read.
            if (file.baseFile.exists()) throw error
            return null
        }
        return CODEC.decodeFromString(DirectBootCopy.serializer(), bytes.decodeToString())
    }

    override fun write(copy: DirectBootCopy) {
        val bytes = CODEC.encodeToString(DirectBootCopy.serializer(), copy).encodeToByteArray()
        val out = try {
            file.startWrite()
        } catch (error: IOException) {
            throw CopyNotReplaced(error)
        }
        try {
            out.write(bytes)
        } catch (error: IOException) {
            file.failWrite(out)
            throw CopyNotReplaced(error)
        }
        file.finishWrite(out)
        // What a later read gets: the old copy when the rename failed (or, before API 30, the backup left behind), none when
        // there was none.
        val back = try {
            file.readFully()
        } catch (error: FileNotFoundException) {
            // None there: the rename failed and there was none before. One there that could not be opened tells nothing.
            if (file.baseFile.exists()) throw CopyNotConfirmed(error)
            throw CopyNotReplaced(error)
        } catch (error: IOException) {
            throw CopyNotConfirmed(error)
        }
        if (!back.contentEquals(bytes)) throw CopyNotReplaced()
    }

    override fun quarantine() {
        val base = file.baseFile
        val aside = File(base.parentFile, BROKEN_NAME)
        aside.delete()
        base.renameTo(aside)
        // What is left (the copy itself when it could not be moved, an unfinished new file, a backup) goes.
        file.delete()
    }

    companion object {
        const val FILE_NAME = "alarm-direct-boot-v1.json"
        const val BROKEN_NAME = "$FILE_NAME.broken"
        val CODEC = Json { ignoreUnknownKeys = true }
    }
}

/** The copy in memory: tests. [quarantined]: the last copy set aside. */
class MemoryDirectBootStore(var copy: DirectBootCopy? = null) : DirectBootStore {
    var quarantined: DirectBootCopy? = null

    override fun read(): DirectBootCopy? = copy

    override fun write(copy: DirectBootCopy) {
        this.copy = copy
    }

    override fun quarantine() {
        quarantined = copy
        copy = null
    }
}

/**
 * The copy as the alarm core's ledger before the first unlock ([LedgerStore], judged as the ledger is), and the copy the
 * passes write after it. It is read once, then kept in memory ([state]); every write outside a transaction goes to the store
 * before it returns, and a transaction's at its end (all or nothing), as the ledger's do.
 *
 * The copy here is what the alarm core goes by: it never goes back to what the store held before (ADR 0041). A write the
 * store does not confirm, not replaced or its read back failed, is written again at once ([ATTEMPTS] in all); still not
 * confirmed, the copy here stays as it is ([unsynced]) and the store is written whole again by every write after it, a pass's
 * [flush] too, until a read confirms one: the alarm core asks for that pass ([AlarmEngine]). So an answer or a ring the store
 * may hold is never undone here, and one it may not hold is written again; until it is, a reboot or a process that ends
 * finds the copy as the store holds it.
 *
 * A copy not read (an I/O error) is no copy: every call that needs it fails ([CopyUnreadable]) and reads it again, and nothing
 * is written over it, so a read error never turns what the store holds into an empty copy. One read but broken (not JSON,
 * another version, an event, an alarm's settings or an occurrence the alarm core cannot judge) is set aside and is an empty
 * copy ([load]).
 *
 * Used under the alarm core's lock only. Written to while [journaling] (before the first unlock), the copy is [DirectBootCopy.unmerged].
 * Once unlocked, a copy read unmerged ([awaitsMerge]: the merge could not read it, a read after it did) is written over by
 * nothing until the merge took it into the ledger ([merged]) or it is given up ([giveUp]), whatever the ledger holds then.
 */
class DirectBootLedger(private val store: DirectBootStore, private val log: EngineLog) : LedgerStore {
    private var state: State? = null
    private var depth = 0
    private val observed = MutableStateFlow<List<Reservation>>(emptyList())

    /** Set by the alarm core while it reads the copy for the ledger (before the first unlock): what is written is to be merged. */
    @Volatile
    var journaling = false

    /**
     * Whether the store may not hold the copy as it is here: a write it did not confirm. Every write until one is confirmed
     * writes the whole copy ([flush] too, with nothing changed).
     */
    @Volatile
    var unsynced = false
        private set

    /**
     * Whether the copy as read holds what was written before the first unlock, not merged yet, and the device is unlocked: it
     * is held for the merge ([held]). Known once read: a copy not read yet tells none.
     */
    val awaitsMerge: Boolean
        get() = state?.let(::held) == true

    /**
     * Whether [s] is held for the merge (ADR 0041): unlocked, and holding what the merge is to take. A read that fails at the
     * merge and not after it (the same call, or one before the next merges) would write over it what the ledger holds, which
     * lacks all of it: a ring answered before the unlock would then ring again, and nothing would ever tell it was answered.
     */
    private fun held(s: State): Boolean = !journaling && s.unmerged

    private class State(
        val alarms: LinkedHashMap<String, CopyAlarm>,
        val entries: LinkedHashMap<String, LedgerEntry>,
        val reservations: LinkedHashMap<String, Reservation>,
        var sentinelBoot: Int?,
        var unmerged: Boolean,
    ) {
        fun copy() = State(LinkedHashMap(alarms), LinkedHashMap(entries), LinkedHashMap(reservations), sentinelBoot, unmerged)

        /**
         * Throws unless the alarm core can read and judge all of it: every alarm's settings ones an alarm can have, every
         * occurrence's ID the one of its alarm, version and moment (`OccurrenceIds`: a version below 1, a moment off the second or
         * out of range is no occurrence, and would fail every pass that judges it, here and in the ledger once merged).
         */
        fun check() {
            alarms.values.forEach { it.settings() }
            for ((id, e) in entries) {
                if (e.occurrenceId != id || OccurrenceIds.occurrenceId(e.alarmId, e.scheduleVersion, e.plannedAt) != id) error("an occurrence whose ID is not its own")
            }
        }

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

    /**
     * The copy as the store has it, read and turned into what the alarm core reads in one go (ADR 0041). Not read (an I/O
     * error, [ATTEMPTS] times): [CopyUnreadable], nothing kept, so the next call reads it again and nothing is written over it.
     * Read but broken (not JSON, another version, an event, a reservation, an alarm's settings or an occurrence that does not
     * convert or check): empty, and set aside, so the ledger recovers once unlocked and nothing rings from it before then. None
     * of a broken copy is used: an occurrence missing an event could ring again.
     */
    private fun load(): State {
        var unread: IOException? = null
        repeat(ATTEMPTS) {
            val copy = try {
                store.read() ?: return State.of(DirectBootCopy())
            } catch (error: IOException) {
                unread = error
                return@repeat
            } catch (error: Exception) {
                return broken("error" to error.javaClass.simpleName)
            }
            if (copy.version != DirectBootCopy.VERSION) return broken("version" to copy.version)
            return try {
                State.of(copy).also(State::check)
            } catch (error: Exception) {
                broken("error" to error.javaClass.simpleName)
            }
        }
        val error = checkNotNull(unread)
        log.event("DIRECT_BOOT_UNREADABLE", "error" to error.javaClass.simpleName)
        throw CopyUnreadable(error)
    }

    private fun broken(why: Pair<String, Any?>): State {
        log.event("DIRECT_BOOT_UNREADABLE", why, "broken" to true)
        return setAside()
    }

    /** Sets what the store holds aside: an empty copy from now on, the store's once a write takes it. */
    private fun setAside(): State {
        unsynced = try {
            store.quarantine()
            log.event("DIRECT_BOOT_QUARANTINED")
            false
        } catch (error: Exception) {
            // Still there: written over by the next write (it was read, and is broken).
            log.event("DIRECT_BOOT_NOT_QUARANTINED", "error" to error.javaClass.simpleName)
            true
        }
        return State.of(DirectBootCopy())
    }

    /**
     * Applies [change] to the copy, and writes it to the store unless inside a transaction (that writes at its end). A change
     * that changes nothing writes nothing. False: the store did not confirm it ([persist]); the change stands here all the same.
     */
    private fun change(change: State.() -> Boolean): Boolean {
        val s = state()
        if (!s.change()) return true
        if (journaling) s.unmerged = true
        return depth > 0 || persist(s)
    }

    /**
     * Writes [s], the copy here, to the store: up to [ATTEMPTS] times until one is confirmed. False when none was: [unsynced],
     * the store holding [s] or what it held (ADR 0041).
     */
    private fun persist(s: State): Boolean {
        observed.value = s.reservations.values.sortedWith(RESERVATION_ORDER)
        val copy = s.toCopy()
        var failure: Exception? = null
        repeat(ATTEMPTS) {
            try {
                store.write(copy)
                unsynced = false
                return true
            } catch (error: Exception) {
                failure = error
            }
        }
        unsynced = true
        log.event("DIRECT_BOOT_NOT_CONFIRMED", "error" to failure?.javaClass?.simpleName, "attempts" to ATTEMPTS)
        return false
    }

    // ---- What the alarm core reads besides the ledger.

    fun alarm(id: String): CopyAlarm? = state().alarms[id]

    fun alarms(): List<CopyAlarm> = state().alarms.values.toList()

    /** Whether the copy holds what was written before the first unlock and is not merged into the ledger yet. */
    fun unmerged(): Boolean = state().unmerged

    /** The copy as it is. */
    fun snapshot(): DirectBootCopy = state().toCopy()

    /**
     * Replaces the copy with [copy] (written from the ledger by a pass). True once the store holds it: nothing is written when
     * it is the same and the store holds it. Not read, the copy is not written over ([CopyUnreadable]); held for the merge
     * ([awaitsMerge]), neither: false, nothing written.
     */
    fun replace(copy: DirectBootCopy): Boolean {
        check(depth == 0) { "a copy replaced inside a transaction" }
        val s = state()
        if (held(s)) return false
        val next = State.of(copy)
        if (!unsynced && next.toCopy() == s.toCopy()) return true
        state = next
        return persist(next)
    }

    /** Writes the copy again should the store not hold it ([unsynced]): the pass's, before the first unlock. True: it holds it. */
    fun flush(): Boolean {
        check(depth == 0) { "a copy flushed inside a transaction" }
        val s = state ?: return true
        return !unsynced || persist(s)
    }

    /** What was written before the first unlock is in the ledger: the copy stays as it is, not to be merged again. */
    fun merged(): Boolean = change { (unmerged).also { unmerged = false } }

    /** What the copy holds goes into the ledger no more (a merge that keeps failing, ADR 0041): set aside, an empty copy. */
    fun giveUp() {
        check(depth == 0) { "a copy given up inside a transaction" }
        state = setAside()
        observed.value = emptyList()
    }

    /**
     * [entry] and its [reservation] (null: none) as the ledger has them now, with how its alarm rings ([alarm]): put in the
     * copy, in the place of what it held of that occurrence (an answer, a ring started, a timeout). False: not confirmed, or
     * held for the merge ([awaitsMerge]: nothing written).
     */
    fun refresh(entry: LedgerEntry, reservation: Reservation?, alarm: CopyAlarm): Boolean = !held(state()) && change {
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

    // ---- LedgerStore.

    override suspend fun entries(alarmId: String): List<LedgerEntry> =
        state().entries.values.filter { it.alarmId == alarmId }.sortedWith(compareBy({ it.plannedAt }, { it.occurrenceId }))

    override suspend fun entry(occurrenceId: String): LedgerEntry? = state().entries[occurrenceId]

    override suspend fun ensure(occurrenceId: String, alarmId: String, scheduleVersion: Long, plannedAt: Instant, at: Instant, owner: Owner) {
        change {
            if (occurrenceId in entries) return@change false
            entries[occurrenceId] = LedgerEntry(occurrenceId, alarmId, scheduleVersion, plannedAt, false, null, false, emptyList(), owner.person, owner.membershipEpoch)
            true
        }
    }

    override suspend fun cancel(occurrenceId: String, reason: String, at: Instant) {
        change {
            val e = entries[occurrenceId]?.takeIf { !it.cancelled } ?: return@change false
            entries[occurrenceId] = e.copy(cancelled = true, cancelReason = reason)
            true
        }
    }

    override suspend fun finalize(occurrenceId: String, at: Instant) {
        change {
            val e = entries[occurrenceId]?.takeIf { !it.finalized } ?: return@change false
            entries[occurrenceId] = e.copy(finalized = true)
            true
        }
    }

    override suspend fun append(occurrenceId: String, event: MemberEvent) {
        change {
            val e = checkNotNull(entries[occurrenceId]) { "an event of an occurrence the copy does not hold" }
            entries[occurrenceId] = e.copy(events = e.events + event)
            true
        }
    }

    /** As the ledger's; the alarm core never calls it on the copy (its alarms name no owner: nothing is claimed before the unlock). */
    override suspend fun changeOwner(occurrenceId: String, owner: Owner, at: Instant) {
        change {
            val e = checkNotNull(entries[occurrenceId]) { "an owner change of an occurrence the copy does not hold" }
            entries[occurrenceId] = e.copy(
                events = e.events + MemberEvent.OwnerChanged(owner.person, owner.membershipEpoch, at), cancelled = false, cancelReason = null, finalized = false,
            )
            true
        }
    }

    override suspend fun reservations(): List<Reservation> = state().reservations.values.sortedWith(RESERVATION_ORDER)

    override suspend fun reservation(occurrenceId: String): Reservation? = state().reservations[occurrenceId]

    override fun observeReservations(): Flow<List<Reservation>> = observed.asStateFlow()

    override suspend fun putReservation(reservation: Reservation) {
        change { (reservations[reservation.occurrenceId] != reservation).also { if (it) reservations[reservation.occurrenceId] = reservation } }
    }

    override suspend fun dropReservation(occurrenceId: String) {
        change { reservations.remove(occurrenceId) != null }
    }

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

    override suspend fun setSentinelBoot(boot: Int?) {
        change { (sentinelBoot != boot).also { sentinelBoot = boot } }
    }

    /**
     * One transaction: what [block] writes goes to the store at its end, whole ([persist]: the store may not confirm it, and it
     * stands here all the same), or none of it (an exception undoes it here; nothing reached the store).
     */
    override suspend fun <T> transaction(block: suspend () -> T): T {
        val start = if (depth == 0) state().copy() else null
        depth++
        try {
            val result = block()
            if (start != null) {
                val s = state()
                if (unsynced || s.toCopy() != start.toCopy()) persist(s)
            }
            return result
        } catch (error: Throwable) {
            if (start != null) state = start
            throw error
        } finally {
            depth--
        }
    }

    companion object {
        /** How many times a read or a write of the store is tried before it counts as failed. */
        const val ATTEMPTS = 3

        private val RESERVATION_ORDER: Comparator<Reservation> = compareBy({ it.triggerAt }, { it.occurrenceId })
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
