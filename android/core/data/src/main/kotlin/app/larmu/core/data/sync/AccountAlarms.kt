package app.larmu.core.data.sync

import androidx.room.withTransaction
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.Owner
import app.larmu.core.data.RingMode
import app.larmu.core.data.account.Session
import app.larmu.core.data.account.SessionStore
import app.larmu.core.data.db.AccountAlarmEntity
import app.larmu.core.data.db.AccountBindingEntity
import app.larmu.core.data.db.AccountDao
import app.larmu.core.data.db.AccountGroupEntity
import app.larmu.core.data.db.AccountParticipationEntity
import app.larmu.core.data.db.AccountScheduleVersionEntity
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.AlarmScope
import app.larmu.core.logic.draft.AlarmContent
import app.larmu.core.logic.plan.AlarmPlan
import app.larmu.core.logic.plan.ScheduleVersion
import app.larmu.core.logic.sound.AlarmSounds
import dagger.Lazy
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * An account alarm as the alarm core rings it on this device (R3-2b, ADR 0045): [plan] from the account ledger's versions
 * (null: deleted — what it started goes on to its end, nothing new), the person's [settings] from their participation,
 * [owner] the person and their membership epoch for the occurrences it makes, [ringableFrom] the bound before which a due
 * occurrence the ledger does not hold is not made (S1-d9: when the alarm reached the server, when the person opted in).
 */
data class AccountRing(
    val id: String,
    val plan: AlarmPlan?,
    val title: String?,
    val settings: AlarmSettings,
    val owner: Owner,
    val ringableFrom: Instant?,
)

/**
 * Which account alarms ring on this device and how (R3-2b, ADR 0045), read from the account ledger — the server's own rule
 * for a device's alarms (server-go `applyStates`: OFF when the device does not receive, its binding is off, or the person
 * does not take part):
 *
 * - Only while signed in with a session that receives alarms ([Session.receiving]) and whose account and device row own the
 *   ledger (another's ledger rings nothing).
 * - A personal alarm of the person; a group alarm the person opted in to in their current membership (the participation's
 *   membership epoch is the group's).
 * - Not when this device's binding is off (another device or the web chose where it rings); no binding: on.
 * - A tombstone rings what it started only (its plan is gone with its versions).
 * - Snooze length and sound from the participation (one this app cannot use: the defaults), rung with sound (the ring mode
 *   per device is not on the server).
 */
@Singleton
class AccountAlarms @Inject constructor(private val database: Lazy<LarmuDatabase>, private val sessions: SessionStore) {
    private val db get() = database.get()
    private val dao: AccountDao get() = db.account()

    /** Every account alarm the alarm core rings now; none when signed out, not receiving, or the ledger is not the session's. */
    suspend fun rings(): List<AccountRing> {
        val session = sessions.session.value?.takeIf { it.receiving } ?: return emptyList()
        return db.withTransaction {
            val sync = dao.sync()
            if (sync == null || sync.userId != session.userId || sync.deviceId != session.deviceId) return@withTransaction emptyList()
            val parts = dao.participations().associateBy { it.alarmId }
            val bindings = dao.bindings().associateBy { it.alarmId }
            val groups = dao.groups().associateBy { it.groupId }
            val versions = dao.allVersions().groupBy { it.alarmId }
            dao.alarms().mapNotNull { ring(session, it, parts[it.alarmId], bindings[it.alarmId], groups, versions[it.alarmId].orEmpty()) }
        }
    }

    /** [alarmId] as [rings] has it; null when it does not ring here. */
    suspend fun ring(alarmId: String): AccountRing? = rings().firstOrNull { it.id == alarmId }

    /**
     * [alarmId]'s plan and owner as the ledger has them whether it rings here or not (the deliveries of an alarm this device
     * does not ring are still recorded): null when the ledger has no versions of it (deleted, or not known).
     */
    internal suspend fun planned(alarmId: String, session: LedgerKey): Pair<AlarmPlan, Owner>? {
        val alarm = dao.alarm(alarmId)?.takeIf { it.deletedAt == null } ?: return null
        val plan = planOf(alarmId, dao.versions(alarmId)) ?: return null
        return plan to ownerOf(session.userId, alarm, dao.participation(alarmId))
    }

    private fun ring(
        session: Session,
        alarm: AccountAlarmEntity,
        part: AccountParticipationEntity?,
        binding: AccountBindingEntity?,
        groups: Map<String, AccountGroupEntity>,
        versions: List<AccountScheduleVersionEntity>,
    ): AccountRing? {
        if (binding != null && binding.deviceId == session.deviceId && !binding.enabled) return null
        if (alarm.deletedAt != null) return AccountRing(alarm.alarmId, plan = null, title = null, settingsOf(part), Owner(session.userId, null), ringableFrom = null)
        val takesPart = when (alarm.scope) {
            AlarmScope.PERSONAL.name -> alarm.ownerUserId == session.userId
            AlarmScope.GROUP.name -> {
                val epoch = alarm.groupId?.let { groups[it]?.membershipEpoch }
                part != null && part.optedIn && epoch != null && part.membershipEpoch == epoch
            }
            else -> false
        }
        if (!takesPart) return null
        val plan = planOf(alarm.alarmId, versions) ?: return null
        val bound = listOfNotNull(alarm.ringableFrom, part?.optedInAt).maxOrNull()?.let(Instant::ofEpochMilli)
        return AccountRing(alarm.alarmId, plan, alarm.title, settingsOf(part), ownerOf(session.userId, alarm, part), bound)
    }

    companion object {
        /** The ledger's versions as a plan; null when there are none or one this app cannot read (an unknown zone). */
        internal fun planOf(alarmId: String, versions: List<AccountScheduleVersionEntity>): AlarmPlan? {
            if (versions.isEmpty()) return null
            return try {
                AlarmPlan(alarmId, versions.map(::versionOf))
            } catch (e: DateTimeException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            }
        }

        private fun versionOf(v: AccountScheduleVersionEntity) = ScheduleVersion(
            version = v.version,
            effectiveAt = Instant.ofEpochMilli(v.effectiveAt),
            localTime = LocalTime.of(v.localMinute / 60, v.localMinute % 60),
            weekdays = AlarmContent.weekdaySet(v.weekdays),
            zone = ZoneId.of(v.zoneId),
            startDate = LocalDate.parse(v.startDate),
            endDate = v.endDate?.let(LocalDate::parse),
            enabled = v.enabled,
        )

        /** The participation's snooze length and sound when this app can use them, else the defaults; rung with sound. */
        internal fun settingsOf(part: AccountParticipationEntity?) = AlarmSettings(
            snoozeMinutes = part?.snoozeMinutes?.takeIf { it in AlarmRules.ALARM_SNOOZE_MINUTES } ?: AlarmRules.DEFAULT_SNOOZE_MINUTES,
            soundId = part?.sound?.takeIf(AlarmSounds::isWellFormed) ?: AlarmSounds.DEFAULT,
            ringMode = RingMode.SOUND,
        )

        /** The person, and for a group alarm their membership epoch in it as the participation tells (a personal alarm: none). */
        internal fun ownerOf(userId: String, alarm: AccountAlarmEntity, part: AccountParticipationEntity?) =
            Owner(userId, if (alarm.scope == AlarmScope.GROUP.name) part?.membershipEpoch else null)
    }
}
