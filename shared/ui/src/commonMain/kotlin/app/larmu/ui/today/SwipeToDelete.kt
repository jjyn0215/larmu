package app.larmu.ui.today

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign

/** Which way a drag goes once past the touch slop: across the card (it follows the finger) or along the list (the list scrolls). */
internal enum class DragAxis { ACROSS, ALONG }

/** tan 30°: a drag goes across only within 30° of horizontal; anything steeper is the list's scroll. */
internal const val SWIPE_MAX_SLOPE = 0.577f

/** Released past this share of the card's width, it deletes. */
internal const val SWIPE_COMMIT_SHARE = 0.4f

/** A fling ([SWIPE_FLING_DP_PER_S] or faster, the same way) deletes from this share on. */
internal const val SWIPE_FLING_SHARE = 0.2f
internal const val SWIPE_FLING_DP_PER_S = 1000f

/**
 * The back gesture's edge, whatever the system reports: a drag that goes down this close to the window's left or right edge
 * is never the card's (Android's own back zone is [WindowInsets.systemGestures], usually 24–32 dp; the larger one is used).
 */
internal val SWIPE_BACK_EDGE: Dp = 24.dp

/** Null while within [slop] of where it went down; then across only within [SWIPE_MAX_SLOPE] of horizontal. */
internal fun dragAxis(dx: Float, dy: Float, slop: Float): DragAxis? {
    if (dx * dx + dy * dy < slop * slop) return null
    return if (abs(dy) <= abs(dx) * SWIPE_MAX_SLOPE) DragAxis.ACROSS else DragAxis.ALONG
}

/** A drag that went down at [x] (window px) in a window [width] wide began on a back-gesture edge ([left]·[right] px wide). */
internal fun inBackEdge(x: Float, width: Float, left: Float, right: Float): Boolean = x < left || x > width - right

/** Released at [offset] px moving at [velocity] px/s on a card [width] px wide: past [SWIPE_COMMIT_SHARE], or flung on past [SWIPE_FLING_SHARE]. */
internal fun swipeCommits(offset: Float, velocity: Float, width: Float, flingVelocity: Float): Boolean {
    if (width <= 0f || offset == 0f) return false
    if (abs(offset) >= width * SWIPE_COMMIT_SHARE) return true
    return abs(offset) >= width * SWIPE_FLING_SHARE && abs(velocity) >= flingVelocity && sign(velocity) == sign(offset)
}

/**
 * A card that can be swiped away (2026-12-02): either way, the card follows the finger (the only motion — feedback to the
 * hand, no transition of its own) over the danger colour and a bin on the side it uncovers. Released far enough or flung, [onSwiped]:
 * a card that goes at once ([leaves], a personal alarm) slides the rest of the way first; one that asks first (a group alarm)
 * springs back while its dialog opens. Otherwise it springs back. Taken only when the drag is clearly across (not the list's
 * scroll, [dragAxis]) and did not go down on a back-gesture edge ([inBackEdge]: the system's back is the edge's). Not
 * [enabled]: a plain card (selecting, or one I may not delete).
 */
@Composable
internal fun SwipeToDelete(
    enabled: Boolean,
    leaves: Boolean,
    onSwiped: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val reduce = LocalReduceMotion.current
    val gestures = WindowInsets.systemGestures
    val edgeLeft = max(gestures.getLeft(density, direction).toFloat(), with(density) { SWIPE_BACK_EDGE.toPx() })
    val edgeRight = max(gestures.getRight(density, direction).toFloat(), with(density) { SWIPE_BACK_EDGE.toPx() })
    val swiped by rememberUpdatedState(onSwiped)
    val c = LocalAppColors.current
    val bin = rememberColor(c.onDanger)
    // Where the card is in the window, read by the gesture (not state: nothing is drawn from it).
    val place = remember { FloatArray(2) } // [left in root, root width]
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier
            .onGloballyPositioned { coordinates ->
                place[0] = coordinates.positionInRoot().x
                place[1] = coordinates.findRootCoordinates().size.width.toFloat()
            }
            .pointerInput(enabled, leaves, reduce, edgeLeft, edgeRight) {
                if (!enabled) return@pointerInput
                val slop = viewConfiguration.touchSlop
                val fling = SWIPE_FLING_DP_PER_S * density.density
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (inBackEdge(place[0] + down.position.x, place[1], edgeLeft, edgeRight)) return@awaitEachGesture
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var dx = 0f
                    var dy = 0f
                    var axis: DragAxis? = null
                    while (axis == null) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                        // Lifted (a tap, a long press) or taken by someone else (the list's scroll): not a swipe.
                        if (!change.pressed || change.isConsumed) return@awaitEachGesture
                        val d = change.positionChange()
                        dx += d.x; dy += d.y
                        tracker.addPosition(change.uptimeMillis, change.position)
                        axis = dragAxis(dx, dy, slop)
                        if (axis == DragAxis.ACROSS) change.consume()
                    }
                    if (axis == DragAxis.ALONG) return@awaitEachGesture
                    // From where the slop ended, so the card does not jump by it.
                    var at = offset.value + dx - sign(dx) * slop
                    scope.launch { offset.snapTo(at) }
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        at += change.positionChange().x
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        val now = at
                        scope.launch { offset.snapTo(now) }
                    }
                    val width = size.width.toFloat()
                    val velocity = tracker.calculateVelocity().x
                    scope.launch {
                        offset.snapTo(at)
                        if (swipeCommits(at, velocity, width, fling)) {
                            if (leaves) {
                                if (!reduce) offset.animateTo(sign(at) * width, tween(SWIPE_OUT_MILLIS, easing = Motion.accelerate))
                                swiped()
                                // Gone with the card once the list drops it; still here after a while (the deletion failed): back in its place.
                                delay(SWIPE_RESET_MILLIS)
                                offset.snapTo(0f)
                            } else {
                                swiped()
                                offset.animateTo(0f, Motion.spring(Motion.springs.back))
                            }
                        } else {
                            offset.animateTo(0f, Motion.spring(Motion.springs.back))
                        }
                    }
                }
            },
    ) {
        // The strip the card uncovers: the danger colour and a bin on that side.
        Box(
            Modifier.matchParentSize()
                .drawWithContent {
                    val o = offset.value
                    if (o == 0f) return@drawWithContent
                    clipRect(left = if (o > 0f) 0f else size.width + o, right = if (o > 0f) o else size.width) { this@drawWithContent.drawContent() }
                }
                .background(c.dangerSolid, shape),
        ) {
            // Physical sides (the card moves in pixels, RTL too): moved right, the bin is on the left.
            Box(Modifier.align(AbsoluteAlignment.CenterLeft).absolutePadding(left = 28.dp).graphicsLayer { alpha = if (offset.value > 0f) 1f else 0f }) {
                Icon(LarmuIcons.trash, contentDescription = null, size = 24.dp, tint = bin)
            }
            Box(Modifier.align(AbsoluteAlignment.CenterRight).absolutePadding(right = 28.dp).graphicsLayer { alpha = if (offset.value < 0f) 1f else 0f }) {
                Icon(LarmuIcons.trash, contentDescription = null, size = 24.dp, tint = bin)
            }
        }
        Box(Modifier.graphicsLayer { translationX = offset.value }) { content() }
    }
}

/** The rest of the way out once let go past the line (an accelerating slide, M3 standard accelerate). */
internal const val SWIPE_OUT_MILLIS = 150

/** How long a card swiped out waits for the list to drop it before it comes back (its deletion failed). */
internal const val SWIPE_RESET_MILLIS = 1_500L
