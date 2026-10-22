package app.larmu.server.push

import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.AndroidConfig
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingException
import com.google.firebase.messaging.Message
import com.google.firebase.messaging.MessagingErrorCode
import app.larmu.shared.protocol.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import kotlin.time.Duration

/** One FCM data message to one device token. The token is a delivery address, never an authenticator (PRD 8). */
class PushMessage(val token: String, val data: Map<String, String>, val priority: Priority, val ttl: Duration, val eventType: String) {
    override fun toString() = "PushMessage(type=$eventType, priority=$priority, keys=${data.size}, token=<redacted>)"
}

sealed interface PushResult {
    data object Sent : PushResult
    data class Retry(val code: String) : PushResult
    /** [tokenInvalid]: the address is dead (UNREGISTERED etc.) and must be removed from the device row. */
    data class Terminal(val code: String, val tokenInvalid: Boolean) : PushResult
}

fun interface PushSender {
    suspend fun send(message: PushMessage): PushResult
}

/** Push disabled: rows end as dead/PUSH_DISABLED; devices still recover via SSE/REST cursor (PRD 6.4 복구). */
object DisabledPushSender : PushSender {
    override suspend fun send(message: PushMessage): PushResult = PushResult.Terminal("PUSH_DISABLED", tokenInvalid = false)
}

/** Local development: logs metadata only (no token, no payload) and reports success. */
object LogPushSender : PushSender {
    private val log = LoggerFactory.getLogger(LogPushSender::class.java)
    override suspend fun send(message: PushMessage): PushResult {
        log.info("push(log-only) {}", message)
        return PushResult.Sent
    }
}

/** Firebase Admin Java SDK → FCM HTTP v1 (PRD 6.2). Android priority HIGH only for current-ringing control (PRD 6.4). */
class FcmPushSender(app: FirebaseApp) : PushSender {
    private val messaging = FirebaseMessaging.getInstance(app)

    override suspend fun send(message: PushMessage): PushResult = withContext(Dispatchers.IO) {
        val android = AndroidConfig.builder()
            .setPriority(if (message.priority == Priority.HIGH) AndroidConfig.Priority.HIGH else AndroidConfig.Priority.NORMAL)
            .setTtl(message.ttl.inWholeMilliseconds.coerceAtLeast(0))
            .build()
        // firebase-admin 9.11 deprecates registration-token targeting in favour of setFid (Firebase installation ID).
        // M3 keeps the token address the Android SDK currently issues; switching the device address to FID is an M4 item.
        @Suppress("DEPRECATION")
        val fcm = Message.builder().setToken(message.token).putAllData(message.data).setAndroidConfig(android).build()
        try {
            messaging.send(fcm)
            PushResult.Sent
        } catch (e: FirebaseMessagingException) {
            when (e.messagingErrorCode) {
                MessagingErrorCode.UNREGISTERED, MessagingErrorCode.SENDER_ID_MISMATCH -> PushResult.Terminal(e.messagingErrorCode.name, tokenInvalid = true)
                MessagingErrorCode.INVALID_ARGUMENT, MessagingErrorCode.THIRD_PARTY_AUTH_ERROR -> PushResult.Terminal(e.messagingErrorCode.name, tokenInvalid = false)
                else -> PushResult.Retry(e.messagingErrorCode?.name ?: "FCM_ERROR")
            }
        } catch (e: java.io.IOException) {
            PushResult.Retry("IO")
        }
    }
}
