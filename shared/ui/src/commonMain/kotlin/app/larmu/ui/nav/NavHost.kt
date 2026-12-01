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
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** For screens that want shared elements (구슬·카드 시각·FAB→다이얼): the host's layout and the screen's own scope. */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }
val LocalNavAnimatedScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * Screen host (design/final 모션 스펙 · ANDROID-CONVENTIONS 1). Push/pop/tab play the design's transitions. The predictive back
 * gesture is not one of them: the finger moves the screen being left and the one under it as two layers ([BackGestureState]),
 * and a release settles from where they are — committed in 160 ms, cancelled on the back spring. Each entry has its own saved
 * UI state and ViewModel store, both dropped when the entry leaves the stack (tab roots keep theirs).
 *
 * Why the gesture is its own thing (S24+ 2026-12-01, 120 Hz recordings): as one seeked transition whose last fifth was the
 * commit, a release replayed what was left of the drag first and the fade fell into the last frame or two (a blink); the
 * screen under kept the z it came in with, so on the second back in a row it was drawn on top; and its dimming went in one frame.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun LarmuNavHost(
    navigator: Navigator,
    modifier: Modifier = Modifier,
    state: NavHostState = rememberNavHostState(navigator),
    content: @Composable (NavEntry) -> Unit,
) {
    val reduce = LocalReduceMotion.current
    val reduceNow by rememberUpdatedState(reduce)
    val density = LocalDensity.current
    val sky = LocalSky.current.colors
    val seekable = state.seekable
    val transition = rememberTransition(seekable, label = "nav")
    val gesture = state.back
    val saveable = rememberSaveableStateHolder()
    val stores = entryStores()

    // What the composition last saw the transition at rest on (null while it changes): the driver waits for it where a screen
    // must have left the composition before it may come back another way.
    val atRest = seekable.currentState.takeIf { it == seekable.targetState }
    SideEffect { state.composedAtRest = atRest }

    // One coroutine drives the transition (S24+ report, 2026-11-29): a seek or an animation started from another coroutine
    // cancels the coroutine of the one it interrupts (the transition's MutatorMutex), and an effect cancelled so never ran
    // again — the stack moved on while the screen stayed. Here a newer drive only replaces the one in this same flow: plain
    // navigation follows the stack's top, a gesture holds the screen under composed, a release settles and then the stack's top
    // is followed again.
    LaunchedEffect(navigator, state) {
        snapshotFlow { gesture.drive(navigator.top) }.collectLatest { d ->
            when (d) {
                is BackDrive.Follow -> {
                    if (gesture.active) gesture.clear()
                    state.follow(d.top, reduceNow)
                }
                is BackDrive.Drag -> {
                    state.park(d.from, d.target)
                    // The screen under is there: only now do the layers start to follow the finger.
                    animate(gesture.engage, 1f, animationSpec = tween(BACK_ENGAGE_MILLIS, easing = LinearEasing)) { v, _ -> gesture.engage = v }
                }
                is BackDrive.Settle -> state.settle(d, reduceNow)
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
    // Forget entries that left the stack, once nothing animates them any more — a back gesture's settle included, which the
    // transition does not show — and the invite link an 초대 screen held (A6 review M3: closed with back or ✕ as well as after
    // joining or declining; never one that has not been shown yet).
    LaunchedEffect(navigator, stores, state) {
        var invites = emptySet<String>()
        snapshotFlow { Triple(navigator.backStack.toList(), seekable.currentState.takeIf { it == seekable.targetState }, gesture.active) }.collect { (stack, rest, backing) ->
            if (rest == null || backing) return@collect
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
            if (!gesture.dragging || gesture.from != navigator.top) {
                val target = navigator.backTarget() ?: return@PredictiveHandler
                gesture.start(navigator.top, target, p.fromLeftEdge, reduceNow)
            }
            gesture.progress = p.fraction
        },
        // Held and moved: it springs back from where it is. Else there is nothing to undo — and nothing to wait for: settling
        // what never moved would keep the next gesture out for its 160 ms (review 2026-12-01).
        onCancel = { if (gesture.dragging) { if (state.holdsGesture && gesture.drag != 0f) gesture.release(commit = false) else gesture.clear() } },
        onBack = {
            // Pop now, so every back counts (A1 review L5). A gesture the host holds the screen under for settles on it from
            // where it is; a back that brought no gesture with it — a key, the 3-button bar, an edge handle that reports the
            // release only (One Hand Operation+) — is a plain pop with its own animation.
            val live = state.holdsGesture && gesture.from == navigator.top && gesture.target == navigator.backTarget()
            navigator.back()
            if (gesture.dragging) { if (live) gesture.release(commit = true) else gesture.clear() }
        },
    )

    Box(modifier.fillMaxSize()) {
      SharedTransitionHost {
            transition.AnimatedContent(
                modifier = Modifier.fillMaxSize(),
                contentKey = { it.id },
                transitionSpec = { spec(navigator, gesture, reduce, density) },
            ) { entry ->
                val leaving = gesture.active && entry == gesture.from
                val under = gesture.active && entry == gesture.target
                Box(
                    Modifier.fillMaxSize().then(
                        when {
                            leaving -> Modifier.backCard(gesture, reduce) { drawSky(sky.value, stars = false) }
                            under -> Modifier.backUnder(gesture, reduce)
                            else -> Modifier
                        },
                    ),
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
 * Plain navigation: the transition goes to the stack's [top]. From rest the new screen is composed and drawn at the start of
 * the change first, and the change runs from the frame after: started at once, the transition's clock ran while the new
 * screen was being composed, and the first frame drawn was already that far in (S24+ 2026-12-01: the editor's ~58 ms — a
 * stop, then a jump). A change that interrupts another goes on from where that one is.
 */
private suspend fun NavHostState.follow(top: NavEntry, reduce: Boolean) {
    if (parked) unpark()
    if (seekable.currentState == top && seekable.targetState == top) return
    if (!reduce && seekable.currentState == seekable.targetState) seekable.seekTo(0f, top)
    seekable.animateTo(top)
}

/** Lets go of a gesture's screen under: the transition rests where it was, and that screen has left the composition. */
private suspend fun NavHostState.unpark() {
    val shown = seekable.currentState
    seekable.snapTo(shown)
    awaitAtRest(shown)
    parkedFor = 0
}

private suspend fun NavHostState.awaitAtRest(entry: NavEntry) {
    snapshotFlow { composedAtRest }.first { it == entry }
}

/**
 * A back gesture's screens: [target] composed under [from], and kept so until the gesture ends ([settle], or [unpark] when
 * it is dropped). Returns once [target] is composed. The transition animates nothing here (see `spec`) — it is only what
 * keeps two screens in the composition, each with its own saved state and scope.
 */
private suspend fun NavHostState.park(from: NavEntry, target: NavEntry) {
    val held = parked && parkedFor == back.serial && seekable.currentState == from && seekable.targetState == target
    if (!held) {
        // Something else was on its way (a push still coming in, another gesture's hold): it ends where the stack is, and
        // what it left is gone before the gesture composes its own screen under — a screen kept from before would come in
        // the way it did then.
        if (parked) unpark()
        if (seekable.currentState != from || seekable.targetState != from) seekable.snapTo(from)
        awaitAtRest(from)
        parkedFor = back.serial
    }
    seekable.seekTo(0f, target)
}

/**
 * A released gesture, from where its layers are: a commit runs the 160 ms and the transition takes the screen under as its
 * own (the one left is gone by then: nothing changes on screen); a cancel springs back while the screen under fades, and
 * that one leaves. A commit that came before the screen under was composed waits for it — it is on its way.
 */
private suspend fun NavHostState.settle(d: BackDrive.Settle, reduce: Boolean) {
    val g = back
    if (d.commit) {
        park(d.from, d.target)
        animate(0f, 1f, animationSpec = tween(if (reduce) BACK_REDUCED_MILLIS else BACK_COMMIT_MILLIS, easing = LinearEasing)) { v, _ -> g.settle = v }
        seekable.snapTo(d.target)
    } else {
        // What never moved has nothing to spring back or fade (the host's cancel drops such a gesture before it gets here).
        if (g.rest != 0f) coroutineScope {
            if (!reduce) launch { animate(g.rest, 0f, animationSpec = Motion.spring(Motion.springs.back, visibilityThreshold = 0.0005f)) { v, _ -> g.rest = v } }
            animate(0f, 1f, animationSpec = tween(if (reduce) BACK_REDUCED_MILLIS else BACK_CANCEL_FADE_MILLIS, easing = LinearEasing)) { v, _ -> g.settle = v }
        }
        seekable.snapTo(d.from)
    }
    parkedFor = 0
    g.clear()
}

/** css `.phone.backing .screen`: the screen a back gesture leaves is a card of its own — the sky (no stars) under its content
 * and a shadow — so the one under it never shows through (redroid 2026-11-30: its text did, through the transparent screen);
 * it shrinks, moves aside and rounds its corners with the finger. Reduced motion: it only fades over the other. */
private fun Modifier.backCard(g: BackGestureState, reduce: Boolean, sky: DrawScope.() -> Unit): Modifier =
    graphicsLayer {
        val s = g.cardScale(reduce)
        scaleX = s; scaleY = s
        translationX = g.cardShift(reduce) * density
        alpha = g.cardAlpha(reduce)
    }
        .then(if (reduce) Modifier else Modifier.dropShadow(BACK_CARD_SHAPE, BACK_CARD_SHADOW))
        .graphicsLayer {
            val r = g.cardCorner(reduce)
            if (r > 0f) { shape = RoundedCornerShape(r.dp); clip = true } else { shape = RectangleShape; clip = false }
        }
        .drawBehind(sky)

/** css `.phone.backing .under`: the screen it goes back to — fading in and growing to its place with the finger, dimmed
 * (`filter: brightness(.82)`: colours scaled, transparency kept — black over it, source-atop, offscreen) until it lands. */
private fun Modifier.backUnder(g: BackGestureState, reduce: Boolean): Modifier =
    graphicsLayer {
        alpha = g.underAlpha(reduce)
        val s = g.underScale(reduce)
        scaleX = s; scaleY = s
        compositingStrategy = CompositingStrategy.Offscreen
    }.drawWithContent {
        drawContent()
        val dim = 1f - g.underBrightness(reduce)
        if (dim > 0f) drawRect(Color.Black.copy(alpha = dim), blendMode = BlendMode.SrcAtop)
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

/** css `.phone.backing .screen`'s shadow, at the corners it ends with. */
private val BACK_CARD_SHAPE = RoundedCornerShape(36.dp)
private val BACK_CARD_SHADOW = Shadow(radius = 60.dp, color = Color.Black.copy(alpha = 0.35f), offset = DpOffset(0.dp, 20.dp))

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
 * Bounds that morph into another element (FAB → 다이얼) on the morph spring, each side drawing its own content: the one
 * leaving fades out in 200 ms, the one coming fades in over 320 ms after 80 (motion.css `vt-dial`). [way]: see [ShareWay].
 *
 * [remeasure]: this side is laid out again at the size the bounds have (what it draws decides what grows: a surface that
 * fills it, an icon that keeps its size); else it is drawn at its own size, scaled into them (the dial: one picture).
 * [zIndex] orders the two sides while both show.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedNavBounds(
    key: Any,
    scope: AnimatedVisibilityScope? = LocalNavAnimatedScope.current,
    way: ShareWay = ShareWay.BOTH,
    remeasure: Boolean = false,
    zIndex: Float = 0f,
): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val visibility = scope ?: return this
    if (!shareable(visibility, way)) return this
    return with(shared) {
        this@sharedNavBounds.sharedBounds(
            rememberSharedContentState(key), visibility,
            enter = fadeIn(tween(MORPH_IN_MILLIS, delayMillis = MORPH_IN_DELAY_MILLIS, easing = LinearEasing)),
            exit = fadeOut(tween(MORPH_OUT_MILLIS, easing = LinearEasing)),
            boundsTransform = { _, _ -> Motion.spring(Motion.springs.morph) },
            resizeMode = if (remeasure) SharedTransitionScope.ResizeMode.RemeasureToBounds else SharedTransitionScope.ResizeMode.ScaleToBounds(ContentScale.FillWidth, Alignment.Center),
            zIndexInOverlay = zIndex,
        )
    }
}

/** motion.css `vt-dial`: the old image out in 200 ms, the new one in over 320 ms after 80 — both linear. */
const val MORPH_OUT_MILLIS = 200
const val MORPH_IN_MILLIS = 320
const val MORPH_IN_DELAY_MILLIS = 80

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
    // A back gesture moves its two screens itself (BackGestureState): here they are only both kept, the one it goes back to
    // under every other — AnimatedContent keeps the z a screen came in with, so each gesture's is lower than the last one's.
    if (gesture.active) return ContentTransform(EnterTransition.None, ExitTransition.None, targetContentZIndex = -gesture.serial.toFloat(), sizeTransform = null)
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

@Composable
private fun entryStores(): EntryStores {
    val parent = LocalViewModelStoreOwner.current
    if (parent != null) return viewModel(viewModelStoreOwner = parent) { EntryStores() }
    // Desktop previews/tests without an owner: keep them for this composition.
    val own = remember { EntryStores() }
    DisposableEffect(own) { onDispose { own.clearAll() } }
    return own
}
