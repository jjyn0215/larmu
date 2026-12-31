package app.larmu.core.data.account

import app.larmu.core.data.net.ApiJson
import app.larmu.core.data.net.ApiResult
import app.larmu.core.data.net.DeviceLoginResponse
import app.larmu.core.data.net.DeviceRegistration
import app.larmu.core.data.net.EnrollRequest
import app.larmu.core.data.net.LarmuApi
import app.larmu.core.data.net.ProfileDto
import app.larmu.core.data.net.SessionRevokeRequest
import app.larmu.core.data.net.apiCall
import app.larmu.core.data.net.apiCallNoBody
import app.larmu.core.logic.AlarmRules
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** What an enrollment agrees to: the policy versions in force (docs/legal/effective.json, read when the app is built). */
data class PolicyVersions(val terms: String, val privacy: String)

/** How a sign-in ended. */
sealed interface SignInResult {
    /** Signed in. [receiving]: this device rings the account's alarms (false at the plan's alarm-device limit). */
    data class Done(val receiving: Boolean, val enrolled: Boolean) : SignInResult

    data object Cancelled : SignInResult

    /** No Google sign-in on this phone (no Google Play services, or a build without the Google configuration). */
    data object Unavailable : SignInResult

    data object NoConnection : SignInResult

    /** The account is being deleted: no sign-in until that finishes. */
    data object DeletionPending : SignInResult

    data class Failed(val code: String) : SignInResult
}

/**
 * This installation's account (R3-1, ADR 0043): sign-in with a Google (or a debug build's dev) ID token, enrollment when the
 * account is new, the plan's alarm-device limit, the session's renewal without the person and its end when the server says it
 * was ended.
 *
 * - Sign-in (FR-003/FR-004): `POST /devices` asking to receive alarms; 403 ENROLLMENT_REQUIRED → `POST /account/enroll` with the
 *   policy versions and the person's name, then `POST /devices` again with the same token; 422 DEVICE_LIMIT_EXCEEDED → signed
 *   in without receiving. An existing account's name and address are read with the new session before it is kept: a 401 there
 *   is judged like any other (SESSION_REVOKED ends it here with its reason) and nothing is kept.
 * - A 401 on a call made with the session ([authorized]): SESSION_REVOKED ends the session here with its reason, never renewed;
 *   any other 401 renews it — once for every call waiting on the same token, the outcome shared, a failure not tried again by
 *   them — and asks again, unless the session's [Session.generation] changed meanwhile (a request is never sent with another
 *   sign-in's token). A 401 to that second ask (the renewed token refused at once) ends the session here like one that cannot
 *   be renewed. A renewal is an ID token for the same account without the person or a screen
 *   ([IdTokenSource.silent]), then `POST /devices` keeping the device's receiving and name. When that cannot work without the
 *   person ([IdToken.NeedsUser], or the account refuses it) the session ends here: they sign in again. A native session has
 *   no refresh call (403 SESSION_REFRESH_UNSUPPORTED).
 *
 * [errors] reads error bodies: [ApiJson.app] in the app, [ApiJson.strict] in the contract tests.
 */
class AccountRepository(
    /** The server's API (null: no server in this build); account sync (R3-2) calls it through [authorized]. */
    internal val api: LarmuApi?,
    private val store: SessionStore,
    private val sources: List<IdTokenSource>,
    private val facts: DeviceFactsSource,
    private val policy: PolicyVersions,
    private val errors: Json = ApiJson.app,
) {
    val session: StateFlow<Session?> get() = store.session

    /** Why the last session ended elsewhere, until seen ([acknowledgeEnded]). */
    val ended: StateFlow<String?> get() = store.ended

    /** Every change of the stored session. */
    private val sessionChange = Mutex()

    /** Every `POST /devices` with this installation (sign-in and renewal): each one replaces the device's earlier sessions. */
    private val serverLogin = Mutex()

    /** The renewal of one session token, joined by every call whose 401 finds that token in use ([renewed]). */
    private class Flight(val session: Session) {
        /** True when renewed, false when it failed; null when the call running it was cancelled first (nothing learned). */
        val done = CompletableDeferred<Boolean?>()
    }

    /** Guards [running] and [failures]. */
    private val flights = Mutex()

    /** The renewal running for each token, until it ends; never replaced while it runs. */
    private val running = mutableMapOf<String, Flight>()

    /** Renewals ended so far: a call notes it before asking, to know which ended after its request went out. */
    private val renewalsEnded = AtomicLong()

    /**
     * The token in use whose last renewal failed, with that renewal's number in [renewalsEnded]. Keyed by token: a renewal
     * settling clears or writes only its own token's entry, and entries of tokens no longer in use are dropped (one at most).
     */
    private val failures = mutableMapOf<String, Long>()

    /** Tests only: runs as a renewal settles, before its outcome is noted (to hold an older renewal's settling). */
    internal var settling: suspend (token: String) -> Unit = {}

    /** Whether [provider]'s sign-in can run in this build and on this phone. */
    fun canSignIn(provider: String): Boolean = api != null && source(provider)?.available() == true

    fun hasProvider(provider: String): Boolean = source(provider) != null

    fun acknowledgeEnded() = store.acknowledgeEnded()

    suspend fun signIn(request: SignInRequest): SignInResult {
        val provider = when (request) {
            is SignInRequest.Google -> IdTokenSource.GOOGLE
            is SignInRequest.Dev -> IdTokenSource.DEV
        }
        val api = api ?: return SignInResult.Unavailable
        val source = source(provider) ?: return SignInResult.Unavailable
        val token = when (val t = source.interactive(request)) {
            is IdToken.Fresh -> t
            IdToken.Cancelled -> return SignInResult.Cancelled
            IdToken.Unavailable -> return SignInResult.Unavailable
            IdToken.NoConnection -> return SignInResult.NoConnection
            IdToken.NeedsUser -> return SignInResult.Failed("NEEDS_USER")
            is IdToken.Failed -> return SignInResult.Failed(t.reason)
        }
        return serverLogin.withLock { signInWith(api, provider, token) }
    }

    private suspend fun signInWith(api: LarmuApi, provider: String, token: IdToken.Fresh): SignInResult {
        val f = facts.facts()
        var enrolledProfile: ProfileDto? = null
        var answer = register(api, token.token, f, alarmEnabled = true, named = true)
        if (answer is ApiResult.Failure && answer.status == 403 && answer.code == ENROLLMENT_REQUIRED) {
            when (val enrolled = apiCall(errors) { api.enroll(enrollment(token, f)) }) {
                is ApiResult.Ok -> enrolledProfile = enrolled.value
                is ApiResult.Failure -> return failure(enrolled)
            }
            answer = register(api, token.token, f, alarmEnabled = true, named = true)
        }
        if (answer is ApiResult.Failure && answer.status == 422 && answer.code == DEVICE_LIMIT_EXCEEDED) {
            answer = register(api, token.token, f, alarmEnabled = false, named = true)
        }
        val login = when (answer) {
            is ApiResult.Ok -> answer.value
            is ApiResult.Failure -> return failure(answer)
        }
        // The name and address the account has (an existing account keeps its own name), read with the new session before it
        // is kept. A 401 is judged as on any call: SESSION_REVOKED ends it here with its reason; nothing is kept either way.
        // Without an answer (no connection, 5xx) the session is good and the token's name stands in.
        val profile = enrolledProfile ?: when (val read = apiCall(errors) { api.profile(LarmuApi.bearer(login.session.sessionToken)) }) {
            is ApiResult.Ok -> read.value
            is ApiResult.Failure -> when {
                read.revoked -> {
                    sessionChange.withLock { store.clear(read.reason ?: SessionStore.ENDED_UNKNOWN) }
                    return SignInResult.Failed(read.code)
                }
                read.status == 401 -> return SignInResult.Failed(read.code)
                else -> null
            }
        }
        val session = Session(
            token = login.session.sessionToken,
            userId = login.session.userId,
            deviceId = login.session.deviceId,
            epoch = login.session.sessionEpoch,
            expiresAt = login.session.expiresAt,
            provider = provider,
            subject = token.subject,
            displayName = profile?.displayName ?: personName(token),
            maskedEmail = DeviceIdentity.maskEmail(profile?.email ?: token.email),
            receiving = login.device.alarmEnabled,
            generation = UUID.randomUUID().toString(),
            providerRefresh = token.refresh,
        )
        sessionChange.withLock { store.save(session) }
        return SignInResult.Done(receiving = login.device.alarmEnabled, enrolled = enrolledProfile != null)
    }

    /**
     * [call] with this device's session token (its `Authorization` value). A 401 SESSION_REVOKED ends the session here; any
     * other 401 renews it ([renewed]) and asks again with the renewed token of the same generation, and a 401 to that ends the
     * session here (it cannot be renewed). Without a session: a 401 NOT_SIGNED_IN, nothing asked; a generation that changed
     * while waiting: a 401 SESSION_CHANGED, not asked again.
     */
    suspend fun <T> authorized(call: suspend (bearer: String) -> ApiResult<T>): ApiResult<T> {
        val now = store.session.value ?: return ApiResult.Failure(401, NOT_SIGNED_IN)
        val sent = renewalsEnded.get()
        val first = call(LarmuApi.bearer(now.token))
        if (first !is ApiResult.Failure) return first
        if (first.revoked) {
            revokedHere(now.token, first.reason)
            return first
        }
        if (!first.unauthenticated) return first
        val renewed = when (val r = renewed(now, sent)) {
            Renewal.Failed -> return first
            Renewal.Changed -> return ApiResult.Failure(401, SESSION_CHANGED)
            is Renewal.Done -> r.session
        }
        val second = call(LarmuApi.bearer(renewed.token))
        if (second is ApiResult.Failure) {
            when {
                second.revoked -> revokedHere(renewed.token, second.reason)
                // The renewed token refused at once (R3-2 step 1 second review, ADR 0044 decision 8): renewing again would only
                // get the same answer, and as every new call — the account sync's next run first — may renew once, it would never
                // stop. The session cannot be renewed without the person: it ends here and they sign in again.
                second.unauthenticated -> endHere(renewed, SessionStore.ENDED_UNKNOWN)
            }
        }
        return second
    }

    /**
     * The session with [token] was ended elsewhere ([reason], a `SessionRevokeReason`): it ends here and the person is told
     * why. Only while it is still this device's session: a report about an older one ends nothing. True when it ended here.
     */
    suspend fun revokedHere(token: String, reason: String?): Boolean = sessionChange.withLock {
        if (store.session.value?.token != token) return@withLock false
        store.clear(reason ?: SessionStore.ENDED_UNKNOWN)
        true
    }

    private sealed interface Renewal {
        data class Done(val session: Session) : Renewal

        /** The session is another sign-in's now (or none): the request is not sent again. */
        data object Changed : Renewal

        data object Failed : Renewal
    }

    /**
     * The renewal after [stale]'s token got a 401 on a request sent when [sent] renewals had ended. Single-flight by the token
     * in use now, not by the one that failed:
     * - a renewal of the token in use now is running: wait for it and share its outcome (a late 401 of an older token joins it
     *   too, and never displaces it);
     * - the token in use now is newer than [stale]'s (already renewed) and nothing runs: ask again with it;
     * - the renewal of the token in use now failed after this request went out: share that failure, try nothing;
     * - else this call runs one. A failure is shared with every call that waited for it or whose request it outlived; a 401 on
     *   a request sent after it starts a new one.
     * A renewal whose call was cancelled learned nothing: it is not a failure (R3-1 third review), so its waiters decide again
     * and a later 401 renews. The outcome is the stored session of [stale]'s generation, if any.
     */
    private suspend fun renewed(stale: Session, sent: Long): Renewal {
        while (true) {
            val (joined, runs) = flights.withLock {
                val current = store.session.value ?: return Renewal.Failed
                if (current.generation != stale.generation) return Renewal.Changed
                val inFlight = running[current.token]
                when {
                    inFlight != null -> inFlight to false
                    current.token != stale.token -> return Renewal.Done(current)
                    failures[current.token]?.let { at -> at > sent } == true -> return Renewal.Failed
                    else -> Flight(current).also { running[current.token] = it } to true
                }
            }
            if (runs) runRenewal(joined)
            val ok = joined.done.await() ?: continue
            val current = store.session.value
            return when {
                current == null -> Renewal.Failed
                current.generation != stale.generation -> Renewal.Changed
                !ok || current.token == stale.token -> Renewal.Failed
                else -> Renewal.Done(current)
            }
        }
    }

    /** Runs [flight]'s renewal and notes its outcome for its token only: renewed, failed, or nothing (cancelled). */
    private suspend fun runRenewal(flight: Flight) {
        val token = flight.session.token
        var outcome: Boolean? = false
        try {
            outcome = serverLogin.withLock { renewNow(flight.session) }
        } catch (e: CancellationException) {
            outcome = null
            throw e
        } finally {
            withContext(NonCancellable) {
                settling(token)
                flights.withLock {
                    if (running[token] === flight) running.remove(token)
                    val at = renewalsEnded.incrementAndGet()
                    when (outcome) {
                        true -> failures.remove(token)
                        false -> failures[token] = at
                        null -> Unit
                    }
                    val inUse = store.session.value?.token
                    failures.keys.retainAll { it == inUse }
                }
            }
            flight.done.complete(outcome)
        }
    }

    /**
     * One renewal attempt (under [serverLogin]). True when the stored session of [stale]'s generation has a newer token (made
     * now, or already by an earlier renewal). Without the person ([IdToken.NeedsUser], no source for its provider, or the
     * account refusing the sign-in) the session ends here; without an answer (no connection, 5xx, 429) it stays as it is.
     */
    private suspend fun renewNow(stale: Session): Boolean {
        val current = store.session.value ?: return false
        if (current.generation != stale.generation) return false
        if (current.token != stale.token) return true
        val api = api ?: return false
        val source = source(current.provider) ?: return endHere(current, SessionStore.ENDED_UNKNOWN)
        val id = when (val t = source.silent(current.subject, current.providerRefresh)) {
            is IdToken.Fresh -> t.takeIf { it.subject == current.subject } ?: return endHere(current, SessionStore.ENDED_UNKNOWN)
            IdToken.NeedsUser, IdToken.Unavailable -> return endHere(current, SessionStore.ENDED_UNKNOWN)
            IdToken.Cancelled, IdToken.NoConnection, is IdToken.Failed -> return false
        }
        val login = when (val answer = register(api, id.token, facts.facts(), alarmEnabled = null, named = false)) {
            is ApiResult.Ok -> answer.value
            is ApiResult.Failure -> return when {
                answer.status != 403 -> false
                answer.code == ACCOUNT_DELETION_PENDING -> endHere(current, ACCOUNT_DELETED)
                answer.code == ENROLLMENT_REQUIRED || answer.code == GOOGLE_SIGN_IN_REQUIRED -> endHere(current, SessionStore.ENDED_UNKNOWN)
                else -> false
            }
        }
        val kept = sessionChange.withLock {
            store.session.value?.takeIf { it.token == stale.token && it.generation == stale.generation && it.userId == login.session.userId }
                ?.copy(
                    token = login.session.sessionToken,
                    deviceId = login.session.deviceId,
                    epoch = login.session.sessionEpoch,
                    expiresAt = login.session.expiresAt,
                    receiving = login.device.alarmEnabled,
                    providerRefresh = id.refresh ?: current.providerRefresh,
                )?.also(store::save)
        }
        if (kept == null) {
            // The session ended or changed meanwhile: the one issued is not kept, and it must not leave this device signed in
            // on the server either. Sign-ins wait for this renewal ([serverLogin]), so nothing newer is ended.
            apiCallNoBody(errors) { api.revokeSession(LarmuApi.bearer(login.session.sessionToken), idempotencyKey(), SessionRevokeRequest()) }
        }
        return kept != null
    }

    /** [session] cannot be renewed without the person: it ends here (if still stored) and they are told to sign in again. */
    private suspend fun endHere(session: Session, reason: String): Boolean {
        sessionChange.withLock { if (store.session.value?.token == session.token) store.clear(reason) }
        return false
    }

    private fun source(provider: String) = sources.firstOrNull { it.provider == provider }

    private fun idempotencyKey() = UUID.randomUUID().toString()

    private suspend fun register(api: LarmuApi, idToken: String, f: DeviceFacts, alarmEnabled: Boolean?, named: Boolean): ApiResult<DeviceLoginResponse> =
        apiCall(errors) {
            api.registerDevice(
                DeviceRegistration(
                    idToken = idToken,
                    installationId = store.installationId,
                    alarmEnabled = alarmEnabled,
                    planAlgorithmVersion = AlarmRules.PLAN_ALGORITHM_VERSION,
                    schemaVersion = SCHEMA_VERSION,
                    appVersion = f.appVersion?.take(64),
                    osVersion = f.osVersion.take(64),
                    displayName = if (named) f.name else null,
                    installKey = f.installKey,
                ),
            )
        }

    private fun enrollment(token: IdToken.Fresh, f: DeviceFacts) = EnrollRequest(
        idToken = token.token,
        termsVersion = policy.terms,
        privacyVersion = policy.privacy,
        displayName = personName(token),
        uiLanguage = f.uiLanguage,
        formatLocale = f.formatLocale,
        displayZoneId = f.zoneId,
        hourCycle = if (f.h24) "H23" else "H12",
    )

    /** The account's first name: Google's, else the address's local part, else Larmu (1..40, the server's rule). */
    private fun personName(token: IdToken.Fresh): String =
        DeviceIdentity.cleanName(token.displayName)
            ?: DeviceIdentity.cleanName(token.email?.substringBefore('@'))
            ?: "Larmu"

    private fun failure(f: ApiResult.Failure): SignInResult = when {
        f.status == 403 && f.code == ACCOUNT_DELETION_PENDING -> SignInResult.DeletionPending
        f.status == null && f.code == ApiResult.NO_CONNECTION -> SignInResult.NoConnection
        else -> SignInResult.Failed(f.code)
    }

    companion object {
        /** The local schema this device reports (`schemaVersion`, ≥ 1). */
        const val SCHEMA_VERSION = 1
        const val NOT_SIGNED_IN = "NOT_SIGNED_IN"

        /** A 401 renewed into another sign-in's session (or none): the request was not sent again. */
        const val SESSION_CHANGED = "SESSION_CHANGED"
        const val ENROLLMENT_REQUIRED = "ENROLLMENT_REQUIRED"
        const val DEVICE_LIMIT_EXCEEDED = "DEVICE_LIMIT_EXCEEDED"
        const val ACCOUNT_DELETION_PENDING = "ACCOUNT_DELETION_PENDING"
        const val GOOGLE_SIGN_IN_REQUIRED = "GOOGLE_SIGN_IN_REQUIRED"

        /** The `SessionRevokeReason` the account screen shows for an account being deleted. */
        const val ACCOUNT_DELETED = "ACCOUNT_DELETED"
    }
}
