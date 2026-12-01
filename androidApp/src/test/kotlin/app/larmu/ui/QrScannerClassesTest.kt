package app.larmu.ui

import androidx.camera.core.Preview
import androidx.camera.view.PreviewView
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * M10 Q2: the scanner's camera classes work without camera-video and full Guava, which the build leaves out of camera-view
 * (PreviewView and Preview link and construct; the video API is not on the classpath). Guava is checked in the APK, not here:
 * Robolectric brings its own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QrScannerClassesTest {
    @Test fun thePreviewWorksWithoutTheVideoApi() {
        val view = PreviewView(ApplicationProvider.getApplicationContext())
        Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
        assertNotNull(view.surfaceProvider)
        assertNull(runCatching { Class.forName("androidx.camera.video.Recorder") }.getOrNull(), "camera-video is not packaged")
    }
}
