package app.larmu.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.larmu.ui.contract.LarmuTokens
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.glass.toShadow
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.Motion
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume

enum class SnackbarResult { DISMISSED, ACTION }

/** One message on screen; [action] (e.g. 실행 취소) resolves the waiting [LarmuSnackbarState.show] with [SnackbarResult.ACTION]. */
@Stable
class SnackbarMessage internal constructor(val text: String, val action: String?, private val continuation: CancellableContinuation<SnackbarResult>) {
    fun performAction() { if (continuation.isActive) continuation.resume(SnackbarResult.ACTION) }
    fun dismiss() { if (continuation.isActive) continuation.resume(SnackbarResult.DISMISSED) }
}

/** Snackbar queue (ANDROID-CONVENTIONS 8): one at a time, in call order, like M3 SnackbarHostState. */
@Stable
class LarmuSnackbarState {
    var current by mutableStateOf<SnackbarMessage?>(null)
        private set
    private val mutex = Mutex()

    suspend fun show(text: String, action: String? = null): SnackbarResult = mutex.withLock {
        try {
            suspendCancellableCoroutine { cont -> current = SnackbarMessage(text, action, cont) }
        } finally {
            current = null
        }
    }

    companion object {
        /** With an action 5.2 s, without 3.4 s (design/final 스낵바). */
        const val ACTION_MILLIS = 5_200L
        const val PLAIN_MILLIS = 3_400L
    }
}

/**
 * Snackbar host (css `.toast`): start-aligned message and end action above the tab bar ([bottomOffset] above the
 * navigation bar), glass-strong with the snackbar blur. Polite live region (role status). Accessibility services
 * (TalkBack, switch access) get their recommended longer timeout.
 */
@Composable
fun LarmuSnackbarHost(state: LarmuSnackbarState, bottomOffset: Dp = 16.dp) {
    val message = state.current
    val a11y = LocalAccessibilityManager.current
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        val base = if (message.action != null) LarmuSnackbarState.ACTION_MILLIS else LarmuSnackbarState.PLAIN_MILLIS
        delay(a11y?.calculateRecommendedTimeoutMillis(base, containsIcons = false, containsText = true, containsControls = message.action != null) ?: base)
        message.dismiss()
    }
    // Keeps the last message on screen while it fades out (not state: written during composition only).
    val shown = remember { arrayOfNulls<SnackbarMessage>(1) }
    if (message != null) shown[0] = message
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = message != null
    if (!visible.currentState && !visible.targetState) return
    Overlay(OverlayLayer.SNACKBAR, modal = false) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).padding(start = 16.dp, end = 16.dp, bottom = bottomOffset), contentAlignment = Alignment.BottomCenter) {
            val reduce = LocalReduceMotion.current
            val density = LocalDensity.current
            AnimatedVisibility(
                visible,
                enter = if (reduce) fadeIn(tween(Motion.REDUCED_FADE_MILLIS)) else fadeIn(tween(Motion.SNACKBAR_IN_MILLIS, easing = Motion.easeOut)) +
                    slideInVertically(tween(Motion.SNACKBAR_IN_MILLIS, easing = Motion.easeOut)) { with(density) { 10.dp.roundToPx() } },
                exit = fadeOut(tween(Motion.SNACKBAR_OUT_MILLIS)),
            ) {
                shown[0]?.let { SnackbarCard(it) }
            }
        }
    }
}

@Composable
private fun SnackbarCard(message: SnackbarMessage) {
    val c = LocalAppColors.current
    val shape = RoundedCornerShape(Dimens.radiusSnackbar)
    val density = LocalDensity.current.density
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Dimens.touch)
            .glass(Dimens.backdrop.snackbar, shape, fill = rememberColor(c.glassStrong), highlight = null,
                shadow = LarmuTokens.Shadow(10.dp, 30.dp, Color.Black.copy(alpha = 0.25f)).toShadow(density))
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppText(message.text, Modifier.weight(1f).padding(vertical = 4.dp), style = LocalAppTypography.current.bodyS.copy(fontWeight = FontWeight(550), lineHeight = LocalAppTypography.current.bodyStrong.lineHeight))
        message.action?.let { label -> ActionButton(label, message::performAction, c.accentInk, FontWeight.Bold) }
    }
}
