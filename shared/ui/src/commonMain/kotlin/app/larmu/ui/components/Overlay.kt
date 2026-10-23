package app.larmu.ui.components

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.larmu.ui.glass.LocalBackdrop
import app.larmu.ui.glass.backdropSource
import app.larmu.ui.glass.rememberBackdrop
import app.larmu.ui.sky.SkyBackground

/** Layer order (design/final css: tab bar 20, sheet layer 40, dialog layer 45, snackbar 60). */
object OverlayLayer {
    /** Floating tab bar and FAB: non-modal, under sheets, blurring the content (P5 review L5). */
    const val BAR = 20
    const val SHEET = 40
    const val DIALOG = 45
    const val SNACKBAR = 60
}

@Stable
class OverlayHostState internal constructor() {
    internal val entries = mutableStateListOf<OverlayEntry>()

    /** A sheet or dialog is open: the screen behind is inert (no touch, no TalkBack, no keyboard focus). */
    val modalOpen: Boolean get() = entries.any { it.modal }
}

@Stable
internal class OverlayEntry(z: Int, modal: Boolean, content: @Composable () -> Unit) {
    var z by mutableIntStateOf(z)
    var modal by mutableStateOf(modal)
    var content by mutableStateOf(content)
}

val LocalOverlayHost = staticCompositionLocalOf<OverlayHostState?> { null }

/**
 * Shows [content] in the root overlay layer of [LarmuRoot] (same window, so glass there blurs the screen and the motion is
 * ours). The content sees the CompositionLocals of LarmuRoot, not of the call site: put LarmuTheme and the platform ports
 * above LarmuRoot. Without a root it renders in place.
 */
@Composable
fun Overlay(z: Int, modal: Boolean, content: @Composable () -> Unit) {
    val host = LocalOverlayHost.current
    if (host == null) {
        content()
        return
    }
    val entry = remember { OverlayEntry(z, modal, content) }
    SideEffect {
        entry.z = z
        entry.modal = modal
        entry.content = content
    }
    DisposableEffect(host, entry) {
        host.entries += entry
        onDispose { host.entries -= entry }
    }
}

/**
 * Screen root: the sky edge-to-edge under the system bars, [content] above it, and the overlay layer (sheets, dialogs,
 * snackbars). Glass in [content] blurs the sky only (it cannot record itself); glass in overlays blurs sky and content.
 * Insets are the screens' job (controls only), the sky takes none.
 */
@Composable
fun LarmuRoot(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val host = remember { OverlayHostState() }
    val sky = rememberBackdrop()
    val screen = rememberBackdrop()
    CompositionLocalProvider(LocalOverlayHost provides host) {
        Box(modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().backdropSource(screen).inert(host.modalOpen)) {
                SkyBackground(Modifier.backdropSource(sky))
                CompositionLocalProvider(LocalBackdrop provides sky, content = content)
            }
            CompositionLocalProvider(LocalBackdrop provides screen) {
                // Same z keeps the opening order (stable sort). Everything under the topmost modal is inert too, so a
                // dialog opened from a sheet leaves the sheet unreachable until it closes (P5 review M2).
                val ordered = host.entries.sortedBy { it.z }
                val top = ordered.indexOfLast { it.modal }
                ordered.forEachIndexed { i, entry -> key(entry) { Box(Modifier.inert(i < top)) { entry.content() } } }
            }
        }
    }
}

/** Behind a modal sheet or dialog (web `inert`): no semantics for TalkBack and keyboard focus cannot enter. */
fun Modifier.inert(enabled: Boolean): Modifier =
    if (!enabled) this else clearAndSetSemantics { }.focusProperties { onEnter = { cancelFocusChange() } }.focusGroup()

/**
 * Scrim under a sheet or dialog: takes every touch so nothing behind reacts, a tap calls [onTap] (null = ignore).
 * Pointer only: TalkBack closes through the sheet handle or the dialog's buttons, not an unnamed full-screen control.
 */
fun Modifier.scrimTaps(onTap: (() -> Unit)?): Modifier = pointerInput(onTap) { detectTapGestures { onTap?.invoke() } }

/**
 * After a modal closes, focus goes back to what opened it (web P6 does the same; P5 review L1). Waits two frames so
 * the screen is no longer inert. Must stay composed while the modal is closed: call it before any early return.
 */
@Composable
internal fun ReturnFocusOnClose(visible: Boolean, returnFocusTo: FocusRequester?) {
    if (returnFocusTo == null) return
    val opened = remember { booleanArrayOf(false) }
    LaunchedEffect(visible) {
        if (visible) {
            opened[0] = true
            return@LaunchedEffect
        }
        if (!opened[0]) return@LaunchedEffect
        opened[0] = false
        withFrameNanos { }
        withFrameNanos { }
        runCatching { returnFocusTo.requestFocus() }
    }
}
