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
import app.larmu.server.http.badRequest
import app.larmu.server.http.conflict
import app.larmu.server.http.forbidden
import app.larmu.server.http.notFound
import app.larmu.server.http.policy
import app.larmu.server.http.tooMany
import app.larmu.server.http.unauthorized
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.Zones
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
import app.larmu.shared.protocol.RevokeScope
import app.larmu.shared.protocol.SessionGrant
import app.larmu.shared.protocol.ApplyState
import app.larmu.shared.protocol.SyncFetchReason
import app.larmu.shared.protocol.WebSessionResponse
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
}

private val INSTALLATION = Regex("[A-Za-z0-9._-]{8,128}")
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
)

private fun capabilitiesJson(list: List<String>): String {
    require(list.size <= 32 && list.all { it.length in 1..64 }) { "capabilities" }
    return ProtocolJson.strict.encodeToString(ListSerializer(String.serializer()), list)
}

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

    /** POST /account/enroll: Firebase identity + explicit 16+ self-confirmation → service User (FR-003/026). */
    suspend fun enroll(req: EnrollRequest, ip: String, requestId: String): ProfileDto {
        limitIp(ip, "enroll")
        val identity = app.verifier.verify(req.idToken)
        requireGoogle(identity)
        if (req.age16Confirmed != true) {
            app.db.tx { audit(app, requestId, "ENROLL", null, "subject", identity.subject, "AGE_REQUIRED") }
            forbidden("AGE_REQUIRED")
        }
        listOf(req.agePolicyVersion, req.termsVersion, req.privacyVersion).forEach { if (!VERSION.matches(it)) badRequest("INVALID_POLICY_VERSION") }
        val name = validName(req.displayName)
        validLocale(req.uiLanguage); validLocale(req.formatLocale); Zones.requireIana(req.displayZoneId)
        val now = clock.now()
        return app.db.tx {
            val existing = Users.selectAll().where { Users.authSubject eq identity.subject }.forUpdate().singleOrNull()
            if (existing != null) {
                if (existing[Users.deletionStatus] != "ACTIVE") forbidden("ACCOUNT_DELETION_PENDING")
                Users.update({ Users.id eq existing[Users.id] }) {
                    it[agePolicyVersion] = req.agePolicyVersion; it[termsVersion] = req.termsVersion; it[privacyVersion] = req.privacyVersion
                    it[email] = identity.email; it[updatedAt] = now
                }
                audit(app, requestId, "ENROLL", existing[Users.id], null, null, "UPDATED")
                Users.selectAll().where { Users.id eq existing[Users.id] }.single().toProfile()
            } else {
                val id = UUID.randomUUID()
                Users.insert {
                    it[Users.id] = id; it[authSubject] = identity.subject; it[email] = identity.email; it[displayName] = name
                    it[uiLanguage] = req.uiLanguage; it[formatLocale] = req.formatLocale; it[displayZoneId] = req.displayZoneId
                    it[hourCycle] = req.hourCycle.name; it[age16ConfirmedAt] = now; it[agePolicyVersion] = req.agePolicyVersion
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

    private fun Transaction.newSession(userId: UUID, deviceId: UUID, kind: SessionKind, epoch: Long, accountEpoch: Long, now: Instant): Pair<UUID, String> {
        val token = "las_" + Crypto.token(32)
        val id = UUID.randomUUID()
        Sessions.insert {
            it[Sessions.id] = id; it[Sessions.userId] = userId; it[Sessions.deviceId] = deviceId; it[Sessions.kind] = kind.name
            it[tokenHash] = Crypto.sha256Hex(token); it[sessionEpoch] = epoch; it[Sessions.accountEpoch] = accountEpoch
            it[createdAt] = now; it[lastUsedAt] = now
            it[expiresAt] = now + if (kind == SessionKind.NATIVE) SessionPolicy.NATIVE_TTL else SessionPolicy.WEB_TTL
        }
        return id to token
    }

    /**
     * POST /devices: installation login. The same (user, installationId) is the same device (idempotent), every login is a
     * new sessionEpoch and the previous session of that device is revoked. Active alarm devices are counted under the user
     * row lock, so concurrent registrations cannot exceed 5 (FR-004 422 DEVICE_LIMIT_EXCEEDED, 자동 축출 없음).
     */
    suspend fun registerDevice(req: DeviceRegistration, ip: String, requestId: String): DeviceLoginResponse {
        limitIp(ip, "login")
        val identity = app.verifier.verify(req.idToken)
        requireGoogle(identity)
        if (req.platform == Platform.WEB) badRequest("USE_WEB_SESSION")
        if (!INSTALLATION.matches(req.installationId)) badRequest("INVALID_INSTALLATION_ID")
        if (req.planAlgorithmVersion != OccurrenceId.PLAN_ALGORITHM_VERSION) policy("PLAN_ALGORITHM_UNSUPPORTED")
        if (req.schemaVersion < 1) policy("SCHEMA_UNSUPPORTED")
        val name = req.displayName?.let { validDeviceName(it) }
        val caps = capabilitiesJson(req.capabilities)
        val now = clock.now()
        return app.db.tx {
            val user = activeUserBySubject(identity.subject)
            val userId = user[Users.id]
            val existing = Devices.selectAll().where { (Devices.userId eq userId) and (Devices.installationId eq req.installationId) }.forUpdate().singleOrNull()
            if (existing != null && existing[Devices.platform] != req.platform.name) conflict("PLATFORM_MISMATCH")
            val wasAlarm = existing != null && existing[Devices.alarmEnabled] && existing[Devices.revokedAt] == null
            if (req.alarmEnabled && !wasAlarm && countAlarmDevices(userId, existing?.get(Devices.id)) >= Limits.ALARM_DEVICES) policy("DEVICE_LIMIT_EXCEEDED")
            val deviceId = existing?.get(Devices.id) ?: UUID.randomUUID()
            val epoch = (existing?.get(Devices.sessionEpoch) ?: 0) + 1
            if (existing == null) {
                Devices.insert {
                    it[id] = deviceId; it[Devices.userId] = userId; it[installationId] = req.installationId; it[platform] = req.platform.name
                    it[alarmEnabled] = req.alarmEnabled; it[capabilities] = caps; it[engineVersion] = req.engineVersion?.take(64)
                    it[planAlgorithmVersion] = req.planAlgorithmVersion; it[tzdbVersion] = req.tzdbVersion?.take(32); it[schemaVersion] = req.schemaVersion
                    it[appVersion] = req.appVersion?.take(64); it[osVersion] = req.osVersion?.take(64); it[sessionEpoch] = epoch
                    it[displayName] = name; it[lastSeenAt] = now; it[createdAt] = now; it[updatedAt] = now
                }
            } else {
                Sessions.update({ (Sessions.deviceId eq deviceId) and Sessions.revokedAt.isNull() }) { it[revokedAt] = now }
                Devices.update({ Devices.id eq deviceId }) {
                    it[alarmEnabled] = req.alarmEnabled; it[capabilities] = caps; it[engineVersion] = req.engineVersion?.take(64)
                    it[planAlgorithmVersion] = req.planAlgorithmVersion; it[tzdbVersion] = req.tzdbVersion?.take(32); it[schemaVersion] = req.schemaVersion
                    it[appVersion] = req.appVersion?.take(64); it[osVersion] = req.osVersion?.take(64); it[sessionEpoch] = epoch
                    // A re-login without a name keeps the stored one (G3).
                    if (name != null) it[displayName] = name
                    it[revokedAt] = null; it[lastSeenAt] = now; it[updatedAt] = now
                }
            }
            if (req.pushToken != null) assignPushToken(deviceId, req.pushToken, req.pushEnvironment)
            val (_, token) = newSession(userId, deviceId, SessionKind.NATIVE, epoch, user[Users.accountEpoch], now)
            notifyUserDevices(userId)
            audit(app, requestId, "DEVICE_LOGIN", userId, "device", deviceId.toString(), if (existing == null) "CREATED" else "REUSED")
            val device = Devices.selectAll().where { Devices.id eq deviceId }.single().toDeviceDto(deviceId)
            DeviceLoginResponse(device, SessionGrant(userId.toString(), deviceId.toString(), token, epoch, now + SessionPolicy.NATIVE_TTL))
        }
    }

    /** POST /sessions/web: a browser is a WEB device row with alarmEnabled=false and a cookie session (FR-029). */
    suspend fun webSession(idToken: String, ip: String, requestId: String): Pair<WebSessionResponse, String> {
        limitIp(ip, "login")
        val identity = app.verifier.verify(idToken)
        requireGoogle(identity)
        val now = clock.now()
        return app.db.tx {
            val user = activeUserBySubject(identity.subject)
            val userId = user[Users.id]
            // Browsers whose sessions expired or ended are retired so WEB rows do not pile up (review M-3).
            sqlUpdate(
                "UPDATE devices SET revoked_at = ?, updated_at = ? WHERE user_id = ? AND platform = 'WEB' AND revoked_at IS NULL AND NOT EXISTS " +
                    "(SELECT 1 FROM sessions s WHERE s.device_id = devices.id AND s.revoked_at IS NULL AND s.expires_at > ?)", now, now, userId, now)
            val deviceId = UUID.randomUUID()
            Devices.insert {
                it[id] = deviceId; it[Devices.userId] = userId; it[installationId] = "web-" + Crypto.token(12); it[platform] = Platform.WEB.name
                it[alarmEnabled] = false; it[capabilities] = "[]"; it[sessionEpoch] = 1; it[lastSeenAt] = now; it[createdAt] = now; it[updatedAt] = now
            }
            val (sessionId, token) = newSession(userId, deviceId, SessionKind.WEB, 1, user[Users.accountEpoch], now)
            notifyUserDevices(userId)
            audit(app, requestId, "WEB_LOGIN", userId, null, null, "OK")
            WebSessionResponse(userId.toString(), deviceId.toString(), csrfToken(sessionId), 1, now + SessionPolicy.WEB_TTL) to token
        }
    }

    fun csrfToken(sessionId: UUID) = Crypto.hmacHex(app.keys.csrf, sessionId.toString())

    /** Resolves `Authorization: Bearer` (native) or the session cookie (web). Any epoch mismatch is 401 (PRD 6.4 세션). */
    suspend fun authenticate(bearer: String?, cookie: String?): Principal {
        val (token, kind) = when {
            bearer != null -> bearer to SessionKind.NATIVE
            cookie != null -> cookie to SessionKind.WEB
            else -> unauthorized()
        }
        if (token.length !in 20..200) unauthorized()
        val now = clock.now()
        return app.db.tx {
            val row = sqlQuery(
                """SELECT s.id AS session_id, s.user_id, s.device_id, s.kind, s.session_epoch, s.account_epoch, s.reauth_at, s.last_used_at,
                          d.platform, d.alarm_enabled
                   FROM sessions s JOIN devices d ON d.id = s.device_id JOIN users u ON u.id = s.user_id
                   WHERE s.token_hash = ? AND s.revoked_at IS NULL AND s.expires_at > ? AND d.revoked_at IS NULL
                     AND d.session_epoch = s.session_epoch AND u.account_epoch = s.account_epoch AND u.deletion_status = 'ACTIVE'""",
                Crypto.sha256Hex(token), now,
            ) { rs ->
                Principal(rs.uuid("user_id")!!, rs.uuid("device_id")!!, rs.uuid("session_id")!!, SessionKind.valueOf(rs.getString("kind")),
                    Platform.valueOf(rs.getString("platform")), rs.getLong("session_epoch"), rs.getLong("account_epoch"),
                    rs.getBoolean("alarm_enabled"), rs.instant("reauth_at")) to rs.instant("last_used_at")!!
            }.singleOrNull() ?: unauthorized()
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

    /** Revokes one device's session and routing (logout / DELETE /devices/{id}); the journal survives restores. */
    fun Transaction.revokeDevice(userId: UUID, deviceId: UUID, now: Instant, removeDevice: Boolean, notifyDevice: Boolean) {
        val device = Devices.selectAll().where { (Devices.id eq deviceId) and (Devices.userId eq userId) }.forUpdate().singleOrNull() ?: notFound()
        val oldEpoch = device[Devices.sessionEpoch]
        Sessions.update({ (Sessions.deviceId eq deviceId) and Sessions.revokedAt.isNull() }) { it[revokedAt] = now }
        Devices.update({ Devices.id eq deviceId }) {
            it[sessionEpoch] = oldEpoch + 1; it[updatedAt] = now
            if (removeDevice) { it[revokedAt] = now; it[alarmEnabled] = false }
        }
        if (notifyDevice && device[Devices.platform] == Platform.ANDROID.name) emitSessionRevoked(app, userId, deviceId, oldEpoch)
        else assignPushToken(deviceId, null, null)
        notifyUser(userId) // open SSE streams re-check their session now (review M-5)
        notifyUserDevices(userId)
        journal(app, if (removeDevice) "DEVICE_REVOKED" else "SESSION_REVOKED", userId, deviceId.toString(), null, oldEpoch + 1)
    }

    fun Transaction.revokeSessions(p: Principal, scope: RevokeScope, requestId: String) {
        val now = clock.now()
        when (scope) {
            RevokeScope.CURRENT -> revokeDevice(p.userId, p.deviceId, now, removeDevice = p.kind == SessionKind.WEB, notifyDevice = false)
            RevokeScope.ALL -> {
                val user = Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
                Users.update({ Users.id eq p.userId }) { it[accountEpoch] = user[Users.accountEpoch] + 1; it[updatedAt] = now }
                val devices = Devices.selectAll().where { (Devices.userId eq p.userId) and Devices.revokedAt.isNull() }.map { it[Devices.id] }
                for (d in devices) revokeDevice(p.userId, d, now, removeDevice = false, notifyDevice = d != p.deviceId)
                journal(app, "ACCOUNT_SESSIONS_REVOKED", p.userId, null, null, user[Users.accountEpoch] + 1)
            }
        }
        audit(app, requestId, "SESSION_REVOKE", p.userId, null, null, scope.name)
    }

    /** GET /devices with the G1 summary: alarms the device should hold that are not applied yet (PENDING/SENT) or FAILED. */
    fun Transaction.listDevices(p: Principal): DeviceList {
        val rows = liveDevices(app, p.userId)
        val alarmRows = rows.filter { it[Devices.platform] != Platform.WEB.name }
        val states = applyStates(p.userId, with(Alarms(app)) { participatingAlarms(p.userId) }, alarmRows).entries.groupBy({ it.key.first }, { it.value.applyState })
        return DeviceList(rows.map { r ->
            val dto = r.toDeviceDto(p.deviceId)
            if (r[Devices.platform] == Platform.WEB.name) dto else {
                val mine = states[r[Devices.id]].orEmpty()
                dto.copy(pendingAlarms = mine.count { it == ApplyState.PENDING || it == ApplyState.SENT }, failedAlarms = mine.count { it == ApplyState.FAILED })
            }
        }, rows.count { it[Devices.alarmEnabled] }, Limits.ALARM_DEVICES)
    }

    fun Transaction.updateDevice(p: Principal, deviceId: UUID, req: DeviceUpdate, requestId: String): DeviceDto {
        Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
        val device = Devices.selectAll().where { (Devices.id eq deviceId) and (Devices.userId eq p.userId) and Devices.revokedAt.isNull() }
            .forUpdate().singleOrNull() ?: notFound()
        val now = clock.now()
        if (req.alarmEnabled == true && !device[Devices.alarmEnabled]) {
            if (device[Devices.platform] == Platform.WEB.name) policy("WEB_CANNOT_RECEIVE_ALARMS")
            if (countAlarmDevices(p.userId, deviceId) >= Limits.ALARM_DEVICES) policy("DEVICE_LIMIT_EXCEEDED")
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

    /** G3: the device's model name as the user reads it (1..40 code points after trimming), stored in devices.display_name. */
    private fun validDeviceName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.codePointCount(0, trimmed.length) !in 1..40 || trimmed.any { it.isISOControl() }) badRequest("INVALID_DEVICE_NAME")
        return trimmed
    }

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
