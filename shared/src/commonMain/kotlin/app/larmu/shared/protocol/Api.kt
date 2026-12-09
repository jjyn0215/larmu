package app.larmu.shared.protocol

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.OwnKind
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
 *
 * P8 (2026-10-22, docs/m4-api-gap.md 2.4): every addition below is an optional field or a new DTO, so older clients keep
 * decoding (tolerant). Fields marked "S1-b" are contract only: the server accepts/validates them but does not store or
 * fill them until the S1-b Flyway batch (docs/s1-verification.md).
 */

/**
 * Error body for every non-2xx response. [memberState] only on an action 409 so the client can reconcile (M1).
 * G2: an alarm PATCH/DELETE 409 also carries [latestAlarm] and a participation PUT 409 carries [participation], so the
 * client can compare/adopt without a second read.
 * S1-d: a 401 `SESSION_REVOKED` carries [reason] ([SessionRevokeReason]); a 422 `RINGER_LIMIT_EXCEEDED` carries
 * [activeRingers], the caller's other browsers ringing now (name, last access), so the user can turn one off and retry.
 */
@Serializable
data class ApiError(
    val code: String,
    val messageKey: String,
    val requestId: String,
    @Serializable(DecimalLongSerializer::class) val currentRevision: Long? = null,
    val memberState: OwnStateDto? = null,
    val latestAlarm: AlarmDto? = null,
    val participation: ParticipationDto? = null,
    val reason: String? = null,
    val activeRingers: List<DeviceDto>? = null,
)

@Serializable enum class HourCycle { H12, H23 }

@Serializable enum class Platform { ANDROID, IOS, DESKTOP, WEB }

// ------------------------------------------------------------------ account

/**
 * The policy versions an account is made with (`POST /account/enroll`, user decision 2026-10-23), the same on the web
 * (`web/src/session/policy.ts`, which reads docs/legal/effective.json) and in the app (A6): the effective date of each published
 * document, docs/legal/effective.json `terms` and `privacy` (user decisions 2026-12-03, 2026-12-09). A release that writes a new
 * date there changes it here in the same commit (`PolicyVersionsTest`). Accounts made before keep the version they agreed to
 * (`draft-2026-10`, `2026-12-04`…) and are not asked again.
 * The server stores them as given. The 16+ self-confirmation of PRD rev 4/6 is gone (PRD rev 9, user decision 2026-11-29); the
 * app stopped sending it (2026-11-30).
 */
object PolicyVersions {
    const val TERMS = "2026-12-04"
    const val PRIVACY = "2026-12-04"
}

/**
 * POST /account/enroll. PRD rev 9 (user decision 2026-11-29): no age check — who may use the service is in the terms. Today's
 * clients send neither age field; an older app's `age16Confirmed = true` with its [agePolicyVersion] is still accepted and kept.
 */
@Serializable
data class EnrollRequest(
    val idToken: String,
    val age16Confirmed: Boolean? = null,
    val agePolicyVersion: String? = null,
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
    /** Only for accounts made with the earlier 16+ self-confirmation (kept as it was); absent since PRD rev 9. */
    @Serializable(UtcInstantSerializer::class) val age16ConfirmedAt: Instant? = null,
    val agePolicyVersion: String? = null,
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

/**
 * POST /devices: installation login with a fresh Firebase ID token. Same (user, installationId) is the same device.
 * [alarmEnabled] (S1-d4: optional, was required): true/false sets receiving; absent (or null) keeps the device's stored value —
 * a session renewal never switches back on what another device or the web switched off. A new installation, or one removed
 * before, starts not receiving when absent (PRD 3.1: activated only after the user confirms). Only switching on is checked
 * against the plan (422 DEVICE_LIMIT_EXCEEDED).
 */
@Serializable
data class DeviceRegistration(
    val idToken: String,
    val installationId: String,
    val platform: Platform,
    val alarmEnabled: Boolean? = null,
    val capabilities: List<String> = emptyList(),
    val engineVersion: String? = null,
    val planAlgorithmVersion: Int,
    val tzdbVersion: String? = null,
    val schemaVersion: Int,
    val appVersion: String? = null,
    val osVersion: String? = null,
    val pushToken: String? = null,
    val pushEnvironment: String? = null,
    /** G3 (S1-b): human-readable device name (model), 1..40 characters. */
    val displayName: String? = null,
    /**
     * The same app on the same phone across a reinstall or a data clear (2026-12-02): an opaque hex digest the client derives
     * from an app-scoped identifier, 16..128 of `[A-Za-z0-9._-]`. A new [installationId] whose key matches a live device of the
     * account (same platform) takes that device over instead of adding one. Optional; the server stores only a keyed hash.
     */
    val installKey: String? = null,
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
    /** G3 (S1-b). */
    val displayName: String? = null,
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
    /** G3 (S1-b). */
    val displayName: String? = null,
    /** G1 summary in GET /devices: alarms this device should hold that are not applied yet (PENDING/SENT) or FAILED. */
    val pendingAlarms: Int? = null,
    val failedAlarms: Int? = null,
    /** S1-d: on WEB rows only — this browser is registered for “이 브라우저에서 울리기” (`PUT /devices/{id}/ringer`). */
    val ringerEnabled: Boolean? = null,
)

/**
 * GET /devices. [alarmDeviceLimit] and the S1-d web limits come from the account's plan. [activeAlarmDevices] may exceed
 * [alarmDeviceLimit] for devices active before a lower limit (kept, FR-004 자동 축출 없음; new activations are refused).
 */
@Serializable
data class DeviceList(
    val devices: List<DeviceDto>,
    val activeAlarmDevices: Int,
    val alarmDeviceLimit: Int,
    /** S1-d: browsers registered to ring, and the plan's limits for them and for signed-in web sessions. */
    val activeWebRingers: Int? = null,
    val webRingerLimit: Int? = null,
    val webSessionLimit: Int? = null,
)

/**
 * S1-d PUT /devices/{id}/ringer on a WEB row of the caller. On: only that browser's own session (403 RINGER_SELF_ONLY),
 * within the plan (422 RINGER_LIMIT_EXCEEDED + [ApiError.activeRingers]). Off: any own session, web or app. Answer: [DeviceDto].
 */
@Serializable data class RingerUpdate(val enabled: Boolean)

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

/**
 * POST /sessions/web: token exchange to an HttpOnly cookie session; [csrfToken] goes in X-CSRF-Token on writes.
 * [deviceName] (S1-d3): the browser as the user reads it (e.g. “Chrome · Windows”). A string is stored as the new browser row's
 * name when it meets the G3 rule (1..40 code points; no Cc/Cf/Zl/Zp or unpaired surrogates) and is ignored otherwise — it never
 * blocks the sign-in. Absent or `null` = no name. A non-string value is 400 like any malformed body (strict decoding).
 */
@Serializable data class WebSessionRequest(val idToken: String, val deviceName: String? = null)

@Serializable
data class WebSessionResponse(
    val userId: String,
    val deviceId: String,
    val csrfToken: String,
    @Serializable(DecimalLongSerializer::class) val sessionEpoch: Long,
    @Serializable(UtcInstantSerializer::class) val expiresAt: Instant,
    /** S1-d: older web sessions this sign-in revoked to stay within the plan (they get [SessionRevokeReason.REPLACED_BY_NEW_WEB_SESSION]). */
    val replacedWebSessions: Int? = null,
    /** S1-d2: what those were (same count, latest sign-in first), so this browser can say what was signed out. */
    val replaced: List<ReplacedWebSessionDto>? = null,
)

/**
 * S1-d2: one of the caller's own browser sessions a web sign-in revoked. Only that browser's name (G3, null = unnamed),
 * its last access and whether it was registered to ring — no identifiers, addresses or other people's data.
 */
@Serializable
data class ReplacedWebSessionDto(
    val deviceName: String? = null,
    @Serializable(UtcInstantSerializer::class) val lastSeenAt: Instant? = null,
    val wasRinging: Boolean,
)

/**
 * [ApiError.reason] of a 401 `SESSION_REVOKED` (also the `reason` of SSE `event: session-revoked` and of the SESSION_REVOKED
 * push, [SessionRevoked.reason]). S1-d added the web replacement, S1-d5 the explicit ends of any session, native or web.
 * `SESSION_REVOKED` means the account ended this session on purpose: a client must not renew it silently (a renewal would
 * register the device again) — it ends the account here and tells the person why. A 401 `UNAUTHENTICATED` (expired, unknown,
 * or replaced by this installation's own newer login) may be renewed. Clients treat an unknown reason as a plain
 * `SESSION_REVOKED`.
 */
object SessionRevokeReason {
    /** A newer web sign-in of the account took the plan's last web session slot: “다른 브라우저에서 로그인해서 로그아웃됐어요”. */
    const val REPLACED_BY_NEW_WEB_SESSION = "REPLACED_BY_NEW_WEB_SESSION"
    /** This session signed itself out (`POST /sessions/revoke`, CURRENT, or the caller of ALL). */
    const val SIGNED_OUT = "SIGNED_OUT"
    /** Another session of the account signed out everywhere (`POST /sessions/revoke` ALL). */
    const val REMOTE_SIGN_OUT = "REMOTE_SIGN_OUT"
    /** This device was removed from the account (`DELETE /devices/{id}`, from another device or itself). */
    const val DEVICE_REMOVED = "DEVICE_REMOVED"
    /** The account's deletion was requested (`POST /account/deletion`); every session ends with it. */
    const val ACCOUNT_DELETED = "ACCOUNT_DELETED"
}

@Serializable data class CsrfResponse(val csrfToken: String)

/** POST /sessions/reauth: recent Google sign-in (auth_time) unlocks the rights API for a short window. */
@Serializable data class ReauthRequest(val idToken: String)

@Serializable data class ReauthResponse(@Serializable(UtcInstantSerializer::class) val validUntil: Instant)

@Serializable enum class RevokeScope { CURRENT, ALL }

@Serializable data class SessionRevokeRequest(val scope: RevokeScope = RevokeScope.CURRENT)

// ------------------------------------------------------------------ groups / invites

@Serializable enum class GroupRole { OWNER, ADMIN, MEMBER }

/** [color] (D2, S1-b): group orb color index 0..5; validated now, stored from S1-b. */
@Serializable data class GroupCreate(val name: String, val color: Int? = null)

@Serializable data class GroupUpdate(val name: String, @Serializable(DecimalLongSerializer::class) val baseRevision: Long, val color: Int? = null)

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
    /** Deprecated by D1 (automatic succession): stored for old clients, never used to pick an Owner. */
    val successorConsent: Boolean = false,
    /** D2 (S1-b). */
    val color: Int? = null,
    /** G9b (S1-b): why the current Owner got the group, for the "you are the Owner now" banner. */
    val ownerChange: OwnerChangeDto? = null,
)

@Serializable enum class OwnerChangeReason { AUTO_LEFT, AUTO_DELETED, TRANSFER }

/** [fromDisplayName] is absent when the previous Owner deleted the account. */
@Serializable
data class OwnerChangeDto(
    @Serializable(UtcInstantSerializer::class) val at: Instant,
    val reason: OwnerChangeReason,
    val fromDisplayName: String? = null,
)

@Serializable
data class GroupMemberDto(
    val userId: String,
    val displayName: String,
    val role: GroupRole,
    @Serializable(UtcInstantSerializer::class) val joinedAt: Instant,
)

@Serializable data class GroupDetail(val group: GroupDto, val members: List<GroupMemberDto>)

@Serializable enum class SuccessionOutcome { TRANSFER, ARCHIVE }

/**
 * D1 (G9): GET /groups/{id}/succession-preview — Owner only, for the leave/delete confirmation screens. Computed once per
 * call and rate limited, so it cannot be polled to follow another member's activity; it never says why someone was skipped.
 */
@Serializable
data class SuccessionPreview(val groupId: String, val outcome: SuccessionOutcome, val successorUserId: String? = null)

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
    /** S1-d8: the group's alarms not deleted — the count only; titles, times and days stay with its members (PRD 5.3). */
    val alarmCount: Int? = null,
    /** S1-d8: the orb's colour 0..5, worked out by the server so a person who has not joined needs no group ID. */
    val orb: Int? = null,
)

/** G8: GET /groups/{id}/invites (Owner/Admin). Never carries the token; only its metadata. */
@Serializable
data class InviteDto(
    val inviteId: String,
    @Serializable(UtcInstantSerializer::class) val createdAt: Instant,
    @Serializable(UtcInstantSerializer::class) val expiresAt: Instant,
    val maxUses: Int,
    val usedCount: Int,
    val revoked: Boolean,
    val creatorDisplayName: String? = null,
)

@Serializable data class InviteList(val invites: List<InviteDto>)

/**
 * PATCH /groups/{id}/members/{uid} (Owner only). OWNER moves ownership to the chosen member at once (D1, no prior consent);
 * the previous Owner becomes ADMIN. Every member whose role changed gets SYNC_FETCH_HINT(ROLE_CHANGED).
 * Leaving as Owner: DELETE /groups/{id}/members/me[?successorUserId=…|?archive=true], otherwise automatic succession; archive only
 * while the Owner's succession preview names nobody (else 422 ARCHIVE_NOT_ALLOWED). The Owner alone deletes the group instead:
 * DELETE /groups/{id} (else 422 GROUP_NOT_EMPTY), PRD rev 13.
 */
@Serializable data class MemberRoleUpdate(val role: GroupRole)

/** PATCH /groups/{id}/members/me. Deprecated by D1: the flag is stored but never decides succession. */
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
    /** PRD rev 11: what was chosen here before sign-in — the snooze length and the sound — kept as the owner's participation. Absent: defaults. */
    val snoozeMinutes: Int? = null,
    val sound: String? = null,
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
    /** A new [app.larmu.shared.domain.AlarmSound] id; null (or absent, an older client) keeps the sound as it is. */
    val sound: String? = null,
) {
    fun allows(type: ActionType) = if (type == ActionType.DISMISS) allowRemoteDismiss else allowRemoteSnooze
    fun scope(type: ActionType) = if (type == ActionType.DISMISS) dismissScope else snoozeScope
}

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
    /** G11 (S1-b): the viewer's own participation in that alarm. */
    val optedIn: Boolean? = null,
)

/**
 * G11 (S1-b): GET /plan?from&to&displayZoneId&formatLocale&hourCycle (≤31 days, own personal + joined group alarms).
 * S1-c: the items are capped without splitting one instant. [truncated] (S1-c, optional): the cap was reached and [to] was
 * moved back to where the list is still complete — request again at once with `from = [to]` (and the original `to`).
 */
@Serializable
data class SchedulePlanResponse(
    val displayZoneId: String,
    val formatLocale: String,
    val hourCycle: HourCycle,
    @Serializable(UtcInstantSerializer::class) val from: Instant,
    @Serializable(UtcInstantSerializer::class) val to: Instant,
    val items: List<PlanOccurrenceDto>,
    @Serializable(UtcInstantSerializer::class) val generatedAt: Instant,
    val truncated: Boolean = false,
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

/**
 * S1-c (PRD 개정 7 FR-030): GET /ring-plan?from&to&displayZoneId&formatLocale&hourCycle — what a web tab may ring as a
 * secondary alarm. Only alarms the caller takes part in (own personal + opted-in group alarms), plannedAt in [from, to)
 * nearest first. The web drops the plan unless [userId] is the signed-in account, corrects its clock with [serverNow] and
 * resumes the SSE stream after [cursor] (the caller's eventSeq at [generatedAt]). [truncated]: the item cap (200, counted
 * in whole instants — one instant is never split) was reached and [to] was moved back to where the list is still complete.
 * The web then requests again at once with `from = [to]` (and the original `to`) until not truncated, merges the pages and
 * resumes SSE after the FIRST page's [cursor]. Waiting until [to] is wrong: past occurrences fill the default window first,
 * so the same request returns the same page until those instants are over.
 */
@Serializable
data class RingPlanResponse(
    val userId: String,
    @Serializable(UtcInstantSerializer::class) val serverNow: Instant,
    @Serializable(UtcInstantSerializer::class) val generatedAt: Instant,
    @Serializable(DecimalLongSerializer::class) val cursor: Long,
    @Serializable(UtcInstantSerializer::class) val from: Instant,
    @Serializable(UtcInstantSerializer::class) val to: Instant,
    val truncated: Boolean,
    val items: List<RingPlanItem>,
)

/**
 * One occurrence for web ringing. Deadlines come from the server ([lateRingUntil] = plannedAt+10분, [expiresAt] =
 * plannedAt+60분) so the web holds no constants. [ownState]/[snoozeUntil]/[memberRevision] are the caller's own (SELF)
 * state from any device; [snoozeCount]/[remoteSnoozeCount] are the server counts (총 3/원격 2). [remoteStopped] is a group
 * command the server holds valid for the caller right now. Never another member's data or an actor.
 * A web SELF action (`POST /occurrences/{id}/actions`) uses [memberRevision] as `baseMemberRevision` and one `actionId` per
 * (occurrence, cycle, action), shared by the browser's tabs; an `actionId` is never reused for another cycle.
 */
@Serializable
data class RingPlanItem(
    val occurrenceId: String,
    val alarmId: String,
    @Serializable(DecimalLongSerializer::class) val scheduleVersion: Long,
    @Serializable(UtcInstantSerializer::class) val plannedAt: Instant,
    @Serializable(UtcInstantSerializer::class) val expiresAt: Instant,
    @Serializable(UtcInstantSerializer::class) val lateRingUntil: Instant,
    val title: String,
    val scope: AlarmScope,
    val groupId: String? = null,
    val localLabel: String,
    val ownState: OwnKind,
    @Serializable(UtcInstantSerializer::class) val snoozeUntil: Instant? = null,
    val snoozeCount: Int,
    val remoteSnoozeCount: Int,
    @Serializable(DecimalLongSerializer::class) val memberRevision: Long,
    val snoozeMinutes: Int,
    val dismissScope: ActionScope,
    val snoozeScope: ActionScope,
    val remoteStopped: RingPlanRemoteStop? = null,
    /** The caller's sound for this alarm ([app.larmu.shared.domain.AlarmSound]); the browser plays the fallback for one it cannot. */
    val sound: String = AlarmSound.DEFAULT,
)

/** A valid group command on the caller's occurrence (W-D1): DISMISS stops it, SNOOZE rings again at [until]. */
@Serializable
data class RingPlanRemoteStop(val type: ActionType, @Serializable(UtcInstantSerializer::class) val until: Instant? = null)

/**
 * A member's status as the viewer may see it (FR-012). D4: the server sends only the viewer's own row and the rows of
 * members who share responses, so [visible] is always true now (kept for older clients). [respondedAt] (G5) is the time
 * of that member's latest response (own action or applied group command).
 */
@Serializable
data class MemberStatusView(
    val userId: String,
    val displayName: String,
    val visible: Boolean,
    val status: MemberStatus? = null,
    val source: ResponseVisibility.Source? = null,
    @Serializable(UtcInstantSerializer::class) val respondedAt: Instant? = null,
)

/**
 * [hiddenCount] (D4): participants who do not share responses ("N명 비공개"), never their IDs or names.
 * [publicUpdatedAt] (G5): the latest [MemberStatusView.respondedAt] among sharing members, the viewer counted only while
 * the viewer shares (design/final publicUpdated); private activity never moves it.
 */
@Serializable
data class GroupOccurrenceDto(
    val occurrenceId: String,
    val alarmId: String,
    val title: String,
    @Serializable(UtcInstantSerializer::class) val plannedAt: Instant,
    val displayLocalDate: LocalDate,
    val localLabel: String,
    val members: List<MemberStatusView>,
    val hiddenCount: Int = 0,
    @Serializable(UtcInstantSerializer::class) val publicUpdatedAt: Instant? = null,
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
    /** G13 (S1-b): applied group commands with the sender's name only while the sender shares responses. */
    val effects: List<HistoryEffectDto>? = null,
)

@Serializable data class HistoryEffectDto(val type: ActionType, val actorDisplayName: String? = null)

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

/**
 * S1-d6: what a sync cursor (`/sync` `nextCursor`, `/sync/snapshot` `cursor`, `/ring-plan` `cursor`, SSE ids) says beyond its
 * position. A cursor is still one decimal 64-bit number; its high bits are the server's **sync generation**. A server restored
 * from a backup (PITR or dump) starts a new generation before it opens again (`reapply-revocations`): the log of every user the
 * restored database holds continues from [base] of that generation, above any cursor handed out before the restore, and the log
 * floor moves there too. A user who signs up later starts in generation 0, which is harmless: that account never had a cursor
 * from before the restore, and the next restore starts above every generation used so far. So:
 * - every cursor from before the restore gets 410 `FULL_SYNC_REQUIRED` with [ApiError.reason] [SERVER_RESTORED] (an ordinary
 *   410 — a log older than the retained 30 days — has no reason) and the client takes a snapshot instead of silently missing
 *   the events written after the restore;
 * - a client knows the snapshot is a restored server's by [serverRestored] — its state then replaces what is held here whatever
 *   the revisions (the restored log went back in time).
 * Generations only grow; within one, cursors only grow. Generation 0 is every server before its first restore.
 */
object SyncCursor {
    const val GENERATION_SHIFT = 40
    /** [ApiError.reason] of a 410 `FULL_SYNC_REQUIRED` for a cursor from an earlier sync generation. */
    const val SERVER_RESTORED = "SERVER_RESTORED"

    fun generation(cursor: Long): Long = cursor ushr GENERATION_SHIFT

    /** The first cursor of [generation]: where every user's log continues after the restore that started it. */
    fun base(generation: Long): Long {
        require(generation in 0..MAX_GENERATION) { "sync generation out of range" }
        return generation shl GENERATION_SHIFT
    }

    const val MAX_GENERATION: Long = (Long.MAX_VALUE ushr GENERATION_SHIFT) - 1

    /**
     * Whether a snapshot at [snapshotCursor] comes from a server restored since this client's cursor last reached [reached]:
     * a later generation, or (a server restored without starting one) a cursor that went back.
     */
    fun serverRestored(reached: Long, snapshotCursor: Long): Boolean =
        generation(snapshotCursor) > generation(reached) || snapshotCursor < reached
}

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

/**
 * POST /sync/acks body: event ACKs, execution reports and [alarms] apply reports, at most 100 each. [alarms] (G1) is how a
 * device says which definition revision it holds after a snapshot (login, 410 resync), where there is no event to ACK.
 */
@Serializable
data class AckBatch(
    val acks: List<AckRequest> = emptyList(),
    val executions: List<ExecutionReport> = emptyList(),
    val alarms: List<AlarmApplyReport> = emptyList(),
)

/** "This device (current session) has applied [appliedRevision] of [alarmId]." Ignored for unreadable alarms or future revisions. */
@Serializable data class AlarmApplyReport(val alarmId: String, @Serializable(DecimalLongSerializer::class) val appliedRevision: Long)

/**
 * [reach] (개정 10 보류 정확도): for each RINGING report of a group occurrence this member may act on, whether a group action of
 * theirs would reach anyone else now ([app.larmu.shared.domain.FanOutPlanner.reaches]). Absent from older servers and for
 * anything else; a client without it holds a group action as before.
 */
@Serializable data class AckBatchResult(val acks: Int, val executions: Int, val ignored: Int, val alarms: Int = 0, val reach: List<OccurrenceReach>? = null)

/** One occurrence's [AckBatchResult.reach]: booleans only, no member or count. */
@Serializable data class OccurrenceReach(val occurrenceId: String, val dismiss: Boolean, val snooze: Boolean)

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

/**
 * POST /account/deletion. [successors] (D1): optional Owner choice per owned group; a choice that is no longer valid
 * (member left, account being deleted) falls back to automatic succession so the deletion itself never fails on it.
 */
@Serializable data class DeletionRequest(val confirm: Boolean, val successors: List<SuccessorChoice> = emptyList())

@Serializable data class SuccessorChoice(val groupId: String, val userId: String)

/** 202 for export/deletion jobs. [statusToken] (deletion only) authorizes GET /account/deletion/{jobId} after revocation. */
@Serializable
data class JobAccepted(
    val jobId: String,
    val status: String,
    val statusToken: String? = null,
    @Serializable(UtcInstantSerializer::class) val acceptedAt: Instant,
)

/** [expiresAt] (G6): end of the export download window (ready + 15 minutes); null while pending/for deletion jobs. */
@Serializable
data class JobStatus(
    val jobId: String,
    val status: String,
    @Serializable(UtcInstantSerializer::class) val requestedAt: Instant,
    @Serializable(UtcInstantSerializer::class) val completedAt: Instant? = null,
    val steps: List<String> = emptyList(),
    @Serializable(UtcInstantSerializer::class) val expiresAt: Instant? = null,
)

// ------------------------------------------------------------------ device apply state (G1)

/**
 * Apply state of one alarm definition on one own device (design/final 저장 대기 → 서버 저장 → 전달됨 → 적용됨/실패/꺼짐).
 * PENDING: saved on the server, not delivered yet. SENT: delivered or received, not confirmed applied. APPLIED: the device
 * ACKed APPLIED for this revision (or later). FAILED: the device refused it or delivery died. OFF: the device will not ring
 * this alarm (receiving off, binding off or not participating). UNKNOWN: no delivery evidence in the retained log
 * (e.g. the device only got it through a snapshot). Delivery is never reported as applied (PRD 7.3).
 */
@Serializable enum class ApplyState { PENDING, SENT, APPLIED, FAILED, OFF, UNKNOWN }

@Serializable
data class AlarmDeviceStatusDto(
    val deviceId: String,
    val platform: Platform,
    val alarmEnabled: Boolean,
    val current: Boolean = false,
    val displayName: String? = null,
    val binding: BindingDto? = null,
    val applyState: ApplyState,
    @Serializable(DecimalLongSerializer::class) val appliedRevision: Long? = null,
    /** Time of the evidence behind [applyState] (ACK or delivery), if any. */
    @Serializable(UtcInstantSerializer::class) val updatedAt: Instant? = null,
    @Serializable(UtcInstantSerializer::class) val lastSeenAt: Instant? = null,
)

/** G1: GET /alarms/{id}/devices — the caller's own alarm-capable devices only (no Web rows, no other members). */
@Serializable
data class AlarmDeviceList(val alarmId: String, @Serializable(DecimalLongSerializer::class) val revision: Long, val devices: List<AlarmDeviceStatusDto>)

// ------------------------------------------------------------------ SSE (GET /events)

/** SSE event names and the `kind` of the non-durable hints (`event: group`/`event: user`, G10). */
object SseEvents {
    const val ENVELOPE = "envelope"
    const val GROUP = "group"
    const val USER = "user"
    /** Data `{}`, or `{"reason":…}` with a [SessionRevokeReason] (S1-d). */
    const val SESSION_REVOKED = "session-revoked"
    const val KIND_GROUP_STATUS = "GROUP_STATUS"
    const val KIND_DEVICES = "DEVICES"
}
