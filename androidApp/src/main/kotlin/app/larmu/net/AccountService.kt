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
import app.larmu.shared.protocol.SessionRevokeRequest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 * (FR-004: nothing is removed for the user). The session goes to [SessionStore]; nothing of it is logged.
 *
 * As [SessionAuth] it renews a rejected session without UI (an authorized account, picked automatically); concurrent 401s
 * share one renewal. Sign-out revokes this session on the server when it can and forgets it here either way.
 */
class AccountService(
    private val api: () -> LarmuApi,
    private val store: SessionStore,
    private val tokens: IdTokenSource,
    private val facts: () -> DeviceFacts,
) : SessionAuth {
    private val renewal = Mutex()

    override fun current(): SessionCredentials? = store.session.value?.let { SessionCredentials(it.token, it.userId) }

    override suspend fun reauthenticate(rejected: SessionCredentials): Boolean = renewal.withLock {
        val now = store.session.value ?: return@withLock false
        if (now.token != rejected.token) return@withLock true // renewed by another request meanwhile
        val token = tokens.token(null, interactive = false) as? IdToken.Fresh ?: return@withLock false
        when (val r = register(token.token)) {
            is ApiResult.Ok -> { store.save(r.value.toSession(now.displayName)); true }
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
        var enrolled = false
        var first = register(token.token)
        if (first is ApiResult.Failure && first.code == "ENROLLMENT_REQUIRED") {
            val f = facts()
            val enroll = api().enroll(EnrollRequest(token.token, age16Confirmed = true, agePolicyVersion = PolicyVersions.AGE, termsVersion = PolicyVersions.TERMS,
                privacyVersion = PolicyVersions.PRIVACY, displayName = displayNameOf(token), uiLanguage = f.uiLanguage, formatLocale = f.formatLocale,
                displayZoneId = f.zoneId, hourCycle = if (f.h24) HourCycle.H23 else HourCycle.H12))
            if (enroll is ApiResult.Failure) return failure(enroll)
            enrolled = true
            first = register(token.token)
        }
        return when (first) {
            is ApiResult.Ok -> {
                val name = (api().profile() as? ApiResult.Ok)?.value?.displayName ?: displayNameOf(token)
                val session = first.value.toSession(name)
                store.save(session)
                SignIn.Done(session, enrolled)
            }
            is ApiResult.Failure -> failure(first)
        }
    }

    /** Revokes this session on the server (best effort — offline it simply ends here) and forgets it. */
    suspend fun signOut() {
        if (store.session.value != null) runCatching { api().revokeSessions(SessionRevokeRequest(RevokeScope.CURRENT), newIdempotencyKey()) }
        store.clear()
    }

    /** `POST /devices` asking to receive alarms; at the plan's limit, signed in without receiving (FR-004). */
    private suspend fun register(idToken: String): ApiResult<DeviceLoginResponse> {
        val first = api().registerDevice(registration(idToken, alarmEnabled = true))
        if (first is ApiResult.Failure && first.code == "DEVICE_LIMIT_EXCEEDED") return api().registerDevice(registration(idToken, alarmEnabled = false))
        return first
    }

    private fun registration(idToken: String, alarmEnabled: Boolean): DeviceRegistration {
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

    private fun DeviceLoginResponse.toSession(name: String) =
        SessionStore.Session(session.sessionToken, session.userId, session.deviceId, session.sessionEpoch, session.expiresAt, name)

    companion object {
        /** D3: the account's one name — Google's, else the address's local part, 1–40 characters. */
        fun displayNameOf(token: IdToken.Fresh): String =
            (token.displayName?.trim()?.takeIf { it.isNotEmpty() } ?: token.email?.substringBefore('@')?.takeIf { it.isNotEmpty() } ?: "Larmu")
                .let { name -> if (name.codePointCount(0, name.length) > 40) name.substring(0, name.offsetByCodePoints(0, 40)) else name }
    }
}
