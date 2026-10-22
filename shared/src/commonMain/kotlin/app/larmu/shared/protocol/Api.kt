package app.larmu.shared.protocol

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.ResponseVisibility
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/*
 * PRD 7.2 REST contract (M3). Data shapes only: the server decodes requests with ProtocolJson.strict (unknown keys
 * such as ownerId/role/targetUserIds are rejected) and clients decode responses with ProtocolJson.tolerant.
 * userId/role/targets are always server-decided. revision/epoch/eventSeq travel as decimal strings.
 */

/** Error body for every non-2xx response. [memberState] only on an action 409 so the client can reconcile (M1). */
@Serializable
data class ApiError(
    val code: String,
    val messageKey: String,
    val requestId: String,
    @Serializable(DecimalLongSerializer::class) val currentRevision: Long? = null,
    val memberState: OwnStateDto? = null,
)

@Serializable enum class HourCycle { H12, H23 }

@Serializable enum class Platform { ANDROID, IOS, DESKTOP, WEB }

// ------------------------------------------------------------------ account

/** POST /account/enroll. [age16Confirmed] must be explicitly true (FR-026); null/false is 403 AGE_REQUIRED. */
@Serializable
data class EnrollRequest(
    val idToken: String,
    val age16Confirmed: Boolean? = null,
    val agePolicyVersion: String,
    val termsVersion: String,
    val privacyVersion: String,
    val displayName: String,
    val uiLanguage: String,
    val formatLocale: String,
    val displayZoneId: String,
    val hourCycle: HourCycle = HourCycle.H23,
)

@Serializable
data class ProfileDto(
    val userId: String,
    val displayName: String,
    val email: String? = null,
    val uiLanguage: String,
    val formatLocale: String,
    val displayZoneId: String,
    val hourCycle: HourCycle,
    @Serializable(UtcInstantSerializer::class) val age16ConfirmedAt: Instant,
    val agePolicyVersion: String,
    val termsVersion: String,
    val privacyVersion: String,
    @Serializable(DecimalLongSerializer::class) val profileRevision: Long,
)

/** PATCH /account/preferences: UI language, format locale and display zone are independent (PRD 4 글로벌 형식). */
@Serializable
data class PreferencesUpdate(
    val uiLanguage: String? = null,
    val formatLocale: String? = null,
    val displayZoneId: String? = null,
    val hourCycle: HourCycle? = null,
    @Serializable(DecimalLongSerializer::class) val baseRevision: Long,
)

/** PATCH /account/profile (본인 정정). */
@Serializable
data class ProfileUpdate(val displayName: String, @Serializable(DecimalLongSerializer::class) val baseRevision: Long)

// ------------------------------------------------------------------ devices / sessions

/** POST /devices: installation login with a fresh Firebase ID token. Same (user, installationId) is the same device. */
@Serializable
data class DeviceRegistration(
    val idToken: String,
    val installationId: String,
    val platform: Platform,
    val alarmEnabled: Boolean,
    val capabilities: List<String> = emptyList(),
    val engineVersion: String? = null,
    val planAlgorithmVersion: Int,
    val tzdbVersion: String? = null,
    val schemaVersion: Int,
    val appVersion: String? = null,
    val osVersion: String? = null,
    val pushToken: String? = null,
    val pushEnvironment: String? = null,
)

/** PATCH /devices/{id}. Absent fields stay unchanged; [clearPushToken] removes the delivery address. */
@Serializable
data class DeviceUpdate(
    val alarmEnabled: Boolean? = null,
    val pushToken: String? = null,
    val clearPushToken: Boolean = false,
    val pushEnvironment: String? = null,
    val capabilities: List<String>? = null,
    val engineVersion: String? = null,
    val planAlgorithmVersion: Int? = null,
    val tzdbVersion: String? = null,
    val schemaVersion: Int? = null,
    val appVersion: String? = null,
    val osVersion: String? = null,
)

/** Own device view; the push token itself is never returned. */
@Serializable
data class DeviceDto(
    val deviceId: String,
    val platform: Platform,
    val alarmEnabled: Boolean,
    val capabilities: List<String> = emptyList(),
    val engineVersion: String? = null,
    val planAlgorithmVersion: Int? = null,
    val tzdbVersion: String? = null,
    val schemaVersion: Int? = null,
    val appVersion: String? = null,
    val osVersion: String? = null,
    val hasPushToken: Boolean,
    @Serializable(UtcInstantSerializer::class) val lastSeenAt: Instant? = null,
    @Serializable(UtcInstantSerializer::class) val createdAt: Instant,
    val current: Boolean = false,
)

@Serializable
data class DeviceList(val devices: List<DeviceDto>, val activeAlarmDevices: Int, val alarmDeviceLimit: Int)

/** Native session secret: shown once, sent as `Authorization: Bearer <sessionToken>`. */
@Serializable
data class SessionGrant(
    val userId: String,
    val deviceId: String,
    val sessionToken: String,
    @Serializable(DecimalLongSerializer::class) val sessionEpoch: Long,
    @Serializable(UtcInstantSerializer::class) val expiresAt: Instant,
)

@Serializable data class DeviceLoginResponse(val device: DeviceDto, val session: SessionGrant)

/** POST /sessions/web: token exchange to an HttpOnly cookie session; [csrfToken] goes in X-CSRF-Token on writes. */
@Serializable data class WebSessionRequest(val idToken: String)

@Serializable
data class WebSessionResponse(
    val userId: String,
    val deviceId: String,
    val csrfToken: String,
    @Serializable(DecimalLongSerializer::class) val sessionEpoch: Long,
    @Serializable(UtcInstantSerializer::class) val expiresAt: Instant,
)

@Serializable data class CsrfResponse(val csrfToken: String)

/** POST /sessions/reauth: recent Google sign-in (auth_time) unlocks the rights API for a short window. */
@Serializable data class ReauthRequest(val idToken: String)

@Serializable data class ReauthResponse(@Serializable(UtcInstantSerializer::class) val validUntil: Instant)

@Serializable enum class RevokeScope { CURRENT, ALL }

@Serializable data class SessionRevokeRequest(val scope: RevokeScope = RevokeScope.CURRENT)

// ------------------------------------------------------------------ groups / invites

@Serializable enum class GroupRole { OWNER, ADMIN, MEMBER }

@Serializable data class GroupCreate(val name: String)

@Serializable data class GroupUpdate(val name: String, @Serializable(DecimalLongSerializer::class) val baseRevision: Long)

/** Group as seen by one current member: [role]/[shareResponse]/[membershipEpoch] are the viewer's own. */
@Serializable
data class GroupDto(
    val groupId: String,
    val name: String,
    @Serializable(DecimalLongSerializer::class) val revision: Long,
    val role: GroupRole,
    val memberCount: Int,
    val archived: Boolean,
    @Serializable(DecimalLongSerializer::class) val membershipEpoch: Long,
    val shareResponse: Boolean,
    @Serializable(DecimalLongSerializer::class) val shareRevision: Long,
    val successorConsent: Boolean = false,
)

@Serializable
data class GroupMemberDto(
    val userId: String,
    val displayName: String,
    val role: GroupRole,
    @Serializable(UtcInstantSerializer::class) val joinedAt: Instant,
)

@Serializable data class GroupDetail(val group: GroupDto, val members: List<GroupMemberDto>)

@Serializable data class GroupList(val groups: List<GroupDto>, val groupLimit: Int)

/** POST /groups/{id}/invites. TTL 1..168 hours (default 24, PRD 7.1), uses 1..20. */
@Serializable data class InviteCreate(val ttlHours: Int = 24, val maxUses: Int = 1)

/** The raw [token] is returned once and only its HMAC is stored. */
@Serializable
data class InviteCreated(
    val inviteId: String,
    val token: String,
    @Serializable(UtcInstantSerializer::class) val expiresAt: Instant,
    val maxUses: Int,
)

/** POST /invites/preview and /invites/accept carry the token in the body, never in a URL/query (no logging). */
@Serializable data class InviteToken(val token: String)

@Serializable
data class InvitePreview(
    val groupName: String,
    val inviterDisplayName: String?,
    val memberCount: Int,
    @Serializable(UtcInstantSerializer::class) val expiresAt: Instant,
    val alreadyMember: Boolean,
)

/** PATCH /groups/{id}/members/{uid} (Owner only). OWNER transfers ownership to a member who consented. */
@Serializable data class MemberRoleUpdate(val role: GroupRole)

/** PATCH /groups/{id}/members/me: consent to receive ownership (transfer and account-deletion succession). */
@Serializable data class SelfMembershipUpdate(val successorConsent: Boolean)

@Serializable data class SharingUpdate(val shareResponse: Boolean, @Serializable(DecimalLongSerializer::class) val baseShareRevision: Long)

@Serializable data class SharingDto(val groupId: String, val shareResponse: Boolean, @Serializable(DecimalLongSerializer::class) val shareRevision: Long)

// ------------------------------------------------------------------ alarms / participation

/** Time rule input; the server assigns scheduleVersion/effectiveAt at acceptance. */
@Serializable
data class ScheduleRuleDto(
    @Serializable(MinuteTimeSerializer::class) val localTime: LocalTime,
    val weekdays: Int,
    val zoneId: String,
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
    val enabled: Boolean = true,
)

@Serializable
data class AlarmCreate(val scope: AlarmScope, val groupId: String? = null, val title: String, val schedule: ScheduleRuleDto)

@Serializable
data class AlarmUpdate(val title: String, val schedule: ScheduleRuleDto, @Serializable(DecimalLongSerializer::class) val baseRevision: Long)

@Serializable
data class AlarmDto(
    val definition: AlarmDefinitionDto,
    val participation: ParticipationDto? = null,
    val canEdit: Boolean,
    @Serializable(DecimalLongSerializer::class) val membershipEpoch: Long? = null,
)

@Serializable data class AlarmList(val alarms: List<AlarmDto>, val nextCursor: String? = null)

/** POST /imports: login migration of chosen local alarms (current schedule version only). */
@Serializable
data class ImportRequest(val importId: String, val alarms: List<ImportAlarm>)

@Serializable
data class ImportAlarm(
    val localAlarmId: String,
    val title: String,
    @Serializable(DecimalLongSerializer::class) val scheduleVersion: Long,
    @Serializable(UtcInstantSerializer::class) val effectiveAt: Instant,
    val schedule: ScheduleRuleDto,
)

@Serializable
data class ImportMapping(val localAlarmId: String, val alarmId: String, @Serializable(DecimalLongSerializer::class) val revision: Long)

@Serializable data class ImportResult(val importId: String, val items: List<ImportMapping>)

/** PUT /alarms/{id}/participation. Granting a remote permission needs [consentConfirmed] (PRD 3.1 늦잠 위험 설명). */
@Serializable
data class ParticipationUpdate(
    val optedIn: Boolean,
    val snoozeMinutes: Int,
    val dismissScope: ActionScope,
    val snoozeScope: ActionScope,
    val allowRemoteDismiss: Boolean,
    val allowRemoteSnooze: Boolean,
    @Serializable(DecimalLongSerializer::class) val baseRevision: Long,
    val consentConfirmed: Boolean = false,
)

@Serializable enum class RevokeType { DISMISS, SNOOZE, BOTH }

/** POST /alarms/{id}/consents/revoke: fail-safe, no baseRevision (PRD 6.4 동의 revision / 철회). */
@Serializable data class ConsentRevokeRequest(val type: RevokeType)

@Serializable data class BindingUpdate(val enabled: Boolean, @Serializable(DecimalLongSerializer::class) val baseRevision: Long)

// ------------------------------------------------------------------ projections

/** One planned occurrence rendered for a viewer; identity/UTC come from shared planning, labels from the server. */
@Serializable
data class PlanOccurrenceDto(
    val occurrenceId: String,
    val alarmId: String,
    @Serializable(DecimalLongSerializer::class) val scheduleVersion: Long,
    @Serializable(UtcInstantSerializer::class) val plannedAt: Instant,
    val alarmLocalDate: LocalDate,
    val displayLocalDate: LocalDate,
    val localLabel: String,
    val title: String? = null,
    val scope: AlarmScope? = null,
)

/** PRD 7.1 AlarmPlanProjection. */
@Serializable
data class AlarmPlanProjection(
    val alarmId: String,
    @Serializable(DecimalLongSerializer::class) val scheduleVersion: Long,
    val planAlgorithmVersion: Int,
    val displayZoneId: String,
    val formatLocale: String,
    val hourCycle: HourCycle,
    val occurrences: List<PlanOccurrenceDto>,
    @Serializable(UtcInstantSerializer::class) val generatedAt: Instant,
)

@Serializable
data class TodayResponse(
    val displayZoneId: String,
    val formatLocale: String,
    val hourCycle: HourCycle,
    val items: List<PlanOccurrenceDto>,
    @Serializable(UtcInstantSerializer::class) val generatedAt: Instant,
)

/** A member's visible status; private members are `visible=false` with no status (FR-012). */
@Serializable
data class MemberStatusView(
    val userId: String,
    val displayName: String,
    val visible: Boolean,
    val status: MemberStatus? = null,
    val source: ResponseVisibility.Source? = null,
)

@Serializable
data class GroupOccurrenceDto(
    val occurrenceId: String,
    val alarmId: String,
    val title: String,
    @Serializable(UtcInstantSerializer::class) val plannedAt: Instant,
    val displayLocalDate: LocalDate,
    val localLabel: String,
    val members: List<MemberStatusView>,
)

@Serializable data class GroupOccurrencesPage(val items: List<GroupOccurrenceDto>, val nextCursor: String? = null)

@Serializable
data class HistoryItem(
    val occurrenceId: String,
    val alarmId: String,
    val title: String? = null,
    @Serializable(UtcInstantSerializer::class) val plannedAt: Instant,
    val status: MemberStatus,
    val source: ResponseVisibility.Source? = null,
    val ownState: OwnStateDto,
    val appliedEffects: List<ActionType> = emptyList(),
)

@Serializable data class HistoryPage(val items: List<HistoryItem>, val nextCursor: String? = null)

// ------------------------------------------------------------------ actions / sync

/** Aggregate only: the actor never learns per-target results (PRD 6.4 공개 OFF). */
@Serializable data class FanOutSummary(val status: String, val reason: String? = null, val targeted: Int = 0, val skipped: Int = 0)

@Serializable
data class ActionResponse(
    val occurrenceId: String,
    val alarmId: String,
    val accepted: Boolean,
    val state: OwnStateDto,
    val fanOut: FanOutSummary,
)

/** GET /sync page. Each event is an envelope object; clients decode one at a time (UNSUPPORTED/FAILED per event). */
@Serializable
data class SyncPage(
    val events: List<JsonObject>,
    @Serializable(DecimalLongSerializer::class) val nextCursor: Long,
    val hasMore: Boolean,
)

@Serializable
data class SnapshotAlarm(
    val definition: AlarmDefinitionDto,
    /** Versions that can still own an open occurrence (started ones keep their version, PRD 6.3). */
    val versions: List<ScheduleDto>,
    val participation: ParticipationDto? = null,
    val binding: BindingDto? = null,
    val ownStates: List<OwnStateDto> = emptyList(),
    /** Only effects that are currently valid for this user (revoked/expired never travel, PRD 6.4). */
    val effects: List<EffectDto> = emptyList(),
    @Serializable(DecimalLongSerializer::class) val membershipEpoch: Long? = null,
)

/** GET /sync/snapshot: one consistent read plus the cursor to continue incremental sync from. */
@Serializable
data class SyncSnapshot(
    @Serializable(DecimalLongSerializer::class) val cursor: Long,
    @Serializable(UtcInstantSerializer::class) val generatedAt: Instant,
    val profile: ProfileDto,
    val device: DeviceDto,
    @Serializable(DecimalLongSerializer::class) val sessionEpoch: Long,
    val groups: List<GroupDto>,
    val alarms: List<SnapshotAlarm>,
    val tombstones: List<AlarmDelete> = emptyList(),
)

@Serializable enum class ExecutionStatus { SCHEDULED, RINGING, SNOOZED, STOPPED, TIMED_OUT, MISSED, LIMITED }

/**
 * Device execution report (PRD 7.1 DeviceExecution, 7.3 실행 보고): at start/state change and every 20s while ringing.
 * The occurrence identity is verifiable from (alarmId, scheduleVersion, plannedAt); reportedAt is server time.
 */
@Serializable
data class ExecutionReport(
    val occurrenceId: String,
    val alarmId: String,
    @Serializable(DecimalLongSerializer::class) val scheduleVersion: Long,
    @Serializable(UtcInstantSerializer::class) val plannedAt: Instant,
    val status: ExecutionStatus,
    @Serializable(DecimalLongSerializer::class) val executionSeq: Long,
    val ringingCycleId: String? = null,
    @Serializable(UtcInstantSerializer::class) val startedAt: Instant? = null,
    @Serializable(UtcInstantSerializer::class) val stoppedAt: Instant? = null,
    val reason: String? = null,
    @Serializable(DecimalLongSerializer::class) val appliedRevision: Long? = null,
)

/** POST /sync/acks body: event ACKs and execution reports, at most 100 each. */
@Serializable data class AckBatch(val acks: List<AckRequest> = emptyList(), val executions: List<ExecutionReport> = emptyList())

@Serializable data class AckBatchResult(val acks: Int, val executions: Int, val ignored: Int)

// ------------------------------------------------------------------ rights

@Serializable
data class AccountData(
    val profile: ProfileDto,
    val devices: List<DeviceDto>,
    val groups: List<GroupDto>,
    val personalAlarms: List<AlarmDefinitionDto>,
    val participations: List<ParticipationDto>,
    val historyItems: Int,
    @Serializable(UtcInstantSerializer::class) val generatedAt: Instant,
)

/** Portability export: the user's own records only — no other members' data, tokens or server secrets. */
@Serializable
data class AccountExport(
    val exportVersion: Int,
    @Serializable(UtcInstantSerializer::class) val generatedAt: Instant,
    val profile: ProfileDto,
    val devices: List<DeviceDto>,
    val groups: List<GroupDto>,
    val personalAlarms: List<AlarmDefinitionDto>,
    val participations: List<ParticipationDto>,
    val history: List<HistoryItem>,
    val receivedEffects: List<EffectDto>,
)

@Serializable data class DeletionRequest(val confirm: Boolean)

/** 202 for export/deletion jobs. [statusToken] (deletion only) authorizes GET /account/deletion/{jobId} after revocation. */
@Serializable
data class JobAccepted(
    val jobId: String,
    val status: String,
    val statusToken: String? = null,
    @Serializable(UtcInstantSerializer::class) val acceptedAt: Instant,
)

@Serializable
data class JobStatus(
    val jobId: String,
    val status: String,
    @Serializable(UtcInstantSerializer::class) val requestedAt: Instant,
    @Serializable(UtcInstantSerializer::class) val completedAt: Instant? = null,
    val steps: List<String> = emptyList(),
)
