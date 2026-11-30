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
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.slideIn
import androidx.compose.animation.slideOut
import androidx.compose.ui.layout.ContentScale
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideOutHorizontally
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
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.DpOffset
import app.larmu.ui.sky.drawSky
import app.larmu.ui.theme.LocalSky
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
    val sky = LocalSky.current.colors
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

    val back = LocalPlatformPorts.current.back
    back.PredictiveHandler(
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
      SharedTransitionHost {
            transition.AnimatedContent(
                modifier = Modifier.fillMaxSize(),
                contentKey = { it.id },
                transitionSpec = { spec(navigator, gesture, reduce, density) },
            ) { entry ->
                val exitingByBack = gesture.active && entry == gesture.from
                val underBack = gesture.active && entry == gesture.target
                Box(
                    Modifier.fillMaxSize()
                        // css `.phone.backing .screen`: the screen a back gesture leaves is a card of its own — the sky (no stars)
                        // under its content and a shadow — so the one under it never shows through (redroid 2026-11-30: its text
                        // did, through the transparent screen). Reduced motion too: there it only fades to half over the other.
                        .then(if (exitingByBack) Modifier.dropShadow(BACK_CARD_SHAPE, BACK_CARD_SHADOW) else Modifier)
                        .graphicsLayer {
                            // Predictive back rounds the leaving screen's corners up to 36 dp as it shrinks.
                            val f = if (exitingByBack && !reduce) (seekable.fraction / BACK_SHARE).coerceIn(0f, 1f) else 0f
                            if (f > 0f) { shape = RoundedCornerShape((36 * f).dp); clip = true } else { shape = RectangleShape; clip = false }
                        }
                        .then(if (exitingByBack) Modifier.drawBehind { drawSky(sky.value, stars = false) } else Modifier)
                        // css `.phone.backing .under`: the screen it goes back to, dimmed (its .35 → 1 fade and .96 → 1 are backSpec's).
                        .then(if (underBack) Modifier.dimmed(BACK_UNDER_BRIGHTNESS) else Modifier),
                ) {
                    saveable.SaveableStateProvider(entry.id) {
                        ProvideEntryOwner(entry, stores) {
                            CompositionLocalProvider(
                                LocalNavAnimatedScope provides this@AnimatedContent,
                                LocalBackGestureActive provides gesture.active,
                                LocalNavEntryOnTop provides (entry == navigator.top),
                            ) { content(entry) }
                        }
                    }
                }
            }
      }
      // Android draws its own arrow during the gesture (BackPort.drawsBackArrow): then none of ours, or two show.
      if (gesture.active && !reduce && !back.drawsBackArrow) {
          BackArrow(gesture.progress, gesture.fromLeftEdge, gesture.releasing, Modifier.align(if (gesture.fromLeftEdge) Alignment.CenterStart else Alignment.CenterEnd))
      }
    }
}

/**
 * The shared transition layout already above when there is one (the app's, overlays included; a test's that reads whether a
 * morph runs), else a new one for [content].
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun SharedTransitionHost(content: @Composable () -> Unit) {
    if (LocalSharedTransitionScope.current != null) return content()
    SharedTransitionLayout(Modifier.fillMaxSize()) { CompositionLocalProvider(LocalSharedTransitionScope provides this, content = content) }
}

/** Whether a predictive back gesture drives the screens now: shared elements stand aside (design main.js: no View Transitions for `back`). */
val LocalBackGestureActive = compositionLocalOf { false }

/**
 * Whether this screen is the stack's top — from the moment the stack changes, not once its transition has ended: what follows
 * the top screen (the editor's sky of the edited hour) turns back with the change itself. True outside a host.
 */
val LocalNavEntryOnTop = compositionLocalOf { true }

/** css `.phone.backing .screen` / `.under` during a back gesture. */
private val BACK_CARD_SHAPE = RoundedCornerShape(36.dp)
private val BACK_CARD_SHADOW = Shadow(radius = 60.dp, color = Color.Black.copy(alpha = 0.35f), offset = DpOffset(0.dp, 20.dp))
private const val BACK_UNDER_BRIGHTNESS = 0.82f

/** css `filter: brightness(b)` on what this draws: colours scaled, transparency kept (black over it, source-atop, offscreen). */
private fun Modifier.dimmed(brightness: Float): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(Color.Black.copy(alpha = 1f - brightness), blendMode = BlendMode.SrcAtop)
    }

/**
 * Which side of a change a shared element takes part on, by what its own screen (or visibility) does: [BOTH] coming in and
 * going out (구슬, 카드 시각 ↔ 편집기 시각: push and pop); [IN] only coming in (the new alarm's dial grows out of the FAB);
 * [OUT] only going out (the FAB becomes the dial and comes back as itself). The FAB is OUT and the dial IN, so nothing morphs
 * back into the FAB on save or close, whatever order the two are drawn in (2026-11-30 decision).
 */
enum class ShareWay { BOTH, IN, OUT }

/**
 * Whether a shared element takes part in the change [scope] is in now: never with reduced motion or during a back gesture
 * (design/final draws neither with View Transitions), only on its [way], and not in the entrance it was first drawn in after
 * that entrance had begun (a screen still loading: matched then, it would jump from wherever the other one has got to). That
 * last one belongs to the entrance, not to the element: once it is over the element takes part again — pop included (review
 * round 2). Screens draw their shared element from the first frame, from what the list already has, so late is the exception.
 */
@Composable
private fun shareable(scope: AnimatedVisibilityScope, way: ShareWay): Boolean {
    val t = scope.transition
    val entering = t.targetState == EnterExitState.Visible && t.currentState != EnterExitState.Visible
    val late = remember(t) { LateEntrance(entering && Snapshot.withoutReadObservation { t.isRunning && t.playTimeNanos > 0L }) }
    if (!entering) late.value = false // that entrance is over (or it leaves now): from here on it shares
    if (LocalReduceMotion.current || LocalBackGestureActive.current || late.value) return false
    return when (way) {
        ShareWay.BOTH -> true
        ShareWay.IN -> t.targetState != EnterExitState.PostExit
        ShareWay.OUT -> !entering
    }
}

/** First drawn after its screen's entrance had begun; false for good once that entrance is over. */
private class LateEntrance(var value: Boolean)

/**
 * Bounds that morph into another element (FAB → 다이얼), each side drawing its own content: the one leaving fades out in
 * 200 ms, the one coming fades in over 320 ms after 80 (motion.css `vt-dial`), on the morph spring. [way]: see [ShareWay].
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedNavBounds(key: Any, scope: AnimatedVisibilityScope? = LocalNavAnimatedScope.current, way: ShareWay = ShareWay.BOTH): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val visibility = scope ?: return this
    if (!shareable(visibility, way)) return this
    return with(shared) {
        this@sharedNavBounds.sharedBounds(rememberSharedContentState(key), visibility, enter = fadeIn(tween(320, delayMillis = 80, easing = LinearEasing)),
            exit = fadeOut(tween(200, easing = LinearEasing)), boundsTransform = { _, _ -> Motion.spring(Motion.springs.morph) })
    }
}

/**
 * The same object at two sizes (구슬, 카드 시각 → 편집기 시각): bounds on the shared spring, each side drawn scaled into them and
 * crossfading — what View Transitions do with the two images of a named element. Both ways ([shareable] says when not).
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedNavMorph(key: Any): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val scope = LocalNavAnimatedScope.current ?: return this
    if (!shareable(scope, ShareWay.BOTH)) return this
    val fade = Motion.springMillis(Motion.springs.shared)
    return with(shared) {
        this@sharedNavMorph.sharedBounds(rememberSharedContentState(key), scope, enter = fadeIn(tween(fade, easing = LinearEasing)), exit = fadeOut(tween(fade, easing = LinearEasing)),
            resizeMode = SharedTransitionScope.ResizeMode.ScaleToBounds(ContentScale.Fit, Alignment.Center), boundsTransform = { _, _ -> Motion.spring(Motion.springs.shared) })
    }
}

/** The design's shared elements by name (design/final main.js `shareOf`): a card's time, a group's orb, the 오늘 FAB's dial. */
object SharedKeys {
    fun time(alarmId: String) = "time:$alarmId"
    fun orb(groupId: String) = "orb:$groupId"
    const val NEW_DIAL = "dial:new"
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

/**
 * A plain screen change as design/final draws it (motion.css View Transitions + motion.js `MO.enter`, README 모션 스펙): the
 * old screen leaves on (.4,0,1,1) in [exitMillis] towards [exitOffset], the new one comes from [enterOffset] after [enterDelay]
 * on the nav spring, drawn over the old one (the transition's new image is on top). Offsets in dp, x signed by tab direction.
 * Reduced motion: the new screen only fades in over 160 ms and the old one is gone at once (no View Transitions).
 */
internal data class ScreenMotion(
    val exitMillis: Int,
    val exitOffsetX: Int,
    val exitOffsetY: Int,
    val enterDelay: Int,
    val enterOffsetX: Int,
    val enterOffsetY: Int,
    val reduced: Boolean = false,
)

internal const val REDUCED_SCREEN_FADE_MILLIS = 160

/** How a plain [change] from [from] to [to] moves (design `navInfo`: a tab between tab roots, else a pop when the stack shrank, else a push). */
internal fun screenMotion(change: NavChange, from: Route, to: Route, reduce: Boolean): ScreenMotion = when {
    reduce -> ScreenMotion(0, 0, 0, 0, 0, 0, reduced = true)
    change == NavChange.TAB && from.isTab && to.isTab -> {
        val dir = if (to.tabIndex >= from.tabIndex) 1 else -1
        ScreenMotion(exitMillis = 150, exitOffsetX = -18 * dir, exitOffsetY = 0, enterDelay = 60, enterOffsetX = 24 * dir, enterOffsetY = 0)
    }
    change == NavChange.PUSH -> ScreenMotion(exitMillis = 170, exitOffsetX = 0, exitOffsetY = -14, enterDelay = 70, enterOffsetX = 0, enterOffsetY = 28)
    else -> ScreenMotion(exitMillis = 190, exitOffsetX = 0, exitOffsetY = 22, enterDelay = 60, enterOffsetX = 0, enterOffsetY = -12)
}

private fun AnimatedContentTransitionScope<NavEntry>.spec(navigator: Navigator, gesture: BackGestureState, reduce: Boolean, density: Density): ContentTransform {
    fun Int.dpPx(): Int = with(density) { this@dpPx.dp.roundToPx() }
    if (gesture.active) return backSpec(reduce, (if (gesture.fromLeftEdge) 20 else -20).dpPx())
    val m = screenMotion(navigator.lastChange, initialState.route, targetState.route, reduce)
    if (m.reduced) return fadeIn(tween(REDUCED_SCREEN_FADE_MILLIS, easing = LinearEasing)) togetherWith fadeOut(snap())
    val nav = Motion.springEasing(Motion.springs.nav)
    val navMillis = Motion.springMillis(Motion.springs.nav)
    val enter = tween<Float>(navMillis, delayMillis = m.enterDelay, easing = nav)
    val enterMove = tween<IntOffset>(navMillis, delayMillis = m.enterDelay, easing = nav)
    val exit = tween<Float>(m.exitMillis, easing = Motion.accelerate)
    val exitMove = tween<IntOffset>(m.exitMillis, easing = Motion.accelerate)
    return (fadeIn(enter) + slideIn(enterMove) { IntOffset(m.enterOffsetX.dpPx(), m.enterOffsetY.dpPx()) }) togetherWith
        (fadeOut(exit) + slideOut(exitMove) { IntOffset(m.exitOffsetX.dpPx(), m.exitOffsetY.dpPx()) })
}

/**
 * Predictive back as one transition seeked by the gesture (progress p → fraction 0.8p) and finished by the commit:
 * leaving screen scale 1 → .9 and X ±20 dp while dragging, then .86 and fading out; the previous screen opacity .35 → 1
 * and scale .96 → 1, drawn underneath. Reduced motion: no movement, the current screen only fades to half.
 */
private fun backSpec(reduce: Boolean, shiftPx: Int): ContentTransform {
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
