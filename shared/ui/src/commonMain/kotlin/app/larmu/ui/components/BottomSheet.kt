package app.larmu.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.glass.toShadow
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.a11y_closeSheet
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.Motion
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * M3 bottom sheet (ANDROID-CONVENTIONS 6, css `.sheet`): attached to the bottom, top corners 32, sheet glass (blur 30,
 * saturate 150%), content scrolls above the navigation bar. The drag handle is a 48dp button “시트 닫기 · 아래로 끌어도
 * 닫혀요”: tap closes, dragging 96dp or flinging (0.6 px/ms) closes, otherwise it springs back. Enters with
 * spring(0.52, 0.82), leaves in 280 ms; predictive back shrinks it (Y +28dp, scale .94) before closing. Reduced motion
 * fades. [title] names the pane for TalkBack; the screen behind is inert, focus starts on the handle and goes back to
 * [returnFocusTo] when it closes. [insets] lift the content above the keyboard and the navigation bar (edge-to-edge:
 * the window does not shrink for the IME), outside the scrolling area so a focused field scrolls into the visible part.
 * [tall]: the sheet takes the whole height it may and does not scroll its content, which brings its own lazy list (the
 * time zone sheet's full list).
 */
@Composable
fun LarmuBottomSheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    returnFocusTo: FocusRequester? = null,
    insets: WindowInsets = WindowInsets.ime.union(WindowInsets.navigationBars),
    tall: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    ReturnFocusOnClose(visible, returnFocusTo)
    val state = remember { MutableTransitionState(false) }
    state.targetState = visible
    if (!state.currentState && !state.targetState) return
    var drag by remember { mutableFloatStateOf(0f) }
    var back by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val stillVisible by rememberUpdatedState(visible)
    val reduce = LocalReduceMotion.current
    val dismiss = {
        onDismissRequest()
        // If the caller keeps the sheet open, return it to rest instead of leaving it half-dragged.
        scope.launch {
            withFrameNanos { }; withFrameNanos { }
            if (stillVisible) { Animatable(drag).animateTo(0f, Motion.spring(Motion.springs.back)) { drag = value }; back = 0f }
        }
        Unit
    }
    LaunchedEffect(visible) { if (visible) { drag = 0f; back = 0f } }
    LocalPlatformPorts.current.back.PredictiveHandler(
        enabled = visible,
        onProgress = { if (!reduce) back = it.fraction },
        onCancel = { scope.launch { Animatable(back).animateTo(0f, Motion.spring(Motion.springs.back)) { back = value } } },
        onBack = dismiss,
    )
    Overlay(OverlayLayer.SHEET, modal = visible) {
        val c = LocalAppColors.current
        val density = LocalDensity.current
        val closeLabel = stringResource(Res.string.a11y_closeSheet)
        val handleFocus = remember { FocusRequester() }
        AnimatedVisibility(state, enter = EnterTransition.None, exit = ExitTransition.None) {
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier.fillMaxSize()
                        .animateEnterExit(enter = fadeIn(tween(if (reduce) Motion.REDUCED_FADE_MILLIS else SHEET_SCRIM_MILLIS, easing = LinearEasing)),
                            exit = fadeOut(tween(if (reduce) Motion.REDUCED_FADE_MILLIS else SHEET_SCRIM_MILLIS, easing = LinearEasing))) // motion.js: 260 ms linear both ways
                        .background(c.scrim)
                        .scrimTaps(dismiss),
                )
                BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    val top = WindowInsets.statusBars.asPaddingValues(density).calculateTopPadding()
                    val bottom = insets.asPaddingValues(density).calculateBottomPadding()
                    val shape = RoundedCornerShape(topStart = Dimens.radiusSheet, topEnd = Dimens.radiusSheet)
                    val motion = if (reduce) {
                        Modifier.animateEnterExit(enter = fadeIn(tween(Motion.REDUCED_FADE_MILLIS)), exit = fadeOut(tween(Motion.REDUCED_FADE_MILLIS)))
                    } else {
                        Modifier.animateEnterExit(
                            enter = slideInVertically(Motion.spring(Motion.springs.sheet)) { it },
                            exit = slideOutVertically(tween(Motion.SHEET_OUT_MILLIS, easing = Motion.accelerate)) { it },
                        )
                    }
                    Column(
                        modifier
                            .then(motion)
                            .graphicsLayer {
                                translationY = drag + back * 28.dp.toPx()
                                val s = 1f - 0.06f * back
                                scaleX = s; scaleY = s
                                transformOrigin = TransformOrigin(0.5f, 1f)
                            }
                            .fillMaxWidth()
                            .then(if (tall) Modifier.height(maxHeight - top - 24.dp) else Modifier.heightIn(max = maxHeight - top - 24.dp))
                            .glass(Dimens.backdrop.sheet, shape, fill = rememberColor(c.sheet), shadow = c.shadowSheet.toShadow(density.density))
                            .semantics { paneTitle = title },
                    ) {
                        val closeDistance = with(density) { Dimens.sheetCloseDistance.toPx() }
                        val flingVelocity = with(density) { 600.dp.toPx() } // 0.6 px/ms in CSS px
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(Dimens.touch)
                                .focusRequester(handleFocus)
                                .draggable(
                                    rememberDraggableState { delta -> drag = (drag + delta).coerceAtLeast(0f) },
                                    Orientation.Vertical,
                                    onDragStopped = { velocity ->
                                        if (drag > closeDistance || velocity > flingVelocity) dismiss()
                                        else Animatable(drag).animateTo(0f, Motion.spring(Motion.springs.back)) { drag = value }
                                    },
                                )
                                .clickable(role = Role.Button, onClickLabel = closeLabel, onClick = dismiss)
                                .semantics { contentDescription = closeLabel },
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            val live = LocalLiveColors.current
                            Box(
                                Modifier.padding(top = 14.dp).size(Dimens.handleWidth, Dimens.handleHeight).drawBehind {
                                    val ink2 = live.sky.ink2
                                    drawRoundRect(ink2.copy(alpha = ink2.alpha * 0.55f), cornerRadius = CornerRadius(2.dp.toPx()))
                                },
                            )
                        }
                        Column(
                            // [tall]: as high as it may be and not scrolled itself — the content holds its own lazy list.
                            if (tall) Modifier.weight(1f).padding(bottom = bottom).padding(start = 22.dp, end = 22.dp)
                            else Modifier.weight(1f, fill = false).padding(bottom = bottom).verticalScroll(rememberScrollState())
                                .padding(start = 22.dp, end = 22.dp, bottom = 18.dp),
                            content = content,
                        )
                    }
                    // Here, not above: BoxWithConstraints composes during layout, after effects outside it have run.
                    LaunchedEffect(Unit) { runCatching { handleFocus.requestFocus() } }
                }
            }
        }
    }
}

/** css `.sheet h2`: the sheet's visible title (the pane title is [LarmuBottomSheet]'s `title`). */
@Composable
fun SheetTitle(text: String, modifier: Modifier = Modifier) {
    AppText(text, modifier.padding(top = 6.dp, bottom = 8.dp).semantics { heading() }, style = LocalAppTypography.current.titleM)
}

/** css `.sheet p`: body text in ink-2. */
@Composable
fun SheetText(text: String, modifier: Modifier = Modifier) {
    AppText(text, modifier.padding(bottom = 12.dp), style = LocalAppTypography.current.bodyS, color = LocalLiveColors.current.ink2)
}

/** css `.sheet .acts`: the sheet's actions stacked full width, 10dp apart, 18dp below the body. */
@Composable
fun SheetActions(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

private const val SHEET_SCRIM_MILLIS = 260
