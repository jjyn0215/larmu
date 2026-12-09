package app.larmu.desktop.auth

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import app.larmu.desktop.ring.LarmuMark
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuRoot
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.platform.PlatformPorts
import app.larmu.ui.platform.ProvidePlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_desk_google
import app.larmu.ui.resources.app_desk_notMine
import app.larmu.ui.resources.app_desk_qrChecking
import app.larmu.ui.resources.app_desk_qrScan
import app.larmu.ui.resources.app_desk_qrTitle
import app.larmu.ui.resources.app_desk_qrWaiting
import app.larmu.ui.resources.common_close
import app.larmu.ui.resources.common_ok
import app.larmu.ui.resources.login_done
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.LarmuTheme
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import kotlinx.coroutines.delay
import kotlinx.datetime.Clock
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The sign-in window (plan §5.1 데스크톱 화면): the QR, the code in large type, how long the QR still holds as a bar (no counting
 * seconds), one status line (scan with the phone → check the phone), then "Google로 로그인" when the build has it. After a QR
 * sign-in: whose account it is and "내 계정이 아니에요". Opened by AccountPort.signIn; hidden or minimized, it stops asking the
 * server. Esc closes it as the close button does; [mode] is the app's theme (settings, else the system's), [language] the app's
 * language (a change shows here at once).
 */
@Composable
fun SignInWindow(signIn: DesktopSignIn, ports: PlatformPorts, mode: ThemeMode, language: java.util.Locale) {
    val screen by signIn.screens.collectAsState()
    if (screen == DesktopSignIn.Screen.Closed) return
    val state = rememberWindowState(position = WindowPosition(Alignment.Center), size = DpSize(420.dp, 680.dp))
    LaunchedEffect(state.isMinimized) { signIn.qr.visible.value = !state.isMinimized }
    Window(onCloseRequest = signIn::close, state = state, title = "Larmu", icon = remember { LarmuMark.painter() }, resizable = false,
        onPreviewKeyEvent = { e -> (e.type == KeyEventType.KeyDown && e.key == Key.Escape).also { if (it) signIn.close() } }) {
        app.larmu.desktop.InAppLanguage(language) { SignInContent(signIn, screen, ports, mode) }
    }
}

/** The window's content (also drawn headless by the tests). */
@Composable
internal fun SignInContent(signIn: DesktopSignIn, screen: DesktopSignIn.Screen, ports: PlatformPorts, mode: ThemeMode,
                           fontFamily: androidx.compose.ui.text.font.FontFamily? = null) {
    ProvidePlatformPorts(ports) {
        val body: @Composable () -> Unit = {
            // LarmuRoot draws the sky (once: a second one on top cost every frame a full-window gradient more).
            LarmuRoot {
                when (screen) {
                    is DesktopSignIn.Screen.SignedIn -> SignedIn(screen, signIn)
                    else -> Choosing(signIn)
                }
            }
        }
        if (fontFamily != null) LarmuTheme(SkyStage.DAWN, mode, reduceMotion = true, fontFamily = fontFamily, content = body)
        else LarmuTheme(SkyStage.DAWN, mode, reduceMotion = false, content = body)
    }
}

@Composable
private fun Choosing(signIn: DesktopSignIn) {
    val type = LocalAppTypography.current
    val qr by signIn.qr.states.collectAsState()
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        AppText(stringResource(Res.string.app_desk_qrTitle), style = type.titleM, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        when (val s = qr) {
            is QrSignIn.State.Showing -> {
                val image = remember(s.link) { QrCode.bitmap(s.link) }
                // The status line below says what to do with it: the QR itself is not read out a second time.
                Box(Modifier.size(232.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).padding(8.dp)) {
                    Image(image, contentDescription = null, modifier = Modifier.fillMaxSize(), filterQuality = FilterQuality.None)
                }
                AppText(s.code, style = type.titleXl.copy(fontSize = 44.sp, fontWeight = FontWeight(500), letterSpacing = 6.sp), textAlign = TextAlign.Center)
                TimeLeft(s)
                AppText(stringResource(if (s.scanned) Res.string.app_desk_qrChecking else Res.string.app_desk_qrScan), style = type.bodyS,
                    textAlign = TextAlign.Center, color = LocalLiveColors.current.ink2, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            else -> {
                Spacer(Modifier.size(232.dp))
                AppText(stringResource(Res.string.app_desk_qrWaiting), style = type.bodyS, textAlign = TextAlign.Center, color = LocalLiveColors.current.ink2,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
        Spacer(Modifier.weight(1f))
        if (signIn.googleAvailable) {
            LarmuButton(stringResource(Res.string.app_desk_google), signIn::google, Modifier.widthIn(max = 320.dp).fillMaxWidth(), kind = ButtonKind.GLASS)
        }
        LarmuButton(stringResource(Res.string.common_close), signIn::close, kind = ButtonKind.TEXT)
    }
}

/**
 * How long this QR still holds, as a bar (a new one takes its place before it runs out). It moves in [TIME_BAR_STEPS] steps, at
 * most one a second, and only redraws: each step is one frame of the whole window, which a machine without a GPU draws on the
 * CPU (ubuntu-vm 0.1.1: a frame every 250 ms, about 18 % CPU while the window was open).
 */
@Composable
private fun TimeLeft(s: QrSignIn.State.Showing) {
    val total = (s.expiresAt - s.createdAt).coerceAtLeast(1.milliseconds)
    val left = remember(s.expiresAt) { mutableStateOf(s.expiresAt - Clock.System.now()) }
    LaunchedEffect(s.expiresAt) {
        val step = timeBarStep(total)
        while (left.value.isPositive()) {
            delay(step)
            left.value -= step
        }
    }
    val line = LocalLiveColors.current.line
    val ink = LocalLiveColors.current.ink2
    Box(Modifier.widthIn(max = 232.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(line()).drawBehind {
        val fraction = (left.value / total).toFloat().coerceIn(0f, 1f) // read while drawing: a step redraws, nothing recomposes
        drawRect(ink(), size = Size(size.width * fraction, size.height))
    })
}

/** The bar's steps over a QR's life (two seconds each for the server's two minutes). */
internal const val TIME_BAR_STEPS = 60

/** How long the bar stays still: a [TIME_BAR_STEPS]th of the QR's life, never under a second. */
internal fun timeBarStep(total: Duration): Duration = (total / TIME_BAR_STEPS).coerceAtLeast(1.seconds)

/**
 * Whose account it is: by name, or plain 로그인했어요 when the account has no name — never the app's name in its place, which
 * would read as a person's (ja puts さん after a name, glossary).
 */
@Composable
internal fun signedInTitle(displayName: String): String =
    if (displayName.isBlank()) stringResource(Res.string.login_done) else LarmuText.app_desk_signedInAs(name = displayName).resolve()

@Composable
private fun SignedIn(s: DesktopSignIn.Screen.SignedIn, signIn: DesktopSignIn) {
    val type = LocalAppTypography.current
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.weight(1f))
        AppText(signedInTitle(s.account.displayName), style = type.titleM, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        s.account.maskedEmail?.let { AppText(it, style = type.bodyS, textAlign = TextAlign.Center, color = LocalLiveColors.current.ink2) }
        Spacer(Modifier.weight(1f))
        LarmuButton(stringResource(Res.string.common_ok), signIn::close, Modifier.widthIn(max = 320.dp).fillMaxWidth())
        LarmuButton(stringResource(Res.string.app_desk_notMine), signIn::notMine, kind = ButtonKind.TEXT)
    }
}
