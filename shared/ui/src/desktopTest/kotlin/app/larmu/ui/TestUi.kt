package app.larmu.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.components.LarmuRoot
import app.larmu.ui.components.LarmuSnackbarState
import app.larmu.ui.platform.GlassCapability
import app.larmu.ui.platform.PlatformPorts
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.ProvidePlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.theme.LarmuTheme
import app.larmu.ui.theme.PretendardWeights
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import kotlinx.coroutines.runBlocking
import java.util.Locale

/**
 * Pretendard from the packaged resource, loaded up front: the desktop `Font(resource)` loads asynchronously and measures
 * with an empty font until then, which would make every “nothing is cut” check pass for the wrong reason.
 */
val TestPretendard: FontFamily by lazy {
    val bytes = runBlocking { Res.readBytes("font/PretendardVariable.ttf") }
    FontFamily(PretendardWeights.map { w -> Font("PretendardVariable-$w", bytes, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w))) })
}

fun glassCapability(blur: Boolean) = object : GlassCapability {
    override fun blurAvailable() = blur
}

@Composable
fun TestScreen(
    stage: SkyStage = SkyStage.DAWN,
    mode: ThemeMode = ThemeMode.FOLLOW_SKY,
    reduceMotion: Boolean = false,
    ports: PlatformPorts = remember { PreviewPorts() }, // remembered like the app's: a new instance would recompose everything
    content: @Composable () -> Unit,
) {
    ProvideResumedLifecycle {
        ProvidePlatformPorts(ports) {
            // The app's snackbar queue (LarmuApp provides it): a screen shown alone may say something too (a link that did not open).
            CompositionLocalProvider(LocalSnackbar provides remember { LarmuSnackbarState() }) {
                LarmuTheme(stage, mode, reduceMotion, fontFamily = TestPretendard) {
                    LarmuRoot(content = content)
                }
            }
        }
    }
}

/** The skiko test host has no lifecycle owner (a desktop window and an Android activity do): a resumed one. */
@Composable
fun ProvideResumedLifecycle(content: @Composable () -> Unit) {
    val owner = remember {
        object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
    }
    CompositionLocalProvider(LocalLifecycleOwner provides owner, content = content)
}

fun <T> withLocale(tag: String, block: () -> T): T {
    val default = Locale.getDefault()
    Locale.setDefault(Locale.forLanguageTag(tag))
    try {
        return block()
    } finally {
        Locale.setDefault(default)
    }
}

/** Accessible name as TalkBack reads it: content description, else the (merged) text. */
val SemanticsNode.accessibleName: String
    get() = (config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text })
        .joinToString(" ").trim()

fun SemanticsNode.textLayout(): TextLayoutResult? {
    val results = mutableListOf<TextLayoutResult>()
    config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
    return results.firstOrNull()
}

/**
 * Per-test time limit (2026-11-30: a deadlocked UI test held the shared build lock for 39 minutes). A test that takes longer
 * fails with the stack of the thread it is stuck in; the desktopTest task has its own limit (build.gradle.kts) for the rest.
 */
fun hangGuard(): org.junit.rules.Timeout =
    org.junit.rules.Timeout.builder().withTimeout(5, java.util.concurrent.TimeUnit.MINUTES).withLookingForStuckThread(true).build()
