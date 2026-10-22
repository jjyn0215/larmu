package app.larmu.server.service

import app.larmu.server.db.Alarms as AlarmsTable
import app.larmu.server.db.Memberships
import app.larmu.server.db.Participations
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.OccurrencePlanner
import app.larmu.shared.domain.PlannedOccurrence
import kotlinx.datetime.Instant
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greater
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.selectAll
import java.util.UUID

/**
 * One alarm a user can read right now, with that user's own participation: a personal alarm always takes part, a group
 * alarm only if the user opted in during the current membership period ([membershipEpoch]).
 */
class ViewerAlarm(val alarm: AlarmRecord, val optedIn: Boolean, val membershipEpoch: Long?)

/** A planned occurrence of [source]. */
class ViewerOccurrence(val source: ViewerAlarm, val occurrence: PlannedOccurrence)

/**
 * Input of the server-computed schedules (G11 `GET /plan`, S1-c `GET /ring-plan`): the user's personal alarms and the alarms
 * of the groups the user is a current member of. Deleted alarms are left out unless [deletedAfter] is given; then alarms
 * deleted after that instant stay, and the planner stops their occurrences at the deletion (an occurrence that started before
 * it keeps its plan, PRD 6.3).
 */
fun Transaction.viewerAlarms(userId: UUID, deletedAfter: Instant? = null): List<ViewerAlarm> {
    val epochs = Memberships.selectAll().where { (Memberships.userId eq userId) and Memberships.removedAt.isNull() }
        .associate { it[Memberships.groupId] to it[Memberships.membershipEpoch] }
    val alarms = loadAlarms {
        val readable = (AlarmsTable.ownerUserId eq userId) or (AlarmsTable.groupId inList epochs.keys.toList())
        readable and (if (deletedAfter == null) AlarmsTable.deletedAt.isNull() else AlarmsTable.deletedAt.isNull() or (AlarmsTable.deletedAt greater deletedAfter))
    }
    if (alarms.isEmpty()) return emptyList()
    val optedIn = Participations.selectAll().where {
        (Participations.userId eq userId) and (Participations.alarmId inList alarms.map { it.id }) and (Participations.optedIn eq true)
    }.associate { it[Participations.alarmId] to it[Participations.membershipEpoch] }
    return alarms.map { a ->
        when (a.scope) {
            AlarmScope.PERSONAL -> ViewerAlarm(a, optedIn = true, membershipEpoch = null)
            AlarmScope.GROUP -> {
                val epoch = epochs.getValue(a.groupId!!)
                ViewerAlarm(a, optedIn = a.id in optedIn && optedIn[a.id] == epoch, membershipEpoch = epoch)
            }
        }
    }
}

/** Occurrences of [alarms] with `from <= plannedAt < until` from the shared planner, ordered by plannedAt then alarm ID. */
fun viewerOccurrences(alarms: List<ViewerAlarm>, from: Instant, until: Instant): List<ViewerOccurrence> =
    alarms.flatMap { a -> OccurrencePlanner.plan(a.alarm.timeline, from, until).map { ViewerOccurrence(a, it) } }
        .sortedWith(compareBy({ it.occurrence.plannedAt }, { it.occurrence.alarmId }))

/** [items] is everything planned before [until]; [truncated] means [until] was moved back from the requested end. */
class Capped<T>(val items: List<T>, val truncated: Boolean, val until: Instant)

/**
 * Caps [items] (ordered by [plannedAt]) at [max] without splitting one instant, so the kept list stays complete for the
 * narrowed window and `from = until` continues it. An instant that alone holds more than [max] items is kept whole (the
 * window always moves forward).
 */
fun <T> capByInstant(items: List<T>, max: Int, until: Instant, plannedAt: (T) -> Instant): Capped<T> {
    if (items.size <= max) return Capped(items, false, until)
    fun at(i: Int) = plannedAt(items[i])
    var end = max
    while (end > 0 && at(end - 1) == at(max)) end--
    if (end == 0) {
        end = max
        while (end < items.size && at(end) == at(0)) end++
        if (end == items.size) return Capped(items, false, until)
    }
    return Capped(items.subList(0, end), true, at(end))
}

fun capOccurrences(occurrences: List<ViewerOccurrence>, max: Int, until: Instant): Capped<ViewerOccurrence> =
    capByInstant(occurrences, max, until) { it.occurrence.plannedAt }
