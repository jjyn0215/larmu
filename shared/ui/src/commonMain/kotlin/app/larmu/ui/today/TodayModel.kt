package app.larmu.ui.today

import app.larmu.ui.platform.AlarmItem
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/** 오늘 filter (design `today.filter`). */
enum class AlarmFilter { ALL, PERSONAL, GROUP }

/** The hero: the soonest ring on this device among all alarms (design `nextArmed`); null when none will ring. */
internal fun heroOf(items: List<AlarmItem>): AlarmItem? = items.filter { it.next != null }.minByOrNull { it.next!!.at }

/** The list: alarms that will ring first, soonest first; the rest by time of day (design sort: armed, then next ring). */
internal fun listed(items: List<AlarmItem>, filter: AlarmFilter): List<AlarmItem> = items
    .filter { filter == AlarmFilter.ALL || (filter == AlarmFilter.GROUP) == (it.group != null) }
    .sortedWith(compareBy<AlarmItem>({ it.next == null }, { it.next?.at }, { it.time }, { it.id }))

/** A clock change in [zoneId] within [days] of [now] (design `LA.dstChange`: hourly scan); [deltaMinutes] < 0 = DST ends. */
internal data class DstChange(val at: Instant, val deltaMinutes: Int)

internal fun dstChange(zoneId: String, now: Instant, days: Int = 14): DstChange? {
    val zone = runCatching { TimeZone.of(zoneId) }.getOrNull() ?: return null
    var previous = zone.offsetAt(now).totalSeconds
    var at = now + 1.hours
    val until = now + days.days
    while (at <= until) {
        val offset = zone.offsetAt(at).totalSeconds
        if (offset != previous) return DstChange(at, (offset - previous) / 60)
        previous = offset
        at += 1.hours
    }
    return null
}
