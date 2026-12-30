package app.larmu.core.data.account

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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 * account is new, the plan's alarm-device limit, the session's silent renewal and its end when the server says it was ended.
 *
 * - Sign-in (FR-003/FR-004): `POST /devices` asking to receive alarms; 403 ENROLLMENT_REQUIRED → `POST /account/enroll` with the
 *   policy versions and the person's name, then `POST /devices` again with the same token; 422 DEVICE_LIMIT_EXCEEDED → signed
 *   in without receiving.
 * - A 401 on a call made with the session ([authorized]): SESSION_REVOKED ends the session here with its reason, never renewed;
 *   any other 401 renews once — an ID token for the same account without the person, `POST /devices` keeping the device's
 *   receiving and name — and asks again. A native session has no refresh call (403 SESSION_REFRESH_UNSUPPORTED).
 *
 * Session changes are serialized ([sessionChange]): a 401 for a token that is no longer this device's session ends nothing.
 */
class AccountRepository(
    private val api: LarmuApi?,
    private val store: SessionStore,
    private val sources: List<IdTokenSource>,
    private val facts: DeviceFactsSource,
    private val policy: PolicyVersions,
) {
    val session: StateFlow<Session?> get() = store.session

    /** Why the last session ended elsewhere, until seen ([acknowledgeEnded]). */
    val ended: StateFlow<String?> get() = store.ended

    private val sessionChange = Mutex()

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
        // The server part under [renewal]: a renewal and a sign-in never interleave their POST /devices (each one replaces
        // the device's earlier sessions on the server).
        return renewal.withLock { signInWith(api, provider, token) }
    }

    private suspend fun signInWith(api: LarmuApi, provider: String, token: IdToken.Fresh): SignInResult {
        val f = facts.facts()
        var enrolledProfile: ProfileDto? = null
        var answer = register(api, token.token, f, alarmEnabled = true, named = true)
        if (answer is ApiResult.Failure && answer.status == 403 && answer.code == ENROLLMENT_REQUIRED) {
            when (val enrolled = apiCall { api.enroll(enrollment(token, f)) }) {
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
        // The name and address the account has (an existing account keeps its own name); the token's when that read fails.
        val profile = enrolledProfile ?: (apiCall { api.profile(LarmuApi.bearer(login.session.sessionToken)) } as? ApiResult.Ok)?.value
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
        )
        sessionChange.withLock { store.save(session) }
        return SignInResult.Done(receiving = login.device.alarmEnabled, enrolled = enrolledProfile != null)
    }

    /**
     * [call] with this device's session token (its `Authorization` value). A 401 SESSION_REVOKED ends the session here; any
     * other 401 renews it once without the person and asks again. Without a session: a 401 NOT_SIGNED_IN, nothing asked.
     */
    suspend fun <T> authorized(call: suspend (bearer: String) -> ApiResult<T>): ApiResult<T> {
        val now = store.session.value ?: return ApiResult.Failure(401, NOT_SIGNED_IN)
        val first = call(LarmuApi.bearer(now.token))
        if (first !is ApiResult.Failure) return first
        if (first.revoked) {
            revokedHere(now.token, first.reason)
            return first
        }
        if (!first.unauthenticated) return first
        val renewed = renew(now.token) ?: return first
        val second = call(LarmuApi.bearer(renewed.token))
        if (second is ApiResult.Failure && second.revoked) revokedHere(renewed.token, second.reason)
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

    /**
     * Renews the session whose token [stale] got a 401: an ID token for the same account without the person, then `POST
     * /devices` with receiving and the name left as the server has them. One renewal at a time; one that another call already
     * made is reused. Null when it could not (the session stays: the next call or a sign-in renews it).
     */
    private val renewal = Mutex()

    private suspend fun renew(stale: String): Session? = renewal.withLock {
        val now = store.session.value ?: return@withLock null
        if (now.token != stale) return@withLock now
        val api = api ?: return@withLock null
        val token = source(now.provider)?.silent(now.subject) as? IdToken.Fresh ?: return@withLock null
        if (token.subject != now.subject) return@withLock null
        val login = (register(api, token.token, facts.facts(), alarmEnabled = null, named = false) as? ApiResult.Ok)?.value
            ?: return@withLock null
        val kept = sessionChange.withLock {
            store.session.value?.takeIf { it.token == stale && login.session.userId == it.userId }?.copy(
                token = login.session.sessionToken,
                deviceId = login.session.deviceId,
                epoch = login.session.sessionEpoch,
                expiresAt = login.session.expiresAt,
                receiving = login.device.alarmEnabled,
            )?.also(store::save)
        }
        if (kept == null) {
            // The session ended meanwhile (a SESSION_REVOKED on another call): the one issued is not kept, and it must not
            // leave this device signed in on the server either. Sign-ins wait for this renewal, so nothing newer is ended.
            apiCallNoBody { api.revokeSession(LarmuApi.bearer(login.session.sessionToken), idempotencyKey(), SessionRevokeRequest()) }
        }
        kept
    }

    private fun source(provider: String) = sources.firstOrNull { it.provider == provider }

    private fun idempotencyKey() = UUID.randomUUID().toString()

    private suspend fun register(api: LarmuApi, idToken: String, f: DeviceFacts, alarmEnabled: Boolean?, named: Boolean): ApiResult<DeviceLoginResponse> =
        apiCall {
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
        const val ENROLLMENT_REQUIRED = "ENROLLMENT_REQUIRED"
        const val DEVICE_LIMIT_EXCEEDED = "DEVICE_LIMIT_EXCEEDED"
        const val ACCOUNT_DELETION_PENDING = "ACCOUNT_DELETION_PENDING"
    }
}
