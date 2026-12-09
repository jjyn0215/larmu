package app.larmu.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.datetime.Instant

/**
 * M10 QR sign-in, the phone side (docs/m10-linux-plan.md 5.1, U12~U16): a PC — or a web browser (web-qr) — shows a QR
 * (`https://larmu.app/pair#<token>`) and a two-digit number; this signed-in phone looks the request up ([preview]), the person picks the PC's number among three and
 * approves ([approve]) or declines ([decline]). The PC then signs itself in. Android implements it over the API; [None]
 * elsewhere (a PC or the previews do not approve today, U16).
 */
interface PairingPort {
    suspend fun preview(qrToken: String): PcLookup
    suspend fun approve(qrToken: String, code: String, alarms: Boolean): PcApproval
    /** Fire and forget: the screen closes at once (the request is bound to this account and ends on its own anyway). */
    fun decline(pairingId: String)

    companion object {
        val None: PairingPort = object : PairingPort {
            override suspend fun preview(qrToken: String): PcLookup = PcLookup.Failed
            override suspend fun approve(qrToken: String, code: String, alarms: Boolean): PcApproval = PcApproval.Failed
            override fun decline(pairingId: String) = Unit
        }
    }
}

/**
 * Who asks: the PC's name (null: it gave none) and OS, when it asked, until when, whether it asked from another network than
 * this phone's now (never the address), and the three numbers to choose from. [browser]: a web browser asks (web-qr), [name]
 * is then the browser's (“Chrome (Windows)”), it has no OS line and never receives alarms.
 */
data class PcRequest(
    val pairingId: String,
    val name: String?,
    val os: String?,
    val requestedAt: Instant,
    val expiresAt: Instant,
    val otherNetwork: Boolean,
    val codes: List<String>,
    val browser: Boolean = false,
)

sealed interface PcLookup {
    data class Found(val request: PcRequest) : PcLookup
    /** Not a sign-in QR this server knows. */
    data object NotFound : PcLookup
    /** Its two minutes passed, or it was used, declined or cancelled. */
    data object Expired : PcLookup
    /** Another account scanned it first. */
    data object InUse : PcLookup
    data object SignedOut : PcLookup
    data object NeedsConnection : PcLookup
    data object Failed : PcLookup
}

sealed interface PcApproval {
    data object Done : PcApproval
    /** Receiving on would pass the plan's alarm devices: nothing changed, the same approval without alarms may follow. */
    data object LimitReached : PcApproval
    /** The number picked is not the PC's: the request is over, the PC shows a new QR. */
    data object CodeMismatch : PcApproval
    data object Expired : PcApproval
    data object InUse : PcApproval
    data object NeedsConnection : PcApproval
    data object Failed : PcApproval
}

/** Camera QR scanning, decoded on the device (Android: CameraX + zxing, no Google Play services); none elsewhere. */
interface QrScanPort {
    /** This device has a camera to scan with. */
    val available: Boolean

    /**
     * The camera preview in [modifier], asking for the camera permission when it first shows; [onText] gets each QR text it
     * reads (the screen decides what it is). Without the permission (denied, or no camera) it shows [denied] instead.
     */
    @Composable
    fun Scanner(modifier: Modifier, onText: (String) -> Unit, denied: @Composable () -> Unit)

    companion object {
        val None: QrScanPort = object : QrScanPort {
            override val available = false

            @Composable
            override fun Scanner(modifier: Modifier, onText: (String) -> Unit, denied: @Composable () -> Unit) = denied()
        }
    }
}
