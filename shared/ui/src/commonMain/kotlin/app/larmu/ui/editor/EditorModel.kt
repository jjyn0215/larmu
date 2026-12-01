package app.larmu.ui.editor

import androidx.compose.runtime.Immutable
import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.OccurrencePlanner
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleTimeline
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WallTime
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.domain.Zones
import app.larmu.ui.platform.AlarmEdit
import app.larmu.ui.platform.DeviceSoundChoice
import app.larmu.ui.platform.RingStyle
import kotlin.math.abs
import kotlin.time.Duration.Companion.hours
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.offsetAt
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/**
 * The editor's draft (design `ui.draft`). [startDate] is the saved rule's (null for a new alarm); [enabled] stays as saved
 * (FR-001: editing never switches an alarm on). Plain values, so it saves into the entry's SavedStateHandle.
 */
@Immutable
data class Draft(
    val alarmId: String?,
    val title: String,
    val hour: Int,
    val minute: Int,
    val days: WeekdaySet,
    val zoneId: String,
    val enabled: Boolean = true,
    val startDate: LocalDate? = null,
    val style: RingStyle = RingStyle.SOUND_AND_VIBRATION,
    val snoozeMinutes: Int = 5,
    val sound: String = AlarmSound.DEFAULT,
    val deviceSound: DeviceSoundChoice? = null,
) {
    val time: LocalTime get() = LocalTime(hour, minute)
    val minuteOfDay: Int get() = hour * 60 + minute

    fun withMinuteOfDay(m: Int): Draft = ((m % 1440) + 1440).rem(1440).let { copy(hour = it / 60, minute = it % 60) }

    /**
     * The rule to save at [now]: a one-time alarm rings at its time today, or tomorrow when that has passed (design
     * `nextOcc`); a repeating one starts today at the latest (its own start if earlier, so a saved alarm keeps it). With the
     * time, days and zone as [saved] has them (only the name, sound or snooze edited) the saved rule stays as it is (A3
     * review L2): a one-time alarm that already rang is not armed again, a repeat starting later is not pulled to today.
     */
    fun rule(now: Instant, saved: Draft? = null): ScheduleRule {
        if (startDate != null && saved != null && saved.alarmId == alarmId && saved.time == time && saved.days == days && saved.zoneId == zoneId) {
            return ScheduleRule(time, days, zoneId, startDate, null, enabled)
        }
        val zone = TimeZone.of(zoneId)
        val today = now.toLocalDateTime(zone).date
        val start = if (days.isEmpty) nextDate(time, zone, now) else startDate?.let { minOf(it, today) } ?: today
        return ScheduleRule(time, days, zoneId, start, null, enabled)
    }

    fun edit(now: Instant, defaultTitle: String, saved: Draft? = null): AlarmEdit =
        AlarmEdit(alarmId, title.trim().ifEmpty { defaultTitle }, rule(now, saved), style, snoozeMinutes, sound, deviceSound)

    /** One line per field (SavedStateHandle); the title goes last because it may hold anything. */
    fun encode(): String = listOf(alarmId.orEmpty(), hour, minute, days.bits, zoneId, enabled, startDate?.toString().orEmpty(), style.name, snoozeMinutes,
        sound, deviceSound?.uri.orEmpty(), deviceSound?.title.orEmpty(), deviceSound?.missing ?: false, title).joinToString(SEP)

    companion object {
        /** design `LA.newAlarm`: 07:00 on weekdays in this device's zone, sound with vibration, 5-minute snooze. */
        fun new(zoneId: String) = Draft(null, "", 7, 0, WEEKDAYS, zoneId)

        fun of(edit: AlarmEdit) = Draft(edit.alarmId, edit.title, edit.rule.localTime.hour, edit.rule.localTime.minute, edit.rule.weekdays, edit.rule.zoneId,
            edit.rule.enabled, edit.rule.startDate, edit.style, edit.snoozeMinutes, edit.sound, edit.deviceSound)

        fun decode(text: String): Draft? = runCatching {
            val p = text.split(SEP, limit = 14)
            Draft(p[0].ifEmpty { null }, p[13], p[1].toInt(), p[2].toInt(), WeekdaySet(p[3].toInt()), p[4], p[5].toBooleanStrict(),
                p[6].ifEmpty { null }?.let(LocalDate::parse), RingStyle.valueOf(p[7]), p[8].toInt(), p[9],
                p[10].ifEmpty { null }?.let { DeviceSoundChoice(it, p[11].ifEmpty { null }, p[12].toBooleanStrict()) })
        }.getOrNull()

        private const val SEP = "\u001F"
    }
}

val WEEKDAYS = WeekdaySet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
val WEEKEND = WeekdaySet.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

/** [time] today in [zone] while it is still ahead of [now], else tomorrow. */
fun nextDate(time: LocalTime, zone: TimeZone, now: Instant): LocalDate {
    val today = now.toLocalDateTime(zone).date
    return if (WallTime.toInstant(today.atTime(time), zone) > now) today else today.plus(1, DateTimeUnit.DAY)
}

/** One row of the editor's next-rings preview: a shifted time in a DST gap, or the first of a repeated hour. */
data class PreviewRing(val at: Instant, val kind: Kind) {
    enum class Kind { NORMAL, GAP, OVERLAP }
}

/**
 * The next rings of [rule] after [now] from the shared planner (design `nextOccs`), only to show them: the saved
 * alarm's occurrences are the engine's. A wall time that does not exist rings later (GAP); one that exists twice rings
 * the first time (OVERLAP).
 */
fun previewRings(rule: ScheduleRule, now: Instant, count: Int = 3): List<PreviewRing> {
    val zone = rule.zone
    val timeline = ScheduleTimeline(PREVIEW_ID, listOf(ScheduleVersion(1, now, rule)))
    return OccurrencePlanner.next(timeline, now, count).map { o ->
        val local = o.plannedAt.toLocalDateTime(zone)
        val kind = when {
            local.time != rule.localTime -> PreviewRing.Kind.GAP
            (o.plannedAt + 1.hours).toLocalDateTime(zone) == local -> PreviewRing.Kind.OVERLAP
            else -> PreviewRing.Kind.NORMAL
        }
        PreviewRing(o.plannedAt, kind)
    }
}

private const val PREVIEW_ID = "00000000-0000-4000-8000-000000000000"

/** design `fmt.utcOffset`: UTC+9, UTC−7, UTC+5:30 (a real minus sign). */
fun utcOffsetText(zoneId: String, at: Instant): String {
    val seconds = TimeZone.of(zoneId).offsetAt(at).totalSeconds
    val minutes = abs(seconds) / 60
    val sign = if (seconds >= 0) "+" else "−"
    return "UTC$sign${minutes / 60}" + if (minutes % 60 != 0) ":" + (minutes % 60).toString().padStart(2, '0') else ""
}

/** Whether [zoneId] changes its clock during the year of [at] (January and July offsets differ). */
fun observesDst(zoneId: String, at: Instant): Boolean {
    val zone = TimeZone.of(zoneId)
    val year = at.toLocalDateTime(zone).year
    fun offset(month: Int) = zone.offsetAt(WallTime.toInstant(LocalDate(year, month, 15).atTime(12, 0), zone))
    return offset(1) != offset(7)
}

/**
 * Region zone IDs an alarm may follow (PRD 6.3.8: IANA region IDs, no fixed offsets or legacy aliases), sorted. The
 * shared validator decides; Etc/ and the old SystemV/US-style aliases are left out of the list.
 */
val alarmZoneIds: List<String> by lazy {
    TimeZone.availableZoneIds.filter { id ->
        '/' in id && !id.startsWith("Etc/") && !id.startsWith("SystemV/") && runCatching { Zones.requireIana(id) }.isSuccess
    }.sorted()
}
