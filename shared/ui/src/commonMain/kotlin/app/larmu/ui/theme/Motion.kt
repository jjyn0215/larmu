package app.larmu.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring as springSpec
import androidx.compose.runtime.staticCompositionLocalOf
import app.larmu.ui.contract.LarmuTokens
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Motion spec (design/final 모션 스펙) for Compose: named springs as `spring(ζ, (2π / response)²)`, M3 easings by name. */
object Motion {
    fun <T> spring(s: LarmuTokens.Spring, visibilityThreshold: T? = null): SpringSpec<T> =
        springSpec(dampingRatio = s.dampingRatio, stiffness = s.stiffness, visibilityThreshold = visibilityThreshold)

    val springs = LarmuTokens.Motion

    /**
     * A named spring as a time curve, exactly like motion.js `spring()` turns it into CSS `linear()`: the damped
     * oscillator's closed form, lasting until it stays within ±0.2% for 24 samples of 1/240 s. Use it where the design
     * delays a spring (screen entering 60–70 ms after the old one leaves) — Compose's spring() has no delay.
     */
    fun springEasing(s: LarmuTokens.Spring): Easing {
        val millis = springMillis(s)
        return Easing { x -> if (x >= 1f) 1f else springCurve(s, x * millis / 1000f) }
    }

    /** Settled length of [s] in ms (motion.js: nav 621, sheet 671, shared 392). */
    fun springMillis(s: LarmuTokens.Spring): Int {
        val dt = 1.0 / 240
        var calm = 0
        var t = 0.0
        while (t < 2.5) {
            if (abs(1 - springCurve(s, t.toFloat())) < 0.002f) { if (++calm > 24) return ((t - 24 * dt) * 1000).roundToInt() } else calm = 0
            t += dt
        }
        return 2500
    }

    private fun springCurve(s: LarmuTokens.Spring, t: Float): Float {
        val w0 = 2 * PI / s.response
        val z = min(s.dampingRatio.toDouble(), 1.0)
        val v = if (z < 1) {
            val wd = w0 * sqrt(1 - z * z)
            1 - exp(-z * w0 * t) * (cos(wd * t) + (z * w0 / wd) * sin(wd * t))
        } else 1 - exp(-w0 * t) * (1 + w0 * t)
        return v.toFloat()
    }

    /** `--ease` (.2,0,0,1): ripple spread, previous screen settling. */
    val ease = LarmuTokens.Motion.ease

    /** `--ease-out` (.16,1,.3,1): snackbar in, sun rise. */
    val easeOut = LarmuTokens.Motion.easeOut

    /** M3 emphasized decelerate (.05,.7,.1,1): dialog open. */
    val emphasized = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** M3 emphasized accelerate (.3,0,.8,.15): dialog close, predictive back commit. */
    val emphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** Standard accelerate (.4,0,1,1): sheet close, screen exit. */
    val accelerate = CubicBezierEasing(0.4f, 0f, 1f, 1f)

    /** Apply status arc (.2,.8,.2,1). */
    val status = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

    const val DIALOG_IN_MILLIS = 260
    const val DIALOG_OUT_MILLIS = 150
    const val SHEET_OUT_MILLIS = 280
    const val SNACKBAR_IN_MILLIS = 300
    const val SNACKBAR_OUT_MILLIS = 150

    /** Reduced motion: sheets and dialogs only fade (140–160 ms). */
    const val REDUCED_FADE_MILLIS = 150
}

/** Reduced motion (system “remove animations” or the app setting): no movement, short fades, ripple as state layer only. */
val LocalReduceMotion = staticCompositionLocalOf { false }
