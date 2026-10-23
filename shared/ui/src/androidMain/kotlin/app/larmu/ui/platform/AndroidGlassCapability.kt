package app.larmu.ui.platform

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Shader
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.platform.LocalContext
import app.larmu.ui.glass.GlassPolicy

/**
 * Android glass branch (design/final 블러 없음 대체): blur on API 31+ unless the device is low-RAM or battery saver is on,
 * which falls back to the solid glass tokens. Battery saver can change while the app runs, so it is snapshot state
 * refreshed by `ACTION_POWER_SAVE_MODE_CHANGED` between [start] and [stop] (see [rememberAndroidGlassCapability]).
 */
class AndroidGlassCapability(private val context: Context, private val sdkInt: Int = Build.VERSION.SDK_INT) : GlassCapability {
    private val power = context.getSystemService(PowerManager::class.java)
    private val lowRam = context.getSystemService(ActivityManager::class.java)?.isLowRamDevice ?: false
    private var powerSave by mutableStateOf(power?.isPowerSaveMode ?: false)
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { powerSave = power?.isPowerSaveMode ?: false }
    }
    private var registered = false

    override fun blurAvailable(): Boolean = GlassPolicy.blurAvailable(sdkInt, lowRam, powerSave)

    override fun backdropEffect(blurRadiusPx: Float, saturation: Float): RenderEffect? =
        if (sdkInt >= GlassPolicy.MIN_BLUR_SDK && Build.VERSION.SDK_INT >= GlassPolicy.MIN_BLUR_SDK) Api31.backdrop(blurRadiusPx, saturation) else null

    fun start() {
        if (registered) return
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        // A system broadcast: delivered to a not-exported receiver; API 33+ wants the flag stated.
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED) else context.registerReceiver(receiver, filter)
        registered = true
        powerSave = power?.isPowerSaveMode ?: false
    }

    fun stop() {
        if (!registered) return
        context.unregisterReceiver(receiver)
        registered = false
    }

    @RequiresApi(31)
    private object Api31 {
        /** CSS `blur(r) saturate(s)`: blur first, then the saturation matrix (`createChainEffect(outer, inner)`). */
        fun backdrop(radius: Float, saturation: Float): RenderEffect {
            val blur = android.graphics.RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
            if (saturation == 1f) return blur.asComposeRenderEffect()
            val saturate = android.graphics.RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(saturation) }))
            return android.graphics.RenderEffect.createChainEffect(saturate, blur).asComposeRenderEffect()
        }
    }
}

/** The capability for this composition, listening to battery saver while composed. */
@Composable
fun rememberAndroidGlassCapability(): AndroidGlassCapability {
    val context = LocalContext.current.applicationContext
    val capability = remember(context) { AndroidGlassCapability(context) }
    DisposableEffect(capability) {
        capability.start()
        onDispose { capability.stop() }
    }
    return capability
}
