package app.larmu.server.service

import app.larmu.server.Crypto
import app.larmu.server.db.DevicePairings
import app.larmu.server.db.Devices
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.db.uuid
import app.larmu.server.http.badRequest
import app.larmu.server.http.conflict
import app.larmu.server.http.forbidden
import app.larmu.server.http.gone
import app.larmu.server.http.notFound
import app.larmu.server.http.policy
import app.larmu.server.http.tooMany
import app.larmu.server.http.unauthorized
import app.larmu.shared.protocol.DeviceLoginResponse
import app.larmu.shared.protocol.PairingApprove
import app.larmu.shared.protocol.PairingCreate
import app.larmu.shared.protocol.PairingCreated
import app.larmu.shared.protocol.PairingLink
import app.larmu.shared.protocol.PairingPreview
import app.larmu.shared.protocol.PairingState
import app.larmu.shared.protocol.PairingStatus
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.WebPairingCreate
import app.larmu.shared.protocol.WebSessionResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Instant
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** M10 QR sign-in bounds (docs/m10-linux-plan.md 5.1). */
object PairingPolicy {
    val TTL = 2.minutes
    /** Housekeeping deletes a pairing this long after it was made (PRD 8 후보: `device_pairings` 보존 24시간). */
    val RETENTION = 24.hours
    /**
     * Per requesting network (IPv4 address, IPv6 /64 — a host cannot step around them by rotating its own IPv6 addresses, Q1
     * review 4): pairings made per 10 minutes, open ones (not ended, not expired) at a time, and the PC's calls without a session
     * (status, complete, cancel) per 10 minutes, counted before any database read.
     */
    const val CREATE_PER_NETWORK = 10
    const val OPEN_PER_NETWORK = 3
    const val PC_CALLS_PER_NETWORK = 300
    /** Previews and approvals (and rejections) per approving account per 10 minutes. */
    const val APPROVER_PER_10_MINUTES = 10
    /** Longest long-poll; status reads of one pairing over its lifetime; long-polls of one pairing at a time (Q1 review 2). */
    const val MAX_WAIT_SECONDS = 25
    const val POLLS_PER_PAIRING = 120
    const val WAITS_PER_PAIRING = 2
    /** A long-poll re-reads at least this often (expiry, a wake from another path). */
    val RECHECK = 5.seconds
}

private val OPEN = listOf(PairingState.PENDING, PairingState.SCANNED, PairingState.APPROVED).map { it.name }
private val ENDED = setOf(PairingState.REJECTED, PairingState.CONSUMED, PairingState.EXPIRED)
private val random = SecureRandom()

/**
 * In-process wake-ups for pairing long-polls (one JVM, PRD 6.2): a state change calls [wake] after its commit, waiters of that
 * pairing re-read. At most [max] waits at a time across the server (separate from the SSE limit) and [perPairing] for one
 * pairing, so one pairing cannot hold the server's waits (Q1 review 2); past either a poll answers at once with the state as it
 * is, and the PC polls again a little later.
 */
class PairingWaits(private val max: Int, private val perPairing: Int = PairingPolicy.WAITS_PER_PAIRING) {
    private class Slot { val version = MutableStateFlow(0L); var users = 0 }
    private val slots = HashMap<UUID, Slot>()
    private val active = AtomicInteger()

    val waiting: Int get() = active.get()

    fun wake(id: UUID) { synchronized(slots) { slots[id] }?.version?.update { it + 1 } }

    /** [check] now and after every [wake] of [id] (and every [PairingPolicy.RECHECK]) until it gives a value or [timeout] passes. */
    suspend fun <T : Any> await(id: UUID, timeout: Duration, check: suspend () -> T?): T? {
        if (timeout <= Duration.ZERO) return check()
        val slot = synchronized(slots) {
            val existing = slots[id]
            if ((existing?.users ?: 0) >= perPairing || active.get() >= max) null
            else (existing ?: Slot().also { slots[id] = it }).also { it.users++; active.incrementAndGet() }
        } ?: return check()
        try {
            var result: T? = null
            withTimeoutOrNull(timeout) {
                while (result == null) {
                    // The version is read before the check, so a wake during the check is not missed.
                    val seen = slot.version.value
                    result = check()
                    if (result == null) withTimeoutOrNull(PairingPolicy.RECHECK) { slot.version.first { it != seen } }
                }
            }
            return result
        } finally {
            active.decrementAndGet()
            synchronized(slots) { if (--slot.users == 0) slots.remove(id) }
        }
    }
}

/**
 * M10 Q1 QR sign-in of a PC (docs/m10-linux-plan.md 5.1, user decisions U12~U16): the PC makes a pairing without a session
 * ([create]), a signed-in Android phone previews and approves it with its own session ([preview], [approve]), and the PC — the
 * only holder of the poll secret — completes it into a DESKTOP device session ([complete], the same [Accounts.loginDevice] as
 * `POST /devices`). A QR alone yields nothing: approval needs a phone session, completion the poll secret. Two minutes, used
 * once: every transition is one conditional change of a locked row, and every call after the end is 410 PAIRING_EXPIRED.
 *
 * Approvers: Android native sessions only today (U16); the functions take any [Principal], so the web or a PC can be allowed
 * later by widening [requireApprover] only (a web approval then also needs its session's CSRF/Origin, which the route already
 * checks for web sessions).
 *
 * A browser signs in the same way (web-qr, user decision 2026-12-09): [createWeb] makes a WEB pairing, the phone sees the
 * browser's name, and the completion is a web session ([Accounts.loginWeb], the cookie of `POST /sessions/web` with its
 * FR-031 replacement) instead of a device token. A browser never receives alarms: its approval does not read the switch.
 */
class Pairings(private val app: App, private val accounts: Accounts) {
    private val clock get() = app.clock

    /**
     * POST /pairings: [ipRef]/[netRef] are keyed references of the caller's address and network, never the address. The limits
     * are the network's ([PairingPolicy.CREATE_PER_NETWORK], [PairingPolicy.OPEN_PER_NETWORK]).
     */
    suspend fun create(req: PairingCreate, ipRef: String, netRef: String, requestId: String): PairingCreated {
        limitCreate(netRef)
        if (req.platform != Platform.DESKTOP) badRequest("PAIRING_PLATFORM_UNSUPPORTED")
        // The same checks as a device sign-in now, so a PC learns of a bad request before anyone scans; a bad name is dropped (G3).
        val login = DeviceLogin.of(req.installationId, req.platform, req.capabilities, req.engineVersion, req.planAlgorithmVersion, req.tzdbVersion,
            req.schemaVersion, req.appVersion, req.osVersion, req.displayName, strictName = false, alarmEnabled = null, pushToken = null, pushEnvironment = null)
        val stored = req.copy(displayName = login.displayName, engineVersion = login.engineVersion, tzdbVersion = login.tzdbVersion,
            appVersion = login.appVersion, osVersion = login.osVersion)
        return open(Platform.DESKTOP, login.installationId, login.displayName, login.osVersion, login.appVersion,
            ProtocolJson.strict.encodeToString(PairingCreate.serializer(), stored), ipRef, netRef, requestId)
    }

    /**
     * POST /pairings/web (web-qr): a browser's pairing, under the same network limits as a PC's (they share them). The browser's
     * name follows the G3 rule of `POST /sessions/web` (dropped when it breaks it); the web device row's installation ID is made
     * now and used by the completion.
     */
    suspend fun createWeb(req: WebPairingCreate, ipRef: String, netRef: String, requestId: String): PairingCreated {
        limitCreate(netRef)
        val name = req.deviceName?.let { deviceNameOrNull(it) }
        return open(Platform.WEB, newWebInstallationId(), name, null, null,
            ProtocolJson.strict.encodeToString(WebPairingCreate.serializer(), WebPairingCreate(name)), ipRef, netRef, requestId)
    }

    private fun limitCreate(netRef: String) {
        if (!app.limiter.tryHit("pairing-create:$netRef", PairingPolicy.CREATE_PER_NETWORK, 10.minutes)) tooMany()
    }

    /** A new PENDING pairing of [platform]: two minutes, tokens kept as hashes only, at most [PairingPolicy.OPEN_PER_NETWORK] open. */
    private suspend fun open(platform: Platform, installationId: String, displayName: String?, osVersion: String?, appVersion: String?,
                             registration: String, ipRef: String, netRef: String, requestId: String): PairingCreated {
        val id = UUID.randomUUID()
        val qrToken = Crypto.token(32)
        val pollSecret = Crypto.token(32)
        val code = twoDigits()
        val choices = codeChoices(code)
        val now = clock.now()
        val expires = now + PairingPolicy.TTL
        return app.db.tx {
            // One network at a time, so concurrent requests cannot both pass the open-pairings count.
            sqlQuery("SELECT pg_advisory_xact_lock(hashtext(?))", "pairing:$netRef") { }
            val open = DevicePairings.selectAll().where {
                (DevicePairings.requesterNetRef eq netRef) and (DevicePairings.status inList OPEN) and (DevicePairings.expiresAt greater now)
            }.count()
            if (open >= PairingPolicy.OPEN_PER_NETWORK) tooMany()
            DevicePairings.insert {
                it[DevicePairings.id] = id; it[qrTokenHash] = tokenHash(qrToken); it[pollSecretHash] = Crypto.sha256Hex(pollSecret)
                it[DevicePairings.code] = code; it[codeChoices] = choices.joinToString(","); it[status] = PairingState.PENDING.name
                it[DevicePairings.platform] = platform.name; it[DevicePairings.installationId] = installationId
                it[DevicePairings.displayName] = displayName; it[DevicePairings.osVersion] = osVersion; it[DevicePairings.appVersion] = appVersion
                it[DevicePairings.registration] = registration
                it[requesterIpRef] = ipRef; it[requesterNetRef] = netRef; it[createdAt] = now; it[expiresAt] = expires
            }
            // The address appears only as its keyed reference (the same one the pairing row and the rate limits use).
            audit(app, requestId, "PAIRING_CREATE", null, "pairing", id.toString(), ipRef)
            PairingCreated(id.toString(), qrToken, pollSecret, code, expires)
        }
    }

    /**
     * GET /pairings/{id} (PC, [netRef] its network): the state once it is not [seen], or after [wait] with the state as it is. A
     * state other than [seen], or an ended one, is answered at once without waiting. A closed pairing (expired or used) is 410
     * PAIRING_EXPIRED; REJECTED is answered (the PC then shows a new QR).
     */
    suspend fun status(id: UUID, secret: String?, seen: PairingState, wait: Duration, netRef: String): PairingStatus {
        limitRequester(netRef)
        val first = app.db.tx(readOnly = true) { requester(id, secret, forUpdate = false) }
        if (!app.limiter.tryHit("pairing-poll:$id", PairingPolicy.POLLS_PER_PAIRING, PairingPolicy.TTL + 1.minutes)) tooMany()
        val now = first.state()
        val row = if (now != seen || now in ENDED) first else {
            val remaining = first[DevicePairings.expiresAt] - clock.now() + 1.seconds
            app.pairingWaits.await(id, minOf(wait, remaining)) {
                app.db.tx(readOnly = true) { requester(id, secret, forUpdate = false) }.takeIf { it.state() != seen }
            } ?: app.db.tx(readOnly = true) { requester(id, secret, forUpdate = false) }
        }
        val state = row.state()
        if (state == PairingState.EXPIRED || state == PairingState.CONSUMED) gone("PAIRING_EXPIRED")
        return PairingStatus(state, row[DevicePairings.expiresAt])
    }

    /**
     * POST /pairings/preview: the first account to scan binds the pairing (SCANNED); the same account may read it again, another
     * one gets 409 PAIRING_IN_USE. [netRef] is the approving phone's network, compared with the PC's (same network or not, never
     * the address). Returns the pairing ID to wake its poll.
     */
    fun Transaction.preview(p: Principal, qrToken: String, netRef: String, requestId: String): Pair<UUID, PairingPreview> {
        requireApprover(p)
        limitApprover(p)
        val row = byToken(qrToken)
        val id = row[DevicePairings.id]
        val now = clock.now()
        when (row.state(now)) {
            PairingState.PENDING -> {
                val changed = DevicePairings.update({ (DevicePairings.id eq id) and (DevicePairings.status eq PairingState.PENDING.name) }) {
                    it[status] = PairingState.SCANNED.name; it[approverUserId] = p.userId; it[approverDeviceId] = p.deviceId; it[scannedAt] = now
                }
                check(changed == 1) { "pairing changed under its lock" }
                audit(app, requestId, "PAIRING_PREVIEW", p.userId, "pairing", id.toString(),
                    if (row[DevicePairings.requesterNetRef] == netRef) "SAME_NETWORK" else "OTHER_NETWORK")
            }
            PairingState.SCANNED, PairingState.APPROVED -> if (row[DevicePairings.approverUserId] != p.userId) conflict("PAIRING_IN_USE")
            else -> gone("PAIRING_EXPIRED")
        }
        return id to PairingPreview(id.toString(), Platform.valueOf(row[DevicePairings.platform]), row[DevicePairings.displayName],
            row[DevicePairings.osVersion], row[DevicePairings.appVersion], row[DevicePairings.createdAt], row[DevicePairings.expiresAt],
            sameNetwork = row[DevicePairings.requesterNetRef] == netRef, codeChoices = row[DevicePairings.codeChoices].split(','))
    }

    /** What [approve] did: the pairing to wake, and whether the code was wrong (the pairing is then REJECTED, committed). */
    class Approval(val pairingId: UUID, val status: PairingStatus?, val codeMismatch: Boolean)

    /**
     * POST /pairings/approve (U12): after a preview by the same account. A wrong code ends the pairing (REJECTED, committed: the
     * caller answers 422 PAIRING_CODE_MISMATCH). Receiving on is checked against the plan now, under the user row lock (422
     * DEVICE_LIMIT_EXCEEDED changes nothing). Approving again answers the approval as it is. A browser's pairing (WEB) is
     * approved without receiving whatever the switch said (FR-029; the 0.2.3 app shows the switch for every request): no plan
     * check, no installation to compare — its web sessions are kept by the completion (FR-031).
     */
    fun Transaction.approve(p: Principal, req: PairingApprove, requestId: String): Approval {
        requireApprover(p)
        limitApprover(p)
        val row = byToken(req.qrToken)
        val id = row[DevicePairings.id]
        val now = clock.now()
        when (row.state(now)) {
            PairingState.PENDING -> conflict("PAIRING_NOT_SCANNED")
            PairingState.SCANNED -> Unit
            PairingState.APPROVED -> {
                if (row[DevicePairings.approverUserId] != p.userId) conflict("PAIRING_IN_USE")
                return Approval(id, PairingStatus(PairingState.APPROVED, row[DevicePairings.expiresAt]), codeMismatch = false)
            }
            else -> gone("PAIRING_EXPIRED")
        }
        if (row[DevicePairings.approverUserId] != p.userId) conflict("PAIRING_IN_USE")
        if (!Crypto.constantTimeEquals(req.code, row[DevicePairings.code])) {
            close(id, PairingState.SCANNED, "CODE_MISMATCH", now)
            audit(app, requestId, "PAIRING_REJECT", p.userId, "pairing", id.toString(), "CODE_MISMATCH")
            return Approval(id, null, codeMismatch = true)
        }
        val web = row[DevicePairings.platform] == Platform.WEB.name
        val alarm = req.alarmEnabled && !web
        if (!web) {
            // Receiving on is counted under the user row lock (as every device login); the installation is checked either way, so
            // an approval never stands that the completion would refuse (Q1 review 6).
            if (alarm) with(accounts) { activeUserById(p.userId) } ?: forbidden("ACCOUNT_DELETION_PENDING")
            val existing = Devices.selectAll().where { (Devices.userId eq p.userId) and (Devices.installationId eq row[DevicePairings.installationId]) }.singleOrNull()
            if (existing != null && existing[Devices.platform] != row[DevicePairings.platform]) conflict("PLATFORM_MISMATCH")
            if (alarm) {
                val wasAlarm = existing != null && existing[Devices.alarmEnabled] && existing[Devices.revokedAt] == null
                if (!wasAlarm && !with(accounts) { alarmSlotFree(p.userId, existing?.get(Devices.id)) }) policy("DEVICE_LIMIT_EXCEEDED")
            }
        }
        val changed = DevicePairings.update({ (DevicePairings.id eq id) and (DevicePairings.status eq PairingState.SCANNED.name) }) {
            it[status] = PairingState.APPROVED.name; it[approverDeviceId] = p.deviceId; it[approverSessionId] = p.sessionId
            it[alarmEnabled] = alarm; it[approvedAt] = now
        }
        check(changed == 1) { "pairing changed under its lock" }
        audit(app, requestId, "PAIRING_APPROVE", p.userId, "pairing", id.toString(), when { web -> "WEB"; alarm -> "ALARM_ON"; else -> "ALARM_OFF" })
        return Approval(id, PairingStatus(PairingState.APPROVED, row[DevicePairings.expiresAt]), codeMismatch = false)
    }

    /** What [complete] signed in: a PC's device session, or a browser's web session (the cookie's [token] apart from the answer). */
    sealed interface Completion {
        class Device(val login: DeviceLoginResponse) : Completion
        class Web(val session: WebSessionResponse, val token: String) : Completion
    }

    /**
     * POST /pairings/{id}/complete (PC or browser, poll secret): once, after an approval whose phone session is still valid. A PC
     * signs in to the approving account through [Accounts.loginDevice] (device row made or reused, new epoch, its previous session
     * revoked); if the plan filled up since the approval, it signs in without receiving rather than failing. A browser (WEB) gets
     * a web session through [Accounts.loginWeb] — but only from an allowed Origin ([requireWebOrigin], checked before anything
     * changes: the answer sets the session cookie, like `POST /sessions/web`). The session token is only in this answer (or its
     * cookie); the pairing is CONSUMED.
     */
    suspend fun complete(id: UUID, secret: String?, netRef: String, requestId: String, requireWebOrigin: () -> Unit): Completion {
        limitRequester(netRef)
        return app.db.tx { completeLocked(id, secret, requestId, requireWebOrigin) }
    }

    private fun Transaction.completeLocked(id: UUID, secret: String?, requestId: String, requireWebOrigin: () -> Unit): Completion {
        val row = requester(id, secret, forUpdate = true)
        val web = row[DevicePairings.platform] == Platform.WEB.name
        if (web) requireWebOrigin()
        val now = clock.now()
        when (row.state(now)) {
            PairingState.APPROVED -> Unit
            PairingState.PENDING, PairingState.SCANNED -> conflict("PAIRING_NOT_APPROVED")
            else -> gone("PAIRING_EXPIRED")
        }
        val userId = row[DevicePairings.approverUserId]!!
        // The account row first (locked, as every device login): an account-wide sign-out waits for it or has already ended the
        // approving session below (Q1 review 6).
        val user = with(accounts) { activeUserById(userId) } ?: gone("PAIRING_EXPIRED")
        // The approval stands only while the phone session that gave it does (not signed out, removed or account-wide ended).
        val approverLive = sqlQuery(
            """SELECT 1 FROM sessions s JOIN devices d ON d.id = s.device_id JOIN users u ON u.id = s.user_id
               WHERE s.id = ? AND s.user_id = ? AND s.revoked_at IS NULL AND s.expires_at > ? AND d.revoked_at IS NULL
                 AND d.session_epoch = s.session_epoch AND u.account_epoch = s.account_epoch AND u.deletion_status = 'ACTIVE'""",
            row[DevicePairings.approverSessionId], userId, now,
        ) { true }.isNotEmpty()
        if (!approverLive) gone("PAIRING_EXPIRED")
        val completion: Completion
        val deviceId: String
        val result: String
        if (web) {
            val reg = ProtocolJson.strict.decodeFromString(WebPairingCreate.serializer(), row[DevicePairings.registration])
            val (session, token) = with(accounts) { loginWeb(user, reg.deviceName, requestId, row[DevicePairings.installationId], via = "QR") }
            completion = Completion.Web(session, token); deviceId = session.deviceId; result = "WEB"
        } else {
            val reg = ProtocolJson.strict.decodeFromString(PairingCreate.serializer(), row[DevicePairings.registration])
            val login = DeviceLogin.of(reg.installationId, reg.platform, reg.capabilities, reg.engineVersion, reg.planAlgorithmVersion, reg.tzdbVersion,
                reg.schemaVersion, reg.appVersion, reg.osVersion, reg.displayName, strictName = false, alarmEnabled = row[DevicePairings.alarmEnabled]!!,
                pushToken = null, pushEnvironment = null)
            val response = with(accounts) { loginDevice(user, login, requestId, overLimitSignsInOff = true) }
            completion = Completion.Device(response); deviceId = response.device.deviceId
            result = if (response.device.alarmEnabled) "ALARM_ON" else "ALARM_OFF"
        }
        val changed = DevicePairings.update({ (DevicePairings.id eq id) and (DevicePairings.status eq PairingState.APPROVED.name) }) {
            it[status] = PairingState.CONSUMED.name; it[DevicePairings.deviceId] = UUID.fromString(deviceId); it[closedAt] = now
        }
        check(changed == 1) { "pairing changed under its lock" }
        audit(app, requestId, "PAIRING_COMPLETE", userId, "pairing", id.toString(), result)
        return completion
    }

    /** POST /pairings/{id}/cancel by the PC (poll secret): ends an open pairing; a used one is 410, an ended one stays as it is. */
    suspend fun cancelByRequester(id: UUID, secret: String?, netRef: String, requestId: String) {
        limitRequester(netRef)
        app.db.tx { cancel(requester(id, secret, forUpdate = true), "BY_REQUESTER", null, requestId) }
    }

    /** POST /pairings/{id}/cancel by the phone that scanned it (its rejection); any other account 404. */
    fun Transaction.cancelByApprover(p: Principal, id: UUID, requestId: String) {
        requireApprover(p)
        limitApprover(p)
        val row = DevicePairings.selectAll().where { DevicePairings.id eq id }.forUpdate().singleOrNull() ?: notFound("PAIRING_NOT_FOUND")
        if (row[DevicePairings.approverUserId] != p.userId) notFound("PAIRING_NOT_FOUND")
        cancel(row, "BY_APPROVER", p.userId, requestId)
    }

    private fun Transaction.cancel(row: ResultRow, reason: String, actor: UUID?, requestId: String) {
        val now = clock.now()
        when (val state = row.state(now)) {
            PairingState.PENDING, PairingState.SCANNED, PairingState.APPROVED -> {
                close(row[DevicePairings.id], state, reason, now)
                audit(app, requestId, "PAIRING_REJECT", actor ?: row[DevicePairings.approverUserId], "pairing", row[DevicePairings.id].toString(), reason)
            }
            PairingState.CONSUMED -> gone("PAIRING_EXPIRED")
            PairingState.REJECTED, PairingState.EXPIRED -> Unit
        }
    }

    private fun Transaction.close(id: UUID, from: PairingState, reason: String, now: Instant) {
        val changed = DevicePairings.update({ (DevicePairings.id eq id) and (DevicePairings.status eq from.name) }) {
            it[status] = PairingState.REJECTED.name; it[closedReason] = reason; it[closedAt] = now
        }
        check(changed == 1) { "pairing changed under its lock" }
    }

    /** U16: who may preview, approve or reject — an Android native session today (others 403 PAIRING_APPROVER_UNSUPPORTED). */
    private fun requireApprover(p: Principal) {
        if (p.kind != SessionKind.NATIVE || p.platform != Platform.ANDROID) forbidden("PAIRING_APPROVER_UNSUPPORTED")
    }

    /** The PC's calls without a session, per network, before any database read (Q1 review 4). */
    private fun limitRequester(netRef: String) {
        if (!app.limiter.tryHit("pairing-pc:$netRef", PairingPolicy.PC_CALLS_PER_NETWORK, 10.minutes)) tooMany()
    }

    private fun limitApprover(p: Principal) {
        if (!app.limiter.tryHit("pairing-approver:${p.userId}", PairingPolicy.APPROVER_PER_10_MINUTES, 10.minutes)) tooMany()
    }

    /** The pairing of a scanned token, locked; an unknown or malformed token is 404 PAIRING_NOT_FOUND. */
    private fun Transaction.byToken(qrToken: String): ResultRow {
        if (!PairingLink.isToken(qrToken)) notFound("PAIRING_NOT_FOUND")
        return DevicePairings.selectAll().where { DevicePairings.qrTokenHash eq tokenHash(qrToken) }.forUpdate().singleOrNull()
            ?: notFound("PAIRING_NOT_FOUND")
    }

    /** The PC's own pairing: unknown 404, a missing or wrong poll secret 401 PAIRING_UNAUTHORIZED. */
    private fun Transaction.requester(id: UUID, secret: String?, forUpdate: Boolean): ResultRow {
        val q = DevicePairings.selectAll().where { DevicePairings.id eq id }
        val row = (if (forUpdate) q.forUpdate() else q).singleOrNull() ?: notFound("PAIRING_NOT_FOUND")
        if (secret == null || secret.length !in 20..200 || !Crypto.constantTimeEquals(Crypto.sha256Hex(secret), row[DevicePairings.pollSecretHash])) {
            unauthorized("PAIRING_UNAUTHORIZED")
        }
        return row
    }

    private fun ResultRow.state(now: Instant = clock.now()): PairingState {
        val stored = PairingState.valueOf(this[DevicePairings.status])
        return if (stored.name in OPEN && now >= this[DevicePairings.expiresAt]) PairingState.EXPIRED else stored
    }

    private fun tokenHash(qrToken: String) = Crypto.hmacHex(app.keys.pairing, qrToken)

    private companion object {
        fun twoDigits(): String = random.nextInt(100).toString().padStart(2, '0')

        /** The right code and two other distinct ones, in random order. */
        fun codeChoices(code: String): List<String> {
            val choices = linkedSetOf(code)
            while (choices.size < 3) choices += twoDigits()
            return choices.shuffled(random)
        }
    }
}

/**
 * Housekeeping: open pairings past their two minutes become EXPIRED (audit PAIRING_EXPIRE with the state they ended in), and
 * every pairing is deleted [PairingPolicy.RETENTION] after it was made. Returns (expired, deleted).
 */
fun Transaction.expirePairings(app: App, limit: Int = 500): Pair<Int, Int> {
    val now = app.clock.now()
    val due = sqlQuery(
        "SELECT id, status, approver_user_id FROM device_pairings WHERE status IN ('PENDING', 'SCANNED', 'APPROVED') AND expires_at <= ? " +
            "ORDER BY expires_at LIMIT ? FOR UPDATE SKIP LOCKED", now, limit,
    ) { Triple(it.uuid("id")!!, it.getString("status"), it.uuid("approver_user_id")) }
    for ((id, status, approver) in due) {
        sqlUpdate("UPDATE device_pairings SET status = 'EXPIRED', closed_reason = ?, closed_at = ? WHERE id = ? AND status = ?", status, now, id, status)
        audit(app, null, "PAIRING_EXPIRE", approver, "pairing", id.toString(), status)
    }
    val deleted = sqlUpdate("DELETE FROM device_pairings WHERE ctid IN (SELECT ctid FROM device_pairings WHERE created_at < ? LIMIT 5000)",
        now - PairingPolicy.RETENTION)
    return due.size to deleted
}
