package app.larmu.server

import app.larmu.server.http.badRequest
import app.larmu.server.http.conflict
import app.larmu.server.http.errorBody
import app.larmu.server.service.PairingPolicy
import app.larmu.server.service.Pairings
import app.larmu.shared.protocol.PairingApprove
import app.larmu.shared.protocol.PairingCreate
import app.larmu.shared.protocol.PairingState
import app.larmu.shared.protocol.PairingToken
import app.larmu.shared.protocol.WebPairingCreate
import app.larmu.server.http.decodeStrict
import app.larmu.server.http.encode
import app.larmu.server.http.forbidden
import app.larmu.server.http.parseDecimal
import app.larmu.server.http.parseUuid
import app.larmu.server.http.receiveBody
import app.larmu.server.http.requestId
import app.larmu.server.http.respondJson
import app.larmu.server.http.respondClientStream
import app.larmu.server.http.respondRaw
import app.larmu.server.http.tooMany
import app.larmu.server.service.Accounts
import app.larmu.server.service.Actions
import app.larmu.server.service.Alarms
import app.larmu.server.service.App
import app.larmu.server.service.Groups
import app.larmu.server.service.Limits
import app.larmu.server.service.Principal
import app.larmu.server.service.Rights
import app.larmu.server.service.SessionKind
import app.larmu.server.service.Stored
import app.larmu.server.service.Sync
import app.larmu.server.service.SyncHub
import app.larmu.server.service.idempotent
import app.larmu.server.service.requestHash
import app.larmu.server.service.requireActionActor
import app.larmu.server.service.requireActionScope
import app.larmu.server.service.requireNativeAlarmActor
import app.larmu.server.service.requireReplayable
import app.larmu.server.service.audit
import app.larmu.server.db.Users
import app.larmu.shared.protocol.AckBatch
import app.larmu.shared.protocol.AlarmCreate
import app.larmu.shared.protocol.AlarmUpdate
import app.larmu.shared.protocol.BindingUpdate
import app.larmu.shared.protocol.ConsentRevokeRequest
import app.larmu.shared.protocol.CsrfResponse
import app.larmu.shared.protocol.DeletionRequest
import app.larmu.shared.protocol.DeviceRegistration
import app.larmu.shared.protocol.DeviceUpdate
import app.larmu.shared.protocol.EnrollRequest
import app.larmu.shared.protocol.GroupCreate
import app.larmu.shared.protocol.GroupUpdate
import app.larmu.shared.protocol.ImportRequest
import app.larmu.shared.protocol.InviteCreate
import app.larmu.shared.protocol.InviteToken
import app.larmu.shared.protocol.MemberRoleUpdate
import app.larmu.shared.protocol.OccurrenceActionRequest
import app.larmu.shared.protocol.ParticipationUpdate
import app.larmu.shared.protocol.PreferencesUpdate
import app.larmu.shared.protocol.ProfileUpdate
import app.larmu.shared.protocol.ReauthRequest
import app.larmu.shared.protocol.RingerUpdate
import app.larmu.shared.protocol.SelfMembershipUpdate
import app.larmu.shared.protocol.SessionRevokeReason
import app.larmu.shared.protocol.SessionRevokeRequest
import app.larmu.shared.protocol.SharingUpdate
import app.larmu.shared.protocol.SseEvents
import app.larmu.shared.protocol.UtcInstantSerializer
import app.larmu.shared.protocol.WebSessionRequest
import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.CookieEncoding
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import io.ktor.server.request.httpMethod
import io.ktor.server.request.uri
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.util.AttributeKey
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.selectAll
import java.util.UUID
import kotlin.time.Duration.Companion.seconds

/** Wiring of PRD 7.2 routes. Handlers stay thin: decode strictly, authorize, run one service transaction, encode. */
class Api(val app: App, val readiness: () -> Boolean = { true }) {
    val accounts = Accounts(app)
    val groups = Groups(app)
    val alarms = Alarms(app)
    val actions = Actions(app)
    val sync = Sync(app)
    val rights = Rights(app, groups)
    val pairings = Pairings(app, accounts)
    val cookieName = if (app.config.webCookieSecure) "__Host-la_session" else "la_session"
}

private val PrincipalKey = AttributeKey<Principal>("principal")
private val UNSAFE = setOf(HttpMethod.Post, HttpMethod.Put, HttpMethod.Patch, HttpMethod.Delete)

/**
 * Keyed reference of the client address for rate limits; raw IPs are not stored. Exactly one trusted proxy (Caddy, which
 * overwrites X-Forwarded-For with the peer address) sits in front, so only the LAST entry is trusted — a client-chosen first
 * entry never creates a fresh bucket (review M-1).
 */
fun ApplicationCall.clientRef(app: App): String = Crypto.ref(app.keys.audit, "ip:${clientAddress()}")

private fun ApplicationCall.clientAddress(): String =
    request.headers.getAll("X-Forwarded-For")?.flatMap { it.split(',') }?.lastOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        ?: request.origin.remoteHost

/**
 * M10 QR sign-in "같은 네트워크": a keyed reference of the client's network, comparable between a PC and a phone, never stored as
 * an address. IPv4 is the (public, NAT) address itself; IPv6 is its /64, since devices on one network each get their own
 * addresses within it. A PC on IPv4 and a phone on IPv6 of the same home read as different networks (a soft warning only).
 */
fun ApplicationCall.clientNetworkRef(app: App): String = Crypto.ref(app.keys.audit, "net:${networkOf(clientAddress())}")

/** IPv4 → the address; IPv6 (also with a zone or IPv4-mapped) → its first 64 bits; anything else (a host name) as it is. */
fun networkOf(address: String): String {
    val literal = address.removePrefix("[").removeSuffix("]").substringBefore('%')
    if (!literal.contains(':') || !literal.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' || it == ':' || it == '.' }) return literal
    // Only a literal reaches here (hex digits, colons, dots), so this parses and never looks a name up.
    val parsed = runCatching { java.net.InetAddress.getByName(literal) }.getOrNull() ?: return literal
    return when (parsed) {
        is java.net.Inet4Address -> parsed.hostAddress
        else -> parsed.address.take(8).joinToString(":", postfix = "::/64") { "%02x".format(it) }
    }
}

/** Browser requests that set or use the session cookie must come from an allow-listed Origin (review m-1). */
fun ApplicationCall.requireWebOrigin(app: App) {
    val origin = request.headers[HttpHeaders.Origin] ?: forbidden("ORIGIN_REQUIRED")
    if (origin !in app.config.webOrigins) forbidden("ORIGIN_DENIED")
}

/** The browser's session cookie (HttpOnly, SameSite=Strict, 7 days): `POST /sessions/web` and a browser's QR completion. */
private fun ApplicationCall.setWebSessionCookie(api: Api, token: String) {
    response.cookies.append(Cookie(api.cookieName, token, CookieEncoding.RAW, maxAge = 7 * 24 * 3600, path = "/",
        secure = api.app.config.webCookieSecure, httpOnly = true, extensions = mapOf("SameSite" to "Strict")))
}

fun ApplicationCall.cachedPrincipal(): Principal? = attributes.getOrNull(PrincipalKey)

/**
 * The account a request is meant for (Codex H1), when the client names it: the userId it believes is signed in. A browser's
 * cookie belongs to the browser, and another tab may have signed in as someone else after the page last asked — so the web's
 * 실행 취소 sends this, and the server compares it with the session the request itself carries: 409 [ACCOUNT_MISMATCH], nothing
 * read or written. Optional; requests without it are unchanged.
 */
const val EXPECTED_USER_HEADER = "X-Expected-User"
const val ACCOUNT_MISMATCH = "ACCOUNT_MISMATCH"

/**
 * Session principal. Web sessions additionally need the CSRF token (HMAC of the session ID) and an allowed Origin on every
 * unsafe method (PRD 7.2/8: HttpOnly 세션·CSRF·정확 CORS allowlist). [EXPECTED_USER_HEADER] is checked first: a session of another
 * account is that answer, not a CSRF refusal the web client would answer by fetching that account's token and sending again.
 */
suspend fun ApplicationCall.principal(api: Api, csrf: Boolean = true): Principal {
    attributes.getOrNull(PrincipalKey)?.let { return it }
    val auth = request.headers[HttpHeaders.Authorization]
    val bearer = auth?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")?.trim()
    val cookie = if (bearer == null) request.cookies[api.cookieName] else null
    val p = api.accounts.authenticate(bearer, cookie)
    request.headers[EXPECTED_USER_HEADER]?.let { expected -> if (expected != p.userId.toString()) conflict(ACCOUNT_MISMATCH) }
    if (csrf && p.kind == SessionKind.WEB && request.httpMethod in UNSAFE) {
        val token = request.headers["X-CSRF-Token"]
        if (token == null || !Crypto.constantTimeEquals(token, api.accounts.csrfToken(p.sessionId))) forbidden("CSRF_REQUIRED")
        requireWebOrigin(api.app)
    }
    attributes.put(PrincipalKey, p)
    return p
}

/** Runs [block] under an Idempotency-Key receipt (PRD 7.2) and responds with the stored or fresh result. */
suspend fun ApplicationCall.idempotentWrite(api: Api, p: Principal, body: String, block: Transaction.() -> Pair<HttpStatusCode, String>) {
    val key = request.headers["Idempotency-Key"]
    val hash = requestHash(request.httpMethod.value, request.uri, body)
    val stored = api.app.db.tx { idempotent(p.userId, key, hash, api.app.clock.now(), api.app.keys.receipt, requestId) { val (s, b) = block(); Stored(s, b) } }
    if (stored.replayed) response.header("Idempotency-Replayed", "true")
    if (stored.status == HttpStatusCode.NoContent) respondText("", status = stored.status) else respondRaw(stored.body, stored.status)
}

private fun ApplicationCall.limit(): Int =
    request.queryParameters["limit"]?.let { it.toIntOrNull()?.takeIf { n -> n in 1..Limits.PAGE_MAX } ?: badRequest("INVALID_LIMIT") } ?: Limits.PAGE_DEFAULT

private fun ApplicationCall.offsetCursor(): Int =
    request.queryParameters["cursor"]?.let { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: badRequest("INVALID_CURSOR") } ?: 0

private fun ApplicationCall.instantParam(name: String): Instant? =
    request.queryParameters[name]?.let { runCatching { Instant.parse(it) }.getOrNull() ?: badRequest("INVALID_${name.uppercase()}") }

private fun RoutingContext.id(name: String = "id"): UUID = parseUuid(call.parameters[name])

fun Application.apiRoutes(api: Api) {
    val app = api.app
    routing {
        get("/api/health") { call.respondText("ok") }
        get("/api/health/ready") {
            val db = runCatching { app.db.tx(readOnly = true) { exec("SELECT 1") { } } }.isSuccess
            if (db && api.readiness()) call.respondText("ready") else call.respondText("not ready", status = HttpStatusCode.ServiceUnavailable)
        }
        route("/api/v1") {
            accountRoutes(api)
            deviceRoutes(api)
            groupRoutes(api)
            alarmRoutes(api)
            syncRoutes(api)
            pairingRoutes(api)
        }
    }
}

private fun Route.accountRoutes(api: Api) {
    val app = api.app
    post("/account/enroll") {
        val req = decodeStrict<EnrollRequest>(call.receiveBody())
        call.respondJson(api.accounts.enroll(req, call.clientRef(app), call.requestId))
    }
    get("/account/profile") { val p = call.principal(api); call.respondJson(api.accounts.getProfile(p)) }
    patch("/account/preferences") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<PreferencesUpdate>(body)
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.accounts) { updatePreferences(p, req) }) }
    }
    patch("/account/profile") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<ProfileUpdate>(body)
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.accounts) { updateProfile(p, req) }) }
    }
    get("/account/data") {
        val p = call.principal(api); api.accounts.requireRecentReauth(p)
        call.respondJson(app.db.tx(readOnly = true) { with(api.rights) { data(p) } })
    }
    post("/account/export") {
        val p = call.principal(api); api.accounts.requireRecentReauth(p); val body = call.receiveBody()
        call.idempotentWrite(api, p, body) { HttpStatusCode.Accepted to encode(with(api.rights) { requestExport(p, call.requestId) }) }
    }
    get("/account/export/{jobId}") {
        // The file itself needs the 10-minute re-auth (D8); 15 minutes after ready it is gone (G6).
        val p = call.principal(api); api.accounts.requireRecentReauth(p)
        val (status, result) = app.db.tx(readOnly = true) { with(api.rights) { exportStatus(p, id("jobId")) } }
        if (result != null) {
            call.response.header(HttpHeaders.ContentDisposition, "attachment; filename=\"larmu-export.json\"")
            status.expiresAt?.let { call.response.header("X-Export-Expires-At", UtcInstantSerializer.format(it)) }
            call.respondRaw(result, HttpStatusCode.OK)
        } else call.respondJson(status, HttpStatusCode.Accepted)
    }
    get("/account/export/{jobId}/status") {
        val p = call.principal(api)
        call.respondJson(app.db.tx(readOnly = true) { with(api.rights) { exportJobStatus(p, id("jobId")) } })
    }
    post("/account/deletion") {
        val p = call.principal(api); api.accounts.requireRecentReauth(p); val body = call.receiveBody()
        val req = decodeStrict<DeletionRequest>(body)
        if (!req.confirm) badRequest("CONFIRMATION_REQUIRED")
        call.idempotentWrite(api, p, body) { HttpStatusCode.Accepted to encode(with(api.rights) { requestDeletion(p, api.accounts, req.successors, call.requestId) }) }
    }
    get("/account/deletion/{jobId}") {
        // Works after the account's sessions are revoked: the capability is the one-time status token (X-Deletion-Token).
        if (!app.limiter.tryHit("deletion-status:${call.clientRef(app)}", 30, 60.seconds)) tooMany()
        val jobId = id("jobId")
        call.respondJson(app.db.tx(readOnly = true) { with(api.rights) { deletionStatus(jobId, call.request.headers["X-Deletion-Token"]) } })
    }
}

private fun Route.deviceRoutes(api: Api) {
    val app = api.app
    post("/devices") {
        val req = decodeStrict<DeviceRegistration>(call.receiveBody())
        call.respondJson(api.accounts.registerDevice(req, call.clientRef(app), call.requestId), HttpStatusCode.Created)
    }
    get("/devices") { val p = call.principal(api); call.respondJson(app.db.tx(readOnly = true) { with(api.accounts) { listDevices(p) } }) }
    patch("/devices/{id}") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<DeviceUpdate>(body); val deviceId = id()
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.accounts) { updateDevice(p, deviceId, req, call.requestId) }) }
    }
    delete("/devices/{id}") {
        val p = call.principal(api); val deviceId = id()
        call.idempotentWrite(api, p, "") {
            with(api.accounts) {
                revokeDevice(p.userId, deviceId, app.clock.now(), removeDevice = true, notifyDevice = deviceId != p.deviceId, reason = SessionRevokeReason.DEVICE_REMOVED)
            }
            audit(app, call.requestId, "DEVICE_REVOKE", p.userId, "device", deviceId.toString(), "OK")
            HttpStatusCode.NoContent to ""
        }
    }
    post("/devices/{id}/resync") {
        val p = call.principal(api); val deviceId = id()
        call.idempotentWrite(api, p, "") { with(api.accounts) { resync(p, deviceId, call.requestId) }; HttpStatusCode.NoContent to "" }
    }
    put("/devices/{id}/ringer") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<RingerUpdate>(body); val deviceId = id()
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.accounts) { setRinger(p, deviceId, req, call.requestId) }) }
    }
    put("/devices/{id}/alarm-bindings/{alarmId}") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<BindingUpdate>(body)
        val deviceId = id(); val alarmId = id("alarmId")
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.alarms) { setBinding(p, deviceId, alarmId, req) }) }
    }
    post("/sessions/web") {
        call.requireWebOrigin(app)
        val req = decodeStrict<WebSessionRequest>(call.receiveBody())
        val (response, token) = api.accounts.webSession(req.idToken, req.deviceName, call.clientRef(app), call.requestId)
        call.setWebSessionCookie(api, token)
        call.respondJson(response, HttpStatusCode.Created)
    }
    get("/sessions/csrf") {
        val p = call.principal(api)
        if (p.kind != SessionKind.WEB) badRequest("NOT_A_WEB_SESSION")
        call.respondJson(CsrfResponse(api.accounts.csrfToken(p.sessionId)))
    }
    post("/sessions/reauth") {
        val p = call.principal(api); val req = decodeStrict<ReauthRequest>(call.receiveBody())
        call.respondJson(api.accounts.reauth(p, req.idToken, call.requestId))
    }
    post("/sessions/refresh") {
        // U14: a DESKTOP session trades its token for a new one; the handler authenticates itself (a lost answer is replayed for
        // the old token with the same Idempotency-Key from the old session row, see Accounts.refreshSession — no receipt).
        call.receiveBody() // no body; read so an oversized one is refused like elsewhere
        val bearer = call.request.headers[HttpHeaders.Authorization]?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")?.trim()
        val (answer, replayed) = api.accounts.refreshSession(bearer, call.request.headers["Idempotency-Key"], call.requestId)
        if (replayed) call.response.header("Idempotency-Replayed", "true")
        call.respondRaw(answer, HttpStatusCode.OK)
    }
    post("/sessions/revoke") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<SessionRevokeRequest>(body.ifBlank { "{}" })
        if (p.kind == SessionKind.WEB) call.response.cookies.append(Cookie(api.cookieName, "", maxAge = 0, path = "/", secure = app.config.webCookieSecure, httpOnly = true))
        call.idempotentWrite(api, p, body) { with(api.accounts) { revokeSessions(p, req.scope, call.requestId) }; HttpStatusCode.NoContent to "" }
    }
    post("/imports") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<ImportRequest>(body)
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.alarms) { import(p, req, call.requestId) }) }
    }
}

private fun Route.groupRoutes(api: Api) {
    val app = api.app
    post("/groups") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<GroupCreate>(body)
        call.idempotentWrite(api, p, body) { HttpStatusCode.Created to encode(with(api.groups) { create(p, req, call.requestId) }) }
    }
    get("/groups") { val p = call.principal(api); call.respondJson(app.db.tx(readOnly = true) { with(api.groups) { list(p) } }) }
    get("/groups/{id}") { val p = call.principal(api); val g = id(); call.respondJson(app.db.tx(readOnly = true) { with(api.groups) { detail(p, g) } }) }
    patch("/groups/{id}") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<GroupUpdate>(body); val g = id()
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.groups) { update(p, g, req, call.requestId) }) }
    }
    delete("/groups/{id}") {
        val p = call.principal(api); val g = id()
        call.idempotentWrite(api, p, "") { with(api.groups) { delete(p, g, call.requestId) }; HttpStatusCode.NoContent to "" }
    }
    post("/groups/{id}/invites") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<InviteCreate>(body.ifBlank { "{}" }); val g = id()
        call.idempotentWrite(api, p, body) { HttpStatusCode.Created to encode(with(api.groups) { createInvite(p, g, req, call.requestId) }) }
    }
    post("/invites/preview") {
        val p = call.principal(api); val req = decodeStrict<InviteToken>(call.receiveBody())
        call.respondJson(app.db.tx(readOnly = true) { with(api.groups) { preview(p, req.token, call.clientRef(app)) } })
    }
    post("/invites/accept") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<InviteToken>(body)
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.groups) { accept(p, req.token, call.clientRef(app), call.requestId) }) }
    }
    get("/groups/{id}/succession-preview") {
        val p = call.principal(api); val g = id()
        call.respondJson(app.db.tx(readOnly = true) { with(api.groups) { successionPreview(p, g) } })
    }
    get("/groups/{id}/invites") {
        val p = call.principal(api); val g = id()
        call.respondJson(app.db.tx(readOnly = true) { with(api.groups) { listInvites(p, g) } })
    }
    delete("/invites/{id}") {
        val p = call.principal(api); val inviteId = id()
        call.idempotentWrite(api, p, "") { with(api.groups) { revokeInvite(p, inviteId, call.requestId) }; HttpStatusCode.NoContent to "" }
    }
    patch("/groups/{id}/members/me") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<SelfMembershipUpdate>(body); val g = id()
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.groups) { updateSelf(p, g, req.successorConsent) }) }
    }
    patch("/groups/{id}/members/{uid}") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<MemberRoleUpdate>(body); val g = id(); val uid = id("uid")
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.groups) { updateRole(p, g, uid, req, call.requestId) }) }
    }
    delete("/groups/{id}/members/me") {
        val p = call.principal(api); val g = id()
        val q = call.request.queryParameters
        val successor = q["successorUserId"]?.let { runCatching { parseUuid(it) }.getOrNull() ?: badRequest("INVALID_SUCCESSOR") }
        val archive = when (q["archive"]) { null, "false" -> false; "true" -> true; else -> badRequest("INVALID_ARCHIVE") }
        if (archive && successor != null) badRequest("SUCCESSOR_WITH_ARCHIVE")
        call.idempotentWrite(api, p, "") { with(api.groups) { leave(p, g, successor, archive, call.requestId) }; HttpStatusCode.NoContent to "" }
    }
    put("/groups/{id}/members/me/sharing") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<SharingUpdate>(body); val g = id()
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.groups) { setSharing(p, g, req, call.requestId) }) }
    }
    get("/groups/{id}/occurrences") {
        val p = call.principal(api); val g = id()
        val date = call.request.queryParameters["date"]?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: badRequest("INVALID_DATE") }
        val q = call.request.queryParameters
        call.respondJson(app.db.tx(readOnly = true) {
            with(api.alarms) { groupOccurrences(p, g, date, call.offsetCursor(), call.limit(), prefs(p, q["displayZoneId"], q["formatLocale"], q["hourCycle"], q["uiLanguage"])) }
        })
    }
}

private fun Route.alarmRoutes(api: Api) {
    val app = api.app
    post("/alarms") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<AlarmCreate>(body)
        call.idempotentWrite(api, p, body) { HttpStatusCode.Created to encode(with(api.alarms) { create(p, req, call.requestId) }) }
    }
    get("/alarms") {
        val p = call.principal(api)
        val cursor = call.request.queryParameters["cursor"]?.let { parseUuid(it) }
        call.respondJson(app.db.tx(readOnly = true) { with(api.alarms) { list(p, cursor, call.limit()) } })
    }
    get("/alarms/{id}") { val p = call.principal(api); val a = id(); call.respondJson(app.db.tx(readOnly = true) { with(api.alarms) { get(p, a) } }) }
    get("/alarms/{id}/devices") { val p = call.principal(api); val a = id(); call.respondJson(app.db.tx(readOnly = true) { with(api.alarms) { alarmDevices(p, a) } }) }
    patch("/alarms/{id}") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<AlarmUpdate>(body); val a = id()
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.alarms) { update(p, a, req, call.requestId) }) }
    }
    delete("/alarms/{id}") {
        val p = call.principal(api); val a = id()
        val base = parseDecimal(call.request.queryParameters["baseRevision"], "BASE_REVISION_REQUIRED")
        call.idempotentWrite(api, p, "") { HttpStatusCode.OK to encode(with(api.alarms) { delete(p, a, base, call.requestId) }) }
    }
    get("/alarms/{id}/plan") {
        val p = call.principal(api); val a = id(); val q = call.request.queryParameters
        val from = call.instantParam("from"); val until = call.instantParam("to")
        call.respondJson(app.db.tx(readOnly = true) { with(api.alarms) { plan(p, a, from, until, prefs(p, q["displayZoneId"], q["formatLocale"], q["hourCycle"], q["uiLanguage"])) } })
    }
    get("/plan") {
        val p = call.principal(api); val q = call.request.queryParameters
        val from = call.instantParam("from"); val until = call.instantParam("to")
        call.respondJson(app.db.tx(readOnly = true) { with(api.alarms) { schedulePlan(p, from, until, prefs(p, q["displayZoneId"], q["formatLocale"], q["hourCycle"], q["uiLanguage"])) } })
    }
    get("/ring-plan") {
        // One snapshot for cursor and states, so SSE resumed after `cursor` replays every change the plan does not show yet.
        // A browser gets it only while registered to ring (S1-d, 403 RINGER_NOT_ENABLED).
        val p = call.principal(api); val q = call.request.queryParameters
        val from = call.instantParam("from"); val until = call.instantParam("to")
        call.respondJson(app.db.tx(readOnly = true, isolation = java.sql.Connection.TRANSACTION_REPEATABLE_READ) {
            with(api.accounts) { requireRinger(p) }
            with(api.alarms) { ringPlan(p, from, until, prefs(p, q["displayZoneId"], q["formatLocale"], q["hourCycle"], q["uiLanguage"])) }
        })
    }
    get("/today") {
        val p = call.principal(api); val q = call.request.queryParameters
        call.respondJson(app.db.tx(readOnly = true) { with(api.alarms) { today(p, prefs(p, q["displayZoneId"], q["formatLocale"], q["hourCycle"], q["uiLanguage"])) } })
    }
    put("/alarms/{id}/participation") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<ParticipationUpdate>(body); val a = id()
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.alarms) { setParticipation(p, a, req, call.requestId) }) }
    }
    post("/alarms/{id}/consents/revoke") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<ConsentRevokeRequest>(body); val a = id()
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.alarms) { revokeConsent(p, a, req.type, call.requestId) }) }
    }
    post("/occurrences/{id}/actions") {
        // Platform authorization first (FR-029 개정 7): Android as before; a Web session needs CSRF/Origin and may only send
        // SELF_DEVICES — GROUP is 403 WEB_ACTION_NOT_SUPPORTED before receipts or state are touched (S1-c C2).
        val p = call.principal(api)
        requireActionActor(p)
        val body = call.receiveBody(); val req = decodeStrict<OccurrenceActionRequest>(body); val occurrence = id()
        requireActionScope(p, req.requestedScope)
        call.idempotentWrite(api, p, body) { HttpStatusCode.OK to encode(with(api.actions) { act(p, occurrence, req, call.requestId) }) }
    }
    get("/history/me") {
        val p = call.principal(api)
        call.respondJson(app.db.tx(readOnly = true) { with(api.alarms) { history(p, call.offsetCursor(), call.limit()) } })
    }
}

private fun Route.syncRoutes(api: Api) {
    val app = api.app
    get("/sync") {
        val p = call.principal(api)
        val cursor = call.request.queryParameters["cursor"]?.let { parseDecimal(it) } ?: 0
        call.respondJson(app.db.tx(readOnly = true) { with(api.sync) { page(p, cursor, call.limit()) } })
    }
    get("/sync/snapshot") {
        val p = call.principal(api)
        call.respondJson(app.db.tx(readOnly = true, isolation = java.sql.Connection.TRANSACTION_REPEATABLE_READ) { with(api.sync) { snapshot(p, api.accounts) } })
    }
    post("/sync/acks") {
        val p = call.principal(api, csrf = false)
        requireNativeAlarmActor(p)
        val batch = decodeStrict<AckBatch>(call.receiveBody())
        call.respondJson(app.db.tx { with(api.actions) { acks(p, batch) } })
    }
    get("/events") { streamEvents(api) }
}

/** `Authorization: Pairing <pollSecret>`: the PC's proof of its own pairing (M10 QR sign-in). */
private fun ApplicationCall.pairingSecret(): String? =
    request.headers[HttpHeaders.Authorization]?.takeIf { it.startsWith("Pairing ") }?.removePrefix("Pairing ")?.trim()

/**
 * M10 QR sign-in (docs/m10-linux-plan.md 5.1): the PC's calls carry no session (its poll secret instead), the phone's its native
 * session. Not cookie routes: no CSRF/Origin for the PC; a web session reaching the phone's routes is refused by the service
 * (U16), after the usual web CSRF check. Every committed change wakes the PC's long-poll.
 *
 * A browser's QR sign-in (web-qr): `POST /pairings/web` and the completion of a WEB pairing need an allowed Origin, as
 * `POST /sessions/web` does (they lead to the session cookie: no other site may start or finish one in this browser); the
 * completion then sets that cookie. Polling and cancelling are the poll secret's, as for a PC.
 */
private fun Route.pairingRoutes(api: Api) {
    val app = api.app
    post("/pairings") {
        val req = decodeStrict<PairingCreate>(call.receiveBody())
        call.respondJson(api.pairings.create(req, call.clientRef(app), call.clientNetworkRef(app), call.requestId), HttpStatusCode.Created)
    }
    post("/pairings/web") {
        call.requireWebOrigin(app)
        val req = decodeStrict<WebPairingCreate>(call.receiveBody().ifBlank { "{}" })
        call.respondJson(api.pairings.createWeb(req, call.clientRef(app), call.clientNetworkRef(app), call.requestId), HttpStatusCode.Created)
    }
    get("/pairings/{id}") {
        val pairingId = id()
        val q = call.request.queryParameters
        val wait = q["wait"]?.let { w -> w.toIntOrNull()?.takeIf { it in 0..PairingPolicy.MAX_WAIT_SECONDS } ?: badRequest("INVALID_WAIT") } ?: 0
        val seen = q["seen"]?.let { v -> PairingState.entries.firstOrNull { it.name == v } ?: badRequest("INVALID_SEEN") } ?: PairingState.PENDING
        call.respondJson(api.pairings.status(pairingId, call.pairingSecret(), seen, wait.seconds, call.clientNetworkRef(app)))
    }
    post("/pairings/preview") {
        val p = call.principal(api); val req = decodeStrict<PairingToken>(call.receiveBody())
        val (pairingId, preview) = app.db.tx { with(api.pairings) { preview(p, req.qrToken, call.clientNetworkRef(app), call.requestId) } }
        app.pairingWaits.wake(pairingId)
        call.respondJson(preview)
    }
    post("/pairings/approve") {
        val p = call.principal(api); val body = call.receiveBody(); val req = decodeStrict<PairingApprove>(body)
        var woken: UUID? = null
        call.idempotentWrite(api, p, body) {
            val approval = with(api.pairings) { approve(p, req, call.requestId) }
            woken = approval.pairingId
            // A wrong code ends the pairing for good, so the 422 is committed (and replayed for the same key) like an answer.
            if (approval.codeMismatch) HttpStatusCode.UnprocessableEntity to errorBody(call, "PAIRING_CODE_MISMATCH")
            else HttpStatusCode.OK to encode(approval.status!!)
        }
        woken?.let { app.pairingWaits.wake(it) }
    }
    post("/pairings/{id}/complete") {
        val pairingId = id()
        when (val done = api.pairings.complete(pairingId, call.pairingSecret(), call.clientNetworkRef(app), call.requestId) { call.requireWebOrigin(app) }) {
            is Pairings.Completion.Device -> call.respondJson(done.login, HttpStatusCode.Created)
            is Pairings.Completion.Web -> {
                call.setWebSessionCookie(api, done.token)
                call.respondJson(done.session, HttpStatusCode.Created)
            }
        }
    }
    post("/pairings/{id}/cancel") {
        val pairingId = id()
        val secret = call.pairingSecret()
        if (secret != null) {
            api.pairings.cancelByRequester(pairingId, secret, call.clientNetworkRef(app), call.requestId)
            call.respondText("", status = HttpStatusCode.NoContent)
        } else {
            val p = call.principal(api)
            call.idempotentWrite(api, p, "") { with(api.pairings) { cancelByApprover(p, pairingId, call.requestId) }; HttpStatusCode.NoContent to "" }
        }
        app.pairingWaits.wake(pairingId)
    }
}

private val SSE_PER_USER = java.util.concurrent.ConcurrentHashMap<UUID, java.util.concurrent.atomic.AtomicInteger>()

/**
 * SSE (PRD 6.2 실시간 SSE): replays the durable log after `Last-Event-ID`/`cursor`, then waits on commit-time NOTIFY wake-ups
 * (user/group shards) with a 15s heartbeat. EVERY wake re-checks the session, re-reads the caller's current groups (listeners
 * follow joins/leaves) and drains the log (review M-5). `event: group` is a non-durable refresh hint, sent only while the caller
 * is still a member of a group in the woken shard; `event: user {"kind":"DEVICES"}` (G10) asks the devices screens to refetch.
 * The frames go through [respondClientStream]: a failed write is the client gone (debug), any other failure here stays ERROR.
 */
private suspend fun RoutingContext.streamEvents(api: Api) {
    val app = api.app
    val p = call.principal(api)
    val start = (call.request.headers["Last-Event-ID"] ?: call.request.queryParameters["cursor"])?.let { parseDecimal(it) } ?: 0
    val floor = app.db.tx(readOnly = true) { Users.selectAll().where { Users.id eq p.userId }.single()[Users.eventFloor] }
    requireReplayable(start, floor)
    val perUser = SSE_PER_USER.computeIfAbsent(p.userId) { java.util.concurrent.atomic.AtomicInteger() }
    if (app.hub.connections.incrementAndGet() > app.config.maxSseConnections || perUser.incrementAndGet() > 3) {
        app.hub.connections.decrementAndGet(); perUser.decrementAndGet(); tooMany("SSE_LIMIT")
    }
    try {
        val shard = app.db.tx(readOnly = true) { with(api.sync) { userShard(p.userId) } }
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.response.header("X-Accel-Buffering", "no")
        call.respondClientStream(ContentType.Text.EventStream) {
            var cursor = start
            val wake = Channel<String>(Channel.UNLIMITED)
            coroutineScope {
                val userListener = launch { app.hub.userShard(shard).collect { wake.trySend("user") } }
                val deviceListener = launch { app.hub.userHintShard(shard).collect { wake.trySend("devices") } }
                val groupListeners = mutableMapOf<Int, kotlinx.coroutines.Job>()
                fun follow(groups: List<UUID>): Set<Int> {
                    val shards = groups.map { SyncHub.groupShardOf(it) }.toSet()
                    (groupListeners.keys - shards).forEach { groupListeners.remove(it)?.cancel() }
                    (shards - groupListeners.keys).forEach { s -> groupListeners[s] = launch { app.hub.groupShard(s).collect { wake.trySend("group:$s") } } }
                    return shards
                }
                try {
                    write("retry: 15000\n\n"); flush()
                    var reasons = listOf("user")
                    while (true) {
                        val (valid, groups) = app.db.tx(readOnly = true) { with(api.sync) { sessionStillValid(p) to groupsOf(p.userId) } }
                        if (!valid) {
                            // U14: a token traded by `/sessions/refresh` was not revoked — its successor is the device's session.
                            // The stream just ends (the app reconnects with the new token), never with session-revoked.
                            val (reason, rotated) = app.db.tx(readOnly = true) { with(api.sync) { revokedReason(p) to rotated(p) } }
                            if (!rotated || reason != null) {
                                write("event: ${SseEvents.SESSION_REVOKED}\ndata: ${reason?.let { "{\"reason\":\"$it\"}" } ?: "{}"}\n\n"); flush()
                            }
                            break
                        }
                        val shards = follow(groups)
                        while (true) {
                            val page = app.db.tx(readOnly = true) { with(api.sync) { page(p, cursor, Limits.PAGE_MAX) } }
                            for (event in page.events) {
                                val seq = event["eventSeq"].toString().trim('"')
                                write("id: $seq\nevent: envelope\ndata: $event\n\n")
                            }
                            cursor = page.nextCursor
                            if (!page.hasMore) break
                        }
                        val hinted = reasons.mapNotNull { r -> r.removePrefix("group:").takeIf { r.startsWith("group:") }?.toIntOrNull() }
                        if (hinted.any { it in shards }) write("event: ${SseEvents.GROUP}\ndata: {\"kind\":\"${SseEvents.KIND_GROUP_STATUS}\"}\n\n")
                        if ("devices" in reasons) write("event: ${SseEvents.USER}\ndata: {\"kind\":\"${SseEvents.KIND_DEVICES}\"}\n\n")
                        if (reasons.isEmpty()) write(": heartbeat\n\n")
                        flush()
                        val first = withTimeoutOrNull(15.seconds) { wake.receive() }
                        reasons = if (first == null) emptyList() else buildList { add(first); while (true) add(wake.tryReceive().getOrNull() ?: break) }
                    }
                } finally {
                    userListener.cancel(); deviceListener.cancel(); groupListeners.values.forEach { it.cancel() }
                }
            }
        }
    } finally {
        app.hub.connections.decrementAndGet(); perUser.decrementAndGet()
    }
}
