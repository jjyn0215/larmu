package app.larmu.core.data.contract

import app.larmu.core.data.account.AccountRepository
import app.larmu.core.data.account.DevIdTokens
import app.larmu.core.data.account.FACTS
import app.larmu.core.data.account.MemorySessionStore
import app.larmu.core.data.account.POLICY
import app.larmu.core.data.account.SignInRequest
import app.larmu.core.data.account.SignInResult
import app.larmu.core.data.net.ApiClient
import app.larmu.core.data.net.ApiErrorBody
import app.larmu.core.data.net.ApiJson
import app.larmu.core.data.net.ApiResult
import app.larmu.core.data.net.DeviceRegistration
import app.larmu.core.data.net.LarmuApi
import app.larmu.core.data.net.SessionRevokeRequest
import app.larmu.core.data.net.apiCall
import app.larmu.core.data.net.apiCallNoBody
import java.util.UUID
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * R3-1's account contract against the real Go server (ADR 0043 decision 6): CI `android contract (go)` starts it from the deploy
 * compose stack (AUTH_VERIFIER=dev-insecure, PUSH_SENDER=log) and passes its `/api/v1` as -PlarmuContractBaseUrl; without it
 * these are skipped (and that job fails when any is). The app's own Retrofit client and repository, decoding strictly, error
 * bodies too ([STRICT]): a member the server writes that this app does not model fails here (as UNREADABLE_RESPONSE). In the
 * debug unit tests only: the dev tokens are a debug build's. Each test signs in subjects of its own; the server allows 30
 * `POST /devices` per address in 10 minutes (a new account's sign-in is two: before and after enrolling), these use 23 (and
 * [SyncContractTest] 6).
 */
class AccountContractTest {
    private companion object {
        val STRICT = ApiJson.strict
    }

    private val baseUrl: String? = System.getProperty("larmu.contract.baseUrl")?.takeIf { it.isNotBlank() }
    private lateinit var api: LarmuApi

    @Before
    fun setUp() {
        assumeTrue("no -PlarmuContractBaseUrl: the contract tests need the server", baseUrl != null)
        api = ApiClient.create(baseUrl!!, json = ApiJson.strict)
    }

    private fun subject() = "ct-" + UUID.randomUUID().toString().replace("-", "").take(20)

    private fun installKey() = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "")

    /**
     * One phone: its own installation ID ([store]) and install key. The server takes a device over when a new installation
     * brings an install key the account's live device holds (a reinstall, V11), so phones that are meant to be different
     * never share one.
     */
    private fun device(store: MemorySessionStore = MemorySessionStore(), key: String = installKey()) =
        AccountRepository(api, store, listOf(DevIdTokens()), { FACTS.copy(installKey = key) }, POLICY, errors = STRICT) to store

    @Test
    fun aNewAccountEnrollsSignsInAndReadsItsProfile() = runTest {
        val who = subject()
        val (accounts, store) = device()

        assertEquals(SignInResult.Done(receiving = true, enrolled = true), accounts.signIn(SignInRequest.Dev(who)))

        val session = store.session.value!!
        assertEquals(who, session.displayName)
        assertEquals("${who.first()}***@dev.invalid", session.maskedEmail)
        assertEquals("1", session.epoch)
        assertTrue(session.receiving)
        val profile = (accounts.authorized { apiCall(STRICT) { api.profile(it) } } as ApiResult.Ok).value
        assertEquals(session.userId, profile.userId)
        assertEquals("ko", profile.uiLanguage)
        assertEquals("Asia/Seoul", profile.displayZoneId)
        assertEquals("H23", profile.hourCycle)
        assertEquals(POLICY.terms, profile.termsVersion)
        assertEquals(POLICY.privacy, profile.privacyVersion)
    }

    @Test
    fun theSameInstallationSigningInAgainIsTheSameDeviceWithANewEpoch() = runTest {
        val who = subject()
        val (accounts, store) = device()
        accounts.signIn(SignInRequest.Dev(who))
        val first = store.session.value!!

        assertEquals(SignInResult.Done(receiving = true, enrolled = false), accounts.signIn(SignInRequest.Dev(who)))

        val second = store.session.value!!
        assertEquals(first.deviceId, second.deviceId)
        assertEquals("2", second.epoch)
        assertNotEquals(first.token, second.token)
        val old = apiCall(STRICT) { api.profile(LarmuApi.bearer(first.token)) } as ApiResult.Failure
        assertEquals(401, old.status) // the device's earlier session ended with the new sign-in, without a reason
        assertEquals("UNAUTHENTICATED", old.code)
    }

    @Test
    fun aReinstallWithTheSameInstallKeyTakesTheDeviceOver() = runTest {
        val who = subject()
        val key = installKey()
        val (before, beforeStore) = device(key = key)
        before.signIn(SignInRequest.Dev(who))
        val first = beforeStore.session.value!!
        val (after, afterStore) = device(key = key) // a new installation ID, the same phone and signing key

        assertEquals(SignInResult.Done(receiving = true, enrolled = false), after.signIn(SignInRequest.Dev(who)))

        val second = afterStore.session.value!!
        assertNotEquals(beforeStore.installationId, afterStore.installationId)
        assertEquals(first.deviceId, second.deviceId)
        assertEquals("2", second.epoch)
        val old = apiCall(STRICT) { api.profile(LarmuApi.bearer(first.token)) } as ApiResult.Failure
        assertEquals(401, old.status)
        assertEquals("UNAUTHENTICATED", old.code)
    }

    @Test
    fun theFourthAlarmDeviceSignsInWithoutReceiving() = runTest {
        val who = subject()
        repeat(3) {
            val (accounts, store) = device()
            accounts.signIn(SignInRequest.Dev(who))
            assertTrue(store.session.value!!.receiving)
        }
        val (fourth, store) = device()

        assertEquals(SignInResult.Done(receiving = false, enrolled = false), fourth.signIn(SignInRequest.Dev(who)))
        assertEquals(false, store.session.value!!.receiving)
    }

    @Test
    fun anUnknownTokenIsRenewedWithoutThePersonOnTheSameDevice() = runTest {
        val who = subject()
        val (accounts, store) = device()
        accounts.signIn(SignInRequest.Dev(who))
        val signedIn = store.session.value!!
        store.save(signedIn.copy(token = "not-a-session-token"))
        // The 401 itself, read strictly: a body this app does not model would be UNREADABLE_RESPONSE here (and is never renewed
        // past, ApiResult.unauthenticated), so the renewal below cannot hide it.
        assertEquals(ApiResult.Failure(401, "UNAUTHENTICATED"), apiCall(STRICT) { api.profile(LarmuApi.bearer("not-a-session-token")) })

        val answer = accounts.authorized { apiCall(STRICT) { api.profile(it) } }

        assertTrue(answer is ApiResult.Ok)
        val renewed = store.session.value!!
        assertEquals(signedIn.deviceId, renewed.deviceId)
        assertEquals(signedIn.userId, renewed.userId)
        assertEquals("2", renewed.epoch)
        assertTrue(renewed.receiving) // a renewal leaves receiving as the server has it
    }

    @Test
    fun aSignOutEverywhereEndsThisDevicesSessionWithItsReason() = runTest {
        val who = subject()
        val (phone, phoneStore) = device()
        phone.signIn(SignInRequest.Dev(who))
        val (other, otherStore) = device()
        other.signIn(SignInRequest.Dev(who))

        val revoke = apiCallNoBody(STRICT) { api.revokeSession(LarmuApi.bearer(otherStore.session.value!!.token), UUID.randomUUID().toString(), SessionRevokeRequest("ALL")) }
        assertTrue(revoke is ApiResult.Ok)

        val answer = phone.authorized { apiCall(STRICT) { api.profile(it) } } as ApiResult.Failure
        assertTrue(answer.revoked)
        assertEquals("REMOTE_SIGN_OUT", answer.reason)
        assertNull(phoneStore.session.value)
        assertEquals("REMOTE_SIGN_OUT", phoneStore.ended.value)
    }

    @Test
    fun aNativeSessionIsRenewedBySigningInNotByRefresh() = runTest {
        val (accounts, store) = device()
        accounts.signIn(SignInRequest.Dev(subject()))

        val refresh = apiCall(STRICT) { api.refreshSession(LarmuApi.bearer(store.session.value!!.token), UUID.randomUUID().toString()) } as ApiResult.Failure

        assertEquals(403, refresh.status)
        assertEquals("SESSION_REFRESH_UNSUPPORTED", refresh.code)
    }

    @Test
    fun errorBodiesHaveTheShapeThisAppReads() {
        val registration = DeviceRegistration(
            idToken = "dev:${subject()}", installationId = "android-contract-err", alarmEnabled = true,
            planAlgorithmVersion = 1, schemaVersion = 1,
        )
        val body = ApiJson.app.encodeToString(DeviceRegistration.serializer(), registration).toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(baseUrl!!.trimEnd('/') + "/devices").post(body).build()
        OkHttpClient().newCall(request).execute().use { response ->
            assertEquals(403, response.code)
            val error = ApiJson.strict.decodeFromString(ApiErrorBody.serializer(), response.body.string())
            assertEquals("ENROLLMENT_REQUIRED", error.code)
            assertEquals("error.enrollment_required", error.messageKey)
            assertTrue(!error.requestId.isNullOrEmpty())
        }
    }
}
