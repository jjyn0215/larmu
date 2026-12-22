package app.larmu.core.data

import androidx.room.withTransaction
import app.larmu.core.data.db.AlarmEntity
import app.larmu.core.data.db.AlarmWithVersions
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.db.ScheduleVersionEntity
import app.larmu.core.logic.draft.AlarmContent
import app.larmu.core.logic.plan.ScheduleVersion
import app.larmu.core.logic.sync.AlarmEdits
import app.larmu.core.logic.sync.AlarmRule
import app.larmu.core.logic.sync.EditResult
import app.larmu.core.logic.sync.EditableAlarm
import dagger.Lazy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The local alarms (FR-001): create, edit, switch, delete. Every rule change is a new schedule version effective from the
 * moment it was saved (`AlarmEdits`), so occurrences already started or answered keep theirs (PRD 6.3.6). The alarm core
 * reconciles the OS reservations after each change; this class only stores.
 */
interface AlarmRepository {
    /** The alarms not deleted, oldest first. */
    fun observeAlarms(): Flow<List<LocalAlarm>>

    fun observeAlarm(id: String): Flow<LocalAlarm?>

    suspend fun alarm(id: String): LocalAlarm?

    /** Every alarm, tombstones included (the reconcile needs to cancel what a deleted alarm had registered). */
    suspend fun allForReconcile(): List<LocalAlarm>

    /** A new alarm, on, in [zone] (the device's zone at creation; it stays fixed, PRD 6.3.8). */
    suspend fun create(draft: AlarmDraft, zone: ZoneId, at: Instant): LocalAlarm

    /**
     * The editor's save. The on/off switch is not the editor's: an alarm stays off when edited off (FR-001), and a spent one-time
     * alarm is saved off. A one-time alarm takes the next date of its time.
     */
    suspend fun update(id: String, baseRevision: Long, draft: AlarmDraft, at: Instant): EditOutcome

    /** The on/off switch. Switching on a spent one-time alarm moves it to the next date of its time, so on means it rings. */
    suspend fun setEnabled(id: String, enabled: Boolean, at: Instant): EditOutcome

    suspend fun delete(id: String, baseRevision: Long, at: Instant): EditOutcome
}

@Singleton
class RoomAlarmRepository @Inject constructor(
    // Lazy: the database lives in credential-encrypted storage and the graph is also built before the first unlock (ADR 0034).
    private val database: Lazy<LarmuDatabase>,
) : AlarmRepository {
    private val db get() = database.get()

    // flow {}: the database is reached when collected, not when the flow is made.
    override fun observeAlarms(): Flow<List<LocalAlarm>> =
        flow { emitAll(db.alarms().observeLive()) }.map { rows -> rows.map { it.toModel() } }

    override fun observeAlarm(id: String): Flow<LocalAlarm?> = flow { emitAll(db.alarms().observe(id)) }.map { it?.toModel() }

    override suspend fun alarm(id: String): LocalAlarm? = db.alarms().get(id)?.toModel()

    override suspend fun allForReconcile(): List<LocalAlarm> = db.alarms().all().map { it.toModel() }

    override suspend fun create(draft: AlarmDraft, zone: ZoneId, at: Instant): LocalAlarm {
        val at = at.millis()
        val id = UUID.randomUUID().toString()
        val startDate = if (draft.weekdays.isEmpty()) OneTimeDates.next(draft.localTime, zone, at) else WallClockDates.today(zone, at)
        val version = ScheduleVersion(1, at, draft.localTime, draft.weekdays, zone, startDate, endDate = null, enabled = true)
        val alarm = LocalAlarm(id, draft.title, revision = 1, versions = listOf(version), settings = draft.settings, createdAt = at)
        db.withTransaction {
            db.alarms().insert(alarm.toEntity(updatedAt = at))
            db.alarms().insertVersion(version.toEntity(id))
        }
        return alarm
    }

    override suspend fun update(id: String, baseRevision: Long, draft: AlarmDraft, at: Instant): EditOutcome = db.withTransaction {
        val at = at.millis()
        val current = db.alarms().get(id)?.toModel() ?: return@withTransaction EditOutcome.NotFound
        val zone = current.current.zone
        val today = WallClockDates.today(zone, at)
        val rule = AlarmRule(
            localTime = draft.localTime,
            weekdays = draft.weekdays,
            zone = zone,
            startDate = when {
                draft.weekdays.isEmpty() -> OneTimeDates.next(draft.localTime, zone, at)
                // A repeating rule keeps its start while it is not in the future; a one-time alarm made repeating starts today.
                current.current.oneTime || current.current.startDate > today -> today
                else -> current.current.startDate
            },
            endDate = if (draft.weekdays.isEmpty()) null else current.current.endDate,
            enabled = current.current.enabled && !current.spent(at),
        )
        write(current, baseRevision, draft.title, rule, draft.settings, at)
    }

    override suspend fun setEnabled(id: String, enabled: Boolean, at: Instant): EditOutcome = db.withTransaction {
        val at = at.millis()
        val current = db.alarms().get(id)?.toModel() ?: return@withTransaction EditOutcome.NotFound
        if (current.deletedAt != null) return@withTransaction EditOutcome.Gone
        val before = current.rule
        val rule = when {
            enabled && current.current.oneTime && (current.spent(at) || !before.enabled) ->
                before.copy(enabled = true, startDate = nextOneTimeDate(current, at))
            else -> before.copy(enabled = enabled)
        }
        if (rule == before) return@withTransaction EditOutcome.Saved(current, newScheduleVersion = false)
        write(current, current.revision, current.title, rule, current.settings, at)
    }

    override suspend fun delete(id: String, baseRevision: Long, at: Instant): EditOutcome = db.withTransaction {
        val at = at.millis()
        val current = db.alarms().get(id)?.toModel() ?: return@withTransaction EditOutcome.NotFound
        when (val result = AlarmEdits.delete(current.editable(), baseRevision, at)) {
            is EditResult.Accepted -> {
                val saved = current.copy(revision = result.alarm.revision, deletedAt = result.alarm.deletedAt)
                check(db.alarms().update(id, baseRevision, saved.revision, saved.title, at.toEpochMilli(), at.toEpochMilli(),
                    saved.settings.snoozeMinutes, saved.settings.soundId, saved.settings.ringMode.name) == 1)
                EditOutcome.Saved(saved, newScheduleVersion = false)
            }
            is EditResult.Conflict -> EditOutcome.Conflict(result.currentRevision)
            EditResult.Gone -> EditOutcome.Gone
        }
    }

    /** The one-time rule's own date while its time is still ahead, else the next date of that wall time. */
    private fun nextOneTimeDate(alarm: LocalAlarm, at: Instant): LocalDate {
        val v = alarm.current
        val own = app.larmu.core.logic.time.WallClock.toInstant(v.startDate, v.localTime, v.zone)
        return if (own > at) v.startDate else OneTimeDates.next(v.localTime, v.zone, at)
    }

    private suspend fun write(current: LocalAlarm, baseRevision: Long, title: String, rule: AlarmRule, settings: AlarmSettings, at: Instant): EditOutcome {
        require(AlarmContent(title, rule.localTime, AlarmContent.weekdayBits(rule.weekdays), rule.zone.id, rule.startDate, rule.endDate, rule.enabled).isValidRule) {
            "not a valid rule"
        }
        return when (val result = AlarmEdits.edit(current.editable(), baseRevision, title, rule, at)) {
            is EditResult.Accepted -> {
                val versions = if (result.newScheduleVersion) current.versions + result.alarm.version else current.versions
                val saved = current.copy(title = title, revision = result.alarm.revision, versions = versions, settings = settings)
                val rows = db.alarms().update(current.id, baseRevision, saved.revision, title, at.toEpochMilli(), null,
                    settings.snoozeMinutes, settings.soundId, settings.ringMode.name)
                if (rows != 1) return EditOutcome.Conflict(current.revision)
                if (result.newScheduleVersion) db.alarms().insertVersion(result.alarm.version.toEntity(current.id))
                EditOutcome.Saved(saved, result.newScheduleVersion)
            }
            is EditResult.Conflict -> EditOutcome.Conflict(result.currentRevision)
            EditResult.Gone -> EditOutcome.Gone
        }
    }
}

/** Moments are stored in milliseconds; an edit takes the stored moment so the version read back is the one written. */
private fun Instant.millis(): Instant = truncatedTo(ChronoUnit.MILLIS)

internal object WallClockDates {
    fun today(zone: ZoneId, at: Instant): LocalDate = app.larmu.core.logic.time.WallClock.local(at, zone).toLocalDate()
}

private fun LocalAlarm.editable() = EditableAlarm(revision, title, current, deletedAt)

internal fun AlarmWithVersions.toModel(): LocalAlarm = LocalAlarm(
    id = alarm.id,
    title = alarm.title,
    revision = alarm.revision,
    versions = versions.sortedBy { it.version }.map { it.toModel() },
    settings = AlarmSettings(alarm.snoozeMinutes, alarm.soundId, RingMode.valueOf(alarm.ringingMode)),
    createdAt = Instant.ofEpochMilli(alarm.createdAt),
    deletedAt = alarm.deletedAt?.let(Instant::ofEpochMilli),
)

private fun ScheduleVersionEntity.toModel() = ScheduleVersion(
    version = version,
    effectiveAt = Instant.ofEpochMilli(effectiveAt),
    localTime = LocalTime.ofSecondOfDay(localMinute * 60L),
    weekdays = AlarmContent.weekdaySet(weekdays),
    zone = ZoneId.of(zoneId),
    startDate = LocalDate.parse(startDate),
    endDate = endDate?.let(LocalDate::parse),
    enabled = enabled,
)

private fun ScheduleVersion.toEntity(alarmId: String) = ScheduleVersionEntity(
    alarmId = alarmId,
    version = version,
    effectiveAt = effectiveAt.toEpochMilli(),
    localMinute = localTime.hour * 60 + localTime.minute,
    weekdays = AlarmContent.weekdayBits(weekdays),
    zoneId = zone.id,
    startDate = startDate.toString(),
    endDate = endDate?.toString(),
    enabled = enabled,
)

private fun LocalAlarm.toEntity(updatedAt: Instant) = AlarmEntity(
    id = id,
    title = title,
    revision = revision,
    createdAt = createdAt.toEpochMilli(),
    updatedAt = updatedAt.toEpochMilli(),
    deletedAt = deletedAt?.toEpochMilli(),
    snoozeMinutes = settings.snoozeMinutes,
    soundId = settings.soundId,
    ringingMode = settings.ringMode.name,
)
