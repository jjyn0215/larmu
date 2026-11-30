package app.larmu.ui.platform

import android.content.ContentResolver
import android.graphics.Color
import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.SkyTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException

/**
 * Edge-to-edge (ANDROID-CONVENTIONS 4; forced from targetSdk 35, no opt-out from 36): transparent status and navigation
 * bars on every API so the sky reaches under both, no contrast scrim (3-button navigation included). [lightSky] = the
 * day sky, which needs dark bar icons. Controls take the insets themselves.
 */
fun ComponentActivity.enableLarmuEdgeToEdge(lightSky: Boolean = false) {
    val style = if (lightSky) SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT) else SystemBarStyle.dark(Color.TRANSPARENT)
    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
}

/**
 * Keeps the bar icons readable when the sky changes between light (day) and dark — half-way through the sky's change, when
 * its contrast turns (design: the status bar ink follows `--ink` as the sky moves), not at its start. There the window
 * relayout it takes landed on the first frames of the screen change that turned the sky (the editor of another hour's alarm)
 * and held the card's time where it was while its morph ran out (redroid 2026-11-30: ~280 → ~165 ms held without it).
 * The first one, at start, applies at once.
 */
@Composable
fun SystemBarsFollowSky(activity: ComponentActivity, lightSky: Boolean) {
    val reduce = LocalReduceMotion.current
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(activity, lightSky) {
        if (!first[0]) delay((if (reduce) SkyTokens.REDUCED_MILLIS else SkyTokens.stageChangeMillis(2)) / 2L)
        first[0] = false
        activity.enableLarmuEdgeToEdge(lightSky)
    }
}

/**
 * Predictive back (ANDROID-CONVENTIONS 1, manifest `enableOnBackInvokedCallback`): the gesture's progress reaches the
 * screen through [PredictiveHandler]; plain [Handler] consumes back (editing with changes, ringing).
 */
class AndroidBackPort : BackPort {
    @Composable
    override fun Handler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

    /** The system draws the edge arrow of the back gesture (progress only arrives on 14+, with gesture navigation, where it does). */
    override val drawsBackArrow: Boolean get() = true

    @Composable
    override fun PredictiveHandler(enabled: Boolean, onProgress: (BackProgress) -> Unit, onCancel: () -> Unit, onBack: () -> Unit) {
        val progress by rememberUpdatedState(onProgress)
        val cancel by rememberUpdatedState(onCancel)
        val commit by rememberUpdatedState(onBack)
        PredictiveBackHandler(enabled) { events ->
            try {
                events.collect { e -> progress(BackProgress(e.progress, e.swipeEdge == BackEventCompat.EDGE_LEFT)) }
                commit()
            } catch (e: CancellationException) {
                cancel()
                throw e
            }
        }
    }
}

/**
 * System “remove animations” (animator duration scale 0): the theme's reduced motion on Android. Read again whenever
 * the screen resumes, so changing it in Settings and coming back applies it (P5 review L8).
 */
@Composable
fun rememberSystemReduceMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    var reduce by remember(resolver) { mutableStateOf(animationsRemoved(resolver)) }
    LifecycleResumeEffect(resolver) {
        reduce = animationsRemoved(resolver)
        onPauseOrDispose { }
    }
    return reduce
}

internal fun animationsRemoved(resolver: ContentResolver): Boolean =
    Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
