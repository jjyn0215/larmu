package app.larmu.server.auth

import com.google.auth.oauth2.GoogleCredentials
import com.google.api.client.http.HttpResponseException
import com.google.firebase.ErrorCode
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.AuthErrorCode
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import app.larmu.server.ServerConfig
import app.larmu.server.http.unauthorized
import app.larmu.server.http.unavailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.slf4j.LoggerFactory
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import java.nio.charset.CharacterCodingException
import java.security.GeneralSecurityException
import java.util.Base64
import java.util.Collections
import java.util.IdentityHashMap

/** What the server trusts after verifying a Firebase ID token. The subject is the Firebase UID. */
data class VerifiedIdentity(val subject: String, val email: String?, val authTime: Instant, val signInProvider: String) {
    override fun toString() = "VerifiedIdentity(<redacted>, provider=$signInProvider)"
}

/** Firebase ID token verification seam (PRD 7.2). Development/tests run without Firebase. */
fun interface IdTokenVerifier {
    suspend fun verify(idToken: String): VerifiedIdentity
}

/** Account deletion at the auth provider (PRD 5.3: 탈퇴 시 인증 제공자와 서비스 모두 삭제). */
fun interface AuthAdmin {
    /** true when the provider account is gone (deleted now or already absent). */
    suspend fun deleteUser(subject: String): Boolean
}

object DisabledIdTokenVerifier : IdTokenVerifier {
    override suspend fun verify(idToken: String): VerifiedIdentity = unavailable("AUTH_NOT_CONFIGURED")
}

/**
 * Local-only verifier: `dev:<subject>[:<authTimeEpochSeconds>]`. Never allowed with DEPLOY_ENV=production
 * (ServerConfig), logs a warning at startup. Provider is reported as google.com so the Google-only gate is exercised.
 */
class DevInsecureIdTokenVerifier(private val clock: Clock) : IdTokenVerifier {
    override suspend fun verify(idToken: String): VerifiedIdentity {
        val parts = idToken.split(':')
        if (parts.size !in 2..4 || parts[0] != "dev" || !Regex("[A-Za-z0-9_-]{1,64}").matches(parts[1])) unauthorized("INVALID_ID_TOKEN")
        val authTime = parts.getOrNull(2)?.toLongOrNull()?.let { Instant.fromEpochSeconds(it) } ?: clock.now()
        val provider = parts.getOrNull(3) ?: "google.com"
        return VerifiedIdentity(parts[1], "${parts[1]}@dev.invalid", authTime, provider)
    }
}

object NoopAuthAdmin : AuthAdmin {
    override suspend fun deleteUser(subject: String) = true
}

/** Firebase Admin Java SDK app, created only when a service-account file outside the repository is configured. */
object FirebaseSupport {
    private val log = LoggerFactory.getLogger(FirebaseSupport::class.java)

    fun app(config: ServerConfig): FirebaseApp {
        val json = config.firebaseCredentialsJson ?: run {
            val file = File(requireNotNull(config.firebaseCredentialsFile) { "FIREBASE_CREDENTIALS_FILE missing" })
            require(file.isFile && file.canRead()) { "FIREBASE_CREDENTIALS_FILE is not readable" }
            file.readBytes()
        }
        val options = FirebaseOptions.builder().setCredentials(json.inputStream().use { GoogleCredentials.fromStream(it) })
            .apply { config.firebaseProjectId?.let { setProjectId(it) } }.build()
        log.info("firebase admin initialized project={}", config.firebaseProjectId ?: "<from credentials>")
        return FirebaseApp.getApps().firstOrNull { it.name == "larmu" } ?: FirebaseApp.initializeApp(options, "larmu")
    }
}

class FirebaseIdTokenVerifier(app: FirebaseApp) : IdTokenVerifier {
    private val auth = FirebaseAuth.getInstance(app)

    companion object {
        private val log = LoggerFactory.getLogger(FirebaseIdTokenVerifier::class.java)
        private val jwtPart = Regex("[A-Za-z0-9_-]+")

        /** Only untrusted input syntax/types here; issuer, time and signature decisions remain with the SDK. */
        private fun validateFormat(idToken: String) {
            if (idToken.isEmpty() || idToken.length > 4096) unauthorized("INVALID_ID_TOKEN")
            try {
                val parts = idToken.split('.')
                require(parts.size == 3 && parts.all(jwtPart::matches))
                val decoded = parts.map { Base64.getUrlDecoder().decode(it) }
                val header = Json.parseToJsonElement(decoded[0].decodeToString(throwOnInvalidSequence = true)) as? JsonObject
                val claims = Json.parseToJsonElement(decoded[1].decodeToString(throwOnInvalidSequence = true)) as? JsonObject
                require(header != null && claims != null)
                fun JsonElement?.isText() = this is JsonPrimitive && isString
                for (name in listOf("alg", "kid")) require(name !in header || header[name].isText())
                for (name in listOf("iss", "sub", "email")) require(name !in claims || claims[name].isText())
                val aud = claims["aud"]
                require(aud == null || aud.isText() || (aud is JsonArray && aud.all { it.isText() }))
                // The SDK unboxes exp/iat without null checks; identityOf also requires numeric auth_time.
                for (name in listOf("exp", "iat", "auth_time")) {
                    val value = claims[name] as? JsonPrimitive
                    require(value != null && !value.isString && value.longOrNull != null)
                }
                if ("firebase" in claims) {
                    val firebase = claims["firebase"] as? JsonObject
                    require(firebase != null)
                    for (name in listOf("tenant", "sign_in_provider")) require(name !in firebase || firebase[name].isText())
                }
            } catch (_: IllegalArgumentException) {
                unauthorized("INVALID_ID_TOKEN")
            } catch (_: CharacterCodingException) {
                unauthorized("INVALID_ID_TOKEN")
            }
        }

        /** SDK 9.11.0 can label crypto failures INVALID_ID_TOKEN and remap a 5xx body to USER_NOT_FOUND. */
        private fun tokenErrorCode(e: FirebaseAuthException): String? {
            val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
            var cause: Throwable? = e
            while (cause != null && seen.add(cause)) {
                if (cause is GeneralSecurityException || cause is SocketException || cause is UnknownHostException ||
                    cause is InterruptedIOException || (cause is HttpResponseException && cause.statusCode !in setOf(400, 404))) return null
                cause = cause.cause
            }
            // A successful empty lookup or explicit USER_NOT_FOUND is an account defect, not an outage.
            if (e.authErrorCode == AuthErrorCode.USER_NOT_FOUND && e.errorCode == ErrorCode.NOT_FOUND &&
                e.httpResponse?.statusCode in setOf(200, 400, 404)) return "INVALID_ID_TOKEN"
            if (e.httpResponse != null || e.errorCode != ErrorCode.INVALID_ARGUMENT) return null
            // Only the token parser has a cause on this SDK's explicit token-rejection paths.
            if (e.cause != null && (e.authErrorCode != AuthErrorCode.INVALID_ID_TOKEN ||
                    (e.cause !is IllegalArgumentException && e.cause !is IOException))) return null
            return when (e.authErrorCode) {
                AuthErrorCode.INVALID_ID_TOKEN, AuthErrorCode.TENANT_ID_MISMATCH -> "INVALID_ID_TOKEN"
                AuthErrorCode.EXPIRED_ID_TOKEN -> "ID_TOKEN_EXPIRED"
                AuthErrorCode.REVOKED_ID_TOKEN, AuthErrorCode.USER_DISABLED -> "ID_TOKEN_REVOKED"
                else -> null
            }
        }

        /** Claim mapping of a verified token (pure, testable without Firebase). */
        fun identityOf(uid: String, email: String?, claims: Map<String, Any?>): VerifiedIdentity {
            val authTime = (claims["auth_time"] as? Number)?.toLong() ?: unauthorized("INVALID_ID_TOKEN")
            @Suppress("UNCHECKED_CAST")
            val provider = ((claims["firebase"] as? Map<String, Any?>)?.get("sign_in_provider") as? String) ?: "unknown"
            return VerifiedIdentity(uid, email, Instant.fromEpochSeconds(authTime), provider)
        }
    }

    override suspend fun verify(idToken: String): VerifiedIdentity = withContext(Dispatchers.IO) {
        validateFormat(idToken)
        val token = try {
            // checkRevoked=true: a disabled/revoked Firebase user cannot obtain a new server session.
            auth.verifyIdToken(idToken, true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseAuthException) {
            tokenErrorCode(e)?.let { unauthorized(it) }
            // Never attach the SDK exception: its message/cause/HTTP response may contain credentials or tokens.
            log.warn("firebase id token verification unavailable: {} / {}", e.authErrorCode, e.errorCode)
            unavailable("AUTH_UNAVAILABLE")
        } catch (_: Exception) {
            // Public-key/user-response parsers can throw unchecked exceptions, including IllegalArgumentException.
            // Unknown failures deny authentication with a retryable 503, never an unproven token-invalid 401.
            log.warn("firebase id token verification unavailable: SDK_FAILURE")
            unavailable("AUTH_UNAVAILABLE")
        }
        identityOf(token.uid, token.email, token.claims)
    }
}

class FirebaseAuthAdmin(app: FirebaseApp) : AuthAdmin {
    private val auth = FirebaseAuth.getInstance(app)
    override suspend fun deleteUser(subject: String): Boolean = withContext(Dispatchers.IO) {
        try { auth.deleteUser(subject); true } catch (e: FirebaseAuthException) { e.authErrorCode == AuthErrorCode.USER_NOT_FOUND }
    }
}
