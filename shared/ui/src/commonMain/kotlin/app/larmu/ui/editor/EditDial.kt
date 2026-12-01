package app.larmu.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import app.larmu.ui.components.ClockDial
import app.larmu.ui.components.ClockFace
import app.larmu.ui.components.SunMarks
import app.larmu.ui.platform.HapticKind
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_edit_dialEarlier
import app.larmu.ui.resources.app_edit_dialHalf
import app.larmu.ui.resources.app_edit_dialLater
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.Motion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The editing clock face (design/final `buildDial`, 12 hours since 2026-12-02): drag the handle in 5-minute steps with a tick
 * each step; past 12 the time goes on into the other half (오전 ↔ 오후, a firmer tick), as a clock's hand does. A touch puts
 * the handle there in the same half. Fling it to keep turning (up to 4 hours, then it settles on 5 minutes; not with reduced
 * motion); arrow keys ±5 minutes and Page Up/Down ±1 hour, also across 12. For TalkBack it is a slider over the whole day
 * ([label], the spoken time as its value, adjusted in 5-minute steps) with actions for an hour later, an hour earlier and the
 * other half. A change from elsewhere (the number fields, the 오전·오후 toggle) turns the handle there in 300 ms the short way
 * round. [onMinute] gets every new 5-minute value; the draft owns it. [sun] places the sun and the moon on the face.
 */
@Composable
fun EditDial(
    minute: Int,
    onMinute: (Int) -> Unit,
    nowMinute: Int,
    h24: Boolean,
    size: Dp,
    label: String,
    valueText: String,
    modifier: Modifier = Modifier,
    sun: SunMarks? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shown = remember { Animatable(minute.toFloat()) }
    val scope = rememberCoroutineScope()
    val reduce = LocalReduceMotion.current
    val haptics = LocalPlatformPorts.current.haptics
    val current by rememberUpdatedState(minute)
    val report by rememberUpdatedState(onMinute)
    val spin = remember { arrayOfNulls<Job>(1) }
    // Driven from outside (fields, keys, the toggle, restore): turn the short way to the new value unless a gesture is moving
    // it. A switch of half (12 hours either way) turns the hand a whole round, so it shows the face changing over.
    LaunchedEffect(minute) {
        if (spin[0]?.isActive == true) return@LaunchedEffect
        val from = shown.value
        val delta = ((minute - from) % ClockFace.DAY + ClockFace.DAY + ClockFace.HALF) % ClockFace.DAY - ClockFace.HALF
        if (abs(delta) < 0.5f) return@LaunchedEffect
        if (reduce) shown.snapTo(minute.toFloat()) else shown.animateTo(from + delta, tween(300, easing = Motion.ease))
        shown.snapTo(ClockFace.wrapDay(minute.toFloat()))
    }
    fun set(m: Int) {
        val wrapped = ClockFace.wrapDay(m.toFloat()).toInt()
        if (wrapped != current) {
            haptics.perform(if (ClockFace.isPm(wrapped.toFloat()) != ClockFace.isPm(current.toFloat())) HapticKind.CONFIRM else HapticKind.TICK)
            report(wrapped)
        }
    }
    fun step(by: Int) {
        spin[0]?.cancel()
        set(current + by)
    }
    val later = stringResource(Res.string.app_edit_dialLater)
    val earlier = stringResource(Res.string.app_edit_dialEarlier)
    val half = stringResource(Res.string.app_edit_dialHalf)
    ClockDial(
        nowMinute = nowMinute,
        target = { ClockFace.wrapDay(shown.value) },
        h24 = h24,
        size = size,
        handle = true,
        sun = sun,
        modifier = modifier
            .semantics {
                contentDescription = label
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(minute.toFloat(), 0f..1435f, steps = 1435 / 5 - 1)
                setProgress { value -> set(snap(value)); true }
                customActions = listOf(
                    CustomAccessibilityAction(later) { step(60); true },
                    CustomAccessibilityAction(earlier) { step(-60); true },
                    CustomAccessibilityAction(half) { step(ClockFace.HALF); true },
                )
            }
            .focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                step(
                    when (e.key) {
                        Key.DirectionRight, Key.DirectionUp -> 5
                        Key.DirectionLeft, Key.DirectionDown -> -5
                        Key.PageUp -> 60
                        Key.PageDown -> -60
                        else -> return@onKeyEvent false
                    },
                )
                true
            }
            .pointerInput(reduce) {
                fun facePosition(p: Offset): Float = ClockFace.halfMinuteAt(p.x - this.size.width / 2f, p.y - this.size.height / 2f)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    spin[0]?.cancel()
                    // Unwrapped minutes of the day: a drag keeps counting past 12 (into the other half) and past midnight.
                    var hand = ClockFace.place(current, facePosition(down.position))
                    val samples = ArrayDeque<Pair<Long, Float>>()
                    fun track(time: Long) {
                        samples.addLast(time to hand)
                        if (samples.size > 8) samples.removeFirst()
                        val snapped = snap(hand)
                        scope.launch { shown.snapTo(snapped.toFloat()) }
                        set(snapped)
                    }
                    track(down.uptimeMillis)
                    var upTime = down.uptimeMillis
                    drag(down.id) { change ->
                        change.consume()
                        upTime = change.uptimeMillis
                        hand = ClockFace.turn(hand, facePosition(change.position))
                        track(change.uptimeMillis)
                    }
                    val recent = samples.filter { upTime - it.first < 100 }
                    val velocity = if (recent.size >= 2 && recent.last().first > recent.first().first) {
                        (recent.last().second - recent.first().second) / (recent.last().first - recent.first().first)
                    } else 0f
                    if (abs(velocity) > 0.12f && !reduce) {
                        // design `motion.decay`: momentum ≈ velocity × 300 ms, at most 4 hours, settling on 5 minutes.
                        val from = samples.last().second
                        val end = ((from + (velocity * 300f).coerceIn(-240f, 240f)) / 5f).roundToInt() * 5f // unwrapped
                        spin[0] = scope.launch {
                            shown.snapTo(from)
                            shown.animateTo(end, tween(520, easing = Motion.emphasized)) { set(snap(value)) }
                            set(snap(end))
                            shown.snapTo(ClockFace.wrapDay(end))
                        }
                    }
                }
            },
        content = content,
    )
}

/** The nearest 5 minutes, wrapped into the day. */
private fun snap(m: Float): Int = ((ClockFace.wrapDay(m) / 5f).roundToInt() * 5) % ClockFace.DAY
