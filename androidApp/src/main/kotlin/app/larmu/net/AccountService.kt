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
    /** [receiving] false: signed in at the plan's limit without receiving (FR-004), the devices screen says what to do. */
    data class Done(val session: SessionStore.Session, val enrolled: Boolean, val receiving: Boolean = true) : SignIn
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
    /** How this phone is named on the account's lists ([DeviceIdentity.name], already within the G3 rule). */
    val name: String? = Build.MODEL?.trim()?.takeIf { it.isNotEmpty() },
    val osVersion: String = "Android ${Build.VERSION.RELEASE}",
    /** The same app on this phone across a reinstall ([DeviceIdentity.installKey]). */
    val installKey: String? = null,
)

/**
 * Sign-in, renewal and sign-out over `:shared:client` (I1, PRD 7.2). Sign-in: a fresh ID token (no age question, PRD rev 9)
 * → `POST /devices`; a Google account without Larmu (403 ENROLLMENT_REQUIRED) is enrolled with the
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
 *
 * This device's session changes one at a time (I3-3 review L1): stored and started (sign-in, renewal), ended (sign-out, revoked
 * elsewhere, deleted) and the start's [align]. A report from elsewhere acts on the session it was about, compared by its token,
 * never on whatever session of that account is here by then; this device's own sign-out or deletion ends the account's session
 * here whichever it is by then (a renewal may have replaced it, [endHere]).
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
    /** One session change at a time. Never held over the network: a request may get 401 SESSION_REVOKED and end the session. */
    private val sessionChange = Mutex()

    /** The account this device is itself ending now (sign-out, deletion): a revocation report for it meanwhile tells nothing. */
    @Volatile private var endingHere: String? = null

    /**
     * Runs [block] — this device ending the account [userId] itself — so that a revocation report for that account meanwhile (another
     * request's 401 SESSION_REVOKED once the server took the sign-out or the deletion) ends it without the notice: the screen that
     * signed out or deleted says it (PRD 72, b49b659 re-review L-a).
     */
    suspend fun <T> endingOwn(userId: String, block: suspend () -> T): T {
        endingHere = userId
        try { return block() } finally { if (endingHere == userId) endingHere = null }
    }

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
        // Without a name: a renewal keeps the one the server has (a name chosen on the web stays; DeviceNameSync updates its own).
        return when (val r = register(token.token, alarmEnabled, expectedUser = now.userId, named = false)) {
            is ApiResult.Ok -> {
                val issued = r.value.session
                if (issued.userId != now.userId) {
                    revokeIssued(issued.sessionToken, issued.deviceId, removeDevice = true)
                    return false
                }
                val kept = sessionChange.withLock {
                    // The renewed session ended meanwhile (revoked elsewhere, signed out): the new one is not this device's to keep.
                    (store.session.value?.token == now.token).also { still ->
                        if (still) {
                            store.save(r.value.toSession(now.displayName, now.subject ?: token.subject, now.maskedEmail))
                            ledger.start(issued.userId, store.installationId, issued.sessionEpoch, issued.deviceId)
                        }
                    }
                }
                if (!kept) revokeIssued(issued.sessionToken, issued.deviceId, removeDevice = false)
                kept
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
            // No age check (PRD rev 9): neither age field is sent.
            val enroll = api().enroll(EnrollRequest(token.token, termsVersion = PolicyVersions.TERMS,
                privacyVersion = PolicyVersions.PRIVACY, displayName = displayNameOf(token), uiLanguage = f.uiLanguage, formatLocale = f.formatLocale,
                displayZoneId = f.zoneId, hourCycle = if (f.h24) HourCycle.H23 else HourCycle.H12))
            if (enroll is ApiResult.Failure) return failure(enroll)
            enrolled = true
            first = register(token.token, alarmEnabled = true)
        }
        return when (first) {
            is ApiResult.Ok -> {
                val login = first.value
                sessionChange.withLock {
                    store.session.value?.takeIf { it.userId != login.session.userId }?.let { ledger.end(it.userId) } // never two accounts here
                    store.save(login.toSession(displayNameOf(token), token.subject))
                    ledger.start(login.session.userId, store.installationId, login.session.sessionEpoch, login.session.deviceId) // its alarms ring here from now on (I3)
                }
                // With the session stored: the account's one name as the server has it (D3).
                (api().profile() as? ApiResult.Ok)?.value?.let { profile ->
                    profile.displayName.takeIf { it != store.session.value?.displayName }?.let(store::rename)
                    store.setEmail(profile.email) // masked at once, never kept as it is
                }
                SignIn.Done(store.session.value!!, enrolled, receiving = login.device.alarmEnabled)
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
        endingOwn(s.userId) {
            // resume: offs waiting out a backoff go too, now (I1 re-review Low 2).
            withTimeoutOrNull(LOGOUT_FLUSH) { runCatching { outbox(s.userId).resume() } }
            runCatching { api().revokeSessions(SessionRevokeRequest(RevokeScope.CURRENT), newIdempotencyKey()) }
            endHere(s.userId)
        }
    }

    /**
     * This device itself ended the account [userId] (signed out, deleted it): it ends here ([end]) — whichever of its sessions is
     * here by now. A renewal in between (an expired 401 while the queued rows went) replaced the session it started with, and
     * that renewed one is the one revoked on the server (2c54555 re-review N1). False when the account is not signed in here any
     * more. Reports from elsewhere end only the session they are about ([revokedHere]).
     */
    suspend fun endHere(userId: String, deleted: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        sessionChange.withLock { store.session.value?.takeIf { it.userId == userId }?.let { end(it, deleted) } ?: false }
    }

    /**
     * S1-d5: a request sent with [rejected] got 401 SESSION_REVOKED — the account ended that session on purpose (signed out
     * elsewhere, this device removed, the account deleted). Never renewed (the client does not ask): the account ends here as by
     * the SESSION_REVOKED push ([revokedHere]).
     */
    override suspend fun sessionRevoked(rejected: SessionCredentials, reason: String?) {
        revokedHere(rejected.token, reason)
    }

    /**
     * This device's session with [token] was ended elsewhere ([reason]: a `SessionRevokeReason`, or none): the account ends here
     * — everything if it is being deleted — and the person is told why ([onRevoked]). Only while it is still this device's
     * session: a second report of it (a 401 and the push together) or one of an older session (the same account signed in again
     * since) ends nothing (I3-3 review L1). True when it ended here.
     */
    suspend fun revokedHere(token: String, reason: String?): Boolean = withContext(Dispatchers.IO) {
        sessionChange.withLock {
            val now = store.session.value?.takeIf { it.token == token } ?: return@withLock false
            end(now, deleted = reason == SessionRevokeReason.ACCOUNT_DELETED)
            if (endingHere != now.userId) onRevoked(reason) // this device's own sign-out or deletion: its screen says it
            true
        }
    }

    /**
     * At start (I3): the engine rings the account the session store has now — read when this runs, in turn with every other
     * session change (I3-3 review L2: a process woken by the revocation push must not bring that account back). The engine's
     * account without a session here ends, with nothing kept when it was deleted ([SessionStore.deletedAccount]).
     */
    suspend fun align() = withContext(Dispatchers.IO) {
        sessionChange.withLock { ledger.align(store.session.value, store.installationId, store.deletedAccount) }
    }

    /**
     * Under [sessionChange]: the session [ended] goes, then its account's namespace — pending revocations and opt-outs stay for
     * its next login unless the account is being deleted ([deleted]: nothing will be sent again). The session first: a crash in
     * between leaves the start's [align] to end the namespace, never a session the engine no longer rings.
     */
    private fun end(ended: SessionStore.Session, deleted: Boolean): Boolean {
        if (store.session.value?.token != ended.token) return false
        store.clear(deleted)
        ledger.end(ended.userId, keepQueued = !deleted)
        onEnded(ended.userId)
        return true
    }

    /**
     * `POST /devices` with this device's receiving [alarmEnabled] — null leaves it as the server has it (s1d4); asked to receive
     * at the plan's limit, signed in without receiving (FR-004). The answer's receiving is this device's value now, stored under the
     * client's receive fence — for [expectedUser] only, when given.
     */
    private suspend fun register(idToken: String, alarmEnabled: Boolean?, expectedUser: String? = null, named: Boolean = true): ApiResult<DeviceLoginResponse> {
        val keep: (DeviceLoginResponse) -> Unit = { answer ->
            if (expectedUser == null || answer.session.userId == expectedUser) ledger.serverReceive(answer.session.userId, answer.device.deviceId, answer.device.alarmEnabled)
        }
        val first = api().registerDevice(registration(idToken, alarmEnabled, named), keep)
        if (alarmEnabled == true && first is ApiResult.Failure && first.code == "DEVICE_LIMIT_EXCEEDED") return api().registerDevice(registration(idToken, alarmEnabled = false, named), keep)
        return first
    }

    /**
     * A session issued by a renewal that is not kept: never stored. Issued to another account than the renewed one
     * ([removeDevice]), this installation's device row in that account goes with its own token (`DELETE /devices/{id}` — it ends
     * the row's sessions too, and the row does not count against that account's devices); otherwise (the renewed session ended
     * meanwhile), or if that fails, the session is revoked.
     */
    private suspend fun revokeIssued(token: String, deviceId: String, removeDevice: Boolean) {
        val auth = mapOf(HttpHeaders.Authorization to "Bearer $token")
        val removed = removeDevice && runCatching {
            api().exchange(HttpMethod.Delete, "/devices/${deviceId.encodeURLPathPart()}", null, newIdempotencyKey(), headers = auth, authenticated = false).status in 200..299
        }.getOrDefault(false)
        if (removed) return
        runCatching {
            api().exchange(HttpMethod.Post, "/sessions/revoke", ProtocolJson.strict.encodeToString(SessionRevokeRequest.serializer(), SessionRevokeRequest(RevokeScope.CURRENT)),
                newIdempotencyKey(), headers = auth, authenticated = false)
        }
    }

    /** [named]: with this phone's name (a sign-in); without it the server keeps the row's name (a renewal). */
    private fun registration(idToken: String, alarmEnabled: Boolean?, named: Boolean = true): DeviceRegistration {
        val f = facts()
        return DeviceRegistration(idToken = idToken, installationId = store.installationId, platform = Platform.ANDROID, alarmEnabled = alarmEnabled,
            planAlgorithmVersion = OccurrenceId.PLAN_ALGORITHM_VERSION, schemaVersion = f.schemaVersion, appVersion = f.appVersion?.take(64),
            osVersion = f.osVersion.take(64), displayName = if (named) f.name?.takeIf { it.isNotBlank() } else null, installKey = f.installKey)
    }

    private fun failure(f: ApiResult.Failure): SignIn = when {
        f.code == "ACCOUNT_DELETION_PENDING" -> SignIn.DeletionPending
        f.status == null -> SignIn.NoConnection
        else -> SignIn.Failed(f.code)
    }

    private fun DeviceLoginResponse.toSession(name: String, subject: String?, maskedEmail: String? = null) =
        SessionStore.Session(session.sessionToken, session.userId, session.deviceId, session.sessionEpoch, session.expiresAt, name, subject, maskedEmail)

    companion object {
        /** How long a sign-out waits for the queued offs before it revokes the session anyway (they stay queued). */
        val LOGOUT_FLUSH = 10.seconds

        /** D3: the account's one name — Google's, else the address's local part, 1–40 characters. */
        fun displayNameOf(token: IdToken.Fresh): String =
            (token.displayName?.trim()?.takeIf { it.isNotEmpty() } ?: token.email?.substringBefore('@')?.takeIf { it.isNotEmpty() } ?: "Larmu")
                .let { name -> if (name.codePointCount(0, name.length) > 40) name.substring(0, name.offsetByCodePoints(0, 40)) else name }
    }
}
