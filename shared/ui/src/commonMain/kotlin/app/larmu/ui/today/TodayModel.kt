package app.larmu.ui.today

import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.GroupSummary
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

/**
 * What deleting an alarm from 오늘 is (2026-12-02 decision, the editor's rules): a personal one is deleted here at once and can be
 * undone; a group one only by its Owners and Admins ([app.larmu.ui.platform.GroupSummary.canEditSchedule], not archived), for every
 * member, online, after a confirmation and with no undo (design `deleteAlarm`, `offline.groupDelete`); a member who may not delete
 * it cannot select or swipe it — leaving stays the card's switch.
 */
enum class DeleteKind { PERSONAL, GROUP, NONE }

internal fun deleteKind(item: AlarmItem, groups: List<GroupSummary>?): DeleteKind = when {
    item.group == null -> DeleteKind.PERSONAL
    groups.orEmpty().any { it.id == item.group.id && it.canEditSchedule } -> DeleteKind.GROUP
    else -> DeleteKind.NONE
}

/**
 * Deleting [ids] at once (a selection, one swipe): the ones that cannot be deleted are left out. Personal and group alarms
 * together (2026-12-02): any group alarm makes the whole deletion ask first and go online, and then none of it is undone — one
 * dialog for all, never an undo that would bring back only part of what was deleted.
 */
internal class DeletePlan(val personal: List<String>, val group: List<String>) {
    val isEmpty: Boolean get() = personal.isEmpty() && group.isEmpty()
    val asks: Boolean get() = group.isNotEmpty()
    val size: Int get() = personal.size + group.size
}

internal fun deletePlan(ids: Collection<String>, items: List<AlarmItem>, groups: List<GroupSummary>?): DeletePlan {
    val byId = items.associateBy { it.id }
    val kinds = ids.distinct().mapNotNull { id -> byId[id]?.let { id to deleteKind(it, groups) } }
    return DeletePlan(kinds.filter { it.second == DeleteKind.PERSONAL }.map { it.first }, kinds.filter { it.second == DeleteKind.GROUP }.map { it.first })
}
