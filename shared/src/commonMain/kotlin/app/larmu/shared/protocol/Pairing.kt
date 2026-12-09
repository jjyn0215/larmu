package app.larmu.shared.protocol

import kotlinx.datetime.Instant
import kotlinx.serialization.Serializable

/*
 * M10 QR sign-in (docs/m10-linux-plan.md 5.1, user decisions U12~U16 2026-12-01). A PC asks for a pairing and shows its QR
 * ([PairingLink]) and [PairingCreated.code]; a signed-in Android phone scans it, sees who asks ([PairingPreview]) and approves by
 * picking the PC's code among three ([PairingApprove]); the PC, polling with its own [PairingCreated.pollSecret], completes and
 * gets a DESKTOP device session (`POST /pairings/{id}/complete`, a [DeviceLoginResponse] like `POST /devices`). Two minutes,
 * used once; after that every call is 410 PAIRING_EXPIRED. A browser signs in the same way ([WebPairingCreate], web-qr
 * 2026-12-09): its completion is a web session (cookie), and the phone sees [Platform.WEB] with the browser's name.
 */

/** Where a pairing is. [PENDING] → [SCANNED] → [APPROVED] → [CONSUMED]; [REJECTED] and [EXPIRED] end it without a session. */
@Serializable enum class PairingState { PENDING, SCANNED, APPROVED, REJECTED, CONSUMED, EXPIRED }

/**
 * POST /pairings (no session): the PC's sign-in fields, [DeviceRegistration] without the ID token, the receiving choice (the
 * phone makes it) and push fields (a PC has no FCM). Only [Platform.DESKTOP] (other platforms 400 PAIRING_PLATFORM_UNSUPPORTED).
 */
@Serializable
data class PairingCreate(
    val installationId: String,
    val platform: Platform = Platform.DESKTOP,
    val capabilities: List<String> = emptyList(),
    val engineVersion: String? = null,
    val planAlgorithmVersion: Int,
    val tzdbVersion: String? = null,
    val schemaVersion: Int,
    val appVersion: String? = null,
    val osVersion: String? = null,
    /** G3: the PC's name as the phone shows it (host name by default), 1..40 characters; ignored when it breaks the G3 rule. */
    val displayName: String? = null,
)

/**
 * POST /pairings/web (no session, an allowed Origin like `POST /sessions/web`; web-qr, user decision 2026-12-09): a browser's
 * QR sign-in. [deviceName] is the browser's name for its web device row (“Chrome (Windows)”, the `WebSessionRequest.deviceName`
 * rule: dropped when it breaks G3); the phone shows it. The answer is the same [PairingCreated], and the completion
 * (`POST /pairings/{id}/complete` with an allowed Origin) answers like `POST /sessions/web`: the HttpOnly session cookie and a
 * [WebSessionResponse] — a web session of the FR-029/FR-031 rules, never a device token.
 */
@Serializable
data class WebPairingCreate(val deviceName: String? = null)

/**
 * The PC (or browser) keeps [pollSecret] to itself (never in the QR, never logged, a browser in memory only): it is the
 * `Authorization: Pairing <pollSecret>` of [PairingStatus] polling, completion and cancel. [qrToken] goes into the QR only
 * ([PairingLink.url]). [code] (two digits) is shown large next to the QR; the phone picks it among three.
 */
@Serializable
data class PairingCreated(
    val pairingId: String,
    val qrToken: String,
    val pollSecret: String,
    val code: String,
    @Serializable(UtcInstantSerializer::class) val expiresAt: Instant,
)

/**
 * GET /pairings/{id}?wait=0..25&seen=<state> (PC, pollSecret): answers as soon as the state is not [seen] (default PENDING) or
 * after `wait` seconds with the state as it is. A closed pairing (expired or used) is 410 PAIRING_EXPIRED.
 */
@Serializable
data class PairingStatus(
    val status: PairingState,
    @Serializable(UtcInstantSerializer::class) val expiresAt: Instant,
)

/** POST /pairings/preview (Android session): the token read from the QR. */
@Serializable data class PairingToken(val qrToken: String)

/**
 * What the phone shows before approving: the PC's name and OS, when it asked, whether it asked from the same network as the
 * phone now ([sameNetwork] false → “다른 네트워크에서 요청했어요”; never the address itself) and the three codes to choose from.
 * [pairingId] is for rejecting (`POST /pairings/{id}/cancel` with the phone's session). A browser ([platform] WEB) has its
 * name in [displayName] (“Chrome (Windows)”) and no OS or app version.
 */
@Serializable
data class PairingPreview(
    val pairingId: String,
    val platform: Platform,
    val displayName: String? = null,
    val osVersion: String? = null,
    val appVersion: String? = null,
    @Serializable(UtcInstantSerializer::class) val requestedAt: Instant,
    @Serializable(UtcInstantSerializer::class) val expiresAt: Instant,
    val sameNetwork: Boolean,
    val codeChoices: List<String>,
)

/**
 * POST /pairings/approve (Android session, Idempotency-Key). A wrong [code] ends the pairing at once (422
 * PAIRING_CODE_MISMATCH; the PC shows a new QR). [alarmEnabled] true counts against the plan now (422 DEVICE_LIMIT_EXCEEDED,
 * nothing changes: offer “알람 받지 않고 로그인”, i.e. the same approval with false under a new key).
 * A browser's pairing ([Platform.WEB]) never receives alarms (FR-029): [alarmEnabled] is not read for it (an app that offers
 * the switch for every request still signs the browser in).
 */
@Serializable
data class PairingApprove(val qrToken: String, val code: String, val alarmEnabled: Boolean)

/**
 * The QR payload: `https://larmu.app/pair#<qrToken>`. The token rides in the fragment, so a system camera opening the link
 * (App Links) never sends it to a web server. [tokenOf] reads it back from a scanned text, also from another host (a
 * development server's PC): the token is only ever sent to the API the phone is signed in to.
 */
object PairingLink {
    const val HOST = "larmu.app"
    const val PATH = "/pair"
    private val TOKEN = Regex("[A-Za-z0-9_-]{43}")

    fun url(qrToken: String): String = "https://$HOST$PATH#$qrToken"

    /** The token of a pairing link (`http(s)://<host>/pair#<token>`), or null for anything else. */
    fun tokenOf(text: String): String? {
        val trimmed = text.trim()
        val scheme = when {
            trimmed.startsWith("https://") -> "https://"
            trimmed.startsWith("http://") -> "http://"
            else -> return null
        }
        val rest = trimmed.removePrefix(scheme)
        val hash = rest.indexOf('#').takeIf { it > 0 } ?: return null
        val hostAndPath = rest.substring(0, hash)
        val slash = hostAndPath.indexOf('/').takeIf { it > 0 } ?: return null
        if (hostAndPath.substring(slash) != PATH) return null
        return rest.substring(hash + 1).takeIf { TOKEN.matches(it) }
    }

    /** Shape check of a token (256-bit, base64url without padding). */
    fun isToken(text: String): Boolean = TOKEN.matches(text)
}
