package app.larmu.net

import android.app.Activity
import android.os.Build
import app.larmu.client.ApiResult
import app.larmu.client.LarmuApi
import app.larmu.client.SessionAuth
import app.larmu.client.SessionCredentials
import app.larmu.client.newIdempotencyKey
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.protocol.DeviceLoginResponse
import app.larmu.shared.protocol.DeviceRegistration
import app.larmu.shared.protocol.EnrollRequest
import app.larmu.shared.protocol.HourCycle
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.PolicyVersions
import app.larmu.shared.protocol.RevokeScope
import app.larmu.shared.protocol.SessionRevokeReason
import app.larmu.shared.protocol.SessionRevokeRequest
import app.larmu.client.OutboxSender
import app.larmu.shared.protocol.ProtocolJson
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** How a sign-in ended (I1). */
sealed interface SignIn {
    data class Done(val session: SessionStore.Session, val enrolled: Boolean) : SignIn
    data object Cancelled : SignIn
    data object NoConnection : SignIn
    /** The account is being deleted (`ACCOUNT_DELETION_PENDING`): it cannot sign in, on the web either. */
    data object DeletionPending : SignIn
    data class Failed(val reason: String) : SignIn
}

/** What this device says about itself when it signs in (`POST /devices`). */
data class DeviceFacts(
    val appVersion: String?,
    val schemaVersion: Int,
    val uiLanguage: String,
    val formatLocale: String,
    val zoneId: String,
    val h24: Boolean,
    val model: String = Build.MODEL,
    val osVersion: String = "Android ${Build.VERSION.RELEASE}",
)

/**
 * Sign-in, renewal and sign-out over `:shared:client` (I1, PRD 7.2). Sign-in: a fresh ID token (the 16+ question was
 * answered first, FR-026) → `POST /devices`; a Google account without Larmu (403 ENROLLMENT_REQUIRED) is enrolled with the
 * web's policy versions and its Google name (D3, 1–40) and signed in again with the same token. This device asks to receive
 * alarms; at the plan's limit (422 DEVICE_LIMIT_EXCEEDED) it signs in without receiving — the devices screen says why
 * (FR-004: nothing is removed for the user). The session goes to [SessionStore] first, then the account's name is read with
 * it; nothing of it is logged.
 *
 * As [SessionAuth] it renews a rejected session without UI (an authorized account, picked automatically); concurrent 401s
 * share one renewal. A renewal is for the account whose session was rejected only (P9): a token for another identity is not
 * used, and a session the server issued to another account is revoked, never stored. It keeps this device's receiving as it
 * is (FR-025: never turned back on by a renewal — `alarmEnabled` left out so the server keeps it, s1d4; an off this device
 * holds is said). Sign-out sends what is still queued first,
 * revokes this session on the server when it can, and ends the account here either way ([endHere]).
 */
class AccountService(
    private val api: () -> LarmuApi,
    private val store: SessionStore,
    private val tokens: IdTokenSource,
    private val facts: () -> DeviceFacts,
    private val ledger: AccountLedger,
    private val outbox: (String) -> OutboxSender,
    private val onEnded: (String) -> Unit = {},
    private val onRevoked: (String?) -> Unit = {},
) : SessionAuth {
    private val renewal = Mutex()

    override fun current(): SessionCredentials? = store.session.value?.let { SessionCredentials(it.token, it.userId) }

    /** Off the main thread: this device's receiving is read from the ledger (the engine thread's). */
    override suspend fun reauthenticate(rejected: SessionCredentials): Boolean = renewal.withLock { withContext(Dispatchers.IO) { renew(rejected) } }

    private suspend fun renew(rejected: SessionCredentials): Boolean {
        val now = store.session.value ?: return false
        if (now.userId != rejected.userId) return false // another account signed in meanwhile: not this renewal's
        if (now.token != rejected.token) return true // renewed by another request meanwhile
        // s1d4: a renewal does not change receiving — left out, the server keeps its value; only an off this device holds is said.
        val alarmEnabled = if (ledger.receiving(now.userId, now.deviceId) == false) false else null
        val token = tokens.token(null, interactive = false) as? IdToken.Fresh ?: return false
        if (now.subject != null && token.subject != null && token.subject != now.subject) return false
        return when (val r = register(token.token, alarmEnabled, expectedUser = now.userId)) {
            is ApiResult.Ok -> {
                val issued = r.value.session
                if (issued.userId != now.userId) {
                    revokeIssued(issued.sessionToken, issued.deviceId)
                    false
                } else {
                    store.save(r.value.toSession(now.displayName, now.subject ?: token.subject))
                    ledger.start(issued.userId, store.installationId, issued.sessionEpoch, issued.deviceId)
                    true
                }
            }
            is ApiResult.Failure -> false
        }
    }

    suspend fun signIn(activity: Activity?): SignIn {
        val token = when (val t = tokens.token(activity, interactive = true)) {
            is IdToken.Fresh -> t
            IdToken.Cancelled -> return SignIn.Cancelled
            IdToken.NoConnection -> return SignIn.NoConnection
            IdToken.NeedsUser -> return SignIn.Cancelled
            is IdToken.Failed -> return SignIn.Failed(t.reason)
        }
        return withContext(Dispatchers.IO) { signInWith(token) }
    }

    private suspend fun signInWith(token: IdToken.Fresh): SignIn {
        var enrolled = false
        var first = register(token.token, alarmEnabled = true)
        if (first is ApiResult.Failure && first.code == "ENROLLMENT_REQUIRED") {
            val f = facts()
            val enroll = api().enroll(EnrollRequest(token.token, age16Confirmed = true, agePolicyVersion = PolicyVersions.AGE, termsVersion = PolicyVersions.TERMS,
                privacyVersion = PolicyVersions.PRIVACY, displayName = displayNameOf(token), uiLanguage = f.uiLanguage, formatLocale = f.formatLocale,
                displayZoneId = f.zoneId, hourCycle = if (f.h24) HourCycle.H23 else HourCycle.H12))
            if (enroll is ApiResult.Failure) return failure(enroll)
            enrolled = true
            first = register(token.token, alarmEnabled = true)
        }
        return when (first) {
            is ApiResult.Ok -> {
                val login = first.value
                store.session.value?.takeIf { it.userId != login.session.userId }?.let { ledger.end(it.userId) } // never two accounts here
                store.save(login.toSession(displayNameOf(token), token.subject))
                ledger.start(login.session.userId, store.installationId, login.session.sessionEpoch, login.session.deviceId) // its alarms ring here from now on (I3)
                // With the session stored: the account's one name as the server has it (D3).
                (api().profile() as? ApiResult.Ok)?.value?.displayName?.takeIf { it != store.session.value?.displayName }?.let(store::rename)
                SignIn.Done(store.session.value!!, enrolled)
            }
            is ApiResult.Failure -> failure(first)
        }
    }

    /**
     * Sign-out (design/final 로그아웃·재로그인, PRD 6.4 세션): the offs still queued go first while this session can send them
     * (a short try — offline they stay for the same account's next login), then this session is revoked on the server (best
     * effort), then the account ends here.
     */
    suspend fun signOut() = withContext(Dispatchers.IO) {
        val s = store.session.value ?: return@withContext
        // resume: offs waiting out a backoff go too, now (I1 re-review Low 2).
        withTimeoutOrNull(LOGOUT_FLUSH) { runCatching { outbox(s.userId).resume() } }
        runCatching { api().revokeSessions(SessionRevokeRequest(RevokeScope.CURRENT), newIdempotencyKey()) }
        endHere(s.userId)
    }

    /**
     * The account [userId] is over on this device (signed out, deleted, its session revoked): its namespace goes — pending
     * revocations and opt-outs stay for its next login, unless the account is being deleted ([deleted]: nothing will be sent
     * again) — and its session is forgotten.
     */
    fun endHere(userId: String, deleted: Boolean = false) {
        ledger.end(userId, keepQueued = !deleted)
        if (store.session.value?.userId == userId) store.clear()
        onEnded(userId)
    }

    /**
     * S1-d5: a request sent with [rejected] got 401 SESSION_REVOKED — the account ended that session on purpose (signed out
     * elsewhere, this device removed, the account deleted). Never renewed (the client does not ask): when it is still this
     * device's session, the account ends here as by the SESSION_REVOKED push ([revokedHere]); another session meanwhile — nothing.
     */
    override suspend fun sessionRevoked(rejected: SessionCredentials, reason: String?) {
        val now = store.session.value ?: return
        if (now.token != rejected.token || now.userId != rejected.userId) return
        withContext(Dispatchers.IO) { revokedHere(now.userId, reason) }
    }

    /**
     * This device's session of [userId] was ended elsewhere ([reason]: a `SessionRevokeReason`, or none): the account ends here —
     * everything if it is being deleted — and the person is told why ([onRevoked]). Once: a second report finds no session.
     */
    fun revokedHere(userId: String, reason: String?) {
        if (store.session.value?.userId != userId) return
        endHere(userId, deleted = reason == SessionRevokeReason.ACCOUNT_DELETED)
        onRevoked(reason)
    }

    /**
     * `POST /devices` with this device's receiving [alarmEnabled] — null leaves it as the server has it (s1d4); asked to receive
     * at the plan's limit, signed in without receiving (FR-004). The answer's receiving is this device's value now, stored under the
     * client's receive fence — for [expectedUser] only, when given.
     */
    private suspend fun register(idToken: String, alarmEnabled: Boolean?, expectedUser: String? = null): ApiResult<DeviceLoginResponse> {
        val keep: (DeviceLoginResponse) -> Unit = { answer ->
            if (expectedUser == null || answer.session.userId == expectedUser) ledger.serverReceive(answer.session.userId, answer.device.deviceId, answer.device.alarmEnabled)
        }
        val first = api().registerDevice(registration(idToken, alarmEnabled), keep)
        if (alarmEnabled == true && first is ApiResult.Failure && first.code == "DEVICE_LIMIT_EXCEEDED") return api().registerDevice(registration(idToken, alarmEnabled = false), keep)
        return first
    }

    /**
     * A session the server issued to another account than the renewed one: never stored. With its own token this installation's
     * device row in that account goes (`DELETE /devices/{id}` — it ends the row's sessions too, and the row does not count against
     * that account's devices); if that fails, at least the session is revoked.
     */
    private suspend fun revokeIssued(token: String, deviceId: String) {
        val auth = mapOf(HttpHeaders.Authorization to "Bearer $token")
        val removed = runCatching {
            api().exchange(HttpMethod.Delete, "/devices/${deviceId.encodeURLPathPart()}", null, newIdempotencyKey(), headers = auth, authenticated = false).status in 200..299
        }.getOrDefault(false)
        if (removed) return
        runCatching {
            api().exchange(HttpMethod.Post, "/sessions/revoke", ProtocolJson.strict.encodeToString(SessionRevokeRequest.serializer(), SessionRevokeRequest(RevokeScope.CURRENT)),
                newIdempotencyKey(), headers = auth, authenticated = false)
        }
    }

    private fun registration(idToken: String, alarmEnabled: Boolean?): DeviceRegistration {
        val f = facts()
        return DeviceRegistration(idToken = idToken, installationId = store.installationId, platform = Platform.ANDROID, alarmEnabled = alarmEnabled,
            planAlgorithmVersion = OccurrenceId.PLAN_ALGORITHM_VERSION, schemaVersion = f.schemaVersion, appVersion = f.appVersion?.take(64),
            osVersion = f.osVersion.take(64), displayName = f.model.trim().take(40).ifEmpty { null })
    }

    private fun failure(f: ApiResult.Failure): SignIn = when {
        f.code == "ACCOUNT_DELETION_PENDING" -> SignIn.DeletionPending
        f.status == null -> SignIn.NoConnection
        else -> SignIn.Failed(f.code)
    }

    private fun DeviceLoginResponse.toSession(name: String, subject: String?) =
        SessionStore.Session(session.sessionToken, session.userId, session.deviceId, session.sessionEpoch, session.expiresAt, name, subject)

    companion object {
        /** How long a sign-out waits for the queued offs before it revokes the session anyway (they stay queued). */
        val LOGOUT_FLUSH = 10.seconds

        /** D3: the account's one name — Google's, else the address's local part, 1–40 characters. */
        fun displayNameOf(token: IdToken.Fresh): String =
            (token.displayName?.trim()?.takeIf { it.isNotEmpty() } ?: token.email?.substringBefore('@')?.takeIf { it.isNotEmpty() } ?: "Larmu")
                .let { name -> if (name.codePointCount(0, name.length) > 40) name.substring(0, name.offsetByCodePoints(0, 40)) else name }
    }
}
