package app.larmu.server

import app.larmu.shared.domain.OwnershipSuccession
import java.io.File
import java.util.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

enum class AuthVerifierMode { FIREBASE, DEV_INSECURE, DISABLED }
enum class PushMode { FCM, LOG, DISABLED }

/**
 * Process configuration from the environment. Secrets come from files outside the repository or env injected by
 * Compose; they are never rendered by [toString].
 */
class ServerConfig(
    val host: String,
    val port: Int,
    val jdbcUrl: String,
    val dbUser: String,
    val dbPassword: String,
    val deployEnv: String = "dev",
    val authVerifier: AuthVerifierMode = AuthVerifierMode.DISABLED,
    val pushMode: PushMode = PushMode.DISABLED,
    /** Firebase Admin service-account JSON, e.g. ~/.config/letsalarm/firebase-admin-letsalarm-dev.json (mode 600). */
    val firebaseCredentialsFile: String? = null,
    /** Same JSON as base64 for containers (env file mode 600 on the host; the image user cannot read a 600 bind mount). */
    firebaseCredentialsB64: String? = null,
    val firebaseProjectId: String? = null,
    masterKey: ByteArray,
    val webOrigins: Set<String> = emptySet(),
    val webCookieSecure: Boolean = true,
    val revocationJournalDir: String? = null,
    val workerEnabled: Boolean = true,
    val pollInterval: Duration = 20.seconds,
    val maxSseConnections: Int = 200,
    /** M10 QR sign-in: long-polls waiting at a time across the server (separate from SSE); past it a poll answers at once. */
    val maxPairingWaits: Int = 100,
    val dbPoolSize: Int = 16,
    /** D1 "장기 미접속" for automatic ownership succession (SUCCESSION_INACTIVE_DAYS, default 30). */
    val successionInactiveAfter: Duration = OwnershipSuccession.INACTIVE_AFTER,
) {
    val keys = Keys(masterKey)
    val firebaseCredentialsJson: ByteArray? = firebaseCredentialsB64?.let { Base64.getDecoder().decode(it.trim()) }
    val isProduction: Boolean get() = deployEnv == "production"

    init {
        require(pollInterval in 1.seconds..30.seconds) { "poll interval must be ≤30s (PRD 6.2 10~30초)" }
        require(successionInactiveAfter.isPositive()) { "succession inactivity must be positive" }
        if (isProduction) require(authVerifier != AuthVerifierMode.DEV_INSECURE) { "dev-insecure auth is not allowed in production" }
        if (authVerifier == AuthVerifierMode.FIREBASE || pushMode == PushMode.FCM) {
            require(!firebaseCredentialsFile.isNullOrBlank() || firebaseCredentialsJson != null) {
                "FIREBASE_CREDENTIALS_FILE or FIREBASE_CREDENTIALS_B64 is required for firebase auth/FCM"
            }
        }
    }

    override fun toString() = "ServerConfig(host=$host, port=$port, env=$deployEnv, auth=$authVerifier, push=$pushMode, database=<redacted>, keys=<redacted>)"

    companion object {
        fun fromEnvironment(env: Map<String, String> = System.getenv()): ServerConfig {
            fun opt(name: String) = env[name]?.takeIf { it.isNotBlank() }
            fun required(name: String) = requireNotNull(opt(name)) { "$name is required" }
            val deployEnv = opt("DEPLOY_ENV") ?: "dev"
            val master = opt("APP_MASTER_KEY_FILE")?.let { decodeKey(File(it).readText().trim()) }
                ?: opt("APP_MASTER_KEY")?.let { decodeKey(it) }
                ?: run {
                    require(deployEnv != "production") { "APP_MASTER_KEY_FILE is required in production" }
                    System.err.println("WARN APP_MASTER_KEY not set: using an ephemeral key (sessions/invites reset on restart)")
                    Crypto.randomBytes(32)
                }
            return ServerConfig(
                host = opt("SERVER_HOST") ?: "127.0.0.1",
                port = (opt("SERVER_PORT") ?: "8080").toInt(),
                jdbcUrl = required("JDBC_URL"), dbUser = required("DB_USER"), dbPassword = required("DB_PASSWORD"),
                deployEnv = deployEnv,
                authVerifier = AuthVerifierMode.valueOf((opt("AUTH_VERIFIER") ?: "disabled").uppercase().replace('-', '_')),
                pushMode = PushMode.valueOf((opt("PUSH_SENDER") ?: "disabled").uppercase()),
                firebaseCredentialsFile = opt("FIREBASE_CREDENTIALS_FILE"),
                firebaseCredentialsB64 = opt("FIREBASE_CREDENTIALS_B64"),
                firebaseProjectId = opt("FIREBASE_PROJECT_ID"),
                masterKey = master,
                webOrigins = opt("WEB_ORIGINS")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty(),
                webCookieSecure = (opt("WEB_COOKIE_SECURE") ?: "true").toBoolean(),
                revocationJournalDir = opt("REVOCATION_JOURNAL_DIR"),
                workerEnabled = (opt("WORKER_ENABLED") ?: "true").toBoolean(),
                pollInterval = (opt("WORKER_POLL_SECONDS") ?: "20").toInt().seconds,
                successionInactiveAfter = opt("SUCCESSION_INACTIVE_DAYS")?.toInt()?.days ?: OwnershipSuccession.INACTIVE_AFTER,
            )
        }

        private fun decodeKey(text: String): ByteArray =
            Base64.getDecoder().decode(text).also { require(it.size >= 32) { "master key must be ≥32 bytes (base64)" } }
    }
}

/** Purpose-bound subkeys derived from one master key (HMAC-SHA256(master, label)); rotating the master rotates all. */
class Keys(master: ByteArray) {
    val invite: ByteArray = Crypto.hmac(master, "invite-code-v1")
    val pushToken: ByteArray = Crypto.hmac(master, "push-token-aes-v1")
    val pushTokenIndex: ByteArray = Crypto.hmac(master, "push-token-index-v1")
    val audit: ByteArray = Crypto.hmac(master, "audit-ref-v1")
    val csrf: ByteArray = Crypto.hmac(master, "csrf-v1")
    val receipt: ByteArray = Crypto.hmac(master, "receipt-aes-v1")
    /** M10 QR sign-in: lookup HMAC of pairing QR tokens (like [invite]). */
    val pairing: ByteArray = Crypto.hmac(master, "pairing-token-v1")
    /** U14: AES-GCM of a refreshed session's answer, kept 2 minutes on the old session row for a lost-answer replay. */
    val sessionReplay: ByteArray = Crypto.hmac(master, "session-refresh-replay-v1")
    /** Devices cleanup (V11): HMAC of userId:install key, so the stored value links nothing across accounts. */
    val installKey: ByteArray = Crypto.hmac(master, "install-key-v1")
    override fun toString() = "Keys(<redacted>)"
}
