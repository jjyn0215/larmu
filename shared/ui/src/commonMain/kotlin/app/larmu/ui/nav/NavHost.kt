package app.larmu.ui.nav

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.Motion
import kotlinx.coroutines.flow.collectLatest

/** For screens that want shared elements (구슬·카드 시각·FAB→다이얼): the host's layout and the screen's own scope. */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }
val LocalNavAnimatedScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * Screen host (design/final 모션 스펙 · ANDROID-CONVENTIONS 1). Push/pop/tab play the design's transitions; the
 * predictive back gesture seeks the same transition by its progress, so the previous screen shows underneath and shared
 * elements follow the finger, then it commits (160 ms) or springs back. Each entry has its own saved UI state and
 * ViewModel store, both dropped when the entry leaves the stack (tab roots keep theirs).
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun LarmuNavHost(navigator: Navigator, modifier: Modifier = Modifier, content: @Composable (NavEntry) -> Unit) {
    val reduce = LocalReduceMotion.current
    val density = LocalDensity.current
    val seekable = remember { SeekableTransitionState(navigator.top) }
    val transition = rememberTransition(seekable, label = "nav")
    val gesture = remember { BackGestureState() }
    val saveable = rememberSaveableStateHolder()
    val stores = entryStores()

    // One coroutine drives the transition (S24+ report, 2026-11-29): a seek or an animation started from another coroutine
    // cancels the coroutine of the one it interrupts (the transition's MutatorMutex), and an effect cancelled so never ran
    // again — the stack moved on while the screen stayed. Here a newer drive only replaces the one in this same flow: plain
    // navigation follows the stack's top, the finger seeks, a cancel or commit settles and then the stack's top is followed again.
    LaunchedEffect(navigator, seekable, gesture) {
        snapshotFlow { gesture.drive(navigator.top) }.collectLatest { d ->
            when (d) {
                is BackDrive.Follow -> if (seekable.currentState != d.top || seekable.targetState != d.top) seekable.animateTo(d.top)
                is BackDrive.Seek -> seekable.seekTo(d.fraction, d.target)
                is BackDrive.Settle -> {
                    seekable.animateTo(d.to, if (d.commit) tween(BACK_COMMIT_MILLIS, easing = Motion.emphasizedAccelerate) else Motion.spring(Motion.springs.back))
                    gesture.clear() // then the stack's top, wherever further backs took it
                }
            }
        }
    }
    // Entry lifecycles: the top follows the activity, everything else stays CREATED (A1 review M-a).
    val parentLifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(parentLifecycle, stores, navigator) {
        val sync = { stores.update(navigator.backStack.map { it.id }.toSet(), navigator.top.id, parentLifecycle.currentState) }
        val observer = LifecycleEventObserver { _, _ -> sync() }
        parentLifecycle.addObserver(observer)
        onDispose { parentLifecycle.removeObserver(observer) }
    }
    LaunchedEffect(navigator, stores, parentLifecycle) {
        snapshotFlow { navigator.backStack.map { it.id } to navigator.top.id }.collect { (stack, top) -> stores.update(stack.toSet(), top, parentLifecycle.currentState) }
    }
    LaunchedEffect(navigator, stores) { snapshotFlow { navigator.backStack.map { it.route.key } }.collect { stores.routeKeys = it } }
    // Forget entries that left the stack, once nothing animates them any more — and the invite link an 초대 screen held
    // (A6 review M3: closed with back or ✕ as well as after joining or declining; never one that has not been shown yet).
    LaunchedEffect(navigator, stores) {
        var invites = emptySet<String>()
        snapshotFlow { Triple(navigator.backStack.toList(), seekable.currentState, seekable.targetState) }.collect { (stack, current, target) ->
            if (current != target) return@collect
            stores.retainOnly(stack.map { it.id }.toSet()) { id -> saveable.removeState(id) }
            val shown = stack.mapNotNullTo(HashSet()) { (it.route as? Route.Invite)?.ref }
            (invites - shown).forEach(InviteTokens::forget)
            invites = shown
        }
    }

    LocalPlatformPorts.current.back.PredictiveHandler(
        enabled = navigator.canGoBack,
        onProgress = { p ->
            if (gesture.releasing) return@PredictiveHandler // a back while the last one settles: it pops on commit
            if (!gesture.active) {
                val target = navigator.backTarget() ?: return@PredictiveHandler
                gesture.start(navigator.top, target, p.fromLeftEdge)
            }
            gesture.progress = p.fraction
        },
        // Back to the screen as the stack has it now (a tab chosen meanwhile included).
        onCancel = { if (gesture.dragging) gesture.settle(navigator.top, commit = false) },
        onBack = {
            // Pop now, so every back counts (A1 review L5); the seek then finishes on screen, onto what the pop left on top.
            val dragging = gesture.dragging
            navigator.back()
            if (dragging) gesture.settle(navigator.top, commit = true)
        },
    )

    Box(modifier.fillMaxSize()) {
      SharedLayout {
            transition.AnimatedContent(
                modifier = Modifier.fillMaxSize(),
                contentKey = { it.id },
                transitionSpec = { spec(navigator, gesture, reduce, density) },
            ) { entry ->
                val exitingByBack = gesture.active && entry == gesture.from
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        // Predictive back rounds the leaving screen's corners up to 36 dp as it shrinks.
                        val f = if (exitingByBack && !reduce) (seekable.fraction / BACK_SHARE).coerceIn(0f, 1f) else 0f
                        if (f > 0f) { shape = RoundedCornerShape((36 * f).dp); clip = true } else { shape = RectangleShape; clip = false }
                    },
                ) {
                    saveable.SaveableStateProvider(entry.id) {
                        ProvideEntryOwner(entry, stores) {
                            CompositionLocalProvider(LocalNavAnimatedScope provides this@AnimatedContent) { content(entry) }
                        }
                    }
                }
            }
      }
      if (gesture.active && !reduce) BackArrow(gesture.progress, gesture.fromLeftEdge, Modifier.align(if (gesture.fromLeftEdge) Alignment.CenterStart else Alignment.CenterEnd))
    }
}

/** The app's shared transition layout when there is one (LarmuApp: overlays included), else a local one. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedLayout(content: @Composable () -> Unit) {
    if (LocalSharedTransitionScope.current != null) return content()
    SharedTransitionLayout(Modifier.fillMaxSize()) { CompositionLocalProvider(LocalSharedTransitionScope provides this, content = content) }
}

/**
 * The same object across screens (design/final 공유 요소: 구슬·카드 시각, spring(0.42, 0.9) 392 ms). Following the
 * host's transition, it also follows the predictive back gesture. Outside a host it does nothing.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedNavElement(key: Any): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val scope = LocalNavAnimatedScope.current ?: return this
    return with(shared) { this@sharedNavElement.sharedElement(rememberSharedContentState(key), scope, boundsTransform = { _, _ -> Motion.spring(Motion.springs.shared) }) }
}

/** Bounds that morph into another element (FAB → 다이얼), each side drawing its own content. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedNavBounds(key: Any, scope: AnimatedVisibilityScope? = LocalNavAnimatedScope.current): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val visibility = scope ?: return this
    return with(shared) { this@sharedNavBounds.sharedBounds(rememberSharedContentState(key), visibility, boundsTransform = { _, _ -> Motion.spring(Motion.springs.morph) }) }
}

/** Share of the seek used by the finger (0..1 progress → 0..0.8); the commit plays the rest (scale .9 → .86, fade). */
private const val BACK_SHARE = 0.8f
private const val BACK_TOTAL_MILLIS = 1000
private const val BACK_HOLD_MILLIS = 800
private const val BACK_COMMIT_MILLIS = 160

/** What the host's one transition coroutine does now ([BackGestureState.drive]). */
internal sealed interface BackDrive {
    data class Follow(val top: NavEntry) : BackDrive
    data class Seek(val target: NavEntry, val fraction: Float) : BackDrive
    data class Settle(val to: NavEntry, val commit: Boolean) : BackDrive
}

@Stable
internal class BackGestureState {
    /** The screen being left and the one it goes back to. */
    var from by mutableStateOf<NavEntry?>(null)
    var target by mutableStateOf<NavEntry?>(null)
    var progress by mutableFloatStateOf(0f)
    var fromLeftEdge by mutableStateOf(true)
    /** Released (cancelled or committed): the screen the gesture settles on. */
    private var settleTo by mutableStateOf<NavEntry?>(null)
    private var commit by mutableStateOf(false)
    val active: Boolean get() = target != null
    val releasing: Boolean get() = settleTo != null
    val dragging: Boolean get() = active && !releasing

    fun start(leaving: NavEntry, to: NavEntry, leftEdge: Boolean) { from = leaving; target = to; fromLeftEdge = leftEdge; progress = 0f; settleTo = null }
    fun settle(to: NavEntry, commit: Boolean) { this.commit = commit; settleTo = to }
    fun clear() { from = null; target = null; progress = 0f; settleTo = null }

    fun drive(top: NavEntry): BackDrive = settleTo?.let { BackDrive.Settle(it, commit) }
        ?: target?.let { BackDrive.Seek(it, progress * BACK_SHARE) } ?: BackDrive.Follow(top)
}

private fun AnimatedContentTransitionScope<NavEntry>.spec(navigator: Navigator, gesture: BackGestureState, reduce: Boolean, density: Density): ContentTransform {
    fun Int.dpPx(): Int = with(density) { this@dpPx.dp.roundToPx() }
    if (gesture.active) return backSpec(gesture.fromLeftEdge, reduce, (if (gesture.fromLeftEdge) 20 else -20).dpPx())
    if (reduce) return (fadeIn(tween(Motion.REDUCED_FADE_MILLIS)) togetherWith fadeOut(tween(Motion.REDUCED_FADE_MILLIS)))
    val nav = Motion.springEasing(Motion.springs.nav)
    val navMillis = Motion.springMillis(Motion.springs.nav)
    val change = navigator.lastChange
    return when {
        change == NavChange.TAB && initialState.route.isTab && targetState.route.isTab -> {
            val dir = if (targetState.route.tabIndex >= initialState.route.tabIndex) 1 else -1
            (fadeIn(tween(navMillis, delayMillis = 60, easing = nav)) + slideInHorizontally(tween(navMillis, delayMillis = 60, easing = nav)) { (dir * 24).dpPx() }) togetherWith
                (fadeOut(tween(150, easing = Motion.accelerate)) + slideOutHorizontally(tween(150, easing = Motion.accelerate)) { (-dir * 18).dpPx() })
        }
        change == NavChange.PUSH -> (fadeIn(tween(navMillis, delayMillis = 70, easing = nav)) + slideInVertically(tween(navMillis, delayMillis = 70, easing = nav)) { 28.dpPx() }) togetherWith
            (fadeOut(tween(170, easing = Motion.accelerate)) + slideOutVertically(tween(170, easing = Motion.accelerate)) { (-14).dpPx() })
        else -> ContentTransform(
            fadeIn(tween(navMillis, delayMillis = 60, easing = nav)) + slideInVertically(tween(navMillis, delayMillis = 60, easing = nav)) { (-12).dpPx() },
            fadeOut(tween(190, easing = Motion.accelerate)) + slideOutVertically(tween(190, easing = Motion.accelerate)) { 22.dpPx() },
            targetContentZIndex = -1f, // the leaving screen stays on top while it drops away
        )
    }
}

/**
 * Predictive back as one transition seeked by the gesture (progress p → fraction 0.8p) and finished by the commit:
 * leaving screen scale 1 → .9 and X ±20 dp while dragging, then .86 and fading out; the previous screen opacity .35 → 1
 * and scale .96 → 1, drawn underneath. Reduced motion: no movement, the current screen only fades to half.
 */
private fun backSpec(leftEdge: Boolean, reduce: Boolean, shiftPx: Int): ContentTransform {
    if (reduce) {
        return ContentTransform(
            EnterTransition.None,
            fadeOut(keyframes { durationMillis = BACK_TOTAL_MILLIS; 0.5f at BACK_HOLD_MILLIS }),
            targetContentZIndex = -1f,
        )
    }
    val enter = fadeIn(keyframes { durationMillis = BACK_TOTAL_MILLIS; 0.35f at 0; 1f at BACK_HOLD_MILLIS }, initialAlpha = 0.35f) +
        scaleIn(keyframes { durationMillis = BACK_TOTAL_MILLIS; 0.96f at 0; 1f at BACK_HOLD_MILLIS }, initialScale = 0.96f)
    val exit = scaleOut(keyframes { durationMillis = BACK_TOTAL_MILLIS; 1f at 0; 0.9f at BACK_HOLD_MILLIS }, targetScale = 0.86f) +
        fadeOut(keyframes { durationMillis = BACK_TOTAL_MILLIS; 1f at 0; 1f at BACK_HOLD_MILLIS }) +
        slideOutHorizontally(keyframes { durationMillis = BACK_TOTAL_MILLIS; IntOffset.Zero at 0; IntOffset(shiftPx, 0) at BACK_HOLD_MILLIS }) { shiftPx }
    return ContentTransform(enter, exit, targetContentZIndex = -1f)
}

@Composable
private fun entryStores(): EntryStores {
    val parent = LocalViewModelStoreOwner.current
    if (parent != null) return viewModel(viewModelStoreOwner = parent) { EntryStores() }
    // Desktop previews/tests without an owner: keep them for this composition.
    val own = remember { EntryStores() }
    DisposableEffect(own) { onDispose { own.clearAll() } }
    return own
}
