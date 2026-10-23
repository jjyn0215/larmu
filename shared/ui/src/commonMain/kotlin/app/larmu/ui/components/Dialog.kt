package app.larmu.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.Motion

/** A dialog button: [destructive] ones use the danger ink (M3 `error`). */
data class DialogAction(val label: String, val onClick: () -> Unit, val destructive: Boolean = false)

/**
 * M3 dialog for risky confirmations (ANDROID-CONVENTIONS 9, css `.dialog`): optional [icon], start-aligned [title], body,
 * end-aligned text actions ([dismiss] then [confirm]). Opens 260 ms scale .92 → 1, closes 150 ms (reduced motion: fades).
 * System back and the scrim call [onDismissRequest] (scrim only when [dismissOnScrim]); the screen behind is inert,
 * focus starts on the first action and goes back to [returnFocusTo] (the control that opened it) when it closes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LarmuDialog(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    title: String,
    confirm: DialogAction,
    dismiss: DialogAction? = null,
    dismissOnScrim: Boolean = true,
    icon: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    returnFocusTo: FocusRequester? = null,
) {
    ReturnFocusOnClose(visible, returnFocusTo)
    val state = remember { MutableTransitionState(false) }
    state.targetState = visible
    if (!state.currentState && !state.targetState) return
    LocalPlatformPorts.current.back.Handler(enabled = visible, onBack = onDismissRequest)
    Overlay(OverlayLayer.DIALOG, modal = visible) {
        val c = LocalAppColors.current
        val live = LocalLiveColors.current // the border moves with the sky like the glass lines (read while drawing)
        val type = LocalAppTypography.current
        val reduce = LocalReduceMotion.current
        val firstAction = remember { FocusRequester() }
        val fadeMillis = if (reduce) Motion.REDUCED_FADE_MILLIS else Motion.DIALOG_IN_MILLIS
        AnimatedVisibility(state, enter = fadeIn(tween(fadeMillis, easing = Motion.emphasized)), exit = fadeOut(tween(Motion.DIALOG_OUT_MILLIS, easing = Motion.emphasizedAccelerate))) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.fillMaxSize().background(c.scrim).scrimTaps(if (dismissOnScrim) onDismissRequest else null),
                )
                BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
                    val scale = if (reduce) Modifier else Modifier.animateEnterExit(
                        enter = scaleIn(tween(Motion.DIALOG_IN_MILLIS, easing = Motion.emphasized), initialScale = 0.92f, transformOrigin = TransformOrigin.Center),
                        exit = scaleOut(tween(Motion.DIALOG_OUT_MILLIS, easing = Motion.emphasizedAccelerate), targetScale = 0.96f),
                    )
                    val shape = RoundedCornerShape(Dimens.radiusDialog)
                    Column(
                        scale
                            .widthIn(max = minOf(Dimens.dialogMaxWidth, maxWidth - 48.dp))
                            .heightIn(max = maxHeight - 96.dp)
                            .dropShadow(shape, Shadow(radius = 50.dp, color = Color.Black.copy(alpha = 0.35f), offset = DpOffset(0.dp, 24.dp)))
                            .background(c.dialog, shape)
                            .drawBehind { drawOutline(shape.createOutline(size, layoutDirection, this), live.sky.line, style = Stroke(1.dp.toPx())) }
                            .semantics { paneTitle = title }
                            .verticalScroll(rememberScrollState())
                            .padding(24.dp),
                    ) {
                        if (icon != null) Box(Modifier.fillMaxWidth().padding(bottom = 12.dp), contentAlignment = Alignment.Center) { icon() }
                        AppText(title, Modifier.semantics { heading() }.padding(bottom = 12.dp), style = type.dialogTitle)
                        if (text != null) text()
                        FlowRow(
                            Modifier.fillMaxWidth().padding(top = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOfNotNull(dismiss, confirm).forEachIndexed { i, a ->
                                ActionButton(
                                    a.label, a.onClick, if (a.destructive) c.danger else c.accentInk, FontWeight(650),
                                    if (i == 0) Modifier.focusRequester(firstAction) else Modifier,
                                )
                            }
                        }
                    }
                    LaunchedEffect(Unit) { runCatching { firstAction.requestFocus() } }
                }
            }
        }
    }
}

/** Dialog body text (css `.dialog p`). */
@Composable
fun DialogText(text: String) {
    AppText(text, Modifier.padding(bottom = 8.dp), style = LocalAppTypography.current.bodyS, color = LocalLiveColors.current.ink2)
}
