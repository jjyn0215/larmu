package app.larmu.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.larmu.shared.protocol.ApplyState
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.st_applied
import app.larmu.ui.resources.st_delivered
import app.larmu.ui.resources.st_failed
import app.larmu.ui.resources.st_off
import app.larmu.ui.resources.st_queued
import app.larmu.ui.resources.st_saved
import app.larmu.ui.resources.st_unknown
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.Motion
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Apply state of an alarm on one device (design/final 기기 적용 상태, legend order). [QUEUED] is local (outbox not sent
 * yet); the rest come from the server. Applied means scheduled on the device, never that it rang (AGENTS.md).
 */
enum class ApplyStatus(internal val progress: Float, val label: StringResource) {
    QUEUED(0f, Res.string.st_queued), SAVED(0.25f, Res.string.st_saved), DELIVERED(0.5f, Res.string.st_delivered),
    APPLIED(1f, Res.string.st_applied), FAILED(0f, Res.string.st_failed), OFF(0f, Res.string.st_off),

    /** 확인 전: no evidence from the device's current session; not counted as not applied (design/final UNKNOWN rule). */
    UNKNOWN(0f, Res.string.st_unknown),
}

/** Server state → icon: PENDING is saved on the server, SENT delivered (shared protocol ApplyState). */
fun ApplyState.toApplyStatus(): ApplyStatus = when (this) {
    ApplyState.PENDING -> ApplyStatus.SAVED
    ApplyState.SENT -> ApplyStatus.DELIVERED
    ApplyState.APPLIED -> ApplyStatus.APPLIED
    ApplyState.FAILED -> ApplyStatus.FAILED
    ApplyState.OFF -> ApplyStatus.OFF
    ApplyState.UNKNOWN -> ApplyStatus.UNKNOWN
}

/**
 * Orbit ring (css `.st`, viewBox 20): dashed when queued, a quarter/half arc with a sun when saved/delivered, full ring
 * and check when applied, `!` when failed, a bare ring when off, a thinner grey ring when not confirmed yet.
 * Named by its state ([label] null = decorative, e.g. inside a status line that already says it). State changes animate:
 * arc 260 ms, sun 200 ms (180 delay), check 300 ms (160 delay), pulse 420 ms; reduced motion jumps. Only a change does: drawn
 * first with its screen it is as it is (2026-12-01 사용자 결정: nothing on a screen moves on its own as it comes in — an
 * applied icon pulsed half a second after every screen it is on had opened).
 */
@Composable
fun ApplyStatusIcon(status: ApplyStatus, modifier: Modifier = Modifier, size: Dp = 20.dp, label: String? = stringResource(status.label)) {
    val c = LocalAppColors.current
    val live = LocalLiveColors.current
    val reduce = LocalReduceMotion.current
    val arc = remember { Animatable(status.progress) }
    val check = remember { Animatable(if (status == ApplyStatus.APPLIED) 1f else 0f) }
    val pulse = remember { Animatable(1f) }
    val drawn = remember { arrayOf(status) } // the state the icon was last drawn in
    LaunchedEffect(status, reduce) {
        val changed = drawn[0] != status
        drawn[0] = status
        // A pulse cut short (the state moved on, or reduced motion came on) does not stay grown.
        pulse.snapTo(1f)
        if (reduce || !changed) {
            arc.snapTo(status.progress); check.snapTo(if (status == ApplyStatus.APPLIED) 1f else 0f); return@LaunchedEffect
        }
        if (status == ApplyStatus.APPLIED && check.value < 1f) check.snapTo(0f)
        arc.animateTo(status.progress, tween(260, easing = Motion.status))
        if (status == ApplyStatus.APPLIED) {
            check.animateTo(1f, tween(300))
            pulse.animateTo(1f, keyframes { durationMillis = 420; 1.22f at 180 })
        } else check.snapTo(0f)
    }
    val semantics = if (label == null) Modifier else Modifier.semantics { contentDescription = label; role = Role.Image }
    Canvas(modifier.size(size).then(semantics)) {
        val k = this.size.minDimension / 20f
        scale(k * pulse.value, pivot = center) {
            val origin = Offset(center.x - 10f, center.y - 10f)
            fun p(x: Float, y: Float) = Offset(origin.x + x, origin.y + y)
            val ink3 = live.sky.ink3
            val track = when (status) {
                ApplyStatus.APPLIED -> c.ok.copy(alpha = 0.5f)
                ApplyStatus.FAILED -> c.danger
                ApplyStatus.QUEUED -> ink3
                ApplyStatus.OFF -> ink3.copy(alpha = ink3.alpha * 0.7f)
                else -> ink3.copy(alpha = ink3.alpha * 0.55f)
            }
            val trackWidth = when (status) { ApplyStatus.FAILED -> 1.6f; ApplyStatus.UNKNOWN -> 1f; else -> 1.3f }
            val dash = if (status == ApplyStatus.QUEUED) PathEffect.dashPathEffect(floatArrayOf(1.8f, 2.2f)) else null
            drawCircle(track, 7.5f, p(10f, 10f), style = Stroke(trackWidth, pathEffect = dash))
            when (status) {
                ApplyStatus.FAILED -> {
                    drawLine(c.danger, p(10f, 6.2f), p(10f, 10.8f), 1.8f, StrokeCap.Round)
                    drawCircle(c.danger, 1.1f, p(10f, 13.6f))
                }
                ApplyStatus.SAVED, ApplyStatus.DELIVERED, ApplyStatus.APPLIED -> {
                    val sweep = arc.value.coerceIn(0f, 1f)
                    val color = if (status == ApplyStatus.APPLIED) c.ok else c.accentInk
                    if (sweep > 0f) drawArc(color, -90f, 360f * sweep, false, p(2.5f, 2.5f), Size(15f, 15f), style = Stroke(2.2f, cap = StrokeCap.Round))
                    if (status != ApplyStatus.APPLIED && sweep > 0f) {
                        val a = sweep * 2 * PI.toFloat() - PI.toFloat() / 2
                        drawCircle(c.accentInk, 2f, p(10f + 7.5f * cos(a), 10f + 7.5f * sin(a)))
                    }
                    if (status == ApplyStatus.APPLIED && check.value > 0f) drawPath(checkPath(origin, check.value), c.ok, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                else -> Unit
            }
        }
    }
}

/** `M6.4 10.3 l2.4 2.4 4.8-5`, drawn up to [fraction] of its length. */
private fun checkPath(origin: Offset, fraction: Float): Path {
    val full = Path().apply {
        moveTo(origin.x + 6.4f, origin.y + 10.3f); relativeLineTo(2.4f, 2.4f); relativeLineTo(4.8f, -5f)
    }
    if (fraction >= 1f) return full
    val measure = PathMeasure().apply { setPath(full, false) }
    return Path().also { measure.getSegment(0f, measure.length * fraction, it, true) }
}

/**
 * css `.st-line`: decorative icon + the state's words, so colour is never the only signal; a [detail] follows as its own
 * quieter text in reading order (copy-diet 3 C: no dot between them). [cause] instead of the state's words: the icon and one
 * line that already says what is wrong (기기 화면: “알람 1개를 예약하지 못했어요”, not “실패 실패 1개”).
 */
@Composable
fun ApplyStatusLine(status: ApplyStatus, modifier: Modifier = Modifier, detail: String? = null, cause: String? = null) {
    Row(modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        ApplyStatusIcon(status, size = 18.dp, label = null)
        AppText(cause ?: stringResource(status.label), if (cause != null) Modifier.weight(1f, fill = false) else Modifier,
            style = LocalAppTypography.current.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight(550)))
        detail?.let {
            AppText(it, Modifier.weight(1f, fill = false).padding(start = 4.dp), style = LocalAppTypography.current.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight(400)),
                color = LocalLiveColors.current.ink2)
        }
    }
}
