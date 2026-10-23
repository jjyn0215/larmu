package app.larmu.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring as springSpec
import androidx.compose.runtime.staticCompositionLocalOf
import app.larmu.ui.contract.LarmuTokens

/** Motion spec (design/final 모션 스펙) for Compose: named springs as `spring(ζ, (2π / response)²)`, M3 easings by name. */
object Motion {
    fun <T> spring(s: LarmuTokens.Spring, visibilityThreshold: T? = null): SpringSpec<T> =
        springSpec(dampingRatio = s.dampingRatio, stiffness = s.stiffness, visibilityThreshold = visibilityThreshold)

    val springs = LarmuTokens.Motion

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
