package app.larmu.engine

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.CompactOccurrence
import app.larmu.shared.domain.CompactPhase
import app.larmu.shared.domain.MemberEvent
import app.larmu.shared.domain.PlannedOccurrence
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Device-protected (DE) minimum (PRD 6.3.7): time, occurrence ID, ringing mode and explicit cancels, plus a
 * write-ahead journal of this device's own execution events. No title, account, token or consent is stored here.
 * The CE ledger stays the authority; this file only lets the device ring and record actions before first unlock.
 */
interface DirectBootStore {
    fun load(): DeSnapshot
    fun save(snapshot: DeSnapshot)
}

@Serializable
data class DeSnapshot(
    val version: Int = 1,
    val entries: List<DeEntry> = emptyList(),
    val cancelled: List<DeCancel> = emptyList(),
    val journal: List<DeEvent> = emptyList(),
    /** Same-boot snooze countdowns recorded at the snooze action (PRD 6.3.9). */
    val snoozeClocks: List<DeSnoozeClock> = emptyList(),
) {
    fun isCancelled(occurrenceId: String) = cancelled.any { it.occurrenceId == occurrenceId }
    fun entry(occurrenceId: String) = entries.firstOrNull { it.occurrenceId == occurrenceId }
    fun journalFor(occurrenceId: String) = journal.filter { it.occurrenceId == occurrenceId }

    companion object {
        val CODEC = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}

/** One open occurrence: the shared [CompactOccurrence] plus how this device rings it. */
@Serializable
data class DeEntry(
    val occurrenceId: String,
    val alarmId: String,
    val scheduleVersion: Long,
    val plannedAtMs: Long,
    val localDate: String,
    val phase: CompactPhase,
    val snoozeUntilMs: Long? = null,
    val snoozeLearnedAtMs: Long? = null,
    val cycleId: String? = null,
    val ringAtMs: Long? = null,
    val totalSnoozes: Int = 0,
    val mode: RingingMode,
    val snoozeMinutes: Int,
    /** The participation's sound (sound-plan 4); absent in a copy written before it (the default then). */
    val sound: String? = null,
    /** The alarm has a sound of this phone's own: before unlock it cannot be opened, so the fallback rings. No URI or title here. */
    val deviceSound: Boolean = false,
) {
    /** What rings from this copy (no CE, so never the phone's own sound). */
    fun ringSound(): String = if (deviceSound) AlarmSound.FALLBACK else sound ?: AlarmSound.DEFAULT

    fun compact() = CompactOccurrence(
        PlannedOccurrence(occurrenceId, alarmId, scheduleVersion, ms(plannedAtMs), LocalDate.parse(localDate)),
        phase, snoozeUntilMs?.let(::ms), snoozeLearnedAtMs?.let(::ms), cycleId, ringAtMs?.let(::ms), totalSnoozes,
    )

    companion object {
        fun of(c: CompactOccurrence, mode: RingingMode, snoozeMinutes: Int, sound: String = AlarmSound.DEFAULT, deviceSound: Boolean = false) = DeEntry(
            c.occurrence.id, c.occurrence.alarmId, c.occurrence.scheduleVersion, c.occurrence.plannedAt.toEpochMilliseconds(),
            c.occurrence.localDate.toString(), c.phase, c.snoozeUntil?.toEpochMilliseconds(), c.snoozeLearnedAt?.toEpochMilliseconds(),
            c.ringCycleId, c.ringAt?.toEpochMilliseconds(), c.totalSnoozes, mode, snoozeMinutes, sound, deviceSound,
        )
    }
}

/** Monotonic countdown of one own snooze: due at [elapsedDueMs] (elapsedRealtime) in boot [boot]; [untilMs] is its UTC value. */
@Serializable
data class DeSnoozeClock(val occurrenceId: String, val untilMs: Long, val boot: Int, val elapsedDueMs: Long)

/** Explicit local cancel written before the CE commit; dropped once [untilMs] (occurrence expiry) passes. */
@Serializable
data class DeCancel(val occurrenceId: String, val untilMs: Long)

enum class DeEventKind { RING_STARTED, RING_TIMED_OUT, RECOVERY_MISSED, LOCAL_ACTION, DISMISSED_HERE }

/** Journal row = one shared [MemberEvent]; [key] makes merging into CE idempotent. */
@Serializable
data class DeEvent(
    val key: String,
    val occurrenceId: String,
    val kind: DeEventKind,
    val atMs: Long,
    val cycleId: String? = null,
    val actionId: String? = null,
    val actionType: ActionType? = null,
    val scope: ActionScope? = null,
    val snoozeMinutes: Int? = null,
    /** A group action's send held until then (PRD 4·6.4 개정 10); kept so a merge after a crash holds it the same. */
    val sendAtMs: Long? = null,
) {
    fun toMemberEvent(): MemberEvent = when (kind) {
        DeEventKind.RING_STARTED -> MemberEvent.RingStarted(cycleId!!, ms(atMs))
        DeEventKind.RING_TIMED_OUT -> MemberEvent.RingTimedOut(cycleId!!, ms(atMs))
        DeEventKind.RECOVERY_MISSED -> MemberEvent.RecoveryMissed(ms(atMs))
        DeEventKind.LOCAL_ACTION -> MemberEvent.LocalAction(actionId!!, actionType!!, scope ?: ActionScope.SELF_DEVICES, ms(atMs), snoozeMinutes)
        DeEventKind.DISMISSED_HERE -> MemberEvent.DismissedHere(ms(atMs))
    }

    companion object {
        fun of(occurrenceId: String, event: MemberEvent, sendAt: Instant? = null): DeEvent = when (event) {
            is MemberEvent.RingStarted -> DeEvent("ring:${event.cycleId}", occurrenceId, DeEventKind.RING_STARTED, event.at.toEpochMilliseconds(), cycleId = event.cycleId)
            is MemberEvent.RingTimedOut -> DeEvent("timeout:${event.cycleId}", occurrenceId, DeEventKind.RING_TIMED_OUT, event.at.toEpochMilliseconds(), cycleId = event.cycleId)
            is MemberEvent.RecoveryMissed -> DeEvent("missed:$occurrenceId", occurrenceId, DeEventKind.RECOVERY_MISSED, event.at.toEpochMilliseconds())
            is MemberEvent.LocalAction -> DeEvent("action:${event.actionId}", occurrenceId, DeEventKind.LOCAL_ACTION, event.at.toEpochMilliseconds(),
                actionId = event.actionId, actionType = event.type, scope = event.scope, snoozeMinutes = event.snoozeMinutes,
                sendAtMs = sendAt?.toEpochMilliseconds())
            is MemberEvent.DismissedHere -> DeEvent("here:$occurrenceId", occurrenceId, DeEventKind.DISMISSED_HERE, event.at.toEpochMilliseconds())
            else -> throw IllegalArgumentException("only this device's own execution events are journaled in DE")
        }
    }
}

private fun ms(value: Long) = Instant.fromEpochMilliseconds(value)
