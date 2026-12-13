package app.larmu.server.service

import app.larmu.server.Crypto
import app.larmu.server.auth.VerifiedIdentity
import app.larmu.server.db.Devices
import app.larmu.server.db.Sessions
import app.larmu.server.db.Users
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.db.uuid
import app.larmu.server.db.instant
import app.larmu.server.http.ApiException
import app.larmu.server.http.badRequest
import app.larmu.server.http.conflict
import app.larmu.server.http.encode
import app.larmu.server.http.forbidden
import app.larmu.server.http.notFound
import app.larmu.server.http.policy
import app.larmu.server.http.tooMany
import app.larmu.server.http.unauthorized
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.Zones
import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.ApplyState
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.DeviceList
import app.larmu.shared.protocol.DeviceLoginResponse
import app.larmu.shared.protocol.DeviceRegistration
import app.larmu.shared.protocol.DeviceUpdate
import app.larmu.shared.protocol.EnrollRequest
import app.larmu.shared.protocol.HourCycle
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.PreferencesUpdate
import app.larmu.shared.protocol.ProfileDto
import app.larmu.shared.protocol.ProfileUpdate
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.ReauthResponse
import app.larmu.shared.protocol.ReplacedWebSessionDto
import app.larmu.shared.protocol.RevokeScope
import app.larmu.shared.protocol.RingerUpdate
import app.larmu.shared.protocol.SessionGrant
import app.larmu.shared.protocol.SessionRevokeReason
import app.larmu.shared.protocol.SyncFetchReason
import app.larmu.shared.protocol.WebSessionResponse
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.Instant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.neq
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.util.Locale
import java.util.UUID
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

enum class SessionKind { NATIVE, WEB }

/** G12: resync requests per device per 10 minutes. */
const val RESYNC_PER_10_MINUTES = 3

/** The authenticated caller. userId/role are always resolved by the server (PRD 7.2), never taken from requests. */
data class Principal(
    val userId: UUID,
    val deviceId: UUID,
    val sessionId: UUID,
    val kind: SessionKind,
    val platform: Platform,
    val sessionEpoch: Long,
    val accountEpoch: Long,
    val alarmEnabled: Boolean,
    val reauthAt: Instant?,
)

object SessionPolicy {
    val NATIVE_TTL = 90.days
    val WEB_TTL = 7.days
    /** Rights endpoints need a Google sign-in (auth_time) at most this old; refreshing a token never extends it. */
    val REAUTH_WINDOW = 10.minutes
    val TOUCH_INTERVAL = 5.minutes
    /** U14: how long a refreshed (old) token may still replay its own refresh answer (same Idempotency-Key), nothing else. */
    val REFRESH_REPLAY_WINDOW = 2.minutes
    const val REFRESH_PER_HOUR = 10
}

private val INSTALLATION = Regex("[A-Za-z0-9._-]{8,128}")
private val INSTALL_KEY = Regex("[A-Za-z0-9._-]{16,128}")
private val VERSION = Regex("[A-Za-z0-9._+-]{1,32}")

fun ResultRow.toProfile() = ProfileDto(
    userId = this[Users.id].toString(), displayName = this[Users.displayName] ?: "", email = this[Users.email],
    uiLanguage = this[Users.uiLanguage], formatLocale = this[Users.formatLocale], displayZoneId = this[Users.displayZoneId],
    hourCycle = HourCycle.valueOf(this[Users.hourCycle]), age16ConfirmedAt = this[Users.age16ConfirmedAt],
    agePolicyVersion = this[Users.agePolicyVersion], termsVersion = this[Users.termsVersion], privacyVersion = this[Users.privacyVersion],
    profileRevision = this[Users.profileRevision],
)

fun ResultRow.toDeviceDto(currentDevice: UUID?) = DeviceDto(
    deviceId = this[Devices.id].toString(), platform = Platform.valueOf(this[Devices.platform]), alarmEnabled = this[Devices.alarmEnabled],
    capabilities = ProtocolJson.tolerant.decodeFromString(ListSerializer(String.serializer()), this[Devices.capabilities]),
    engineVersion = this[Devices.engineVersion], planAlgorithmVersion = this[Devices.planAlgorithmVersion], tzdbVersion = this[Devices.tzdbVersion],
    schemaVersion = this[Devices.schemaVersion], appVersion = this[Devices.appVersion], osVersion = this[Devices.osVersion],
    hasPushToken = this[Devices.pushTokenHash] != null, lastSeenAt = this[Devices.lastSeenAt], createdAt = this[Devices.createdAt],
    current = this[Devices.id] == currentDevice, displayName = this[Devices.displayName],
    ringerEnabled = if (this[Devices.platform] == Platform.WEB.name) this[Devices.ringerEnabledAt] != null else null,
)

private fun capabilitiesJson(list: List<String>): String {
    require(list.size <= 32 && list.all { it.length in 1..64 }) { "capabilities" }
    return ProtocolJson.strict.encodeToString(ListSerializer(String.serializer()), list)
}

/** The G3 rule without the 400: a sign-in ignores a name it cannot store (S1-d3). */
fun deviceNameOrNull(name: String): String? {
    val trimmed = name.trim()
    if (trimmed.codePointCount(0, trimmed.length) !in 1..40) return null
    return trimmed.takeIf { it.codePoints().allMatch { c -> Character.getType(c).toByte() !in REFUSED_IN_NAMES } }
}

/**
 * One native sign-in's device fields, validated ([of]): installation ID shape, plan algorithm and schema version, capabilities,
 * the bounded version strings, the G3 name and the install key's shape.
 */
class DeviceLogin private constructor(
    val installationId: String, val platform: Platform, val capabilitiesJson: String, val engineVersion: String?, val planAlgorithmVersion: Int,
    val tzdbVersion: String?, val schemaVersion: Int, val appVersion: String?, val osVersion: String?, val displayName: String?,
    val alarmEnabled: Boolean?, val pushToken: String?, val pushEnvironment: String?,
    /** The app's install key (V11, `POST /devices` only; a PC's pairing has none). */
    val installKey: String? = null,
) {
    companion object {
        fun of(installationId: String, platform: Platform, capabilities: List<String>, engineVersion: String?, planAlgorithmVersion: Int,
               tzdbVersion: String?, schemaVersion: Int, appVersion: String?, osVersion: String?, displayName: String?, strictName: Boolean,
               alarmEnabled: Boolean?, pushToken: String?, pushEnvironment: String?, installKey: String? = null): DeviceLogin {
            if (!INSTALLATION.matches(installationId)) badRequest("INVALID_INSTALLATION_ID")
            if (installKey != null && !INSTALL_KEY.matches(installKey)) badRequest("INVALID_INSTALL_KEY")
            if (planAlgorithmVersion != OccurrenceId.PLAN_ALGORITHM_VERSION) policy("PLAN_ALGORITHM_UNSUPPORTED")
            if (schemaVersion < 1) policy("SCHEMA_UNSUPPORTED")
            // G3: `POST /devices` refuses a name it cannot store (400); a PC's pairing request goes on without it (S1-d3 rule).
            val name = displayName?.let { deviceNameOrNull(it) ?: if (strictName) badRequest("INVALID_DEVICE_NAME") else null }
            return DeviceLogin(installationId, platform, capabilitiesJson(capabilities), engineVersion?.take(64), planAlgorithmVersion, tzdbVersion?.take(32),
                schemaVersion, appVersion?.take(64), osVersion?.take(64), name, alarmEnabled, pushToken, pushEnvironment, installKey)
        }
    }
}

/** Unicode general categories a device name may not contain (G3, S1-d3 review): Cc, Cf, Zl, Zp and unpaired surrogates (Cs). */
/** A web device row's installation ID: random, one per browser sign-in (a browser has no installation of its own). */
fun newWebInstallationId(): String = "web-" + Crypto.token(12)

private val REFUSED_IN_NAMES = setOf(Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SURROGATE)

class Accounts(private val app: App) {
    private val clock get() = app.clock

    private fun requireGoogle(identity: VerifiedIdentity) {
        // MVP is Google-only (FR-003/FR-021): other Firebase providers are not exposed.
        if (identity.signInProvider != "google.com") forbidden("GOOGLE_SIGN_IN_REQUIRED")
    }

    private fun limitIp(ip: String, scope: String) {
        if (!app.limiter.tryHit("$scope:$ip", 30, 10.minutes)) tooMany()
    }

    // ------------------------------------------------------------------ enroll / profile

    /**
     * POST /account/enroll: Firebase identity → service User (FR-003). PRD rev 9 (user decision 2026-11-29): no age check. An older
     * app still sends `age16Confirmed = true` with its policy version: kept as sent — on a new account, and on an existing one that
     * has none yet (review 3) — so that app reads its profile with the field. Anything else about age is neither required nor
     * stored, and values an account already has are never changed or cleared. An older app is not otherwise supported (not yet
     * released): test devices get the new app before the server is deployed (docs/worklog.md).
     */
    suspend fun enroll(req: EnrollRequest, ip: String, requestId: String): ProfileDto {
        limitIp(ip, "enroll")
        val identity = app.verifier.verify(req.idToken)
        requireGoogle(identity)
        listOfNotNull(req.agePolicyVersion, req.termsVersion, req.privacyVersion).forEach { if (!VERSION.matches(it)) badRequest("INVALID_POLICY_VERSION") }
        val olderAppAge = req.age16Confirmed == true && req.agePolicyVersion != null
        val name = validName(req.displayName)
        validLocale(req.uiLanguage); validLocale(req.formatLocale); Zones.requireIana(req.displayZoneId)
        val now = clock.now()
        return app.db.tx {
            val existing = Users.selectAll().where { Users.authSubject eq identity.subject }.forUpdate().singleOrNull()
            if (existing != null) {
                if (existing[Users.deletionStatus] != "ACTIVE") forbidden("ACCOUNT_DELETION_PENDING")
                Users.update({ Users.id eq existing[Users.id] }) {
                    it[termsVersion] = req.termsVersion; it[privacyVersion] = req.privacyVersion
                    if (olderAppAge && existing[Users.age16ConfirmedAt] == null) { it[age16ConfirmedAt] = now; it[agePolicyVersion] = req.agePolicyVersion }
                    it[email] = identity.email; it[updatedAt] = now
                }
                audit(app, requestId, "ENROLL", existing[Users.id], null, null, "UPDATED")
                Users.selectAll().where { Users.id eq existing[Users.id] }.single().toProfile()
            } else {
                val id = UUID.randomUUID()
                Users.insert {
                    it[Users.id] = id; it[authSubject] = identity.subject; it[email] = identity.email; it[displayName] = name
                    it[uiLanguage] = req.uiLanguage; it[formatLocale] = req.formatLocale; it[displayZoneId] = req.displayZoneId
                    it[hourCycle] = req.hourCycle.name
                    it[age16ConfirmedAt] = if (olderAppAge) now else null; it[agePolicyVersion] = if (olderAppAge) req.agePolicyVersion else null
                    it[termsVersion] = req.termsVersion; it[privacyVersion] = req.privacyVersion
                    it[accountEpoch] = 1; it[eventSeq] = 0; it[eventFloor] = 0; it[profileRevision] = 1; it[deletionStatus] = "ACTIVE"
                    it[createdAt] = now; it[updatedAt] = now
                }
                audit(app, requestId, "ENROLL", id, null, null, "CREATED")
                Users.selectAll().where { Users.id eq id }.single().toProfile()
            }
        }
    }

    fun Transaction.profile(userId: UUID): ProfileDto = Users.selectAll().where { Users.id eq userId }.single().toProfile()

    suspend fun getProfile(p: Principal) = app.db.tx(readOnly = true) { profile(p.userId) }

    fun Transaction.updatePreferences(p: Principal, req: PreferencesUpdate): ProfileDto {
        req.uiLanguage?.let { validLocale(it) }; req.formatLocale?.let { validLocale(it) }; req.displayZoneId?.let { Zones.requireIana(it) }
        val row = Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
        if (row[Users.profileRevision] != req.baseRevision) conflict("REVISION_CONFLICT", row[Users.profileRevision])
        Users.update({ Users.id eq p.userId }) {
            req.uiLanguage?.let { v -> it[uiLanguage] = v }; req.formatLocale?.let { v -> it[formatLocale] = v }
            req.displayZoneId?.let { v -> it[displayZoneId] = v }; req.hourCycle?.let { v -> it[hourCycle] = v.name }
            it[profileRevision] = row[Users.profileRevision] + 1; it[updatedAt] = clock.now()
        }
        return profile(p.userId)
    }

    fun Transaction.updateProfile(p: Principal, req: ProfileUpdate): ProfileDto {
        val name = validName(req.displayName)
        val row = Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
        if (row[Users.profileRevision] != req.baseRevision) conflict("REVISION_CONFLICT", row[Users.profileRevision])
        Users.update({ Users.id eq p.userId }) { it[displayName] = name; it[profileRevision] = row[Users.profileRevision] + 1; it[updatedAt] = clock.now() }
        return profile(p.userId)
    }

    // ------------------------------------------------------------------ devices / sessions

    private fun Transaction.activeUserBySubject(subject: String): ResultRow {
        val row = Users.selectAll().where { Users.authSubject eq subject }.forUpdate().singleOrNull() ?: forbidden("ENROLLMENT_REQUIRED")
        if (row[Users.deletionStatus] != "ACTIVE") forbidden("ACCOUNT_DELETION_PENDING")
        return row
    }

    private fun Transaction.countAlarmDevices(userId: UUID, except: UUID?): Long =
        Devices.selectAll().where {
            (Devices.userId eq userId) and (Devices.alarmEnabled eq true) and Devices.revokedAt.isNull() and
                (if (except != null) Devices.id neq except else Devices.id.isNotNull())
        }.count()

    /** Moves an FCM token to [deviceId]: one token never routes to two rows/accounts (PRD 8 타 계정 outbox 전송 금지). */
    private fun Transaction.assignPushToken(deviceId: UUID, token: String?, environment: String?) {
        if (token == null) {
            Devices.update({ Devices.id eq deviceId }) { it[pushTokenCipher] = null; it[pushTokenHash] = null; it[pushEnvironment] = null }
            return
        }
        if (token.length !in 16..4096) badRequest("INVALID_PUSH_TOKEN")
        val hash = Crypto.hmacHex(app.keys.pushTokenIndex, token)
        Devices.update({ (Devices.pushTokenHash eq hash) and (Devices.id neq deviceId) }) { it[pushTokenCipher] = null; it[pushTokenHash] = null }
        Devices.update({ Devices.id eq deviceId }) {
            it[pushTokenCipher] = Crypto.encrypt(app.keys.pushToken, token)
            it[pushTokenHash] = hash; it[pushEnvironment] = environment?.take(32)
        }
    }

    private fun Transaction.newSession(userId: UUID, deviceId: UUID, kind: SessionKind, epoch: Long, accountEpoch: Long, now: Instant,
                                       reauthAt: Instant? = null): Pair<UUID, String> {
        val token = "las_" + Crypto.token(32)
        val id = UUID.randomUUID()
        Sessions.insert {
            it[Sessions.id] = id; it[Sessions.userId] = userId; it[Sessions.deviceId] = deviceId; it[Sessions.kind] = kind.name
            it[tokenHash] = Crypto.sha256Hex(token); it[sessionEpoch] = epoch; it[Sessions.accountEpoch] = accountEpoch
            it[createdAt] = now; it[lastUsedAt] = now; it[Sessions.reauthAt] = reauthAt
            it[expiresAt] = now + if (kind == SessionKind.NATIVE) SessionPolicy.NATIVE_TTL else SessionPolicy.WEB_TTL
        }
        return id to token
    }

    /**
     * POST /devices: installation login with a Google identity. The device rules are [loginDevice]'s, shared with the QR sign-in
     * of a PC ([Pairings.complete]); this one may carry the app's install key (V11).
     */
    suspend fun registerDevice(req: DeviceRegistration, ip: String, requestId: String): DeviceLoginResponse {
        limitIp(ip, "login")
        val identity = app.verifier.verify(req.idToken)
        requireGoogle(identity)
        if (req.platform == Platform.WEB) badRequest("USE_WEB_SESSION")
        val login = DeviceLogin.of(req.installationId, req.platform, req.capabilities, req.engineVersion, req.planAlgorithmVersion, req.tzdbVersion,
            req.schemaVersion, req.appVersion, req.osVersion, req.displayName, strictName = true, req.alarmEnabled, req.pushToken, req.pushEnvironment, req.installKey)
        return app.db.tx { loginDevice(activeUserBySubject(identity.subject), login, requestId) }
    }

    /**
     * The device side of every native sign-in (`POST /devices`, the QR completion): the same (user, installationId) is the same
     * device (idempotent), every login is a new sessionEpoch and the previous session of that device is revoked. Active alarm
     * devices are counted under the user row lock ([user] is read FOR UPDATE by the caller), so concurrent sign-ins cannot exceed
     * the plan's limit (FR-004 422 DEVICE_LIMIT_EXCEEDED, 자동 축출 없음). A device already receiving keeps receiving on re-login
     * even when the account is above a lowered limit (S1-d). An absent alarmEnabled keeps the stored value, off for a new or
     * removed installation (S1-d4); only switching on counts against the plan. [overLimitSignsInOff]: instead of 422, sign in
     * without receiving (the QR completion, whose approval already passed the check: a race must not throw the approval away).
     *
     * A new installation with an install key (V11) that a live device of the account and platform holds is that device again —
     * the same app reinstalled on the same phone, whose earlier installation no longer exists: it takes the row over (its
     * installationId, a new epoch, receiving as it was) instead of filling one more of the plan's devices. Removed rows are not
     * taken over. The key is kept as HMAC(userId:key) only, and on one live row of the account and platform at a time.
     */
    fun Transaction.loginDevice(user: ResultRow, login: DeviceLogin, requestId: String, overLimitSignsInOff: Boolean = false): DeviceLoginResponse {
        val now = clock.now()
        val userId = user[Users.id]
        val keyHash = login.installKey?.let { Crypto.hmacHex(app.keys.installKey, "$userId:$it") }
        val same = Devices.selectAll().where { (Devices.userId eq userId) and (Devices.installationId eq login.installationId) }.forUpdate().singleOrNull()
        // The same app reinstalled on this phone: its earlier row, if the account still has it (never a removed one).
        val previous = if (same != null || keyHash == null) null else Devices.selectAll().where {
            (Devices.userId eq userId) and (Devices.platform eq login.platform.name) and (Devices.installKeyHash eq keyHash) and Devices.revokedAt.isNull()
        }.forUpdate().singleOrNull()
        val existing = same ?: previous
        if (existing != null && existing[Devices.platform] != login.platform.name) conflict("PLATFORM_MISMATCH")
        val wasAlarm = existing != null && existing[Devices.alarmEnabled] && existing[Devices.revokedAt] == null
        var alarm = login.alarmEnabled ?: wasAlarm
        if (alarm && !wasAlarm && !alarmSlotFree(userId, existing?.get(Devices.id))) {
            if (overLimitSignsInOff) alarm = false else policy("DEVICE_LIMIT_EXCEEDED")
        }
        val deviceId = existing?.get(Devices.id) ?: UUID.randomUUID()
        val epoch = (existing?.get(Devices.sessionEpoch) ?: 0) + 1
        // One live row per key and platform (V11 unique index): a key that moved leaves the account's other rows of this
        // platform first (a removed row, an older one); another platform's rows keep theirs.
        if (keyHash != null) Devices.update({
            (Devices.userId eq userId) and (Devices.platform eq login.platform.name) and (Devices.installKeyHash eq keyHash) and (Devices.id neq deviceId)
        }) { it[installKeyHash] = null }
        if (existing == null) {
            Devices.insert {
                it[id] = deviceId; it[Devices.userId] = userId; it[installationId] = login.installationId; it[platform] = login.platform.name
                it[alarmEnabled] = alarm; it[capabilities] = login.capabilitiesJson; it[engineVersion] = login.engineVersion
                it[planAlgorithmVersion] = login.planAlgorithmVersion; it[tzdbVersion] = login.tzdbVersion; it[schemaVersion] = login.schemaVersion
                it[appVersion] = login.appVersion; it[osVersion] = login.osVersion; it[sessionEpoch] = epoch
                it[displayName] = login.displayName; it[lastSeenAt] = now; it[createdAt] = now; it[updatedAt] = now
                it[installKeyHash] = keyHash
            }
        } else {
            Sessions.update({ (Sessions.deviceId eq deviceId) and Sessions.revokedAt.isNull() }) { it[revokedAt] = now }
            Devices.update({ Devices.id eq deviceId }) {
                it[alarmEnabled] = alarm; it[capabilities] = login.capabilitiesJson; it[engineVersion] = login.engineVersion
                it[planAlgorithmVersion] = login.planAlgorithmVersion; it[tzdbVersion] = login.tzdbVersion; it[schemaVersion] = login.schemaVersion
                it[appVersion] = login.appVersion; it[osVersion] = login.osVersion; it[sessionEpoch] = epoch
                // A re-login without a name keeps the stored one (G3).
                if (login.displayName != null) it[displayName] = login.displayName
                if (previous != null) it[installationId] = login.installationId
                if (keyHash != null) it[installKeyHash] = keyHash
                it[revokedAt] = null; it[lastSeenAt] = now; it[updatedAt] = now
            }
        }
        if (login.pushToken != null) assignPushToken(deviceId, login.pushToken, login.pushEnvironment)
        else if (previous != null) assignPushToken(deviceId, null, null) // the earlier installation's address died with it
        val (_, token) = newSession(userId, deviceId, SessionKind.NATIVE, epoch, user[Users.accountEpoch], now)
        notifyUserDevices(userId)
        audit(app, requestId, "DEVICE_LOGIN", userId, "device", deviceId.toString(), when { existing == null -> "CREATED"; previous != null -> "REINSTALLED"; else -> "REUSED" })
        val device = Devices.selectAll().where { Devices.id eq deviceId }.single().toDeviceDto(deviceId)
        return DeviceLoginResponse(device, SessionGrant(userId.toString(), deviceId.toString(), token, epoch, now + SessionPolicy.NATIVE_TTL))
    }

    /** Whether one more alarm device fits the plan of [userId]; [device] (being switched on or signed in again) is not counted. */
    fun Transaction.alarmSlotFree(userId: UUID, device: UUID?): Boolean = countAlarmDevices(userId, device) < entitlements(app, userId).alarmDevices

    /** The active (not deleting) account row of [userId], locked: every device login and limit check runs under it. */
    fun Transaction.activeUserById(userId: UUID): ResultRow? =
        Users.selectAll().where { Users.id eq userId }.forUpdate().singleOrNull()?.takeIf { it[Users.deletionStatus] == "ACTIVE" }

    /**
     * POST /sessions/web: a browser is a WEB device row with alarmEnabled=false and a cookie session (FR-029). The account keeps
     * at most its plan's web sessions (S1-d): older ones are revoked by [replaceOldWebSessions].
     */
    suspend fun webSession(idToken: String, deviceName: String?, ip: String, requestId: String): Pair<WebSessionResponse, String> {
        limitIp(ip, "login")
        val identity = app.verifier.verify(idToken)
        requireGoogle(identity)
        return app.db.tx { loginWeb(activeUserBySubject(identity.subject), deviceName, requestId) }
    }

    /**
     * The web side of every browser sign-in (`POST /sessions/web`, a browser's QR completion — web-qr): a new WEB device row
     * named [deviceName] (G3, dropped when it breaks it) under [installationId], its cookie session, the plan's web sessions
     * kept (FR-031, [replaceOldWebSessions]) and the devices screens told. [user] is the account row, locked by the caller.
     * Returns the answer and the session token (the cookie's value, never in the body). [via] is the WEB_LOGIN audit result.
     */
    fun Transaction.loginWeb(user: ResultRow, deviceName: String?, requestId: String, installationId: String = newWebInstallationId(),
                             via: String = "OK"): Pair<WebSessionResponse, String> {
        val now = clock.now()
        val userId = user[Users.id]
        // Browsers whose sessions expired or ended are retired so WEB rows do not pile up (review M-3).
        sqlUpdate(
            "UPDATE devices SET revoked_at = ?, ringer_enabled_at = NULL, updated_at = ? WHERE user_id = ? AND platform = 'WEB' AND revoked_at IS NULL AND NOT EXISTS " +
                "(SELECT 1 FROM sessions s WHERE s.device_id = devices.id AND s.revoked_at IS NULL AND s.expires_at > ?)", now, now, userId, now)
        val deviceId = UUID.randomUUID()
        Devices.insert {
            it[id] = deviceId; it[Devices.userId] = userId; it[Devices.installationId] = installationId; it[platform] = Platform.WEB.name
            it[alarmEnabled] = false; it[capabilities] = "[]"; it[sessionEpoch] = 1; it[lastSeenAt] = now; it[createdAt] = now; it[updatedAt] = now
            // S1-d3: the browser's own name for this row only. A previous browser row's name is not carried over: a web row is
            // one sign-in, and the server cannot tell whether this is the same browser (docs/s1-verification.md 14.9).
            it[displayName] = deviceName?.let { n -> deviceNameOrNull(n) }
        }
        val (sessionId, token) = newSession(userId, deviceId, SessionKind.WEB, 1, user[Users.accountEpoch], now)
        val replaced = replaceOldWebSessions(userId, deviceId, now, requestId)
        notifyUserDevices(userId)
        audit(app, requestId, "WEB_LOGIN", userId, null, null, via)
        return WebSessionResponse(userId.toString(), deviceId.toString(), csrfToken(sessionId), 1, now + SessionPolicy.WEB_TTL,
            replacedWebSessions = replaced.size.takeIf { it > 0 }, replaced = replaced.takeIf { it.isNotEmpty() }) to token
    }

    /**
     * S1-d: after a web sign-in, keeps the account within its plan's web sessions, [keep] (the new browser) included. The others
     * go oldest sign-in first; each ends like a logout of that browser (row retired, ringing released, its open streams told)
     * with the reason REPLACED_BY_NEW_WEB_SESSION, so that tab's next request gets 401 SESSION_REVOKED with it. Runs under the
     * user row lock, so concurrent sign-ins cannot both stay above the limit. Returns what each was, read before the revocation
     * clears its ringing (S1-d2), latest sign-in first.
     */
    private fun Transaction.replaceOldWebSessions(userId: UUID, keep: UUID, now: Instant, requestId: String): List<ReplacedWebSessionDto> {
        val limit = entitlements(app, userId).webSessions
        val others = sqlQuery(
            """SELECT d.id, d.display_name, d.last_seen_at, d.ringer_enabled_at IS NOT NULL AS ringing, max(s.created_at) AS signed_in
               FROM devices d JOIN sessions s ON s.device_id = d.id
               WHERE d.user_id = ? AND d.platform = 'WEB' AND d.revoked_at IS NULL AND d.id <> ? AND s.revoked_at IS NULL AND s.expires_at > ?
               GROUP BY d.id ORDER BY signed_in DESC, d.id""", userId, keep, now,
        ) { it.uuid("id")!! to ReplacedWebSessionDto(it.getString("display_name"), it.instant("last_seen_at"), it.getBoolean("ringing")) }
        val replaced = others.drop(maxOf(limit - 1, 0))
        for ((device, _) in replaced) {
            revokeDevice(userId, device, now, removeDevice = true, notifyDevice = false, reason = SessionRevokeReason.REPLACED_BY_NEW_WEB_SESSION)
            audit(app, requestId, "WEB_SESSION_REPLACED", userId, "device", device.toString(), "SESSION_LIMIT")
        }
        return replaced.map { it.second }
    }

    fun csrfToken(sessionId: UUID) = Crypto.hmacHex(app.keys.csrf, sessionId.toString())

    /**
     * Resolves `Authorization: Bearer` (native) or the session cookie (web). Any epoch mismatch is 401 (PRD 6.4 세션): a session
     * revoked with a reason the client must show is 401 SESSION_REVOKED + reason (S1-d), everything else 401 UNAUTHENTICATED.
     */
    suspend fun authenticate(bearer: String?, cookie: String?): Principal {
        val (token, kind) = when {
            bearer != null -> bearer to SessionKind.NATIVE
            cookie != null -> cookie to SessionKind.WEB
            else -> unauthorized()
        }
        if (token.length !in 20..200) unauthorized()
        val now = clock.now()
        val hash = Crypto.sha256Hex(token)
        return app.db.tx {
            val row = sqlQuery(
                """SELECT s.id AS session_id, s.user_id, s.device_id, s.kind, s.session_epoch, s.account_epoch, s.reauth_at, s.last_used_at,
                          d.platform, d.alarm_enabled
                   FROM sessions s JOIN devices d ON d.id = s.device_id JOIN users u ON u.id = s.user_id
                   WHERE s.token_hash = ? AND s.revoked_at IS NULL AND s.expires_at > ? AND d.revoked_at IS NULL
                     AND d.session_epoch = s.session_epoch AND u.account_epoch = s.account_epoch AND u.deletion_status = 'ACTIVE'""",
                hash, now,
            ) { rs ->
                Principal(rs.uuid("user_id")!!, rs.uuid("device_id")!!, rs.uuid("session_id")!!, SessionKind.valueOf(rs.getString("kind")),
                    Platform.valueOf(rs.getString("platform")), rs.getLong("session_epoch"), rs.getLong("account_epoch"),
                    rs.getBoolean("alarm_enabled"), rs.instant("reauth_at")) to rs.instant("last_used_at")!!
            }.singleOrNull() ?: refused(hash, kind)
            val (principal, lastUsed) = row
            if (principal.kind != kind) unauthorized()
            if (now - lastUsed > SessionPolicy.TOUCH_INTERVAL) {
                sqlUpdate("UPDATE sessions SET last_used_at = ? WHERE id = ?", now, principal.sessionId)
                sqlUpdate("UPDATE devices SET last_seen_at = ? WHERE id = ?", now, principal.deviceId)
            }
            principal
        }
    }

    /**
     * The 401 for a token that does not authenticate: 401 SESSION_REVOKED + reason when that very token was ended on purpose (S1-d),
     * otherwise 401 UNAUTHENTICATED. Only for the token presented, through its own channel: nothing about other sessions or accounts.
     */
    private fun Transaction.refused(hash: String, kind: SessionKind): Nothing {
        val reason = sqlQuery("SELECT revoked_reason FROM sessions WHERE token_hash = ? AND kind = ? AND revoked_reason IS NOT NULL",
            hash, kind.name) { it.getString(1) }.singleOrNull()
        if (reason != null) throw ApiException(HttpStatusCode.Unauthorized, ApiStatus.SESSION_REVOKED, reason = reason)
        unauthorized()
    }

    /**
     * U14 POST /sessions/refresh (user decision 2026-12-01): a DESKTOP session signed in by QR has no Google token to sign in again
     * silently, so it trades its valid token for a new one (90 days from now, same device and epochs, same re-auth time). The old
     * token ends at once (401 UNAUTHENTICATED, renewable — never SESSION_REVOKED, which would end the account) and keeps a pointer
     * to its successor. A lost answer: the same request (old token, same Idempotency-Key) within
     * [SessionPolicy.REFRESH_REPLAY_WINDOW] gets the same answer again, kept for that only on the old row — sealed and bound to
     * that row and key, cleared by Housekeeping after the window — never in `action_receipts` (Q1 review 1/3: a receipt is the
     * account's for 30 days, not this session's). Every other call with a valid token rotates. Other platforms 403
     * SESSION_REFRESH_UNSUPPORTED (Android signs in again with Google); at most [SessionPolicy.REFRESH_PER_HOUR] per device.
     * Returns the answer's JSON and whether it was replayed.
     */
    suspend fun refreshSession(bearer: String?, key: String?, requestId: String): Pair<String, Boolean> {
        if (bearer == null || bearer.length !in 20..200) unauthorized()
        val idemKey = requireIdempotencyKey(key)
        val hash = Crypto.sha256Hex(bearer)
        val keyHash = Crypto.sha256Hex(idemKey)
        val now = clock.now()
        return app.db.tx {
            val s = sqlQuery(
                """SELECT s.id, s.user_id, s.device_id, s.session_epoch, s.account_epoch, s.reauth_at, s.revoked_at, s.expires_at, s.rotated_to,
                          s.rotated_key_hash, s.rotated_grant, d.platform
                   FROM sessions s JOIN devices d ON d.id = s.device_id JOIN users u ON u.id = s.user_id
                   WHERE s.token_hash = ? AND s.kind = 'NATIVE' AND d.revoked_at IS NULL AND d.session_epoch = s.session_epoch
                     AND u.account_epoch = s.account_epoch AND u.deletion_status = 'ACTIVE'
                   FOR UPDATE OF s""", hash,
            ) { rs ->
                RefreshRow(rs.uuid("id")!!, rs.uuid("user_id")!!, rs.uuid("device_id")!!, rs.getLong("session_epoch"), rs.getLong("account_epoch"),
                    rs.instant("reauth_at"), rs.instant("revoked_at"), rs.instant("expires_at")!!, rs.uuid("rotated_to"), rs.getString("rotated_key_hash"),
                    rs.getBytes("rotated_grant"), Platform.valueOf(rs.getString("platform")))
            }.singleOrNull() ?: refused(hash, SessionKind.NATIVE)
            val revokedAt = s.revokedAt
            when {
                revokedAt == null && s.expiresAt > now -> {
                    if (s.platform != Platform.DESKTOP) forbidden("SESSION_REFRESH_UNSUPPORTED")
                    if (!app.limiter.tryHit("session-refresh:${s.deviceId}", SessionPolicy.REFRESH_PER_HOUR, 1.hours)) tooMany()
                    val (newId, token) = newSession(s.userId, s.deviceId, SessionKind.NATIVE, s.sessionEpoch, s.accountEpoch, now, s.reauthAt)
                    val answer = encode(SessionGrant(s.userId.toString(), s.deviceId.toString(), token, s.sessionEpoch, now + SessionPolicy.NATIVE_TTL))
                    Sessions.update({ Sessions.id eq s.id }) {
                        it[Sessions.revokedAt] = now; it[rotatedTo] = newId; it[rotatedKeyHash] = keyHash
                        it[rotatedGrant] = Crypto.encrypt(app.keys.sessionReplay, answer, refreshAad(s.id, keyHash))
                    }
                    audit(app, requestId, "SESSION_REFRESH", s.userId, "device", s.deviceId.toString(), "OK")
                    answer to false
                }
                // Replay only: this very row's refresh, this very key, its successor still the device's live session.
                s.rotatedTo != null && revokedAt != null && now - revokedAt <= SessionPolicy.REFRESH_REPLAY_WINDOW && s.rotatedGrant != null &&
                    s.rotatedKeyHash != null && Crypto.constantTimeEquals(s.rotatedKeyHash, keyHash) &&
                    sqlQuery("SELECT 1 FROM sessions WHERE id = ? AND revoked_at IS NULL AND expires_at > ?", s.rotatedTo, now) { true }.isNotEmpty() -> {
                    val answer = runCatching { Crypto.decrypt(app.keys.sessionReplay, s.rotatedGrant, refreshAad(s.id, keyHash)) }.getOrNull() ?: unauthorized()
                    answer to true
                }
                else -> refused(hash, SessionKind.NATIVE)
            }
        }
    }

    private fun refreshAad(sessionId: UUID, keyHash: String) = "session_refresh:v1\n$sessionId\n$keyHash".encodeToByteArray()

    private class RefreshRow(val id: UUID, val userId: UUID, val deviceId: UUID, val sessionEpoch: Long, val accountEpoch: Long, val reauthAt: Instant?,
                             val revokedAt: Instant?, val expiresAt: Instant, val rotatedTo: UUID?, val rotatedKeyHash: String?, val rotatedGrant: ByteArray?,
                             val platform: Platform)

    /**
     * POST /sessions/reauth (PRD 7.2 최근 재인증): the window is measured from the token's auth_time (the actual Google
     * sign-in), not from this call or the token's iat, so a force-refreshed token cannot extend it (review M-2).
     */
    suspend fun reauth(p: Principal, idToken: String, requestId: String): ReauthResponse {
        val identity = app.verifier.verify(idToken)
        requireGoogle(identity)
        val now = clock.now()
        return app.db.tx {
            val subject = Users.selectAll().where { Users.id eq p.userId }.single()[Users.authSubject]
            if (subject != identity.subject) forbidden("REAUTH_SUBJECT_MISMATCH")
            if (identity.authTime > now + 1.minutes || now - identity.authTime > SessionPolicy.REAUTH_WINDOW) unauthorized("REAUTH_STALE")
            Sessions.update({ Sessions.id eq p.sessionId }) { it[reauthAt] = identity.authTime }
            audit(app, requestId, "REAUTH", p.userId, null, null, "OK")
            ReauthResponse(identity.authTime + SessionPolicy.REAUTH_WINDOW)
        }
    }

    fun requireRecentReauth(p: Principal) {
        val at = p.reauthAt ?: unauthorized("REAUTH_REQUIRED")
        if (clock.now() - at > SessionPolicy.REAUTH_WINDOW) unauthorized("REAUTH_REQUIRED")
    }

    /**
     * Revokes one device's session and routing (logout / DELETE /devices/{id}); the journal survives restores. A browser's ringing
     * registration ends with its session (S1-d). [reason] ([SessionRevokeReason]) is kept on the revoked sessions so their next
     * request is 401 SESSION_REVOKED + reason, and rides on the SESSION_REVOKED push (S1-d5). Every explicit end passes one; the
     * same installation's newer login does not revoke through here (its old token stays a renewable 401 UNAUTHENTICATED).
     */
    fun Transaction.revokeDevice(userId: UUID, deviceId: UUID, now: Instant, removeDevice: Boolean, notifyDevice: Boolean, reason: String? = null) {
        val device = Devices.selectAll().where { (Devices.id eq deviceId) and (Devices.userId eq userId) }.forUpdate().singleOrNull() ?: notFound()
        val oldEpoch = device[Devices.sessionEpoch]
        Sessions.update({ (Sessions.deviceId eq deviceId) and Sessions.revokedAt.isNull() }) {
            it[revokedAt] = now
            if (reason != null) it[revokedReason] = reason
        }
        Devices.update({ Devices.id eq deviceId }) {
            it[sessionEpoch] = oldEpoch + 1; it[updatedAt] = now; it[ringerEnabledAt] = null
            if (removeDevice) { it[revokedAt] = now; it[alarmEnabled] = false }
        }
        if (notifyDevice && device[Devices.platform] == Platform.ANDROID.name) emitSessionRevoked(app, userId, deviceId, oldEpoch, reason)
        else {
            // M10 L3: a desktop has no FCM token; it learns of the end from the durable event (`GET /sync`) and its SSE stream.
            if (notifyDevice && device[Devices.platform] == Platform.DESKTOP.name) emitSessionRevoked(app, userId, deviceId, oldEpoch, reason)
            assignPushToken(deviceId, null, null)
        }
        notifyUser(userId) // open SSE streams re-check their session now (review M-5)
        notifyUserDevices(userId)
        journal(app, if (removeDevice) "DEVICE_REVOKED" else "SESSION_REVOKED", userId, deviceId.toString(), null, oldEpoch + 1)
    }

    fun Transaction.revokeSessions(p: Principal, scope: RevokeScope, requestId: String) {
        val now = clock.now()
        when (scope) {
            RevokeScope.CURRENT -> revokeDevice(p.userId, p.deviceId, now, removeDevice = p.kind == SessionKind.WEB, notifyDevice = false,
                reason = SessionRevokeReason.SIGNED_OUT)
            RevokeScope.ALL -> {
                val user = Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
                Users.update({ Users.id eq p.userId }) { it[accountEpoch] = user[Users.accountEpoch] + 1; it[updatedAt] = now }
                val devices = Devices.selectAll().where { (Devices.userId eq p.userId) and Devices.revokedAt.isNull() }.map { it[Devices.id] }
                for (d in devices) revokeDevice(p.userId, d, now, removeDevice = false, notifyDevice = d != p.deviceId,
                    reason = if (d == p.deviceId) SessionRevokeReason.SIGNED_OUT else SessionRevokeReason.REMOTE_SIGN_OUT)
                journal(app, "ACCOUNT_SESSIONS_REVOKED", p.userId, null, null, user[Users.accountEpoch] + 1)
            }
        }
        audit(app, requestId, "SESSION_REVOKE", p.userId, null, null, scope.name)
    }

    /**
     * GET /devices with the G1 summary: alarms the device should hold that are not applied yet (PENDING/SENT) or FAILED, and the
     * plan's limits (S1-d).
     */
    fun Transaction.listDevices(p: Principal): DeviceList {
        val rows = liveDevices(app, p.userId)
        val limits = entitlements(app, p.userId)
        val alarmRows = rows.filter { it[Devices.platform] != Platform.WEB.name }
        val states = applyStates(p.userId, with(Alarms(app)) { participatingAlarms(p.userId) }, alarmRows).entries.groupBy({ it.key.first }, { it.value.applyState })
        return DeviceList(rows.map { r ->
            val dto = r.toDeviceDto(p.deviceId)
            if (r[Devices.platform] == Platform.WEB.name) dto else {
                val mine = states[r[Devices.id]].orEmpty()
                dto.copy(pendingAlarms = mine.count { it == ApplyState.PENDING || it == ApplyState.SENT }, failedAlarms = mine.count { it == ApplyState.FAILED })
            }
        }, rows.count { it[Devices.alarmEnabled] }, limits.alarmDevices,
            activeWebRingers = rows.count { it[Devices.platform] == Platform.WEB.name && it[Devices.ringerEnabledAt] != null },
            webRingerLimit = limits.webRingers, webSessionLimit = limits.webSessions)
    }

    fun Transaction.updateDevice(p: Principal, deviceId: UUID, req: DeviceUpdate, requestId: String): DeviceDto {
        Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
        val device = Devices.selectAll().where { (Devices.id eq deviceId) and (Devices.userId eq p.userId) and Devices.revokedAt.isNull() }
            .forUpdate().singleOrNull() ?: notFound()
        val now = clock.now()
        if (req.alarmEnabled == true && !device[Devices.alarmEnabled]) {
            if (device[Devices.platform] == Platform.WEB.name) policy("WEB_CANNOT_RECEIVE_ALARMS")
            if (countAlarmDevices(p.userId, deviceId) >= entitlements(app, p.userId).alarmDevices) policy("DEVICE_LIMIT_EXCEEDED")
        }
        if (req.planAlgorithmVersion != null && req.planAlgorithmVersion != OccurrenceId.PLAN_ALGORITHM_VERSION) policy("PLAN_ALGORITHM_UNSUPPORTED")
        val name = req.displayName?.let { validDeviceName(it) }
        if (req.alarmEnabled == false && device[Devices.alarmEnabled] && deviceId != p.deviceId) {
            // G4: tell the device being switched off before it leaves the push set (emit only pushes alarm-enabled devices).
            emitFetchHint(app, p.userId, SyncFetchReason.DEVICE_DISABLED, deviceId, device[Devices.sessionEpoch], push = PushRoute.ONLY_DEVICE, onlyDevice = deviceId)
        }
        Devices.update({ Devices.id eq deviceId }) {
            req.alarmEnabled?.let { v -> it[alarmEnabled] = v }
            req.capabilities?.let { v -> it[capabilities] = capabilitiesJson(v) }
            req.engineVersion?.let { v -> it[engineVersion] = v.take(64) }
            req.planAlgorithmVersion?.let { v -> it[planAlgorithmVersion] = v }
            req.tzdbVersion?.let { v -> it[tzdbVersion] = v.take(32) }
            req.schemaVersion?.let { v -> it[schemaVersion] = v }
            req.appVersion?.let { v -> it[appVersion] = v.take(64) }
            req.osVersion?.let { v -> it[osVersion] = v.take(64) }
            name?.let { v -> it[displayName] = v }
            it[updatedAt] = now
        }
        if (req.clearPushToken) assignPushToken(deviceId, null, null)
        else if (req.pushToken != null) {
            if (device[Devices.platform] == Platform.WEB.name) policy("WEB_HAS_NO_PUSH")
            assignPushToken(deviceId, req.pushToken, req.pushEnvironment)
        }
        notifyUserDevices(p.userId)
        return Devices.selectAll().where { Devices.id eq deviceId }.single().toDeviceDto(p.deviceId)
    }

    /**
     * G12 POST /devices/{id}/resync ("다시 보내기"): a fresh SYNC_FETCH_HINT(RESYNC) pushed to that own alarm device only, so it
     * re-reads its state over REST and reports what it applied (AckBatch.alarms). The hint's revision is the user's log position,
     * so every resync is a new aggregate revision. Rate limited per device; nothing else changes.
     */
    fun Transaction.resync(p: Principal, deviceId: UUID, requestId: String) {
        val device = Devices.selectAll().where { (Devices.id eq deviceId) and (Devices.userId eq p.userId) and Devices.revokedAt.isNull() }
            .forUpdate().singleOrNull() ?: notFound()
        if (device[Devices.platform] == Platform.WEB.name) policy("WEB_CANNOT_RECEIVE_ALARMS")
        if (!device[Devices.alarmEnabled]) policy("DEVICE_NOT_ALARM_ENABLED")
        if (!app.limiter.tryHit("resync:$deviceId", RESYNC_PER_10_MINUTES, 10.minutes)) tooMany()
        val position = Users.selectAll().where { Users.id eq p.userId }.single()[Users.eventSeq] + 1
        emitFetchHint(app, p.userId, SyncFetchReason.RESYNC, deviceId, position, push = PushRoute.ONLY_DEVICE, onlyDevice = deviceId)
        audit(app, requestId, "DEVICE_RESYNC", p.userId, "device", deviceId.toString(), "OK")
    }

    /**
     * S1-d PUT /devices/{id}/ringer (FR-030 “이 브라우저에서 울리기”): registers or releases one of the caller's live browser rows.
     * On is that browser's own session only (403 RINGER_SELF_ONLY) and is counted against the plan under the user row lock
     * (422 RINGER_LIMIT_EXCEEDED with the browsers ringing now). Off works from any own session — another browser or the app —
     * so a browser left ringing elsewhere can be released. Idempotent; device screens refresh (G10) and a released browser's
     * `/ring-plan` answers 403 RINGER_NOT_ENABLED.
     */
    fun Transaction.setRinger(p: Principal, deviceId: UUID, req: RingerUpdate, requestId: String): DeviceDto {
        Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
        val live = liveDevices(app, p.userId)
        if (live.none { it[Devices.id] == deviceId }) notFound()
        val device = Devices.selectAll().where { (Devices.id eq deviceId) and Devices.revokedAt.isNull() }.forUpdate().singleOrNull() ?: notFound()
        if (device[Devices.platform] != Platform.WEB.name) policy("RINGER_WEB_ONLY")
        if (req.enabled && (p.kind != SessionKind.WEB || p.deviceId != deviceId)) forbidden("RINGER_SELF_ONLY")
        val on = device[Devices.ringerEnabledAt] != null
        if (req.enabled != on) {
            if (req.enabled) {
                val ringing = live.filter { it[Devices.platform] == Platform.WEB.name && it[Devices.ringerEnabledAt] != null && it[Devices.id] != deviceId }
                if (ringing.size >= entitlements(app, p.userId).webRingers) {
                    throw ApiException(HttpStatusCode.UnprocessableEntity, "RINGER_LIMIT_EXCEEDED", activeRingers = ringing.map { it.toDeviceDto(p.deviceId) })
                }
            }
            val now = clock.now()
            Devices.update({ Devices.id eq deviceId }) { it[ringerEnabledAt] = if (req.enabled) now else null; it[updatedAt] = now }
            notifyUserDevices(p.userId)
            audit(app, requestId, "WEB_RINGER", p.userId, "device", deviceId.toString(), if (req.enabled) "ON" else "OFF")
        }
        return Devices.selectAll().where { Devices.id eq deviceId }.single().toDeviceDto(p.deviceId)
    }

    /** S1-d: `/ring-plan` answers a web session only while its browser is registered to ring; native sessions as before. */
    fun Transaction.requireRinger(p: Principal) {
        if (p.kind != SessionKind.WEB) return
        if (Devices.selectAll().where { Devices.id eq p.deviceId }.single()[Devices.ringerEnabledAt] == null) forbidden("RINGER_NOT_ENABLED")
    }

    /**
     * G3: the device's model name as the user reads it, stored in devices.display_name: 1..40 code points after trimming, without
     * control characters (Cc), format characters (Cf: bidi controls such as U+202E, zero-width U+200B/U+200D), line or paragraph
     * separators (Zl/Zp) or unpaired surrogates — none of them may reorder, hide or break the name where others read it.
     */
    private fun validDeviceName(name: String): String = deviceNameOrNull(name) ?: badRequest("INVALID_DEVICE_NAME")


    private fun validName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.codePointCount(0, trimmed.length) !in 1..40 || trimmed.any { it.isISOControl() }) badRequest("INVALID_DISPLAY_NAME")
        return trimmed
    }

    private fun validLocale(tag: String) {
        if (tag.length !in 2..35 || !Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*").matches(tag)) badRequest("INVALID_LOCALE")
        if (Locale.forLanguageTag(tag).language.isEmpty()) badRequest("INVALID_LOCALE")
    }

}

/** Devices the user still has: not revoked, and a browser only while it holds a live session (review M-3). */
fun Transaction.liveDevices(app: App, userId: UUID): List<ResultRow> {
    val now = app.clock.now()
    val liveWeb = sqlQuery(
        "SELECT DISTINCT s.device_id FROM sessions s JOIN devices d ON d.id = s.device_id WHERE d.user_id = ? AND d.platform = 'WEB' " +
            "AND s.revoked_at IS NULL AND s.expires_at > ?", userId, now) { it.uuid("device_id")!! }.toSet()
    return Devices.selectAll().where { (Devices.userId eq userId) and Devices.revokedAt.isNull() }.toList()
        .filter { it[Devices.platform] != Platform.WEB.name || it[Devices.id] in liveWeb }
}
