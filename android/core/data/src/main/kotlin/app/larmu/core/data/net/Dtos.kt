package app.larmu.core.data.net

import kotlinx.serialization.Serializable

// The account and device bodies of the server's /api/v1 (server-go/internal/api/api.go, the same names and shapes as the
// web contract goldens). Instants stay the server's UTC strings and 64-bit values its decimal strings (`0|[1-9][0-9]{0,18}`):
// this app compares and stores them, it does no arithmetic on them. Each answer lists every member the server writes, so the
// contract tests decode with ApiJson.strict and fail on a member this app does not know (ADR 0043).

/** POST /account/enroll. hourCycle is H12 or H23. */
@Serializable
data class EnrollRequest(
    val idToken: String,
    val termsVersion: String,
    val privacyVersion: String,
    val displayName: String,
    val uiLanguage: String,
    val formatLocale: String,
    val displayZoneId: String,
    val hourCycle: String,
)

@Serializable
data class ProfileDto(
    val userId: String,
    val displayName: String,
    val email: String? = null,
    val uiLanguage: String,
    val formatLocale: String,
    val displayZoneId: String,
    val hourCycle: String,
    val age16ConfirmedAt: String? = null,
    val agePolicyVersion: String? = null,
    val termsVersion: String,
    val privacyVersion: String,
    val profileRevision: String,
)

/**
 * POST /devices: this installation's sign-in. [alarmEnabled] null keeps what the server has (a renewal), [displayName] null
 * keeps the row's name. Nulls are left out of the body (ApiJson: explicitNulls = false).
 */
@Serializable
data class DeviceRegistration(
    val idToken: String,
    val installationId: String,
    val platform: String = "ANDROID",
    val alarmEnabled: Boolean? = null,
    val planAlgorithmVersion: Int,
    val schemaVersion: Int,
    val appVersion: String? = null,
    val osVersion: String? = null,
    val displayName: String? = null,
    val installKey: String? = null,
)

@Serializable
data class DeviceDto(
    val deviceId: String,
    val platform: String,
    val alarmEnabled: Boolean,
    val capabilities: List<String>,
    val engineVersion: String? = null,
    val planAlgorithmVersion: Int? = null,
    val tzdbVersion: String? = null,
    val schemaVersion: Int? = null,
    val appVersion: String? = null,
    val osVersion: String? = null,
    val hasPushToken: Boolean,
    val lastSeenAt: String? = null,
    val createdAt: String,
    val current: Boolean,
    val displayName: String? = null,
    val pendingAlarms: Int? = null,
    val failedAlarms: Int? = null,
    val ringerEnabled: Boolean? = null,
)

/** A native session: [sessionEpoch] the device's epoch (decimal string), [expiresAt] 90 days on. */
@Serializable
data class SessionGrant(
    val userId: String,
    val deviceId: String,
    val sessionToken: String,
    val sessionEpoch: String,
    val expiresAt: String,
)

@Serializable
data class DeviceLoginResponse(val device: DeviceDto, val session: SessionGrant)

/** POST /sessions/revoke: CURRENT (this session) or ALL. */
@Serializable
data class SessionRevokeRequest(val scope: String = "CURRENT")

/** Every error body: `error.<code lowercased>` as messageKey; [reason] with 401 SESSION_REVOKED. Read leniently. */
@Serializable
data class ApiErrorBody(
    val code: String,
    val messageKey: String? = null,
    val requestId: String? = null,
    val reason: String? = null,
)
