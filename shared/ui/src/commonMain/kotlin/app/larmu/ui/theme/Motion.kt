package app.larmu.ui.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring as springSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.staticCompositionLocalOf
import app.larmu.ui.contract.LarmuTokens

/** Motion spec (design/final 모션 스펙) for Compose: named springs as `spring(ζ, (2π / response)²)`, M3 easings by name. */
object Motion {
    fun <T> spring(s: LarmuTokens.Spring, visibilityThreshold: T? = null): SpringSpec<T> =
        springSpec(dampingRatio = s.dampingRatio, stiffness = s.stiffness, visibilityThreshold = visibilityThreshold)

    val springs = LarmuTokens.Motion

    /** `--ease` (.2,0,0,1), M3 emphasized: ripple spread, previous screen settling, both screens moving in a screen change. */
    val ease = LarmuTokens.Motion.ease

    /** `--ease-out` (.16,1,.3,1): snackbar in, sun rise. */
    val easeOut = LarmuTokens.Motion.easeOut

    /** M3 emphasized decelerate (.05,.7,.1,1): dialog open, the new screen fading in. */
    val emphasized = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** M3 emphasized accelerate (.3,0,.8,.15): dialog close, predictive back commit. */
    val emphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** Standard accelerate (.4,0,1,1): sheet close, the old screen fading out. */
    val accelerate = CubicBezierEasing(0.4f, 0f, 1f, 1f)

    /** Apply status arc (.2,.8,.2,1). */
    val status = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

    const val DIALOG_IN_MILLIS = 260
    const val DIALOG_OUT_MILLIS = 150
    const val SHEET_OUT_MILLIS = 280
    const val SNACKBAR_IN_MILLIS = 300
    const val SNACKBAR_OUT_MILLIS = 150

    /** Reduced motion: sheets and dialogs only fade (140–160 ms); every screen change is a crossfade of this length. */
    const val REDUCED_FADE_MILLIS = 150

    /**
     * Every screen change — push, pop, tab — is this one (2026-12-01 사용자 결정, M3 shared axis X), applied in one place
     * (`LarmuNavHost`): both screens move [SCREEN_SHIFT_DP] along X over [SCREEN_MILLIS] on [ease] — the new one from +24 dp
     * (−24 going back or to a tab on the left), the old one to the other side —, the old one fades out in the first
     * [SCREEN_OUT_MILLIS] ([accelerate]) and the new one in over the rest ([emphasized]). A screen comes in as one piece: none
     * of its parts moves or appears on its own. Reduced motion: a [REDUCED_FADE_MILLIS] crossfade, nothing moves.
     */
    const val SCREEN_MILLIS = 300
    const val SCREEN_OUT_MILLIS = 90
    const val SCREEN_SHIFT_DP = 24

    /** The new screen's fade ([SCREEN_MILLIS]); also what belongs to it outside the host (the tab bar, the FAB). */
    fun screenFadeIn(reduce: Boolean): EnterTransition =
        if (reduce) fadeIn(tween(REDUCED_FADE_MILLIS, easing = LinearEasing))
        else fadeIn(tween(SCREEN_MILLIS - SCREEN_OUT_MILLIS, delayMillis = SCREEN_OUT_MILLIS, easing = emphasized))

    /** The old screen's fade ([SCREEN_OUT_MILLIS]); also what belongs to it outside the host. */
    fun screenFadeOut(reduce: Boolean): ExitTransition =
        if (reduce) fadeOut(tween(REDUCED_FADE_MILLIS, easing = LinearEasing))
        else fadeOut(tween(SCREEN_OUT_MILLIS, easing = accelerate))
}

/** Reduced motion (system “remove animations” or the app setting): no movement, short fades, ripple as state layer only. */
val LocalReduceMotion = staticCompositionLocalOf { false }
