package app.larmu.core.data

import androidx.room.withTransaction
import app.larmu.core.data.db.EngineStateEntity
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.db.OccurrenceEntity
import app.larmu.core.data.db.OccurrenceEventEntity
import app.larmu.core.data.db.OccurrenceWithEvents
import app.larmu.core.data.db.ReservationEntity
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.Outcome
import app.larmu.core.logic.ring.GroupEffect
import app.larmu.core.logic.ring.LedgerOccurrence
import app.larmu.core.logic.ring.MemberReducer
import app.larmu.core.logic.ring.OwnState
import app.larmu.core.logic.ring.ReceiverConsent
import dagger.Lazy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** What kind of ring a reservation starts (the trigger re-checks the ledger either way). */
enum class TriggerKind { PLANNED, SNOOZE, LATE, RESUME }

/**
 * Which alarms of an occurrence the record tells of, each with a PendingIntent of its own (PRD 6.3.3, ADR 0035): the exact
 * alarm clock, the inexact alarm (alone: ADR 0016 limited), both, or none ([FAILED]: AlarmManager refused, 예약 실패; the next
 * reconcile asks again).
 */
enum class ReservationApi(val alarmClock: Boolean, val inexact: Boolean) {
    ALARM_CLOCK(true, false),
    INEXACT(false, true),
    BOTH(true, true),
    FAILED(false, false),
    ;

    companion object {
        fun of(alarmClock: Boolean, inexact: Boolean): ReservationApi = entries.first { it.alarmClock == alarmClock && it.inexact == inexact }
    }
}

/** [deliveredAt]: when the trigger reached the receiver (null: not yet, or never told). */
data class Reservation(
    val occurrenceId: String,
    val alarmId: String,
    val kind: TriggerKind,
    val triggerAt: Instant,
    val until: Instant?,
    val api: ReservationApi,
    val bootCount: Int?,
    val registeredAt: Instant,
    val deliveredAt: Instant? = null,
)

/** An event of an occurrence as stored; [MemberEvent.replay] gives it back to a reducer. */
sealed interface MemberEvent {
    val at: Instant

    data class RingStarted(val cycleId: String, override val at: Instant) : MemberEvent
    data class RingTimedOut(val cycleId: String, override val at: Instant) : MemberEvent
    data class RecoveryMissed(override val at: Instant) : MemberEvent
    data class LocalAction(val actionId: String, val type: ActionType, val snoozeMinutes: Int?, override val at: Instant) : MemberEvent
    data class DismissedHere(override val at: Instant) : MemberEvent

    /** The server's confirmed own state of an account occurrence as the alarm core took it (R3-2b); [membershipEpoch] the delivery's. */
    data class ServerState(val eventId: String, val membershipEpoch: Long?, val state: OwnState, override val at: Instant) : MemberEvent

    /**
     * A group effect on the person as the alarm core took it (R3-2b), judged with [consent] — this device's then — so a replay
     * judges it the same whatever the consent is later (an applied effect is never undone, PRD 6.4).
     */
    data class Effect(val eventId: String, val effect: GroupEffect, val consent: ReceiverConsent, override val at: Instant) : MemberEvent

    /** The sender took [effectId] back (REMOTE_EFFECT_REVOKED). */
    data class EffectRevoked(val eventId: String, val effectId: String, override val at: Instant) : MemberEvent

    fun applyTo(member: MemberReducer): Outcome = when (this) {
        is RingStarted -> member.ringStarted(cycleId, at)
        is RingTimedOut -> member.ringTimedOut(cycleId, at)
        is RecoveryMissed -> member.recoveryMissed(at)
        is LocalAction -> member.localAction(actionId, type, at, snoozeMinutes)
        is DismissedHere -> member.dismissedHere(at)
        is ServerState -> member.serverState(eventId, membershipEpoch, state, at)
        is Effect -> member.effect(eventId, effect, consent, at)
        is EffectRevoked -> member.effectRevoked(eventId, effectId, at)
    }
}

/**
 * Whose occurrence a ledger row is, written once with the row: an account alarm's [person] (the user ID) and their
 * [membershipEpoch] in its group then (null: a personal alarm), or [LOCAL] (a local alarm: the fixed local person).
 */
data class Owner(val person: String?, val membershipEpoch: Long?) {
    companion object {
        val LOCAL = Owner(null, null)
    }
}

/** An occurrence in this device's ledger with its events. */
data class LedgerEntry(
    val occurrenceId: String,
    val alarmId: String,
    val scheduleVersion: Long,
    val plannedAt: Instant,
    val cancelled: Boolean,
    val cancelReason: String?,
    val finalized: Boolean,
    val events: List<MemberEvent>,
    /** An account occurrence's person (R3-2b); null: a local alarm's. */
    val person: String? = null,
    /** The person's membership epoch in the alarm's group (R3-2b); null: none. */
    val membershipEpoch: Long? = null,
) {
    val owner: Owner get() = Owner(person, membershipEpoch)

    /** The member state the events make: of [person] (a local alarm: the fixed local person) at [membershipEpoch]. */
    fun member(): MemberReducer? = if (events.isEmpty()) null else memberOrNew()

    /** The member state, a fresh one when nothing happened yet (to judge the next event). */
    fun memberOrNew(): MemberReducer {
        val member = MemberReducer(occurrenceId, person ?: LOCAL_PERSON, plannedAt, membershipEpoch)
        events.forEach { it.applyTo(member) }
        return member
    }

    fun toLedgerOccurrence(): LedgerOccurrence = LedgerOccurrence(scheduleVersion, plannedAt, cancelled, finalized, member())

    companion object {
        /** The person of a local alarm before any account (R3 replaces it with the account's user ID). */
        const val LOCAL_PERSON = "00000000-0000-0000-0000-000000000000"
    }
}

/**
 * The occurrence ledger and the OS reservations (credential-encrypted storage). The alarm core writes; the screens read.
 */
interface LedgerStore {
    suspend fun entries(alarmId: String): List<LedgerEntry>

    suspend fun entry(occurrenceId: String): LedgerEntry?

    /** Writes the occurrence row if it is not there yet (registered or cancelled for the first time), [owner]'s. */
    suspend fun ensure(occurrenceId: String, alarmId: String, scheduleVersion: Long, plannedAt: Instant, at: Instant, owner: Owner = Owner.LOCAL)

    /** A tombstone: this occurrence is never registered again. */
    suspend fun cancel(occurrenceId: String, reason: String, at: Instant)

    suspend fun finalize(occurrenceId: String, at: Instant)

    /** Appends an event the reducer applied (the caller checks that first). */
    suspend fun append(occurrenceId: String, event: MemberEvent)

    suspend fun reservations(): List<Reservation>

    /** The reservation of [occurrenceId]; null: none. */
    suspend fun reservation(occurrenceId: String): Reservation?

    fun observeReservations(): Flow<List<Reservation>>

    suspend fun putReservation(reservation: Reservation)

    suspend fun dropReservation(occurrenceId: String)

    /**
     * Records that the trigger of [occurrenceId]'s reservation for [triggerAt] came (once); false when the reservation is for
     * another moment (it was asked again since that trigger left), there is none, or it was already.
     */
    suspend fun markDelivered(occurrenceId: String, triggerAt: Instant, at: Instant): Boolean

    /**
     * Records the reservation of [occurrenceId] as delivered when its trigger is not after [at] (once): a ring of the occurrence
     * started then, so the ring that reservation was for is the one under way, whatever moment its trigger told (it may have
     * left with the extras of the alarm it replaced). A reservation for a later moment (a snooze asked since) is left as it is.
     */
    suspend fun markDue(occurrenceId: String, at: Instant): Boolean

    /** The boot the alarm core's sentinel job was scheduled in; null when it was not since it was refused, or never. */
    suspend fun sentinelBoot(): Int?

    suspend fun setSentinelBoot(boot: Int?)

    /** Runs [block] in one database transaction. */
    suspend fun <T> transaction(block: suspend () -> T): T
}

@Singleton
class RoomLedgerStore @Inject constructor(private val database: Lazy<LarmuDatabase>) : LedgerStore {
    private val db get() = database.get()
    private val dao get() = db.ledger()

    override suspend fun entries(alarmId: String): List<LedgerEntry> = dao.occurrences(alarmId).map { it.toModel() }

    override suspend fun entry(occurrenceId: String): LedgerEntry? = dao.occurrence(occurrenceId)?.toModel()

    override suspend fun ensure(occurrenceId: String, alarmId: String, scheduleVersion: Long, plannedAt: Instant, at: Instant, owner: Owner) {
        dao.insertOccurrence(
            OccurrenceEntity(
                occurrenceId, alarmId, scheduleVersion, plannedAt.toEpochMilli(), updatedAt = at.toEpochMilli(),
                person = owner.person, membershipEpoch = owner.membershipEpoch,
            ),
        )
    }

    override suspend fun cancel(occurrenceId: String, reason: String, at: Instant) {
        dao.cancel(occurrenceId, reason, at.toEpochMilli())
    }

    override suspend fun finalize(occurrenceId: String, at: Instant) {
        dao.finalize(occurrenceId, at.toEpochMilli())
    }

    override suspend fun append(occurrenceId: String, event: MemberEvent) {
        dao.insertEvent(event.toEntity(occurrenceId))
    }

    override suspend fun reservations(): List<Reservation> = dao.reservations().map { it.toModel() }

    override suspend fun reservation(occurrenceId: String): Reservation? = dao.reservation(occurrenceId)?.toModel()

    override fun observeReservations(): Flow<List<Reservation>> = flow { emitAll(dao.observeReservations()) }.map { rows -> rows.map { it.toModel() } }

    override suspend fun putReservation(reservation: Reservation) {
        dao.upsertReservation(reservation.toEntity())
    }

    override suspend fun dropReservation(occurrenceId: String) {
        dao.deleteReservation(occurrenceId)
    }

    override suspend fun markDelivered(occurrenceId: String, triggerAt: Instant, at: Instant): Boolean =
        dao.markDelivered(occurrenceId, triggerAt.toEpochMilli(), at.toEpochMilli()) > 0

    override suspend fun markDue(occurrenceId: String, at: Instant): Boolean = dao.markDue(occurrenceId, at.toEpochMilli()) > 0

    override suspend fun sentinelBoot(): Int? = dao.state(SENTINEL_BOOT)?.toInt()

    override suspend fun setSentinelBoot(boot: Int?) {
        dao.putState(EngineStateEntity(SENTINEL_BOOT, boot?.toLong()))
    }

    override suspend fun <T> transaction(block: suspend () -> T): T = db.withTransaction { block() }

    private companion object {
        const val SENTINEL_BOOT = "sentinel_boot"
    }
}

private fun OccurrenceWithEvents.toModel() = LedgerEntry(
    occurrenceId = occurrence.occurrenceId,
    alarmId = occurrence.alarmId,
    scheduleVersion = occurrence.scheduleVersion,
    plannedAt = Instant.ofEpochMilli(occurrence.plannedAt),
    cancelled = occurrence.cancelled,
    cancelReason = occurrence.cancelReason,
    finalized = occurrence.finalized,
    events = events.sortedBy { it.seq }.map { it.toModel() },
    person = occurrence.person,
    membershipEpoch = occurrence.membershipEpoch,
)

private fun OccurrenceEventEntity.toModel(): MemberEvent {
    val at = Instant.ofEpochMilli(at)
    return when (type) {
        "RING_STARTED" -> MemberEvent.RingStarted(checkNotNull(cycleId), at)
        "RING_TIMED_OUT" -> MemberEvent.RingTimedOut(checkNotNull(cycleId), at)
        "RECOVERY_MISSED" -> MemberEvent.RecoveryMissed(at)
        "LOCAL_ACTION" -> MemberEvent.LocalAction(checkNotNull(actionId), ActionType.valueOf(checkNotNull(actionType)), snoozeMinutes, at)
        "DISMISSED_HERE" -> MemberEvent.DismissedHere(at)
        else -> MemberEventPayloads.decode(type, payload, at) ?: error("unknown occurrence event $type")
    }
}

private fun MemberEvent.toEntity(occurrenceId: String): OccurrenceEventEntity {
    val ms = at.toEpochMilli()
    return when (this) {
        is MemberEvent.RingStarted -> OccurrenceEventEntity(occurrenceId = occurrenceId, type = "RING_STARTED", at = ms, cycleId = cycleId)
        is MemberEvent.RingTimedOut -> OccurrenceEventEntity(occurrenceId = occurrenceId, type = "RING_TIMED_OUT", at = ms, cycleId = cycleId)
        is MemberEvent.RecoveryMissed -> OccurrenceEventEntity(occurrenceId = occurrenceId, type = "RECOVERY_MISSED", at = ms)
        is MemberEvent.LocalAction -> OccurrenceEventEntity(
            occurrenceId = occurrenceId, type = "LOCAL_ACTION", at = ms, actionId = actionId, actionType = type.name, snoozeMinutes = snoozeMinutes,
        )
        is MemberEvent.DismissedHere -> OccurrenceEventEntity(occurrenceId = occurrenceId, type = "DISMISSED_HERE", at = ms)
        is MemberEvent.ServerState, is MemberEvent.Effect, is MemberEvent.EffectRevoked ->
            OccurrenceEventEntity(occurrenceId = occurrenceId, type = checkNotNull(MemberEventPayloads.typeOf(this)), at = ms, payload = MemberEventPayloads.encode(this))
    }
}

private fun ReservationEntity.toModel() = Reservation(
    occurrenceId = occurrenceId,
    alarmId = alarmId,
    kind = TriggerKind.valueOf(kind),
    triggerAt = Instant.ofEpochMilli(triggerAt),
    until = until?.let(Instant::ofEpochMilli),
    api = ReservationApi.valueOf(api),
    bootCount = bootCount,
    registeredAt = Instant.ofEpochMilli(registeredAt),
    deliveredAt = deliveredAt?.let(Instant::ofEpochMilli),
)

private fun Reservation.toEntity() = ReservationEntity(
    occurrenceId = occurrenceId,
    alarmId = alarmId,
    kind = kind.name,
    triggerAt = triggerAt.toEpochMilli(),
    until = until?.toEpochMilli(),
    api = api.name,
    bootCount = bootCount,
    registeredAt = registeredAt.toEpochMilli(),
    deliveredAt = deliveredAt?.toEpochMilli(),
)
