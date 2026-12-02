package app.larmu.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.larmu.ui.platform.HapticKind
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.LocalReduceMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * A picker wheel (2026-12-02: the editor's time is turned on wheels, nothing is typed): swipe it up or down and it follows the
 * finger, keeps turning after a flick and settles on a row; a tap on a row above or below turns to it. [cyclic] wheels go
 * round. The middle row is the value, larger and bolder; the rows around it fade. Each row the wheel passes is reported as a
 * signed step ([onStep]: +1 = the next row, which comes from below), so the caller decides what a step means (an hour past
 * 11 turns 오전 into 오후). [index] (0 until [count]) is where it rests; a change from elsewhere turns it there the short way.
 * TalkBack: an adjustable slider named [label] reading [spoken], the value said (swipe up/down or the volume keys step it); keyboard ↑/↓ and
 * a mouse wheel step it too. [style] is the middle row's; rows are tall enough for it at any font size, at least 48dp, five
 * shown (three from 150% font); wheels side by side pass one [rowHeight] so their rows line up.
 */
@Composable
fun Wheel(
    count: Int,
    index: Int,
    onStep: (Int) -> Unit,
    text: (Int) -> String,
    spoken: String,
    label: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    cyclic: Boolean = true,
    width: Dp = 72.dp,
    rowHeight: Dp? = null,
) {
    val density = LocalDensity.current
    val reduce = LocalReduceMotion.current
    val haptics = LocalPlatformPorts.current.haptics
    val live = LocalLiveColors.current
    val c = LocalAppColors.current
    val rows = if (density.fontScale >= 1.5f) 3 else 5
    val rowDp = rowHeight ?: wheelRowHeight(style)
    val rowPx = with(density) { rowDp.toPx() }
    val scope = rememberCoroutineScope()
    val pos = remember { Animatable(index.toFloat()) } // rows, not wrapped: a cyclic wheel keeps counting
    val step by rememberUpdatedState(onStep)
    val current by rememberUpdatedState(index)
    // The finger or its fling is turning it: it reports, nothing from elsewhere moves it. Only the newest gesture (by its
    // number) may end that — a fling cut short by a new touch must not clear it under the new drag.
    var busy by remember { mutableStateOf(false) }
    val gestures = remember { IntArray(1) }
    val settling = remember { arrayOfNulls<Job>(1) }
    // The unwrapped row the caller's value stands for: set when it is told a step or turned to a value from elsewhere, so a
    // drag that starts mid-way through either still reports steps from what the caller holds.
    var reported by remember { mutableStateOf(index) }
    var focused by remember { mutableStateOf(false) }
    fun wrap(i: Int) = if (cyclic) ((i % count) + count) % count else i.coerceIn(0, count - 1)
    fun bounded(p: Float) = if (cyclic) p else p.coerceIn(0f, (count - 1).toFloat())
    /** Reports each row the hand or a fling has carried the wheel across (with a tick). */
    fun report() {
        val row = pos.value.roundToInt()
        if (row != reported) {
            haptics.perform(HapticKind.TICK)
            step(row - reported)
            reported = row
        }
    }
    suspend fun follow(p: Float) {
        pos.snapTo(bounded(p))
        report()
    }
    /** After the finger: on with the flick (at most 24 rows; not with reduced motion), settling on a row. */
    suspend fun settle(velocityRows: Float) {
        val projected = if (reduce) pos.value else exponentialDecay<Float>(frictionMultiplier = 2.2f).calculateTargetValue(pos.value, velocityRows)
        val target = bounded(projected.coerceIn(pos.value - 24f, pos.value + 24f).roundToInt().toFloat())
        if (reduce) pos.snapTo(target) else pos.animateTo(target, spring(stiffness = 260f, dampingRatio = 0.9f), initialVelocity = velocityRows) { report() }
        report()
    }
    /** To [i] the short way round (or onto its row), not reported back. */
    suspend fun syncTo(i: Int) {
        val at = pos.value.roundToInt()
        val delta = if (cyclic) ((i - wrap(at)) % count + count + count / 2) % count - count / 2 else i - at
        reported = at + delta
        if (pos.value == reported.toFloat()) return
        if (reduce) pos.snapTo(reported.toFloat()) else pos.animateTo(reported.toFloat(), spring(stiffness = 400f, dampingRatio = 0.9f))
    }
    /** Ends gesture [gen] if no newer one has begun; the value from elsewhere is caught up with then (below). */
    fun release(gen: Int) { if (gestures[0] == gen) busy = false }
    // From elsewhere (the other wheels, TalkBack, keys, restore), and once a gesture ends (a step the caller did not take).
    LaunchedEffect(index, busy) { if (!busy) syncTo(index) }
    fun userStep(n: Int) {
        if (n == 0 || (!cyclic && wrap(current + n) == current)) return
        haptics.perform(HapticKind.TICK)
        step(n)
    }
    val base by remember { derivedStateOf { floor(pos.value).toInt() } }
    val middle by remember { derivedStateOf { pos.value.roundToInt() } }
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .width(width)
            .height(rowDp * rows)
            .then(if (focused) Modifier.border(2.dp, c.accent, shape) else Modifier)
            .clipToBounds()
            .onFocusChanged { focused = it.isFocused }
            .focusable() // outside the cleared semantics, so TalkBack and tests can still focus it
            .clearAndSetSemantics {
                contentDescription = label
                stateDescription = spoken
                progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..(count - 1).toFloat(), steps = (count - 2).coerceAtLeast(0))
                setProgress { v ->
                    val d = v - current
                    userStep(if (abs(d) < 1f) sign(d).toInt() else d.roundToInt())
                    true
                }
            }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionDown -> { userStep(1); true }
                    Key.DirectionUp -> { userStep(-1); true }
                    else -> false
                }
            }
            .pointerInput(count, cyclic, rowPx, reduce) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        if (e.type == PointerEventType.Scroll) {
                            val dy = e.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                            if (dy != 0f) { userStep(sign(dy).toInt()); e.changes.forEach { it.consume() } }
                        }
                    }
                }
            }
            .pointerInput(count, cyclic, rowPx, reduce) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val gen = ++gestures[0]
                    busy = true
                    // A touch on a wheel still turning from a flick stops it there (and picks nothing by itself).
                    val flung = settling[0]?.isActive == true
                    settling[0]?.cancel()
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var over = 0f
                    val slop = awaitVerticalTouchSlopOrCancellation(down.id) { change, overSlop -> change.consume(); over = overSlop }
                    if (slop == null) {
                        // A tap is a finger lifted where it went down; a cancelled touch or a sideways swipe is not.
                        val up = currentEvent.changes.firstOrNull { it.id == down.id }
                        val tap = up != null && up.changedToUp() && (up.position - down.position).getDistance() < viewConfiguration.touchSlop
                        when {
                            flung -> settling[0] = scope.launch { try { settle(0f) } finally { release(gen) } }
                            tap -> {
                                release(gen)
                                userStep(((down.position.y - size.height / 2f) / rowPx).roundToInt()) // the row under it comes to the middle
                            }
                            else -> release(gen) // back to the caller's value if a turn from elsewhere was cut short
                        }
                        return@awaitEachGesture
                    }
                    var p = bounded(pos.value - over / rowPx) // the move past the slop counts, as a draggable's does
                    tracker.addPosition(slop.uptimeMillis, slop.position)
                    run { val at = p; scope.launch { follow(at) } }
                    verticalDrag(slop.id) { change ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        p = bounded(p - change.positionChange().y / rowPx)
                        val at = p
                        scope.launch { follow(at) }
                        change.consume()
                    }
                    val velocityRows = -tracker.calculateVelocity().y / rowPx
                    settling[0] = scope.launch { try { settle(velocityRows) } finally { release(gen) } }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val half = rows / 2 + 1
        for (k in -half..half) {
            val row = base + k
            if (!cyclic && row !in 0 until count) continue
            val selected = row == middle
            BasicText(
                text(wrap(row)),
                // Rows are drawing only; the middle one carries a test tag (never read out) so tests see what is shown.
                Modifier.width(width).clearAndSetSemantics { if (selected) testTag = WHEEL_ROW + label + "=" + text(wrap(row)) }.graphicsLayer {
                    val d = row - pos.value
                    translationY = d * rowPx
                    val away = abs(d).coerceAtMost(half.toFloat())
                    alpha = (1f - away * 0.38f).coerceIn(0f, 1f)
                    val s = 1f - (away * 0.12f).coerceAtMost(0.3f)
                    scaleX = s; scaleY = s
                },
                style = style.copy(
                    fontWeight = if (selected) FontWeight(650) else FontWeight(400),
                    color = if (selected) live.sky.ink else live.sky.ink2,
                    textAlign = TextAlign.Center,
                ),
                maxLines = 1,
            )
        }
    }
}

/** Test tag prefix of the row shown in the middle: `wheelRow:<label>=<text>`. */
const val WHEEL_ROW = "wheelRow:"

/** A row tall enough for [style]'s text at this font size, at least 48dp. */
@Composable
fun wheelRowHeight(style: TextStyle): Dp = with(LocalDensity.current) { (style.fontSize.toPx() * 1.45f).toDp() }.coerceAtLeast(48.dp)
