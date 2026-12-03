package app.larmu.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import app.larmu.desktop.ring.LarmuMark
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuRoot
import app.larmu.ui.platform.PlatformPorts
import app.larmu.ui.platform.ProvidePlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_desk_quit
import app.larmu.ui.resources.app_desk_quitConfirm
import app.larmu.ui.resources.common_cancel
import app.larmu.ui.sky.SkyBackground
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.LarmuTheme
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import org.jetbrains.compose.resources.stringResource

/**
 * 'Larmu 종료' while an alarm would ring on this PC (review 2-9): quitting means it will not, so it is asked once — 종료 or 취소
 * (Esc and the close button are 취소). Shown while [DesktopGraph.quitAsked], in the app's [language].
 */
@Composable
fun QuitDialog(graph: DesktopGraph, mode: ThemeMode, language: java.util.Locale) {
    val asked by graph.quitAsked.collectAsState()
    if (!asked) return
    val state = rememberDialogState(position = WindowPosition(Alignment.Center), size = DpSize(360.dp, 240.dp))
    DialogWindow(
        onCloseRequest = { graph.answerQuit(false) },
        state = state,
        title = "Larmu",
        icon = remember { LarmuMark.painter() },
        resizable = false,
        onPreviewKeyEvent = { e -> (e.type == KeyEventType.KeyDown && e.key == Key.Escape).also { if (it) graph.answerQuit(false) } },
    ) {
        InAppLanguage(language) { QuitContent(graph.ports, mode, onQuit = { graph.answerQuit(true) }, onCancel = { graph.answerQuit(false) }) }
    }
}

/** The dialog's content (also drawn headless by the tests). */
@Composable
internal fun QuitContent(ports: PlatformPorts, mode: ThemeMode, onQuit: () -> Unit, onCancel: () -> Unit) {
    ProvidePlatformPorts(ports) {
        LarmuTheme(SkyStage.DAWN, mode, reduceMotion = true) {
            LarmuRoot {
                Box(Modifier.fillMaxSize()) {
                    SkyBackground()
                    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Spacer(Modifier.weight(1f))
                        AppText(stringResource(Res.string.app_desk_quitConfirm), Modifier.semantics { heading() }, style = LocalAppTypography.current.titleS,
                            textAlign = TextAlign.Center)
                        Spacer(Modifier.weight(1f))
                        LarmuButton(stringResource(Res.string.app_desk_quit), onQuit, Modifier.fillMaxWidth())
                        LarmuButton(stringResource(Res.string.common_cancel), onCancel, kind = ButtonKind.TEXT)
                    }
                }
            }
        }
    }
}
