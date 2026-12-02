package app.larmu.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.larmu.ui.platform.QrScanPort
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * M10 PC에서 로그인's camera (U15): CameraX preview + zxing-core QR decoding on this device — no Google Play services (J2 Pro,
 * Lineage without GMS), no network, frames never leave the analyzer. The camera permission is asked when the scanner first
 * shows and read again on every resume (granted, or taken back, in the system settings); refused or taken back — or a camera
 * that cannot be opened — the screen's [denied] line says the system camera works too (the `https://larmu.app/pair#…` App
 * Link). A frame decoded while the scanner leaves is dropped: nothing reaches [onText] after it is gone (Q2 review 1).
 */
class AndroidQrScanPort(context: Context) : QrScanPort {
    override val available: Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    @Composable
    override fun Scanner(modifier: Modifier, onText: (String) -> Unit, denied: @Composable () -> Unit) {
        val context = LocalContext.current
        val owner = LocalLifecycleOwner.current
        fun allowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        var state by rememberSaveable(stateSaver = ScannerState.SAVER) { mutableStateOf(ScannerState.start(allowed())) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> state = state.answered(ok) }
        LaunchedEffect(Unit) { if (state.shouldAsk) launcher.launch(Manifest.permission.CAMERA) }
        DisposableEffect(owner) {
            val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) state = state.resumed(allowed()) }
            owner.lifecycle.addObserver(observer)
            onDispose { owner.lifecycle.removeObserver(observer) }
        }
        when (state.show) {
            ScannerState.Show.CAMERA -> CameraPreview(modifier, onText, onFailed = { state = state.failed() })
            ScannerState.Show.DENIED -> denied()
            ScannerState.Show.WAITING -> Unit // the system's permission dialog is up
        }
    }

    @Composable
    private fun CameraPreview(modifier: Modifier, onText: (String) -> Unit, onFailed: () -> Unit) {
        val context = LocalContext.current
        val owner = LocalLifecycleOwner.current
        val latest by rememberUpdatedState(onText)
        val failed by rememberUpdatedState(onFailed)
        val view = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
        DisposableEffect(owner) {
            val disposed = AtomicBoolean(false)
            val analyzerThread = Executors.newSingleThreadExecutor()
            val main = Handler(Looper.getMainLooper())
            val decoder = QrDecoder()
            val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build().also {
                it.setAnalyzer(analyzerThread) { image ->
                    val text = image.use { frame -> if (disposed.get()) null else decoder.decode(frame) }
                    // Checked again on the main thread: the scanner may have left between the decode and this post.
                    if (text != null) main.post { if (!disposed.get()) latest(text) }
                }
            }
            val future = ProcessCameraProvider.getInstance(context)
            var provider: ProcessCameraProvider? = null
            future.addListener({
                if (disposed.get()) return@addListener
                val p = runCatching { future.get() }.getOrNull() ?: return@addListener failed()
                provider = p
                // The back camera, or the only one a device has (some tablets): a QR reads the same either way (zxing reads mirrored codes too).
                val camera = listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA).firstOrNull { runCatching { p.hasCamera(it) }.getOrDefault(false) }
                    ?: return@addListener failed()
                if (runCatching { p.bindToLifecycle(owner, camera, preview, analysis) }.isFailure) failed()
            }, ContextCompat.getMainExecutor(context))
            onDispose {
                disposed.set(true)
                main.removeCallbacksAndMessages(null)
                provider?.unbind(preview, analysis)
                analysis.clearAnalyzer()
                analyzerThread.shutdown()
            }
        }
        AndroidView({ view }, modifier)
    }
}

/**
 * What the scanner shows, from the camera permission and the camera itself: kept across recreation ([rememberSaveable]),
 * changed by the permission answer, by every resume (granted or taken back in the system settings) and by a camera that cannot
 * be opened. Pure, so the rules are tested without a camera (Q2 review 3).
 */
data class ScannerState(val granted: Boolean, val asked: Boolean, val broken: Boolean = false) {
    enum class Show { CAMERA, DENIED, WAITING }

    val show: Show get() = when {
        broken -> Show.DENIED
        granted -> Show.CAMERA
        asked -> Show.DENIED
        else -> Show.WAITING
    }

    /** Ask once, when it is not granted and was never answered here. */
    val shouldAsk: Boolean get() = !granted && !asked

    fun answered(ok: Boolean) = copy(granted = ok, asked = true)

    /** Taken back while away counts as refused (no empty screen); granted in the settings shows the camera. */
    fun resumed(now: Boolean) = copy(granted = now, asked = asked || (granted && !now))

    fun failed() = copy(broken = true)

    companion object {
        fun start(granted: Boolean) = ScannerState(granted, asked = false)

        /** Across recreation: the permission state. A camera that failed is tried again on a new screen. */
        val SAVER: Saver<ScannerState, Any> = listSaver(save = { listOf(it.granted, it.asked) }, restore = { ScannerState(it[0], it[1]) })
    }
}

/**
 * QR text from a camera frame's luminance (the Y plane of YUV_420_888): zxing-core only, so it runs (and is tested) on the
 * plain JVM. One instance per analyzer thread.
 */
class QrDecoder {
    private val reader = QRCodeReader()
    private val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.CHARACTER_SET to "UTF-8")
    /** One frame's bytes, reused from frame to frame (grown when a frame needs more): no allocation per frame (Q2 review 4). */
    private var frame = ByteArray(0)
    internal var allocations = 0
        private set

    fun decode(image: ImageProxy): String? {
        val plane = image.planes.firstOrNull() ?: return null
        return decode(plane.buffer, plane.rowStride, image.width, image.height)
    }

    /** The Y plane as the camera hands it over; the last row may be shorter than the row stride (padded here to a full rectangle). */
    fun decode(plane: ByteBuffer, rowStride: Int, width: Int, height: Int): String? {
        val buffer = plane.duplicate().apply { rewind() }
        val need = maxOf(buffer.remaining(), rowStride * height)
        if (frame.size < need) { frame = ByteArray(need); allocations++ }
        buffer.get(frame, 0, buffer.remaining())
        return decode(frame, rowStride, width, height)
    }

    /** [luma]: one byte per pixel, rows [rowStride] apart; null when no QR code is read (or the frame is not that shape). */
    fun decode(luma: ByteArray, rowStride: Int, width: Int, height: Int): String? = try {
        // zxing copies whole rows of rowStride bytes: a short buffer would throw past its end.
        require(width in 1..rowStride && height > 0 && luma.size >= rowStride * height)
        reader.decode(BinaryBitmap(HybridBinarizer(PlanarYUVLuminanceSource(luma, rowStride, height, 0, 0, width, height, false))), hints).text
    } catch (_: ReaderException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } finally {
        reader.reset()
    }
}
