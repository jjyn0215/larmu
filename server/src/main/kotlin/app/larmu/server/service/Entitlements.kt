package app.larmu.server.service

import app.larmu.server.db.Memberships
import app.larmu.server.db.Users
import app.larmu.shared.protocol.GroupRole
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import java.util.UUID

/**
 * S1-d (사용자 결정 2026-10-23): usage limits belong to the account's plan (`users.plan`). Everyone is [FREE] until billing
 * exists; [PAID] is a placeholder so a plan change only swaps limits (no payment or subscription logic here).
 */
enum class Plan { FREE, PAID }

/** What one plan allows. Each limit is checked under the owner's user row lock and explained with 422 (PRD 3.2). */
data class Entitlements(
    /** Active alarm devices (FR-004). Never above 5 without re-checking the PRD 6.4 fan-out budget (20 members × 5 devices). */
    val alarmDevices: Int,
    /** Live web sessions: a new web sign-in past this revokes the oldest (`REPLACED_BY_NEW_WEB_SESSION`). */
    val webSessions: Int,
    /** Browsers registered for “이 브라우저에서 울리기” (FR-030); past this 422 RINGER_LIMIT_EXCEEDED. */
    val webRingers: Int,
    val groupsPerUser: Int,
    /** Group-level limits follow the plan of the group's current Owner ([groupEntitlements]). */
    val membersPerGroup: Int,
    val activeAlarmsPerGroup: Int,
    val personalAlarms: Int,
)

/** The limits of every plan: the one place to change a value. Tests pass their own table to [App]. */
class PlanTable(val free: Entitlements = FREE, val paid: Entitlements = PAID) {
    operator fun get(plan: Plan): Entitlements = when (plan) {
        Plan.FREE -> free
        Plan.PAID -> paid
    }

    companion object {
        /** Web sessions and ringing browsers come from one value per plan (사용자 결정 2026-10-23); both are still checked. */
        private const val FREE_WEB_BROWSERS = 1
        val FREE = Entitlements(alarmDevices = 3, webSessions = FREE_WEB_BROWSERS, webRingers = FREE_WEB_BROWSERS, groupsPerUser = 10,
            membersPerGroup = 20, activeAlarmsPerGroup = 50, personalAlarms = 100)

        /** Placeholder only: paid values are undecided and no account is PAID. Alarm devices stay at the verified budget of 5. */
        private const val PAID_WEB_BROWSERS = 3
        val PAID = FREE.copy(alarmDevices = 5, webSessions = PAID_WEB_BROWSERS, webRingers = PAID_WEB_BROWSERS)
    }
}

fun Transaction.userPlan(userId: UUID): Plan = Plan.valueOf(Users.selectAll().where { Users.id eq userId }.single()[Users.plan])

fun Transaction.entitlements(app: App, userId: UUID): Entitlements = app.plans[userPlan(userId)]

/** Members and active alarms of a group are bounded by its current Owner's plan; a group without an Owner by [Plan.FREE]. */
fun Transaction.groupEntitlements(app: App, groupId: UUID): Entitlements {
    val owner = Memberships.selectAll().where {
        (Memberships.groupId eq groupId) and (Memberships.role eq GroupRole.OWNER.name) and Memberships.removedAt.isNull()
    }.singleOrNull()?.get(Memberships.userId)
    return if (owner == null) app.plans[Plan.FREE] else entitlements(app, owner)
}
