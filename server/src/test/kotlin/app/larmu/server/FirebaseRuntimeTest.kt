package app.larmu.server

import com.google.api.client.http.HttpTransport
import com.google.api.client.http.LowLevelHttpRequest
import com.google.api.client.http.LowLevelHttpResponse
import com.google.api.client.testing.http.MockHttpTransport
import com.google.api.client.testing.http.MockLowLevelHttpRequest
import com.google.api.client.testing.http.MockLowLevelHttpResponse
import com.google.auth.oauth2.AccessToken
import com.google.auth.oauth2.GoogleCredentials
import com.google.firebase.ErrorCode
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.AuthErrorCode
import com.google.firebase.auth.FirebaseAuthException
import app.larmu.server.auth.FirebaseAuthAdmin
import app.larmu.server.auth.FirebaseIdTokenVerifier
import app.larmu.server.auth.FirebaseSupport
import app.larmu.server.http.ApiException
import app.larmu.server.push.FcmPushSender
import app.larmu.server.push.PushMessage
import app.larmu.server.push.PushResult
import app.larmu.shared.protocol.Priority
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.security.KeyPair
import java.security.KeyStore
import java.security.NoSuchAlgorithmException
import java.security.PrivateKey
import java.security.Signature
import java.util.Base64
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds

/**
 * Regression for the 2026-10-18 oracle-test3 switch: the Firebase-mode server died at startup with
 * NoClassDefFoundError (google-http-client-jackson2 only arrived through the excluded Firestore/Storage clients).
 * Runs the real Firebase Admin wiring on the server classpath with a throwaway service account generated here
 * (never a real key). No real network: either the path ends before any call or the app gets a canned in-memory transport.
 */
class FirebaseRuntimeTest {
    private val projectId = "letsalarm-test"
    private val keyPair get() = signingMaterial.first

    companion object {
        // JDK keytool supplies a throwaway X.509 certificate without new dependencies or internal JDK APIs.
        // Generated once per test JVM; neither the key, password nor token is printed or kept in the repository.
        private val signingMaterial: Pair<KeyPair, String> by lazy {
            val dir = kotlin.io.path.createTempDirectory("firebase-signing").toFile()
            try {
                val password = UUID.randomUUID().toString()
                val store = File(dir, "test.p12")
                val process = ProcessBuilder(File(System.getProperty("java.home"), "bin/keytool").absolutePath,
                    "-genkeypair", "-alias", "test", "-keyalg", "RSA", "-keysize", "2048", "-sigalg", "SHA256withRSA",
                    "-dname", "CN=Firebase test", "-validity", "1", "-storetype", "PKCS12", "-keystore", store.absolutePath,
                    "-storepass", password, "-keypass", password).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                if (!process.waitFor(30, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    fail("test certificate generation timed out")
                }
                check(process.exitValue() == 0) { "test certificate generation failed" }
                val ks = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, password.toCharArray()) } }
                val cert = ks.getCertificate("test")
                val pem = "-----BEGIN CERTIFICATE-----\n" +
                    Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(cert.encoded) + "\n-----END CERTIFICATE-----\n"
                KeyPair(cert.publicKey, ks.getKey("test", password.toCharArray()) as PrivateKey) to pem
            } finally { dir.deleteRecursively() }
        }
    }

    @AfterTest fun deleteApps() = FirebaseApp.getApps().forEach { it.delete() }

    /** Answers every request with [status]/[body]; `status = null` simulates a network failure (connection refused). */
    private class CannedTransport(private val status: Int?, private val body: String = "{}") : MockHttpTransport() {
        val requests = AtomicInteger()
        override fun buildRequest(method: String, url: String): LowLevelHttpRequest {
            requests.incrementAndGet()
            return object : MockLowLevelHttpRequest(url) {
                override fun execute(): LowLevelHttpResponse {
                    if (status == null) throw java.net.ConnectException("connection refused (test)")
                    return MockLowLevelHttpResponse().setStatusCode(status).setContentType("application/json").setContent(body)
                }
            }
        }
    }

    /** Separate certificate and accounts:lookup endpoints. Any unexpected request fails instead of using the network. */
    private class AuthTransport(
        val keys: () -> LowLevelHttpResponse,
        val user: () -> LowLevelHttpResponse = { error("unexpected user lookup") },
    ) : MockHttpTransport() {
        val calls = mutableListOf<String>()
        override fun buildRequest(method: String, url: String): LowLevelHttpRequest {
            val stage = when {
                method == "GET" && url == "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com" -> "keys"
                method == "POST" && url == "https://identitytoolkit.googleapis.com/v1/projects/letsalarm-test/accounts:lookup" -> "user"
                else -> error("unexpected auth HTTP endpoint")
            }
            return object : MockLowLevelHttpRequest(url) {
                override fun execute(): LowLevelHttpResponse {
                    calls += stage
                    if (stage == "user") assertEquals("""{"localId":["forged-subject"]}""", contentAsString)
                    return if (stage == "keys") keys() else user()
                }
            }
        }
    }

    private fun response(status: Int = 200, body: String): LowLevelHttpResponse =
        MockLowLevelHttpResponse().setStatusCode(status).setContentType("application/json").setContent(body)

    private fun keysResponse() = response(body = buildJsonObject { put("attacker-kid", signingMaterial.second) }.toString())
    private fun userResponse(disabled: Boolean = false, validSince: Long = 0) = response(body =
        """{"users":[{"localId":"forged-subject","disabled":$disabled,"validSince":"$validSince"}]}""")

    private suspend fun expectFailure(verifier: FirebaseIdTokenVerifier, token: String, status: HttpStatusCode, code: String) {
        val e = assertFailsWith<ApiException> { verifier.verify(token) }
        assertEquals(status to code, e.status to e.code)
        assertNull(e.cause, "upstream exceptions must not escape")
        assertTrue(e.suppressed.isEmpty())
        assertEquals(code, e.message)
    }

    private fun appWith(transport: HttpTransport, name: String): FirebaseApp = FirebaseApp.initializeApp(
        FirebaseOptions.builder().setProjectId(projectId).setHttpTransport(transport)
            .setCredentials(GoogleCredentials.create(AccessToken("test-access-token", Date(System.currentTimeMillis() + 3_600_000)))).build(), name)

    private fun serviceAccountJson(): String {
        val label = "PRIVATE KEY"
        val pem = "-----BEGIN $label-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(keyPair.private.encoded) + "\n-----END $label-----\n"
        return buildJsonObject {
            put("type", "service_account"); put("project_id", projectId); put("private_key_id", "test-key-id"); put("private_key", pem)
            put("client_email", "firebase-adminsdk-test@$projectId.iam.gserviceaccount.invalid"); put("client_id", "0")
            put("token_uri", "https://oauth2.invalid/token")
        }.toString()
    }

    private fun firebaseConfig(b64: String? = null, file: String? = null) = ServerConfig("127.0.0.1", 0, "jdbc:postgresql://unused/none", "u", "p",
        deployEnv = "production", authVerifier = AuthVerifierMode.FIREBASE, pushMode = PushMode.FCM,
        firebaseCredentialsB64 = b64, firebaseCredentialsFile = file, firebaseProjectId = projectId, masterKey = ByteArray(32) { 7 })

    private fun firebase(): FirebaseApp = FirebaseSupport.app(firebaseConfig(b64 = Base64.getEncoder().encodeToString(serviceAccountJson().toByteArray())))

    private fun b64u(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** A token in Firebase ID token shape, signed by a key Google never issued (or HMAC for the alg-confusion case). */
    private fun idToken(aud: String = projectId, expOffsetSeconds: Long = 3000, alg: String = "RS256", kid: String? = "attacker-kid",
                        editClaims: MutableMap<String, JsonElement>.() -> Unit = {}): String {
        val now = System.currentTimeMillis() / 1000
        val header = buildJsonObject { put("alg", alg); put("typ", "JWT"); if (kid != null) put("kid", kid) }
        val claims = JsonObject(buildJsonObject {
            put("iss", "https://securetoken.google.com/$aud"); put("aud", aud); put("sub", "forged-subject")
            put("iat", now - 7200); put("auth_time", now - 7200); put("exp", now + expOffsetSeconds)
            put("email", "test@example.invalid")
            put("firebase", buildJsonObject { put("sign_in_provider", "google.com") })
        }.toMutableMap().apply(editClaims))
        val input = b64u(header.toString().toByteArray()) + "." + b64u(claims.toString().toByteArray())
        val sig = if (alg == "HS256") Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(ByteArray(32) { 1 }, "HmacSHA256")) }.doFinal(input.toByteArray())
        else Signature.getInstance("SHA256withRSA").apply { initSign(keyPair.private); update(input.toByteArray()) }.sign()
        return input + "." + b64u(sig)
    }

    @Test fun firebaseModeInitializesFromServiceAccountB64AndFile() {
        val app = firebase()
        assertEquals(projectId, app.options.projectId)
        FirebaseIdTokenVerifier(app); FirebaseAuthAdmin(app); FcmPushSender(app)
        app.delete()

        val dir = kotlin.io.path.createTempDirectory("firebase-sa").toFile()
        try {
            val file = File(dir, "sa.json").apply { writeText(serviceAccountJson()) }
            assertEquals(projectId, FirebaseSupport.app(firebaseConfig(file = file.absolutePath)).options.projectId)
        } finally { dir.deleteRecursively() }
    }

    @Test fun failedIdTokenVerificationIs401WithoutNetwork() = runBlocking {
        val transport = AuthTransport(keys = { error("invalid token must not fetch keys") })
        val verifier = FirebaseIdTokenVerifier(appWith(transport, "invalid-input"))
        val cases = listOf(
            "" to "INVALID_ID_TOKEN",
            "x".repeat(4097) to "INVALID_ID_TOKEN",
            "not-a-jwt" to "INVALID_ID_TOKEN",
            idToken(expOffsetSeconds = -3600) to "ID_TOKEN_EXPIRED", // right project: fails on exp, before the signature/key fetch
            idToken(aud = "some-other-project") to "INVALID_ID_TOKEN",
            idToken(alg = "HS256") to "INVALID_ID_TOKEN", // algorithm confusion
            idToken(kid = null) to "INVALID_ID_TOKEN",
        )
        for ((token, code) in cases) expectFailure(verifier, token, HttpStatusCode.Unauthorized, code)
        assertTrue(transport.calls.isEmpty())
    }

    /** A claim our format check does not inspect still fails inside the real SDK token parser (IdToken.Payload `nbf` is a Long). */
    @Test fun sdkTokenParseFailureOnUncheckedClaimIs401WithoutNetwork() = runBlocking {
        val transport = AuthTransport(keys = { error("SDK parse failure must not fetch keys") })
        expectFailure(FirebaseIdTokenVerifier(appWith(transport, "sdk-parse")), idToken(editClaims = { put("nbf", JsonPrimitive("x")) }),
            HttpStatusCode.Unauthorized, "INVALID_ID_TOKEN")
        assertTrue(transport.calls.isEmpty())
    }

    @Test fun malformedClaimsAre401BeforeAnyHttpCall() = runBlocking {
        val transport = AuthTransport(keys = { error("invalid claims must not fetch keys") })
        val verifier = FirebaseIdTokenVerifier(appWith(transport, "invalid-claims"))
        val edits: List<MutableMap<String, JsonElement>.() -> Unit> = listOf(
            { put("iss", JsonPrimitive("https://wrong.invalid")) },
            { remove("sub") }, { put("sub", JsonPrimitive("")) },
            { put("sub", JsonPrimitive("x".repeat(129))) },
            { put("iat", JsonPrimitive(System.currentTimeMillis() / 1000 + 3600)) },
            { remove("iat") }, { remove("exp") },
            { put("iat", JsonPrimitive("not-a-number")) }, { remove("auth_time") },
            { put("auth_time", JsonPrimitive("not-a-number")) }, { put("firebase", JsonPrimitive("invalid")) },
            { put("aud", JsonPrimitive(123)) }, { put("email", JsonPrimitive(123)) },
        )
        for (edit in edits) expectFailure(verifier, idToken(editClaims = edit), HttpStatusCode.Unauthorized, "INVALID_ID_TOKEN")
        // Syntactically JWT-shaped, but malformed JSON in header/payload.
        for (token in listOf("e30.e30.AA", "W10.e30.AA", "ew.e30.AA", "e30.ew.AA", "_w.e30.AA", "e30.e30.!"))
            expectFailure(verifier, token, HttpStatusCode.Unauthorized, "INVALID_ID_TOKEN")
        assertTrue(transport.calls.isEmpty())
    }

    private fun keyFailure(reply: () -> LowLevelHttpResponse) = runBlocking {
        val transport = AuthTransport(keys = reply)
        expectFailure(FirebaseIdTokenVerifier(appWith(transport, "key-failure")), idToken(), HttpStatusCode.ServiceUnavailable, "AUTH_UNAVAILABLE")
        assertEquals(listOf("keys"), transport.calls)
    }

    @Test fun publicKeyArrayIs503() = keyFailure { response(body = "[]") }
    @Test fun publicKeyMalformedJsonIs503() = keyFailure { response(body = "{\"test\":") }
    @Test fun publicKeyInvalidCertificateIs503() = keyFailure { response(body = """{"test":"not-a-certificate"}""") }
    @Test fun publicKeyTimeoutIs503() = keyFailure { throw SocketTimeoutException("upstream-secret-marker") }

    @Test fun cryptoRuntimeFailureWithInvalidTokenCodeIs503() = keyFailure {
        // FirebaseTokenVerifierImpl.isSignatureValid uses INVALID_ID_TOKEN even for crypto runtime failures.
        throw FirebaseAuthException(ErrorCode.UNKNOWN, "upstream-secret-marker",
            IllegalStateException("wrapped", NoSuchAlgorithmException("test-provider")), null, AuthErrorCode.INVALID_ID_TOKEN)
    }

    @Test fun cryptoCauseOverridesMisleadingInvalidArgumentCode() = keyFailure {
        throw FirebaseAuthException(ErrorCode.INVALID_ARGUMENT, "upstream-secret-marker",
            IllegalArgumentException("wrapped", NoSuchAlgorithmException("test-provider")), null, AuthErrorCode.INVALID_ID_TOKEN)
    }

    @Test fun unexpectedAuthErrorCodeIs503() = keyFailure {
        throw FirebaseAuthException(ErrorCode.NOT_FOUND, "upstream-secret-marker", null, null, AuthErrorCode.CONFIGURATION_NOT_FOUND)
    }

    @Test fun unknownSdkExceptionIs503() = keyFailure { throw IllegalStateException("upstream-secret-marker") }

    @Test fun cancellationIsNotConvertedToAnAuthFailure() = runBlocking {
        val cancellation = CancellationException("test cancellation")
        val transport = AuthTransport(keys = { throw cancellation })
        val verifier = FirebaseIdTokenVerifier(appWith(transport, "cancelled"))
        // Coroutine stack-trace recovery may copy the exception across Dispatchers.IO.
        val propagated = assertFailsWith<CancellationException> { verifier.verify(idToken()) }
        assertEquals(cancellation.message, propagated.message)
        assertEquals(listOf("keys"), transport.calls)
    }

    @Test fun tenantMismatchFromSdkIs401() = runBlocking {
        // No tenant is configured in this app; inject the SDK's otherwise unreachable rejection shape.
        val transport = AuthTransport(keys = {
            throw FirebaseAuthException(ErrorCode.INVALID_ARGUMENT, "upstream-secret-marker", null, null, AuthErrorCode.TENANT_ID_MISMATCH)
        })
        expectFailure(FirebaseIdTokenVerifier(appWith(transport, "tenant-mismatch")), idToken(), HttpStatusCode.Unauthorized, "INVALID_ID_TOKEN")
    }

    @Test fun signedTokenAndActiveUserSucceed() = runBlocking {
        val transport = AuthTransport(::keysResponse, { userResponse() })
        val token = idToken()
        val identity = FirebaseIdTokenVerifier(appWith(transport, "signed-success")).verify(token)
        assertEquals("forged-subject", identity.subject)
        assertEquals("test@example.invalid", identity.email)
        assertEquals("google.com", identity.signInProvider)
        val claims = kotlinx.serialization.json.Json.parseToJsonElement(String(Base64.getUrlDecoder().decode(token.split('.')[1]))).jsonObject
        assertEquals(claims["auth_time"].toString().toLong(), identity.authTime.epochSeconds)
        assertEquals(listOf("keys", "user"), transport.calls)
    }

    private fun userFailure(status: HttpStatusCode, code: String, reply: () -> LowLevelHttpResponse) = runBlocking {
        val transport = AuthTransport(::keysResponse, reply)
        expectFailure(FirebaseIdTokenVerifier(appWith(transport, "user-failure")), idToken(), status, code)
        assertEquals("keys", transport.calls.first())
        assertTrue(transport.calls.drop(1).isNotEmpty())
        assertTrue(transport.calls.drop(1).all { it == "user" })
    }

    @Test fun revokedUserIs401AfterSignatureVerification() = userFailure(HttpStatusCode.Unauthorized, "ID_TOKEN_REVOKED") {
        userResponse(validSince = System.currentTimeMillis() / 1000)
    }
    @Test fun disabledUserIs401AfterSignatureVerification() = userFailure(HttpStatusCode.Unauthorized, "ID_TOKEN_REVOKED") { userResponse(disabled = true) }
    @Test fun deletedUserIs401AfterSignatureVerification() = userFailure(HttpStatusCode.Unauthorized, "INVALID_ID_TOKEN") { response(body = """{"users":[]}""") }
    @Test fun explicitUserNotFoundIs401() = userFailure(HttpStatusCode.Unauthorized, "INVALID_ID_TOKEN") {
        response(400, """{"error":{"message":"USER_NOT_FOUND"}}""")
    }
    @Test fun userNotFoundWith404Is401() = userFailure(HttpStatusCode.Unauthorized, "INVALID_ID_TOKEN") {
        response(404, """{"error":{"message":"USER_NOT_FOUND"}}""")
    }
    @Test fun userLookup5xxIs503() = userFailure(HttpStatusCode.ServiceUnavailable, "AUTH_UNAVAILABLE") { response(500, "{}") }
    @Test fun userLookupPermissionFailureIs503() = userFailure(HttpStatusCode.ServiceUnavailable, "AUTH_UNAVAILABLE") {
        response(403, """{"error":{"message":"PERMISSION_DENIED"}}""")
    }
    @Test fun userLookupRateLimitIs503() = userFailure(HttpStatusCode.ServiceUnavailable, "AUTH_UNAVAILABLE") { response(429, "{}") }
    @Test fun userLookupNetworkFailureIs503() = userFailure(HttpStatusCode.ServiceUnavailable, "AUTH_UNAVAILABLE") { throw ConnectException("upstream-secret-marker") }
    @Test fun userLookupTimeoutIs503() = userFailure(HttpStatusCode.ServiceUnavailable, "AUTH_UNAVAILABLE") { throw SocketTimeoutException("upstream-secret-marker") }
    @Test fun userLookupMalformedResponseIs503() = userFailure(HttpStatusCode.ServiceUnavailable, "AUTH_UNAVAILABLE") { response(body = "[]") }
    @Test fun userLookupUnknownErrorCodeIs503() = userFailure(HttpStatusCode.ServiceUnavailable, "AUTH_UNAVAILABLE") {
        response(400, """{"error":{"message":"CONFIGURATION_NOT_FOUND"}}""")
    }
    @Test fun userLookup5xxOverridesMisleadingUserNotFoundCode() = userFailure(HttpStatusCode.ServiceUnavailable, "AUTH_UNAVAILABLE") {
        response(500, """{"error":{"message":"USER_NOT_FOUND"}}""")
    }

    @Test fun forgedSignatureIs401AndDoesNotLookUpUser() = runBlocking {
        val transport = AuthTransport(::keysResponse)
        val token = idToken()
        val signature = Base64.getUrlDecoder().decode(token.substringAfterLast('.')).apply { this[0] = (this[0].toInt() xor 1).toByte() }
        val forged = token.substringBeforeLast('.') + "." + b64u(signature)
        expectFailure(FirebaseIdTokenVerifier(appWith(transport, "forged-signature")), forged, HttpStatusCode.Unauthorized, "INVALID_ID_TOKEN")
        assertEquals(listOf("keys"), transport.calls)
    }

    /** RS256 signature with the wrong length (JDK SignatureException → SDK "invalid signature"): 401 after the key fetch, no user lookup. */
    @Test fun truncatedSignatureIs401AfterKeyFetchWithoutUserLookup() = runBlocking {
        val transport = AuthTransport(::keysResponse)
        val token = idToken()
        val truncated = token.substringBeforeLast('.') + "." + b64u(Base64.getUrlDecoder().decode(token.substringAfterLast('.')).copyOf(128))
        expectFailure(FirebaseIdTokenVerifier(appWith(transport, "truncated-signature")), truncated, HttpStatusCode.Unauthorized, "INVALID_ID_TOKEN")
        assertEquals(listOf("keys"), transport.calls)
    }

    /** Login routes answer 401 from the real verifier instead of 503 AUTH_NOT_CONFIGURED (disabled mode). */
    @Test fun loginRoutesReturn401WithFirebaseVerifier() = TestEnv(verifier = FirebaseIdTokenVerifier(appWith(
        AuthTransport(keys = { error("invalid login token must not fetch keys") }), "route-invalid-input"))).use { env ->
        env.http {
            call(HttpMethod.Post, "/devices", """{"idToken":"not-a-jwt","installationId":"install-firebase-1","platform":"ANDROID","alarmEnabled":true,
                "planAlgorithmVersion":1,"schemaVersion":1}""").expect(HttpStatusCode.Unauthorized, "INVALID_ID_TOKEN")
            call(HttpMethod.Post, "/account/enroll", """{"idToken":"${idToken(expOffsetSeconds = -3600)}","age16Confirmed":true,"agePolicyVersion":"2026-10",
                "termsVersion":"1","privacyVersion":"1","displayName":"X","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}""")
                .expect(HttpStatusCode.Unauthorized, "ID_TOKEN_EXPIRED")
            call(HttpMethod.Post, "/sessions/web", """{"idToken":"${idToken(aud = "some-other-project")}"}""", origin = WEB_ORIGIN)
                .expect(HttpStatusCode.Unauthorized, "INVALID_ID_TOKEN")
        }
    }

    /** FCM v1 request/response (JSON factory, error parsing) on the runtime classpath, against a canned transport. */
    @Test fun fcmSendPathRunsOnRuntimeClasspath() = runBlocking {
        fun sender(status: Int, body: String) = FcmPushSender(appWith(CannedTransport(status, body), "fcm-$status"))
        val message = PushMessage("device-token", mapOf("kind" to "TEST"), Priority.HIGH, 30.seconds, "TEST")
        assertEquals(PushResult.Sent, sender(200, """{"name":"projects/$projectId/messages/1"}""").send(message))
        val unregistered = """{"error":{"code":404,"message":"Requested entity was not found.","status":"NOT_FOUND",
            "details":[{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"UNREGISTERED"}]}}"""
        assertEquals(PushResult.Terminal("UNREGISTERED", tokenInvalid = true), sender(404, unregistered).send(message))
    }

    /**
     * Google public-key fetch failure is a temporary infrastructure error, not a bad token: 503 AUTH_UNAVAILABLE (PRD 7.2
     * "503 일시 장애", retryable) without internal detail. Token errors stay 401 and never reach the network.
     */
    @Test fun publicKeyFetchFailureIs503WhileTokenErrorsStay401() = runBlocking {
        for ((name, transport) in listOf("keys-http-500" to CannedTransport(500), "keys-unreachable" to CannedTransport(null))) {
            val verifier = FirebaseIdTokenVerifier(appWith(transport, name))
            for ((token, code) in listOf("not-a-jwt" to "INVALID_ID_TOKEN", idToken(expOffsetSeconds = -3600) to "ID_TOKEN_EXPIRED",
                    idToken(aud = "some-other-project") to "INVALID_ID_TOKEN", idToken(alg = "HS256") to "INVALID_ID_TOKEN")) {
                val e = assertFailsWith<ApiException> { verifier.verify(token) }
                assertEquals(HttpStatusCode.Unauthorized to code, e.status to e.code, "$name: $code")
            }
            assertEquals(0, transport.requests.get(), "$name: token errors must not fetch keys")
            val e = assertFailsWith<ApiException> { verifier.verify(idToken()) } // well-formed, unexpired: needs the keys
            assertEquals(HttpStatusCode.ServiceUnavailable to "AUTH_UNAVAILABLE", e.status to e.code, name)
            assertTrue(transport.requests.get() > 0, "$name: key fetch attempted")
        }
        // Keys fetched, but none matches the forged signature: still a bad token.
        val keys = CannedTransport(200, "{}")
        val e = assertFailsWith<ApiException> { FirebaseIdTokenVerifier(appWith(keys, "keys-ok")).verify(idToken()) }
        assertEquals(HttpStatusCode.Unauthorized to "INVALID_ID_TOKEN", e.status to e.code)
        assertEquals(1, keys.requests.get())
    }

    @Test fun loginRouteAnswers503WhenKeysAreUnreachable() =
        TestEnv(verifier = FirebaseIdTokenVerifier(appWith(CannedTransport(null), "route-keys-down"))).use { env ->
            env.http {
                val r = call(HttpMethod.Post, "/devices", """{"idToken":"${idToken()}","installationId":"install-firebase-2","platform":"ANDROID",
                    "alarmEnabled":true,"planAlgorithmVersion":1,"schemaVersion":1}""").expect(HttpStatusCode.ServiceUnavailable, "AUTH_UNAVAILABLE")
                assertEquals(setOf("code", "messageKey", "requestId"), r.json.keys, r.body)
                assertFalse(listOf("certificate", "Exception", "refused", "googleapis").any { it in r.body }, r.body)
            }
        }

    @Test fun loginRoutesHideKeyParsingAndUserLookupFailures() {
        val failures = listOf(
            AuthTransport(keys = { response(body = "[]") }),
            AuthTransport(::keysResponse, { throw ConnectException("upstream-secret-marker") }),
            AuthTransport(keys = { throw IllegalStateException("upstream-secret-marker") }),
        )
        for ((index, transport) in failures.withIndex()) {
            TestEnv(verifier = FirebaseIdTokenVerifier(appWith(transport, "route-failure-$index"))).use { env ->
                env.http {
                    val token = idToken()
                    val requests = listOf(
                        "/devices" to """{"idToken":"$token","installationId":"install-failure","platform":"ANDROID",
                            "alarmEnabled":true,"planAlgorithmVersion":1,"schemaVersion":1}""",
                        "/account/enroll" to """{"idToken":"$token","age16Confirmed":true,"agePolicyVersion":"2026-10",
                            "termsVersion":"1","privacyVersion":"1","displayName":"X","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}""",
                        "/sessions/web" to """{"idToken":"$token"}""",
                    )
                    for ((path, body) in requests) {
                        val r = call(HttpMethod.Post, path, body, origin = WEB_ORIGIN).expect(HttpStatusCode.ServiceUnavailable, "AUTH_UNAVAILABLE")
                        assertEquals(setOf("code", "messageKey", "requestId"), r.json.keys)
                        assertEquals("error.auth_unavailable", r.str("messageKey"))
                        assertFalse(listOf(token, "upstream-secret-marker", "Exception", "googleapis").any { it in r.body })
                        assertTrue(r.headers["Set-Cookie"].isNullOrEmpty(), "failure must not issue a session")
                    }
                }
            }
        }
    }

    /**
     * Account deletion (PRD 5.3) on the runtime classpath: identitytoolkit accounts:delete via the Admin SDK user manager.
     * gax (com.google.api.gax.paging.Page) is absent on purpose; only the unused list* pagination APIs reference it.
     */
    @Test fun accountDeletionPathRunsOnRuntimeClasspath() = runBlocking {
        fun admin(status: Int, body: String) = FirebaseAuthAdmin(appWith(CannedTransport(status, body), "delete-$status"))
        assertTrue(admin(200, """{"kind":"identitytoolkit#DeleteAccountResponse"}""").deleteUser("uid-1"))
        assertTrue(admin(400, """{"error":{"code":400,"message":"USER_NOT_FOUND"}}""").deleteUser("uid-1"), "already gone counts as deleted")
        assertFalse(admin(403, """{"error":{"code":403,"message":"PERMISSION_DENIED"}}""").deleteUser("uid-1"))
    }
}
