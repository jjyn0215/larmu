package app.larmu.server.service

import app.larmu.server.db.AlarmVersions
import app.larmu.server.db.Alarms as AlarmsTable
import app.larmu.server.db.Bindings
import app.larmu.server.db.Devices
import app.larmu.server.db.Effects
import app.larmu.server.db.Gates
import app.larmu.server.db.Groups as GroupsTable
import app.larmu.server.db.Imports
import app.larmu.server.db.MemberStates
import app.larmu.server.db.Memberships
import app.larmu.server.db.Occurrences
import app.larmu.server.db.Participations
import app.larmu.server.db.Users
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.uuid
import app.larmu.server.db.instant
import app.larmu.server.db.intOrNull
import app.larmu.server.db.jdbc
import app.larmu.server.http.badRequest
import app.larmu.server.http.conflict
import app.larmu.server.http.forbidden
import app.larmu.server.http.gone
import app.larmu.server.http.notFound
import app.larmu.server.http.policy
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmEditor
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.ConsentPolicy
import app.larmu.shared.domain.EditResult
import app.larmu.shared.domain.EffectRecord
import app.larmu.shared.domain.MemberOccurrence
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.OccurrencePlanner
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.PlannedOccurrence
import app.larmu.shared.domain.ResponseVisibility
import app.larmu.shared.domain.RingingContract
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.Uuids
import app.larmu.shared.domain.Zones
import app.larmu.shared.protocol.AlarmCreate
import app.larmu.shared.protocol.AlarmDeviceList
import app.larmu.shared.protocol.AlarmDto
import app.larmu.shared.protocol.AlarmList
import app.larmu.shared.protocol.AlarmPlanProjection
import app.larmu.shared.protocol.AlarmUpdate
import app.larmu.shared.protocol.BindingDto
import app.larmu.shared.protocol.BindingUpdate
import app.larmu.shared.protocol.ConsentChanged
import app.larmu.shared.protocol.GroupOccurrenceDto
import app.larmu.shared.protocol.GroupOccurrencesPage
import app.larmu.shared.protocol.GroupRole
import app.larmu.shared.protocol.HistoryEffectDto
import app.larmu.shared.protocol.HistoryItem
import app.larmu.shared.protocol.HistoryPage
import app.larmu.shared.protocol.HourCycle
import app.larmu.shared.protocol.ImportRequest
import app.larmu.shared.protocol.ImportMapping
import app.larmu.shared.protocol.ImportResult
import app.larmu.shared.protocol.MemberStatusView
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.OwnStateDto
import app.larmu.shared.protocol.ParticipationChanged
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ParticipationUpdate
import app.larmu.shared.protocol.PlanOccurrenceDto
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.RemoteEffectRevoked
import app.larmu.shared.protocol.RevokeType
import app.larmu.shared.protocol.RingPlanItem
import app.larmu.shared.protocol.RingPlanRemoteStop
import app.larmu.shared.protocol.RingPlanResponse
import app.larmu.shared.protocol.SchedulePlanResponse
import app.larmu.shared.protocol.TodayResponse
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toJavaInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.plus
import kotlinx.datetime.DateTimeUnit
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greater
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.time.ZoneId
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.Locale
import java.util.UUID
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Viewer-side rendering only; identity/UTC always come from shared planning (PRD 4 글로벌 형식, 7.1 AlarmPlanProjection). */
object Labels {
    /**
     * [uiLanguage]'s words (month, weekday, day period) in [formatLocale]'s region and formats — the web's rule
     * (`intlLocale(lang, formatLocale)`, ko + en-US → ko-US). Without a UI language, or an unusable one, [formatLocale] alone.
     */
    fun label(at: Instant, zoneId: String, formatLocale: String, hourCycle: HourCycle, uiLanguage: String? = null): String {
        val locale = locale(uiLanguage, formatLocale)
        val zoned = at.toJavaInstant().atZone(ZoneId.of(zoneId))
        val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(zoned)
        val weekday = DateTimeFormatter.ofPattern("EEE", locale).format(zoned)
        val time = DateTimeFormatter.ofPattern(timePattern(locale, hourCycle), locale).format(zoned)
        return "$date ($weekday) $time"
    }

    fun locale(uiLanguage: String?, formatLocale: String): Locale {
        val format = Locale.forLanguageTag(formatLocale)
        val ui = uiLanguage?.let { Locale.forLanguageTag(it) }?.takeIf { it.language.isNotEmpty() } ?: return format
        return runCatching { Locale.Builder().setLocale(ui).setRegion(format.country).build() }.getOrDefault(format)
    }

    /** A locale tag a client may send (2..35 characters, BCP 47 shape, a language): else 400 INVALID_LOCALE. */
    fun requireLocale(tag: String) {
        if (tag.length !in 2..35 || !Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*").matches(tag)) badRequest("INVALID_LOCALE")
        if (Locale.forLanguageTag(tag).language.isEmpty()) badRequest("INVALID_LOCALE")
    }

    /** Languages whose 12-hour time puts the day period first (CLDR `hm`: ko a h:mm, ja aK:mm, zh ah:mm). */
    private val PERIOD_FIRST = setOf("ko", "ja", "zh")
    private val HOUR = Regex("H+|h+|k+|K+")

    /**
     * The time part (docs/i18n-plan.md 1.2, the server's one display string): H23 is `HH:mm` everywhere. H12 keeps where the
     * locale's own short time pattern puts the day period (ko `a h:mm`, en `h:mm a`); a locale whose short pattern is 24-hour
     * (ja, zh-CN, de, fr, en-GB…) gets the period first in [PERIOD_FIRST] languages and after the time elsewhere.
     */
    fun timePattern(locale: Locale, hourCycle: HourCycle): String {
        if (hourCycle == HourCycle.H23) return "HH:mm"
        val short = DateTimeFormatterBuilder.getLocalizedDateTimePattern(null, FormatStyle.SHORT, IsoChronology.INSTANCE, locale)
        if ('a' in short) return HOUR.replace(short, "h")
        return if (locale.language in PERIOD_FIRST) "ah:mm" else "h:mm a"
    }
}

/** [uiLanguage]: the account's, for the words of the labels (Labels.label). */
class ViewPrefs(val zoneId: String, val formatLocale: String, val hourCycle: HourCycle, val uiLanguage: String? = null)

class Alarms(private val app: App) {
    private val clock get() = app.clock

    // ------------------------------------------------------------------ access (PRD 8 인가 / IDOR)

    /** Readable by the personal owner or a current group member; otherwise 404 (existence hidden). */
    fun Transaction.requireReadable(p: Principal, alarmId: UUID, forUpdate: Boolean = false): Pair<AlarmRecord, MembershipRow?> {
        val alarm = loadAlarm(alarmId, forUpdate) ?: notFound()
        return when (alarm.scope) {
            AlarmScope.PERSONAL -> if (alarm.ownerUserId == p.userId) alarm to null else notFound()
            AlarmScope.GROUP -> alarm to (activeMembership(alarm.groupId!!, p.userId) ?: notFound())
        }
    }

    /** Personal: owner. Group: Owner/Admin of a non-archived group (Member → 403, FR-006). */
    fun Transaction.requireWritable(p: Principal, alarmId: UUID): Pair<AlarmRecord, MembershipRow?> {
        val (alarm, m) = requireReadable(p, alarmId, forUpdate = true)
        if (m != null) {
            if (m.role == GroupRole.MEMBER) forbidden("ROLE_REQUIRED")
            // A group deleted meanwhile (PRD rev 13) is 404, as its alarm is.
            val group = GroupsTable.selectAll().where { GroupsTable.id eq m.groupId }.singleOrNull() ?: notFound()
            if (group[GroupsTable.archivedAt] != null) policy("GROUP_ARCHIVED")
        }
        if (alarm.deletedAt != null) gone("ALARM_DELETED")
        return alarm to m
    }

    /** Live view of one alarm for [p]; [editors] (D5 names) is computed for this alarm unless a page passes it in. */
    fun Transaction.dto(alarm: AlarmRecord, p: Principal, m: MembershipRow?, editors: Map<UUID, String> = editorNames(listOf(alarm))): AlarmDto = AlarmDto(
        alarm.liveDefinitionDto(editors),
        loadParticipation(alarm.id, p.userId)?.let { ParticipationDto.from(it) },
        canEdit = alarm.deletedAt == null && (alarm.scope == AlarmScope.PERSONAL || m?.role != GroupRole.MEMBER),
        membershipEpoch = m?.epoch,
    )

    private fun Transaction.insertAlarm(id: UUID, def: AlarmDefinition, createdBy: UUID, now: Instant) {
        AlarmsTable.insert {
            it[AlarmsTable.id] = id; it[scope] = def.scope.name; it[ownerUserId] = def.ownerUserId?.let(UUID::fromString)
            it[groupId] = def.groupId?.let(UUID::fromString); it[title] = def.title; it[revision] = def.revision
            it[scheduleVersion] = def.scheduleVersion; it[effectiveAt] = def.effectiveAt; it[AlarmsTable.createdBy] = createdBy
            it[updatedBy] = createdBy; it[createdAt] = now; it[updatedAt] = now
        }
        insertVersion(id, def.schedule)
    }

    private fun Transaction.insertVersion(id: UUID, v: ScheduleVersion) {
        AlarmVersions.insert {
            it[alarmId] = id; it[version] = v.version; it[effectiveAt] = v.effectiveAt; it[localTime] = hhmm(v.rule.localTime)
            it[weekdays] = v.rule.weekdays.bits; it[zoneId] = v.rule.zoneId; it[startDate] = v.rule.startDate; it[endDate] = v.rule.endDate
            it[enabled] = v.rule.enabled
        }
    }

    private fun Transaction.personalCount(userId: UUID) =
        AlarmsTable.selectAll().where { (AlarmsTable.ownerUserId eq userId) and AlarmsTable.deletedAt.isNull() }.count()

    private fun ownerParticipation(alarmId: UUID, userId: UUID) = Participation(alarmId.toString(), userId.toString(), optedIn = true, revision = 1, membershipEpoch = null)

    // ------------------------------------------------------------------ alarm writes (FR-007, PRD 6.3 effectiveAt)

    fun Transaction.create(p: Principal, req: AlarmCreate, requestId: String): AlarmDto {
        val now = clock.now()
        val id = UUID.randomUUID()
        val schedule = ScheduleVersion(1, now, req.schedule.toRule())
        val m: MembershipRow?
        val def = when (req.scope) {
            AlarmScope.PERSONAL -> {
                if (req.groupId != null) badRequest("PERSONAL_ALARM_HAS_NO_GROUP")
                Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
                if (personalCount(p.userId) >= entitlements(app, p.userId).personalAlarms) policy("ALARM_LIMIT_EXCEEDED")
                m = null
                AlarmDefinition(id.toString(), AlarmScope.PERSONAL, p.userId.toString(), null, req.title, 1, schedule)
            }
            AlarmScope.GROUP -> {
                val groupId = req.groupId?.let { runCatching { UUID.fromString(Uuids.requireCanonical(it, "groupId")) }.getOrNull() } ?: badRequest("GROUP_REQUIRED")
                val membership = activeMembership(groupId, p.userId) ?: notFound()
                if (membership.role == GroupRole.MEMBER) forbidden("ROLE_REQUIRED")
                // Deleted while this waited for its row (PRD rev 13): 404, as for anyone no longer in it.
                val group = GroupsTable.selectAll().where { GroupsTable.id eq groupId }.forUpdate().singleOrNull() ?: notFound()
                if (group[GroupsTable.archivedAt] != null) policy("GROUP_ARCHIVED")
                val active = AlarmsTable.selectAll().where { (AlarmsTable.groupId eq groupId) and AlarmsTable.deletedAt.isNull() }.count()
                if (active >= groupEntitlements(app, groupId).activeAlarmsPerGroup) policy("GROUP_ALARM_LIMIT_EXCEEDED")
                m = membership
                AlarmDefinition(id.toString(), AlarmScope.GROUP, null, groupId.toString(), req.title, 1, schedule)
            }
        }
        insertAlarm(id, def, p.userId, now)
        // Personal alarms belong to their owner (SELF only); group alarms start opted-out for everyone, creator included (PRD 3.1 참여).
        if (def.scope == AlarmScope.PERSONAL) saveParticipation(ownerParticipation(id, p.userId), now, consentChanged = false)
        val alarm = loadAlarm(id)!!
        emitAlarmChanged(app, alarm, excludeDevice = p.deviceId)
        audit(app, requestId, "ALARM_CREATE", p.userId, "alarm", id.toString(), def.scope.name)
        return dto(alarm, p, m)
    }

    fun Transaction.update(p: Principal, alarmId: UUID, req: AlarmUpdate, requestId: String): AlarmDto {
        val (alarm, m) = requireWritable(p, alarmId)
        val now = clock.now()
        when (val r = AlarmEditor.edit(alarm.definition, req.baseRevision, req.title, req.schedule.toRule(), now)) {
            // G2: the 409 carries the caller's view of the latest alarm (3-way comparison and draft rejection without a refetch).
            is EditResult.Conflict -> conflict("REVISION_CONFLICT", r.currentRevision, latestAlarm = dto(alarm, p, m))
            EditResult.Gone -> gone("ALARM_DELETED")
            is EditResult.Accepted -> {
                AlarmsTable.update({ AlarmsTable.id eq alarmId }) {
                    it[title] = r.definition.title; it[revision] = r.definition.revision; it[scheduleVersion] = r.definition.scheduleVersion
                    it[effectiveAt] = r.definition.effectiveAt; it[updatedAt] = now; it[updatedBy] = p.userId
                }
                if (r.newScheduleVersion) insertVersion(alarmId, r.definition.schedule)
            }
        }
        val updated = loadAlarm(alarmId)!!
        emitAlarmChanged(app, updated, excludeDevice = p.deviceId)
        audit(app, requestId, "ALARM_UPDATE", p.userId, "alarm", alarmId.toString(), "OK")
        return dto(updated, p, m)
    }

    fun Transaction.delete(p: Principal, alarmId: UUID, baseRevision: Long, requestId: String): AlarmDto {
        val (alarm, m) = requireWritable(p, alarmId)
        val now = clock.now()
        when (val r = AlarmEditor.delete(alarm.definition, baseRevision, now)) {
            is EditResult.Conflict -> conflict("REVISION_CONFLICT", r.currentRevision, latestAlarm = dto(alarm, p, m))
            EditResult.Gone -> gone("ALARM_DELETED")
            is EditResult.Accepted -> AlarmsTable.update({ AlarmsTable.id eq alarmId }) {
                it[revision] = r.definition.revision; it[deletedAt] = now; it[updatedAt] = now; it[updatedBy] = p.userId
            }
        }
        val deleted = loadAlarm(alarmId)!!
        emitAlarmChanged(app, deleted, excludeDevice = p.deviceId)
        audit(app, requestId, "ALARM_DELETE", p.userId, "alarm", alarmId.toString(), "OK")
        return dto(deleted, p, m)
    }

    fun Transaction.get(p: Principal, alarmId: UUID): AlarmDto {
        val (alarm, m) = requireReadable(p, alarmId)
        return dto(alarm, p, m)
    }

    /** Personal alarms plus alarms of current groups, ordered by ID with an opaque cursor (page 50, max 100). */
    fun Transaction.list(p: Principal, cursor: UUID?, limit: Int): AlarmList {
        val memberships = Memberships.selectAll().where { (Memberships.userId eq p.userId) and Memberships.removedAt.isNull() }.associate { it[Memberships.groupId] to MembershipRow(it) }
        val groups = memberships.keys.toList()
        val alarms = loadAlarms {
            val owned = (AlarmsTable.ownerUserId eq p.userId) or (AlarmsTable.groupId inList groups)
            val alive = owned and AlarmsTable.deletedAt.isNull()
            if (cursor != null) alive and (AlarmsTable.id greater cursor) else alive
        }.sortedBy { it.id.toString() } // PostgreSQL orders UUIDs bytewise = lowercase hex order (java.util.UUID.compareTo is signed)
        val page = alarms.take(limit)
        val editors = editorNames(page)
        return AlarmList(page.map { dto(it, p, it.groupId?.let(memberships::get), editors) }, if (alarms.size > limit) page.last().id.toString() else null)
    }

    /** POST /imports: (user, importId, localAlarmId) idempotent; the local UUID is kept when free so occurrence IDs don't change. */
    fun Transaction.import(p: Principal, req: ImportRequest, requestId: String): ImportResult {
        val importId = runCatching { UUID.fromString(Uuids.requireCanonical(req.importId, "importId")) }.getOrNull() ?: badRequest("INVALID_IMPORT_ID")
        Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
        val personalLimit = entitlements(app, p.userId).personalAlarms
        if (req.alarms.size !in 1..personalLimit) badRequest("INVALID_IMPORT")
        val now = clock.now()
        val mappings = req.alarms.map { item ->
            if (item.localAlarmId.length !in 1..64) badRequest("INVALID_LOCAL_ALARM_ID")
            val existing = Imports.selectAll().where { (Imports.userId eq p.userId) and (Imports.importId eq importId) and (Imports.localAlarmId eq item.localAlarmId) }.singleOrNull()
            if (existing != null) {
                val a = loadAlarm(existing[Imports.alarmId])!!
                return@map ImportMapping(item.localAlarmId, a.id.toString(), a.revision)
            }
            if (personalCount(p.userId) >= personalLimit) policy("ALARM_LIMIT_EXCEEDED")
            val local = runCatching { UUID.fromString(Uuids.requireCanonical(item.localAlarmId)) }.getOrNull()
            val id = local?.takeIf { loadAlarm(it) == null } ?: UUID.randomUUID()
            if (item.scheduleVersion < 1) badRequest("INVALID_SCHEDULE_VERSION")
            if (item.snoozeMinutes != null && item.snoozeMinutes !in Participation.SNOOZE_MINUTES) badRequest("INVALID_SNOOZE_MINUTES")
            if (item.sound != null && !AlarmSound.isKnown(item.sound!!)) badRequest("INVALID_SOUND")
            val schedule = ScheduleVersion(item.scheduleVersion, minOf(item.effectiveAt, now), item.schedule.toRule())
            val def = AlarmDefinition(id.toString(), AlarmScope.PERSONAL, p.userId.toString(), null, item.title, 1, schedule)
            insertAlarm(id, def, p.userId, now)
            // PRD rev 11: the snooze length and sound chosen on the device before sign-in become the owner's participation.
            val owner = ownerParticipation(id, p.userId)
            saveParticipation(owner.copy(snoozeMinutes = item.snoozeMinutes ?: owner.snoozeMinutes, sound = item.sound ?: owner.sound), now, consentChanged = false)
            Imports.insert { it[userId] = p.userId; it[Imports.importId] = importId; it[localAlarmId] = item.localAlarmId; it[alarmId] = id; it[createdAt] = now }
            emitAlarmChanged(app, loadAlarm(id)!!, excludeDevice = p.deviceId)
            ImportMapping(item.localAlarmId, id.toString(), 1)
        }
        audit(app, requestId, "IMPORT", p.userId, null, null, "${mappings.size}")
        return ImportResult(importId.toString(), mappings)
    }

    // ------------------------------------------------------------------ participation / consent (PRD 3.1, 6.4, FR-008/010/011/025)

    private fun Transaction.currentParticipation(alarm: AlarmRecord, userId: UUID, m: MembershipRow?): Participation {
        val stored = loadParticipation(alarm.id, userId, forUpdate = true)
        return when {
            stored == null && alarm.scope == AlarmScope.PERSONAL -> ownerParticipation(alarm.id, userId)
            stored == null -> Participation(alarm.id.toString(), userId.toString(), optedIn = false, revision = 0, membershipEpoch = m!!.epoch)
            // A new membership period starts from the (already revoked, opted-out) row with the new epoch.
            m != null && stored.membershipEpoch != m.epoch -> stored.copy(membershipEpoch = m.epoch, optedIn = false, optedInAt = null)
            else -> stored
        }
    }

    fun Transaction.setParticipation(p: Principal, alarmId: UUID, req: ParticipationUpdate, requestId: String): ParticipationDto {
        val (alarm, m) = requireReadable(p, alarmId, forUpdate = true)
        if (alarm.deletedAt != null) gone("ALARM_DELETED")
        val base = currentParticipation(alarm, p.userId, m)
        // G2: the server value travels with the 409 so a rejected re-consent adopts it at once (P8 ReconsentCas.adopt).
        if (req.baseRevision != base.revision) conflict("REVISION_CONFLICT", base.revision, participation = ParticipationDto.from(base))
        // Remote consent exists only while participating: an opted-out row counts as consent OFF (also rows written before this
        // rule), so opting in again never revives an older consent (S1-a review, 동의 기본 꺼짐).
        val effective = if (base.optedIn) base else ConsentPolicy.revoke(base, ActionType.entries.toSet()).copy(revision = base.revision)
        if (p.platform == Platform.WEB && req.optedIn) {
            // D9: the web may opt in/out and narrow or revoke, but never grant remote consent or widen a scope to the group.
            val grants = (req.allowRemoteDismiss && !effective.allowRemoteDismiss) || (req.allowRemoteSnooze && !effective.allowRemoteSnooze)
            val widens = (req.dismissScope == ActionScope.CONSENTED_GROUP && effective.dismissScope != ActionScope.CONSENTED_GROUP) ||
                (req.snoozeScope == ActionScope.CONSENTED_GROUP && effective.snoozeScope != ActionScope.CONSENTED_GROUP)
            if (grants || widens) forbidden("WEB_GRANT_NOT_SUPPORTED")
        }
        if (alarm.scope == AlarmScope.PERSONAL) {
            if (!req.optedIn) policy("PERSONAL_ALWAYS_PARTICIPATES")
            if (req.allowRemoteDismiss || req.allowRemoteSnooze) policy("PERSONAL_SELF_ONLY")
        }
        if (req.snoozeMinutes !in Participation.SNOOZE_MINUTES) badRequest("INVALID_SNOOZE_MINUTES")
        // An absent sound (an older client) keeps the one there; a new one must be a sound this server knows (sound-plan 5).
        if (req.sound != null && !AlarmSound.isKnown(req.sound!!)) badRequest("INVALID_SOUND")
        var next = effective
        if (!req.optedIn) {
            // Opting out is fail-safe: whatever consent/scope the request echoes, both remote consents end (new epochs, SELF).
            next = ConsentPolicy.revoke(effective, ActionType.entries.toSet())
        } else for (type in ActionType.entries) {
            val want = if (type == ActionType.DISMISS) req.allowRemoteDismiss else req.allowRemoteSnooze
            if (want && !next.allows(type) && !req.consentConfirmed) policy("CONSENT_CONFIRMATION_REQUIRED")
            next = ConsentPolicy.setAllow(next, type, want)
            val scope = if (type == ActionType.DISMISS) req.dismissScope else req.snoozeScope
            next = when (val r = ConsentPolicy.setScope(next, type, scope, alarm.scope)) {
                is ConsentPolicy.Result.Ok -> r.participation
                is ConsentPolicy.Result.Rejected -> policy(r.code)
            }
        }
        next = next.copy(optedIn = req.optedIn, snoozeMinutes = req.snoozeMinutes, sound = req.sound ?: base.sound, revision = base.revision)
        if (next == base && loadParticipation(alarm.id, p.userId) != null) return ParticipationDto.from(base)
        val now = clock.now()
        // S1-d9: a group alarm's opt-in time starts at an opt-in (also the first of a new membership period), stays while taking
        // part, and is cleared by an opt-out. Personal alarms always take part: no time.
        val optedInAt = when {
            !next.optedIn || alarm.scope != AlarmScope.GROUP -> null
            base.optedIn -> base.optedInAt
            else -> now
        }
        next = next.copy(revision = base.revision + 1, optedInAt = optedInAt)
        val consentChanged = next.allowRemoteDismiss != base.allowRemoteDismiss || next.allowRemoteSnooze != base.allowRemoteSnooze
        saveParticipation(next, now, consentChanged)
        val revoked = ActionType.entries.filter { base.allows(it) && !next.allows(it) || (base.optedIn && !next.optedIn) }.toSet()
        if (revoked.isNotEmpty()) revokePendingEffects(app, alarm.id, p.userId, revoked, alarm.groupId, m?.epoch)
        revoked.filter { base.allows(it) && !next.allows(it) }.forEach { journal(app, "CONSENT_REVOKED", p.userId, alarm.id.toString(), it.name, next.consentEpoch(it)) }
        // Opt-in/out changes who appears in the group's occurrence view (review m-5).
        if (alarm.groupId != null && next.optedIn != base.optedIn) notifyGroup(alarm.groupId!!)
        val onlyConsent = next.optedIn == base.optedIn && next.snoozeMinutes == base.snoozeMinutes && next.sound == base.sound
        val dto = ParticipationDto.from(next)
        emit(app, p.userId, EventSpec(if (onlyConsent) MessageType.CONSENT_CHANGED else MessageType.PARTICIPATION_CHANGED, alarm.id, next.revision,
            if (onlyConsent) ConsentChanged(dto) else ParticipationChanged(dto), groupId = alarm.groupId, membershipEpoch = m?.epoch))
        if (consentChanged) audit(app, requestId, "CONSENT_CHANGE", p.userId, "alarm", alarm.id.toString(),
            "D=${next.allowRemoteDismiss},S=${next.allowRemoteSnooze}")
        return dto
    }

    /** Fail-safe revocation: no baseRevision, idempotent, pending effects cancelled in the same commit (PRD 6.4, FR-025). */
    fun Transaction.revokeConsent(p: Principal, alarmId: UUID, type: RevokeType, requestId: String): ParticipationDto {
        val (alarm, m) = requireReadable(p, alarmId, forUpdate = true)
        val types = when (type) { RevokeType.DISMISS -> setOf(ActionType.DISMISS); RevokeType.SNOOZE -> setOf(ActionType.SNOOZE); RevokeType.BOTH -> ActionType.entries.toSet() }
        val base = currentParticipation(alarm, p.userId, m)
        val next = ConsentPolicy.revoke(base, types)
        val now = clock.now()
        if (next != base) {
            saveParticipation(next, now, consentChanged = true)
            types.filter { base.allows(it) }.forEach { journal(app, "CONSENT_REVOKED", p.userId, alarm.id.toString(), it.name, next.consentEpoch(it)) }
            emit(app, p.userId, EventSpec(MessageType.CONSENT_CHANGED, alarm.id, next.revision, ConsentChanged(ParticipationDto.from(next)),
                groupId = alarm.groupId, membershipEpoch = m?.epoch))
        }
        revokePendingEffects(app, alarm.id, p.userId, types, alarm.groupId, m?.epoch)
        audit(app, requestId, "CONSENT_REVOKE", p.userId, "alarm", alarm.id.toString(), type.name)
        return ParticipationDto.from(next)
    }

    fun Transaction.setBinding(p: Principal, deviceId: UUID, alarmId: UUID, req: BindingUpdate): BindingDto {
        val device = Devices.selectAll().where { (Devices.id eq deviceId) and (Devices.userId eq p.userId) and Devices.revokedAt.isNull() }
            .forUpdate().singleOrNull() ?: notFound()
        if (device[Devices.platform] == Platform.WEB.name) policy("WEB_CANNOT_RECEIVE_ALARMS")
        val (alarm, m) = requireReadable(p, alarmId)
        if (alarm.deletedAt != null) gone("ALARM_DELETED")
        val participation = currentParticipation(alarm, p.userId, m)
        if (req.enabled && !participation.optedIn) policy("PARTICIPATION_REQUIRED")
        val current = Bindings.selectAll().where { (Bindings.deviceId eq deviceId) and (Bindings.alarmId eq alarmId) }.forUpdate().singleOrNull()
        val revision = current?.get(Bindings.revision) ?: 0
        if (req.baseRevision != revision) conflict("REVISION_CONFLICT", revision)
        val now = clock.now()
        if (current?.get(Bindings.enabled) == req.enabled) return BindingDto(deviceId.toString(), alarmId.toString(), req.enabled, revision)
        if (current == null) Bindings.insert { it[Bindings.deviceId] = deviceId; it[Bindings.alarmId] = alarmId; it[enabled] = req.enabled; it[Bindings.revision] = 1; it[updatedAt] = now }
        else Bindings.update({ (Bindings.deviceId eq deviceId) and (Bindings.alarmId eq alarmId) }) { it[enabled] = req.enabled; it[Bindings.revision] = revision + 1; it[updatedAt] = now }
        val binding = BindingDto(deviceId.toString(), alarmId.toString(), req.enabled, revision + 1)
        // The participation aggregate moves forward so the change is never discarded as a duplicate (review M-4); the binding itself
        // is projected only to its own device and pushed only there.
        val bumped = participation.copy(revision = participation.revision + 1)
        saveParticipation(bumped, now, consentChanged = false)
        emit(app, p.userId, EventSpec(MessageType.PARTICIPATION_CHANGED, alarm.id, bumped.revision,
            ParticipationChanged(ParticipationDto.from(bumped), binding), groupId = alarm.groupId, membershipEpoch = m?.epoch,
            push = PushRoute.ONLY_DEVICE, onlyDevice = deviceId))
        notifyUserDevices(p.userId)
        return binding
    }

    /** G1: GET /alarms/{id}/devices — the caller's own alarm-capable devices only (read for any reader of the alarm, web included). */
    fun Transaction.alarmDevices(p: Principal, alarmId: UUID): AlarmDeviceList {
        val (alarm, _) = requireReadable(p, alarmId)
        val devices = alarmCapableDevices(app, p.userId)
        val states = applyStates(p.userId, listOf(alarm), devices)
        return AlarmDeviceList(alarm.id.toString(), alarm.revision, devices.map { d ->
            states.getValue(d[Devices.id] to alarm.id).copy(current = d[Devices.id] == p.deviceId)
        })
    }

    // ------------------------------------------------------------------ projections (Web never computes, PRD 4/6.5)

    /** The viewer's rendering: query values over the account's ([uiLanguage]: the words of the labels, i18n S1). */
    fun Transaction.prefs(p: Principal, zone: String?, locale: String?, hourCycle: String?, uiLanguage: String? = null): ViewPrefs {
        val user = Users.selectAll().where { Users.id eq p.userId }.single()
        val z = zone ?: user[Users.displayZoneId]
        Zones.requireIana(z)
        val l = locale ?: user[Users.formatLocale]
        Labels.requireLocale(l)
        val h = hourCycle?.let { runCatching { HourCycle.valueOf(it.uppercase()) }.getOrNull() ?: badRequest("INVALID_HOUR_CYCLE") } ?: HourCycle.valueOf(user[Users.hourCycle])
        uiLanguage?.let { Labels.requireLocale(it) }
        return ViewPrefs(z, l, h, uiLanguage ?: user[Users.uiLanguage])
    }

    fun occurrenceDto(o: PlannedOccurrence, prefs: ViewPrefs, title: String?, scope: AlarmScope?) = PlanOccurrenceDto(
        o.id, o.alarmId, o.scheduleVersion, o.plannedAt, o.localDate,
        o.plannedAt.toLocalDateTime(TimeZone.of(prefs.zoneId)).date, Labels.label(o.plannedAt, prefs.zoneId, prefs.formatLocale, prefs.hourCycle, prefs.uiLanguage), title, scope,
    )

    fun Transaction.plan(p: Principal, alarmId: UUID, from: Instant?, until: Instant?, prefs: ViewPrefs): AlarmPlanProjection {
        val (alarm, _) = requireReadable(p, alarmId)
        val now = clock.now()
        val start = from ?: now
        val end = until ?: (start + 7.days)
        if (end < start || end - start > Limits.PLAN_MAX_DAYS.days) badRequest("PLAN_WINDOW_TOO_LARGE")
        val occurrences = OccurrencePlanner.plan(alarm.timeline, start, end)
        return AlarmPlanProjection(alarm.id.toString(), alarm.current.version, OccurrenceId.PLAN_ALGORITHM_VERSION, prefs.zoneId, prefs.formatLocale,
            prefs.hourCycle, occurrences.map { occurrenceDto(it, prefs, null, null) }, now)
    }

    /**
     * G11 GET /plan: every occurrence of the alarms the caller can read (own personal + current groups, opted in or not) in
     * [from, until) (default now → 7 days, at most [Limits.PLAN_MAX_DAYS]), each with the caller's own [PlanOccurrenceDto.optedIn].
     * Computed by the shared planner through [viewerOccurrences], the same function S1-c's ring-plan uses. At most
     * [Limits.PLAN_MAX_ITEMS] items: past the cap `to` is moved back to where the list is complete and `truncated` is set
     * ([capOccurrences]).
     */
    fun Transaction.schedulePlan(p: Principal, from: Instant?, until: Instant?, prefs: ViewPrefs): SchedulePlanResponse {
        val now = clock.now()
        val start = from ?: now
        val end = until ?: (start + 7.days)
        if (end < start || end - start > Limits.PLAN_MAX_DAYS.days) badRequest("PLAN_WINDOW_TOO_LARGE")
        val capped = capOccurrences(viewerOccurrences(viewerAlarms(p.userId), start, end), Limits.PLAN_MAX_ITEMS, end)
        val items = capped.items.map { v ->
            occurrenceDto(v.occurrence, prefs, v.source.alarm.definition.title, v.source.alarm.scope).copy(optedIn = v.source.optedIn)
        }
        return SchedulePlanResponse(prefs.zoneId, prefs.formatLocale, prefs.hourCycle, start, capped.until, items, now, capped.truncated)
    }

    /**
     * S1-c GET /ring-plan (C1, FR-030): occurrences of the alarms the caller takes part in — own personal alarms and group
     * alarms opted in during the current membership — in [from, until) (default now-60분 … now+48시간, at most
     * [Limits.RING_PLAN_MAX_DAYS]), nearest first, capped at [Limits.RING_PLAN_MAX_ITEMS]. An alarm deleted after an
     * occurrence started keeps that occurrence until it expires (PRD 6.4). Same planning as G11 (`viewerAlarms` +
     * `viewerOccurrences`); each item carries the caller's own state and [remoteStops], nothing about other members.
     */
    fun Transaction.ringPlan(p: Principal, from: Instant?, until: Instant?, prefs: ViewPrefs): RingPlanResponse {
        val now = clock.now()
        val start = from ?: (now - OCCURRENCE_WINDOW)
        val end = until ?: (now + 48.hours)
        if (end < start || end - start > Limits.RING_PLAN_MAX_DAYS.days) badRequest("PLAN_WINDOW_TOO_LARGE")
        val cursor = Users.selectAll().where { Users.id eq p.userId }.single()[Users.eventSeq]
        val alarms = viewerAlarms(p.userId, deletedAfter = start).filter { it.optedIn }
        val parts = if (alarms.isEmpty()) emptyMap() else Participations.selectAll().where {
            (Participations.userId eq p.userId) and (Participations.alarmId inList alarms.map { it.alarm.id })
        }.associate { it[Participations.alarmId] to it.toParticipation() }
        val capped = capOccurrences(ringableOccurrences(p, viewerOccurrences(alarms, start, end), parts, now), Limits.RING_PLAN_MAX_ITEMS, end)
        val ids = capped.items.map { UUID.fromString(it.occurrence.id) }
        val own = if (ids.isEmpty()) emptyMap() else MemberStates.selectAll().where { (MemberStates.userId eq p.userId) and (MemberStates.occurrenceId inList ids) }
            .associateBy { it[MemberStates.occurrenceId] }
        val gates = if (ids.isEmpty()) emptyMap() else Gates.selectAll().where { (Gates.userId eq p.userId) and (Gates.occurrenceId inList ids) }
            .associateBy { it[Gates.occurrenceId] }
        val stops = remoteStops(p.userId, ids, parts, now)
        val items = capped.items.map { v ->
            val o = v.occurrence; val a = v.source.alarm; val id = UUID.fromString(o.id)
            val part = parts[a.id] ?: ownerParticipation(a.id, p.userId)
            val state = own[id]?.toOwnState(0) ?: OwnState()
            RingPlanItem(o.id, o.alarmId, o.scheduleVersion, o.plannedAt, o.expiresAt, o.plannedAt + RingingContract.LATE_RING_WINDOW, a.definition.title,
                a.scope, a.groupId?.toString(), Labels.label(o.plannedAt, prefs.zoneId, prefs.formatLocale, prefs.hourCycle, prefs.uiLanguage), state.kind, state.snoozeUntil,
                gates[id]?.get(Gates.snoozeCount) ?: 0, gates[id]?.get(Gates.remoteSnoozeCount) ?: 0, state.revision, part.snoozeMinutes,
                part.dismissScope, part.snoozeScope, stops[id], sound = part.sound)
        }
        return RingPlanResponse(p.userId.toString(), now, now, cursor, start, capped.until, capped.truncated, items)
    }

    /**
     * S1-d9: [occurrences] the caller may ring ([RingingContract.ringable]), before the cap so a left-out one never takes a place of
     * the 200. The bound per alarm is the latest of: the alarm came to the server (an import), the caller's opt-in of a group alarm,
     * and — for a browser — its ringing registration (FR-030 late ring is for a tab that was registered and slept; turning ringing
     * off and on is a new registration). A past occurrence under the bound stays only if the caller's own state records it (a
     * device's dismiss or snooze; not the NONE rows a group command's fan-out writes). Member states are read only for those.
     */
    private fun Transaction.ringableOccurrences(p: Principal, occurrences: List<ViewerOccurrence>, parts: Map<UUID, Participation>, now: Instant): List<ViewerOccurrence> {
        val ringer = if (p.kind != SessionKind.WEB) null else Devices.selectAll().where { Devices.id eq p.deviceId }.single()[Devices.ringerEnabledAt]
        fun bound(v: ViewerOccurrence) = RingingContract.boundOf(v.source.alarm.ringableFrom, parts[v.source.alarm.id]?.optedInAt, ringer)
        val doubtful = occurrences.filter { v -> !RingingContract.ringable(v.occurrence.plannedAt, now, bound(v), recorded = false) }
        if (doubtful.isEmpty()) return occurrences
        val recorded = MemberStates.selectAll().where {
            (MemberStates.userId eq p.userId) and (MemberStates.occurrenceId inList doubtful.map { UUID.fromString(it.occurrence.id) }) and
                (MemberStates.ownKind neq OwnKind.NONE.name)
        }.map { it[MemberStates.occurrenceId].toString() }.toSet()
        val left = doubtful.filter { it.occurrence.id !in recorded }.map { it.occurrence.id }.toSet()
        return occurrences.filter { it.occurrence.id !in left }
    }

    /**
     * W-D1 `remoteStopped`: group commands to [userId] that the server holds valid right now — not revoked (PENDING/APPLIED),
     * inside their TTL (the same rule as the snapshot's [validEffects], PRD 6.4/7.3 제어 TTL), sent under the caller's current
     * consent epoch of that action and current membership period. Dismiss wins; among snoozes the latest `until`. The web
     * keeps what it already applied (its own ledger); a command first seen after its TTL is stale, as on Android.
     */
    private fun Transaction.remoteStops(userId: UUID, occurrences: List<UUID>, parts: Map<UUID, Participation>, now: Instant): Map<UUID, RingPlanRemoteStop> {
        if (occurrences.isEmpty()) return emptyMap()
        return Effects.selectAll().where {
            (Effects.targetUserId eq userId) and (Effects.occurrenceId inList occurrences) and (Effects.status inList listOf("PENDING", "APPLIED")) and
                (Effects.expiresAt greater now)
        }.filter { row ->
            val part = parts[row[Effects.alarmId]] ?: return@filter false
            val type = ActionType.valueOf(row[Effects.type])
            part.optedIn && part.allows(type) && part.consentEpoch(type) == row[Effects.targetConsentEpoch] && part.membershipEpoch == row[Effects.membershipEpoch]
        }.groupBy { it[Effects.occurrenceId] }.mapValues { (_, rows) ->
            if (rows.any { it[Effects.type] == ActionType.DISMISS.name }) RingPlanRemoteStop(ActionType.DISMISS)
            else RingPlanRemoteStop(ActionType.SNOOZE, rows.mapNotNull { it[Effects.snoozeUntil] }.maxOrNull())
        }
    }

    /** Alarms the user takes part in right now: own personal alarms and opted-in group alarms of the current period. */
    fun Transaction.participatingAlarms(userId: UUID): List<AlarmRecord> {
        val memberships = Memberships.selectAll().where { (Memberships.userId eq userId) and Memberships.removedAt.isNull() }.associate { it[Memberships.groupId] to it[Memberships.membershipEpoch] }
        val parts = Participations.selectAll().where { (Participations.userId eq userId) and (Participations.optedIn eq true) }.map { it.toParticipation() }
        val ids = parts.map { UUID.fromString(it.alarmId) }
        if (ids.isEmpty()) return emptyList()
        return loadAlarms { (AlarmsTable.id inList ids) and AlarmsTable.deletedAt.isNull() }.filter { a ->
            when (a.scope) {
                AlarmScope.PERSONAL -> a.ownerUserId == userId
                AlarmScope.GROUP -> memberships[a.groupId] != null && parts.first { it.alarmId == a.id.toString() }.membershipEpoch == memberships[a.groupId]
            }
        }
    }

    fun Transaction.today(p: Principal, prefs: ViewPrefs): TodayResponse {
        val now = clock.now()
        val items = participatingAlarms(p.userId).flatMap { a ->
            OccurrencePlanner.plan(a.timeline, now - OCCURRENCE_WINDOW, now + 24.hours).map { occurrenceDto(it, prefs, a.definition.title, a.scope) }
        }.sortedBy { it.plannedAt }
        return TodayResponse(prefs.zoneId, prefs.formatLocale, prefs.hourCycle, items, now)
    }

    /** One applied group command on a member's occurrence and its visible sender (set only if the sender shared responses). */
    private class AppliedEffect(val type: ActionType, val visibleActor: UUID?)

    /**
     * Shared server-side view of one member's occurrence: own state + applied group effects (in the order they were applied),
     * through the shared reducer state.
     */
    private fun Transaction.memberView(o: PlannedOccurrence, userId: UUID, now: Instant): Triple<OwnState, MemberOccurrence, List<AppliedEffect>> {
        val occurrenceId = UUID.fromString(o.id)
        val own = loadOwnState(occurrenceId, userId)
        val rows = sqlQuery(
            """SELECT e.id, e.type, e.snooze_until, e.snooze_count, e.remote_snooze_count, e.visible_actor_id, min(a.applied_at) AS applied_at
               FROM remote_effects e JOIN effect_applications a ON a.effect_id = e.id AND a.result = 'APPLIED'
               WHERE e.occurrence_id = ? AND e.target_user_id = ? GROUP BY e.id ORDER BY applied_at, e.id""",
            occurrenceId, userId,
        ) { rs ->
            EffectRecord(rs.getString("id"), ActionType.valueOf(rs.getString("type")), applied = true, rejection = null, revoked = false,
                snoozeUntil = rs.instant("snooze_until"), snoozeCount = rs.intOrNull("snooze_count"), remoteSnoozeCount = rs.intOrNull("remote_snooze_count"),
                seq = 0, learnedAt = rs.instant("applied_at")!!) to rs.uuid("visible_actor_id")
        }
        val applied = rows.mapIndexed { i, (r, _) -> r.copy(seq = (i + 1).toLong()) }
        val member = MemberOccurrence(o.id, userId.toString(), o.plannedAt, null, confirmed = own, confirmedSeq = applied.size + 1L,
            confirmedLearnedAt = own.actionAt, effects = applied, seq = applied.size + 1L)
        return Triple(own, member, rows.mapNotNull { (r, actor) -> r.type?.let { AppliedEffect(it, actor) } })
    }

    /**
     * G13: names of group command senders that [viewer]'s history may show, keyed by (group, sender). Only while the viewer and
     * the sender are both current members of that group, the sender still shares responses (공개) and the account is active;
     * otherwise the command is shown without a sender.
     */
    private fun Transaction.senderNames(viewer: UUID, senders: Set<Pair<UUID, UUID>>): Map<Pair<UUID, UUID>, String> {
        if (senders.isEmpty()) return emptyMap()
        return sqlQuery(
            """SELECT m.group_id, m.user_id, u.display_name FROM memberships m JOIN users u ON u.id = m.user_id
               WHERE m.group_id = ANY(?) AND m.user_id = ANY(?) AND m.removed_at IS NULL AND m.share_response
                 AND u.deletion_status = 'ACTIVE' AND u.display_name IS NOT NULL
                 AND EXISTS (SELECT 1 FROM memberships v WHERE v.group_id = m.group_id AND v.user_id = ? AND v.removed_at IS NULL)""",
            uuidArray(senders.map { it.first }.toSet()), uuidArray(senders.map { it.second }.toSet()), viewer,
        ) { (it.uuid("group_id")!! to it.uuid("user_id")!!) to it.getString("display_name") }.toMap().filterKeys { it in senders }
    }

    /**
     * GET /groups/{id}/occurrences: date in the viewer's display zone. D4: only the viewer's own row and sharing members' rows
     * travel, the rest is `hiddenCount`; G5: each row's respondedAt and the occurrence's publicUpdatedAt (FR-012, shared groupView).
     */
    fun Transaction.groupOccurrences(p: Principal, groupId: UUID, date: LocalDate?, cursor: Int, limit: Int, prefs: ViewPrefs): GroupOccurrencesPage {
        activeMembership(groupId, p.userId) ?: notFound()
        val now = clock.now()
        val zone = TimeZone.of(prefs.zoneId)
        val day = date ?: now.toLocalDateTime(zone).date
        val from = day.atStartOfDayIn(zone)
        val until = day.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone)
        val alarms = loadAlarms { (AlarmsTable.groupId eq groupId) and (AlarmsTable.deletedAt.isNull() or (AlarmsTable.deletedAt greater from)) }
        val members = activeMembers(groupId)
        val names = Users.selectAll().where { Users.id inList members.map { it.userId } }.associate { it[Users.id] to (it[Users.displayName] ?: "") }
        val all = alarms.flatMap { a -> OccurrencePlanner.plan(a.timeline, from, until).map { a to it } }.sortedBy { it.second.plannedAt }
        val page = all.drop(cursor).take(limit)
        val items = page.map { (alarm, o) ->
            val participants = Participations.selectAll().where { (Participations.alarmId eq alarm.id) and (Participations.optedIn eq true) }
                .associate { it[Participations.userId] to it[Participations.membershipEpoch] }
            val rows = members.filter { participants[it.userId] == it.epoch }.map { m ->
                val (own, member, _) = memberView(o, m.userId, now)
                val respondedAt = (listOfNotNull(own.actionAt) + member.effects.filter { it.applied }.map { it.learnedAt }).maxOrNull()
                ResponseVisibility.GroupRow(m.userId.toString(), m.shareResponse, member.status(now), member.dismissSource, respondedAt)
            }
            val view = ResponseVisibility.groupView(p.userId.toString(), rows)
            val shown = view.rows.map { r -> MemberStatusView(r.userId, names[UUID.fromString(r.userId)] ?: "", true, r.status, r.source, r.respondedAt) }
            GroupOccurrenceDto(o.id, o.alarmId, alarm.definition.title, o.plannedAt, o.plannedAt.toLocalDateTime(zone).date,
                Labels.label(o.plannedAt, prefs.zoneId, prefs.formatLocale, prefs.hourCycle, prefs.uiLanguage), shown, view.hiddenCount, view.publicUpdatedAt)
        }
        return GroupOccurrencesPage(items, if (all.size > cursor + limit) (cursor + limit).toString() else null)
    }

    /** GET /history/me: own records of the last 30 days, newest first (PRD 5.3 30일 최소 기록, FR-013). */
    fun Transaction.history(p: Principal, cursor: Int, limit: Int): HistoryPage {
        val now = clock.now()
        val rows = MemberStates.join(Occurrences, org.jetbrains.exposed.sql.JoinType.INNER, MemberStates.occurrenceId, Occurrences.id).selectAll().where {
            (MemberStates.occurrenceId eq Occurrences.id) and (MemberStates.userId eq p.userId) and (Occurrences.plannedAt greater (now - 30.days))
        }.toList()
        val effectsOnly = Effects.selectAll().where { (Effects.targetUserId eq p.userId) and (Effects.createdAt greater (now - 30.days)) }
            .map { it[Effects.occurrenceId] }.toSet()
        val occurrenceIds = (rows.map { it[Occurrences.id] } + effectsOnly).toSet()
        val occurrences = Occurrences.selectAll().where { Occurrences.id inList occurrenceIds.toList() }.toList().sortedByDescending { it[Occurrences.plannedAt] }
        // A former member keeps their own records but not the group's current alarm title (review m-3).
        val activeGroups = Memberships.selectAll().where { (Memberships.userId eq p.userId) and Memberships.removedAt.isNull() }.map { it[Memberships.groupId] }.toSet()
        val alarmRows = AlarmsTable.selectAll().where { AlarmsTable.id inList occurrences.map { it[Occurrences.alarmId] }.distinct() }.toList()
        val titles = alarmRows.associate { it[AlarmsTable.id] to it[AlarmsTable.title].takeIf { _ -> it[AlarmsTable.groupId]?.let { g -> g in activeGroups } ?: true } }
        val groupOf = alarmRows.associate { it[AlarmsTable.id] to it[AlarmsTable.groupId] }
        val page = occurrences.drop(cursor).take(limit).map { row ->
            val o = PlannedOccurrence(row[Occurrences.id].toString(), row[Occurrences.alarmId].toString(), row[Occurrences.scheduleVersion], row[Occurrences.plannedAt], row[Occurrences.localDate])
            Triple(o, groupOf[row[Occurrences.alarmId]], memberView(o, p.userId, now))
        }
        val senders = senderNames(p.userId, page.flatMap { (_, group, view) ->
            if (group == null) emptyList() else view.third.mapNotNull { e -> e.visibleActor?.let { group to it } }
        }.toSet())
        val items = page.map { (o, group, view) ->
            val (own, member, applied) = view
            // G13: the sender's name only under senderNames' rule; appliedEffects stays as before for older clients.
            val effects = applied.map { e -> HistoryEffectDto(e.type, e.visibleActor?.let { a -> group?.let { g -> senders[g to a] } }) }
            HistoryItem(o.id, o.alarmId, titles[UUID.fromString(o.alarmId)], o.plannedAt, member.status(now), member.dismissSource, OwnStateDto.from(o.id, own),
                applied.map { it.type }, effects.takeIf { it.isNotEmpty() })
        }
        return HistoryPage(items, if (occurrences.size > cursor + limit) (cursor + limit).toString() else null)
    }
}

/**
 * Cancels not-yet-applied effects to [userId] (revocation/opt-out/leave). Applied ones stay applied: revocation never
 * re-rings (PRD 3.1 철회). The device is told with REMOTE_EFFECT_REVOKED (pending revoke wins locally anyway).
 */
fun Transaction.revokePendingEffects(app: App, alarmId: UUID, userId: UUID, types: Set<ActionType>, groupId: UUID?, membershipEpoch: Long?, closesMembership: Boolean = false) {
    if (types.isEmpty()) return
    val now = app.clock.now()
    val revoked = sqlQuery(
        "UPDATE remote_effects SET status = 'REVOKED', updated_at = ?, effect_revision = effect_revision + 1 " +
            "WHERE alarm_id = ? AND target_user_id = ? AND status = 'PENDING' AND type = ANY(?) RETURNING id, occurrence_id",
        now, alarmId, userId, jdbcTextArray(types.map { it.name }),
    ) { it.uuid("id")!! to it.uuid("occurrence_id")!! }
    for ((occurrence, effects) in revoked.groupBy({ it.second }, { it.first })) {
        // Sum of this target's effect revisions on the occurrence: grows with every revocation, never a wall-clock value (review m-4).
        val revision = sqlQuery("SELECT COALESCE(SUM(effect_revision), 0) FROM remote_effects WHERE occurrence_id = ? AND target_user_id = ?",
            occurrence, userId) { it.getLong(1) }.single()
        emit(app, userId, EventSpec(MessageType.REMOTE_EFFECT_REVOKED, occurrence, revision,
            RemoteEffectRevoked(occurrence.toString(), effects.map { it.toString() }), groupId = groupId, membershipEpoch = membershipEpoch,
            closesMembership = closesMembership, occurrenceId = occurrence))
    }
}

fun Transaction.jdbcTextArray(values: List<String>): java.sql.Array = jdbc().createArrayOf("text", values.toTypedArray())
