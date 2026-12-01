package app.larmu.ui.nav

import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.larmu.ui.theme.Motion

/**
 * What the screen host shows and how a back gesture moves it, for what is drawn outside the host and belongs to a screen all
 * the same: the tab bar and the FAB (an overlay above every screen). Remember one per [Navigator] ([rememberNavHostState]).
 */
@Stable
class NavHostState internal constructor(initial: NavEntry) {
    internal val seekable = SeekableTransitionState(initial)
    internal val back = BackGestureState()

    /**
     * The gesture ([BackGestureState.serial]) the transition is held for — its screen under composed or on its way (see
     * `LarmuNavHost`); 0: none. A release of that gesture settles from where it is; a plain change first lets go of the
     * hold. A gesture the host does not hold (no progress came, or it came with the release — a key, the 3-button bar, an
     * edge handle that reports the release only) ends as a plain pop, or as nothing. By serial, not a flag: while the host
     * lets go of one gesture (a frame) the next may already have begun and ended, and it is not that one's hold (review
     * 2026-12-01).
     */
    internal var parkedFor by mutableStateOf(0)

    /** The transition is held on some gesture's target. */
    internal val parked: Boolean get() = parkedFor != 0

    /** The transition is held for the gesture that is dragging now. */
    internal val holdsGesture: Boolean get() = back.dragging && parkedFor != 0 && parkedFor == back.serial

    /** The screen the composition last saw the transition at rest on; null while it changes. */
    internal var composedAtRest by mutableStateOf<NavEntry?>(null)

    /** A plain change being played backwards to this screen (undone while on its way, `follow`); null otherwise. */
    internal var undoingTo by mutableStateOf<NavEntry?>(null)

    /**
     * The screen shown or being changed to. A plain change: the stack's top from the frame the host takes it up — the frame
     * the new screen is first composed in, so what leaves with the old screen (the tab bar, the FAB) starts with it. A back gesture: the screen being left while it drags or springs back, the one under it from the moment it commits.
     */
    val top: NavEntry
        get() = when (back.phase) {
            BackPhase.COMMIT -> back.target ?: seekable.targetState
            BackPhase.DRAG, BackPhase.CANCEL -> back.from ?: seekable.targetState
            // Still held for a gesture that was dropped: the screen it was on, until the host has let go of the other. A change
            // played backwards: the screen it goes back to, from the moment it turns.
            null -> undoingTo ?: if (parked) seekable.currentState else seekable.targetState
        }

    /**
     * A committed back gesture is bringing [top] in, and with it something outside the host that the screen being left did
     * not have ([had]: whether a screen has it — the tab bar and the FAB on tab roots): how far the screen above has gone,
     * 0..1, read while drawing. Null otherwise. That something shows by exactly that much (design: the bar and the FAB are
     * part of the screen under, there as the one above fades) instead of coming in on a clock of its own. The same while a
     * change undone at once plays backwards to [top] (`LarmuNavHost`): by how far [top] has faded back in.
     */
    fun arrivingByBack(had: (NavEntry) -> Boolean): (() -> Float)? {
        val from = back.from
        if (back.phase == BackPhase.COMMIT && from != null && !had(from)) return arrival
        return if (undoingTo != null && !had(seekable.targetState)) undoing else null
    }
    private val arrival: () -> Float = { back.reveal }
    /** The screen an undone change goes back to, as opaque as the change played backwards has made it again. */
    private val undoing: () -> Float = {
        1f - Motion.accelerate.transform((seekable.fraction * Motion.SCREEN_MILLIS / Motion.SCREEN_OUT_MILLIS).coerceIn(0f, 1f))
    }

    /**
     * A back gesture dragging from one tab root to another: the tab it leads to and how far the screens have moved. Only
     * while the screen it drags is still the stack's top ([stackTop]): a tab chosen meanwhile ends it with that very change —
     * a frame later the indicator would have gone towards the old gesture's tab from the new one (review 2026-12-01).
     */
    fun tabPreview(stackTop: NavEntry): TabPreview? {
        val from = back.from
        val to = back.target
        if (back.phase != BackPhase.DRAG || from == null || to == null || from != stackTop || !from.isTabRoot || !to.isTabRoot) return null
        return TabPreview(to.route.tabIndex) { back.drag * BACK_PREVIEW_SHARE }
    }
}

/** Where a back gesture between tab roots leads ([toward], a tab index) and how far it is ([fraction], 0..1; read while placing). */
@Immutable
class TabPreview(val toward: Int, val fraction: () -> Float) {
    override fun equals(other: Any?) = other is TabPreview && other.toward == toward
    override fun hashCode() = toward
}

@Composable
fun rememberNavHostState(navigator: Navigator): NavHostState = remember(navigator) { NavHostState(navigator.top) }

internal enum class BackPhase { DRAG, COMMIT, CANCEL }

/** How far a gesture at its end shows what it leads to (the tab indicator's way to 오늘): the commit does the rest. */
internal const val BACK_PREVIEW_SHARE = 0.8f

/** design/final 모션 스펙 · motion.js `backMove` / `backEnd`. */
internal const val BACK_COMMIT_MILLIS = 160
internal const val BACK_CANCEL_FADE_MILLIS = 160
/** Reduced motion: the one crossfade every screen change has (2026-12-01). */
internal const val BACK_REDUCED_MILLIS = Motion.REDUCED_FADE_MILLIS
/** A gesture comes in over this long once the screen under is there: one that starts late or with a jump never pops in. */
internal const val BACK_ENGAGE_MILLIS = 100

/**
 * A back gesture as the host draws it (design/final motion.js `backMove` · `backEnd`, README 모션 스펙). The finger moves two
 * layers and nothing else — no transition is seeked by it: the screen being left ([from], a card: scale 1 → .9, X ±20 dp,
 * corners 0 → 36 dp) and the one under it ([target]: opacity .35 → 1, scale .96 → 1, brightness .82). Released, it settles from
 * exactly where it is, on its own clock: committed in 160 ms (the card to .86 and gone on (.3,0,.8,.15), the screen under to its
 * place and full brightness on (.2,0,0,1)), cancelled on the back spring (the screen under fading in 160 ms). Reduced motion:
 * no movement — the card only fades to half over the other, then out or back in 150 ms (the screen changes' crossfade).
 *
 * Every value is state read while drawing, so a frame of the gesture recomposes nothing.
 */
@Stable
internal class BackGestureState {
    var from by mutableStateOf<NavEntry?>(null)
        private set
    var target by mutableStateOf<NavEntry?>(null)
        private set
    var fromLeftEdge by mutableStateOf(true)
        private set
    var phase by mutableStateOf<BackPhase?>(null)
        private set

    /** The finger, 0..1. */
    var progress by mutableFloatStateOf(0f)

    /** 0 → 1 once the screen under is composed ([BACK_ENGAGE_MILLIS]): only then do the layers follow the finger. */
    var engage by mutableFloatStateOf(0f)

    /** [drag] when it was released. */
    private var held by mutableFloatStateOf(0f)

    /** Released: 0 → 1 over the settle (linear time; the curves are applied below). */
    var settle by mutableFloatStateOf(0f)

    /** Cancelled: [drag] on its way back to 0 (the back spring). */
    var rest by mutableFloatStateOf(0f)

    /**
     * Each gesture's screen under goes below every screen there is: AnimatedContent keeps the z a screen came in with, so a
     * fixed one would tie on the second back in a row and the screen under be drawn on top (S24+ 2026-12-01).
     */
    var serial = 0
        private set

    val active: Boolean get() = phase != null
    val dragging: Boolean get() = phase == BackPhase.DRAG
    val releasing: Boolean get() = phase == BackPhase.COMMIT || phase == BackPhase.CANCEL

    /** Reduced motion, as it was when the gesture began. */
    private var reduced = false

    fun start(leaving: NavEntry, to: NavEntry, leftEdge: Boolean, reduce: Boolean = false) {
        from = leaving; target = to; fromLeftEdge = leftEdge; reduced = reduce
        progress = 0f; engage = 0f; held = 0f; settle = 0f; rest = 0f
        serial++
        phase = BackPhase.DRAG
    }

    /** Released where it is (a gesture the host holds; any other is [clear]ed). */
    fun release(commit: Boolean) {
        held = drag
        settle = 0f
        rest = held
        phase = if (commit) BackPhase.COMMIT else BackPhase.CANCEL
    }

    fun clear() {
        phase = null
        from = null; target = null
        progress = 0f; engage = 0f; held = 0f; settle = 0f; rest = 0f
    }

    /** How far the screens have moved, 0..1 (a little under 0 while the cancel spring overshoots). */
    val drag: Float
        get() = when (phase) {
            BackPhase.DRAG -> progress.coerceIn(0f, 1f) * engage
            BackPhase.COMMIT -> held
            BackPhase.CANCEL -> rest
            null -> 0f
        }

    private val leave: Float get() = if (phase == BackPhase.COMMIT) Motion.emphasizedAccelerate.transform(settle) else 0f
    private val arrive: Float get() = if (phase == BackPhase.COMMIT) Motion.ease.transform(settle) else 0f

    // The screen being left.
    fun cardScale(reduce: Boolean): Float = if (reduce) 1f else lerp(1f - 0.1f * drag, 0.86f, leave)
    /** In dp, signed by the edge the finger came from. */
    fun cardShift(reduce: Boolean): Float = if (reduce) 0f else (if (fromLeftEdge) 20f else -20f) * drag.coerceAtLeast(0f)
    /** In dp. */
    fun cardCorner(reduce: Boolean): Float = if (reduce) 0f else 36f * drag.coerceIn(0f, 1f)
    fun cardAlpha(reduce: Boolean): Float = when {
        !reduce -> 1f - leave
        phase == BackPhase.COMMIT -> (1f - 0.5f * held) * (1f - settle)
        phase == BackPhase.CANCEL -> lerp(1f - 0.5f * held, 1f, settle)
        else -> 1f - 0.5f * drag
    }

    // The screen it goes back to.
    fun underAlpha(reduce: Boolean): Float = when {
        reduce -> 1f
        phase == BackPhase.CANCEL -> (0.35f + 0.65f * held) * (1f - settle)
        else -> lerp(0.35f + 0.65f * drag.coerceIn(0f, 1f), 1f, arrive)
    }
    fun underScale(reduce: Boolean): Float = when {
        reduce -> 1f
        phase == BackPhase.CANCEL -> 0.96f + 0.04f * held
        else -> lerp(0.96f + 0.04f * drag.coerceIn(0f, 1f), 1f, arrive)
    }
    /** css `.phone.backing .under { filter: brightness(.82) }`, lifted as the commit lands (it used to go in one frame). */
    fun underBrightness(reduce: Boolean): Float = lerp(BACK_UNDER_BRIGHTNESS, 1f, if (phase != BackPhase.COMMIT) 0f else if (reduce) settle else arrive)

    /** What comes in with a commit outside the host (the tab bar and the FAB of the screen under): as the screen above goes. */
    val reveal: Float get() = if (phase != BackPhase.COMMIT) 0f else if (reduced) settle else leave

    /** What the host's one transition coroutine does now. */
    fun drive(top: NavEntry): BackDrive {
        val leaving = from
        val to = target
        return when {
            leaving == null || to == null -> BackDrive.Follow(top)
            // A commit has popped the stack itself: it lands whatever the stack does next.
            phase == BackPhase.COMMIT -> BackDrive.Settle(leaving, to, commit = true)
            // The stack left the screen it drags or springs back to (a tab chosen, a push, a back meanwhile): the gesture is
            // dropped and the stack followed at once — springing back to the end first kept the old screen up, under a tab
            // bar already on the new tab, for the spring's ~300 ms (review 2026-12-01).
            leaving != top -> BackDrive.Follow(top)
            phase == BackPhase.CANCEL -> BackDrive.Settle(leaving, to, commit = false)
            else -> BackDrive.Drag(leaving, to)
        }
    }
}

internal const val BACK_UNDER_BRIGHTNESS = 0.82f

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/** What the host's one transition coroutine does now ([BackGestureState.drive]). */
internal sealed interface BackDrive {
    /** Plain navigation: the transition follows the stack's top. */
    data class Follow(val top: NavEntry) : BackDrive
    /** The finger is down: [target] is composed under [from]; the layers follow the finger by themselves. */
    data class Drag(val from: NavEntry, val target: NavEntry) : BackDrive
    /** Released: it settles on [target] (commit) or back on [from], then the stack's top is followed again. */
    data class Settle(val from: NavEntry, val target: NavEntry, val commit: Boolean) : BackDrive
}
