package app.larmu.ui

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import app.larmu.ui.platform.AndroidGlassCapability
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P5 blur branch on Android: API 31+ blurs; API 29–30, low-RAM and battery saver draw the solid glass tokens. */
@RunWith(RobolectricTestRunner::class)
class AndroidGlassCapabilityTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test @Config(sdk = [29]) fun api29HasNoBlurAndNoEffect() {
        val glass = AndroidGlassCapability(context)
        assertFalse(glass.blurAvailable())
        assertNull(glass.backdropEffect(37f, 1.4f))
    }

    @Test @Config(sdk = [30]) fun api30HasNoBlur() {
        assertFalse(AndroidGlassCapability(context).blurAvailable())
    }

    @Test @Config(sdk = [31]) fun api31BlursWithARenderEffect() {
        val glass = AndroidGlassCapability(context)
        assertTrue(glass.blurAvailable())
        assertNotNull(glass.backdropEffect(37f, 1.4f)) // blur → saturate chain
        assertNotNull(glass.backdropEffect(37f, 1f)) // blur only
    }

    @Test @Config(sdk = [31]) fun lowRamDeviceUsesSolidGlass() {
        shadowOf(context.getSystemService(ActivityManager::class.java)).setIsLowRamDevice(true)
        assertFalse(AndroidGlassCapability(context).blurAvailable())
    }

    @Test @Config(sdk = [31]) fun batterySaverSwitchesGlassWhileRunning() {
        val power = shadowOf(context.getSystemService(PowerManager::class.java))
        power.setIsPowerSaveMode(true)
        val glass = AndroidGlassCapability(context)
        assertFalse(glass.blurAvailable(), "battery saver at start")
        glass.start()
        power.setIsPowerSaveMode(false)
        context.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(glass.blurAvailable(), "battery saver turned off")
        power.setIsPowerSaveMode(true)
        context.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(glass.blurAvailable(), "battery saver turned on again")
        glass.stop()
    }

    @Test @Config(sdk = [35]) fun api35ReceiverRegistersWithTheNotExportedFlag() {
        val glass = AndroidGlassCapability(context)
        glass.start()
        glass.start() // idempotent
        assertTrue(glass.blurAvailable())
        glass.stop()
        glass.stop()
    }
}
