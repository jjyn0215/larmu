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
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import app.larmu.ui.components.Dial24
import app.larmu.ui.platform.HapticKind
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.Motion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * The editing 24-hour dial (design/final `buildDial`): drag the handle around the day in 5-minute steps with a tick each
 * step, fling it to keep turning (up to 4 hours, then it settles on 5 minutes; not with reduced motion), arrow keys
 * ±5 minutes and Page Up/Down ±1 hour. For TalkBack it is a slider over the day ([label], the spoken time as its value,
 * adjusted in 5-minute steps). A change from elsewhere (the number fields) turns the handle there in 300 ms the short
 * way round. [onMinute] gets every new 5-minute value; the draft owns it.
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
    content: @Composable ColumnScope.() -> Unit,
) {
    val shown = remember { Animatable(minute.toFloat()) }
    val scope = rememberCoroutineScope()
    val reduce = LocalReduceMotion.current
    val haptics = LocalPlatformPorts.current.haptics
    val current by rememberUpdatedState(minute)
    val report by rememberUpdatedState(onMinute)
    val spin = remember { arrayOfNulls<Job>(1) }
    // Driven from outside (fields, keys, restore): turn the short way to the new value unless a gesture is moving it.
    LaunchedEffect(minute) {
        if (spin[0]?.isActive == true) return@LaunchedEffect
        val from = shown.value
        val delta = ((minute - from) % 1440 + 1440 + 720) % 1440 - 720
        if (abs(delta) < 0.5f) return@LaunchedEffect
        if (reduce) shown.snapTo(minute.toFloat()) else shown.animateTo(from + delta, tween(300, easing = Motion.ease))
        shown.snapTo(wrap(minute.toFloat()))
    }
    fun set(m: Int) {
        val snapped = wrap(m.toFloat()).roundToInt() % 1440
        if (snapped != current) {
            haptics.perform(HapticKind.TICK)
            report(snapped)
        }
    }
    Dial24(
        nowMinute = nowMinute,
        target = { wrap(shown.value) },
        showArc = true,
        h24 = h24,
        size = size,
        handle = true,
        modifier = modifier
            .semantics {
                contentDescription = label
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(minute.toFloat(), 0f..1435f, steps = 1435 / 5 - 1)
                setProgress { value -> set(snap(value)); true }
            }
            .focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val step = when (e.key) {
                    Key.DirectionRight, Key.DirectionUp -> 5
                    Key.DirectionLeft, Key.DirectionDown -> -5
                    Key.PageUp -> 60
                    Key.PageDown -> -60
                    else -> return@onKeyEvent false
                }
                spin[0]?.cancel()
                set(current + step)
                true
            }
            .pointerInput(reduce) {
                fun rawMinute(p: Offset): Float {
                    val x = p.x - this.size.width / 2f
                    val y = p.y - this.size.height / 2f
                    var angle = atan2(y, x) + PI.toFloat() / 2f
                    if (angle < 0) angle += 2f * PI.toFloat()
                    return angle / (2f * PI.toFloat()) * 1440f
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    spin[0]?.cancel()
                    // Unwrapped samples (minutes keep counting past midnight) for the release velocity.
                    val samples = ArrayDeque<Pair<Long, Float>>()
                    fun track(time: Long, m: Float) {
                        val last = samples.lastOrNull()?.second ?: m
                        samples.addLast(time to m + ((last - m) / 1440f).roundToInt() * 1440f)
                        if (samples.size > 8) samples.removeFirst()
                        val snapped = snap(m)
                        scope.launch { shown.snapTo(snapped.toFloat()) }
                        set(snapped)
                    }
                    track(down.uptimeMillis, rawMinute(down.position))
                    var upTime = down.uptimeMillis
                    drag(down.id) { change ->
                        change.consume()
                        upTime = change.uptimeMillis
                        track(change.uptimeMillis, rawMinute(change.position))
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
                            shown.snapTo(wrap(end))
                        }
                    }
                }
            },
        content = content,
    )
}

private fun wrap(m: Float): Float = ((m % 1440f) + 1440f) % 1440f

/** The nearest 5 minutes, wrapped into the day. */
private fun snap(m: Float): Int = ((wrap(m) / 5f).roundToInt() * 5) % 1440
