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
import java.util.concurrent.Executors

/**
 * M10 PC에서 로그인's camera (U15): CameraX preview + zxing-core QR decoding on this device — no Google Play services (J2 Pro,
 * Lineage without GMS), no network, frames never leave the analyzer. The camera permission is asked when the scanner first
 * shows and read again on every resume (granted later in the system settings); refused, the screen's [denied] line says the
 * system camera works too (the `https://larmu.app/pair#…` App Link).
 */
class AndroidQrScanPort(context: Context) : QrScanPort {
    override val available: Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    @Composable
    override fun Scanner(modifier: Modifier, onText: (String) -> Unit, denied: @Composable () -> Unit) {
        val context = LocalContext.current
        val owner = LocalLifecycleOwner.current
        fun allowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        var granted by remember { mutableStateOf(allowed()) }
        var asked by rememberSaveable { mutableStateOf(false) }
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> granted = ok; asked = true }
        LaunchedEffect(Unit) { if (!granted && !asked) launcher.launch(Manifest.permission.CAMERA) }
        DisposableEffect(owner) {
            val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) granted = allowed() }
            owner.lifecycle.addObserver(observer)
            onDispose { owner.lifecycle.removeObserver(observer) }
        }
        when {
            granted -> CameraPreview(modifier, onText)
            asked -> denied()
        }
    }

    @Composable
    private fun CameraPreview(modifier: Modifier, onText: (String) -> Unit) {
        val context = LocalContext.current
        val owner = LocalLifecycleOwner.current
        val latest by rememberUpdatedState(onText)
        val view = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
        DisposableEffect(owner) {
            val analyzerThread = Executors.newSingleThreadExecutor()
            val main = Handler(Looper.getMainLooper())
            val decoder = QrDecoder()
            val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build().also {
                it.setAnalyzer(analyzerThread) { image -> image.use { decoder.decode(it) }?.let { text -> main.post { latest(text) } } }
            }
            val future = ProcessCameraProvider.getInstance(context)
            var provider: ProcessCameraProvider? = null
            var disposed = false
            future.addListener({
                if (disposed) return@addListener
                val p = runCatching { future.get() }.getOrNull() ?: return@addListener
                provider = p
                // The back camera, or the only one a device has (some tablets): a QR reads the same either way (zxing reads mirrored codes too).
                val camera = listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA).firstOrNull { runCatching { p.hasCamera(it) }.getOrDefault(false) }
                if (camera != null) runCatching { p.bindToLifecycle(owner, camera, preview, analysis) }
            }, ContextCompat.getMainExecutor(context))
            onDispose {
                disposed = true
                provider?.unbind(preview, analysis)
                analysis.clearAnalyzer()
                analyzerThread.shutdown()
            }
        }
        AndroidView({ view }, modifier)
    }
}

/**
 * QR text from a camera frame's luminance (the Y plane of YUV_420_888): zxing-core only, so it runs (and is tested) on the
 * plain JVM. One instance per analyzer thread.
 */
class QrDecoder {
    private val reader = QRCodeReader()
    private val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.CHARACTER_SET to "UTF-8")

    fun decode(image: ImageProxy): String? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer.duplicate().apply { rewind() }
        // The last row may be shorter than the row stride: pad to a full rectangle.
        val bytes = ByteArray(maxOf(buffer.remaining(), plane.rowStride * image.height))
        buffer.get(bytes, 0, buffer.remaining())
        return decode(bytes, plane.rowStride, image.width, image.height)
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
