package app.larmu.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.window.Tray
import app.larmu.desktop.auth.SignInWindow
import app.larmu.desktop.ring.LarmuMark
import app.larmu.desktop.ring.RingWindows
import app.larmu.desktop.ring.contractString
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_desk_closedNotice
import app.larmu.ui.resources.app_desk_open
import app.larmu.ui.resources.app_desk_quit
import org.jetbrains.compose.resources.getString
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.theme.ThemeMode
import java.awt.Dimension
import java.util.Locale
import kotlin.system.exitProcess

/** Command line (plan §2, §6): `--background` starts with the window hidden (autostart), `--self-check` checks the install. */
data class Options(val background: Boolean = false, val selfCheck: Boolean = false, val verbose: Boolean = false) {
    companion object {
        fun parse(args: Array<String>) = Options(
            background = "--background" in args,
            selfCheck = "--self-check" in args,
            verbose = "--verbose" in args,
        )
    }
}

fun main(args: Array<String>) {
    val options = Options.parse(args)
    val paths = DesktopPaths()
    if (options.selfCheck) exitProcess(SelfCheck.run(paths))
    val instance = SingleInstance.acquire(paths.runtime) ?: return // the running one shows its window
    val graph = DesktopGraph(paths, verbose = options.verbose)
    applyLanguage(graph.settings.prefs.value.language)
    graph.start()
    application(exitProcessOnExit = false) {
        var visible by remember { mutableStateOf(!options.background) }
        val tray = remember { java.awt.SystemTray.isSupported() }
        LaunchedEffect(Unit) {
            graph.quit = ::exitApplication
            instance.listen { visible = true }
        }
        if (tray) {
            val open = remember { contractString { getString(Res.string.app_desk_open) } }
            val quit = remember { contractString { getString(Res.string.app_desk_quit) } }
            Tray(icon = remember { LarmuMark.painter() }, tooltip = "Larmu", onAction = { visible = true }, menu = {
                Item(open, onClick = { visible = true })
                Item(quit, onClick = ::exitApplication)
            })
        }
        Window(
            // U1: the process stays so alarms ring; without "ring with the window closed" closing quits. Where there is no tray to
            // show the app is still there, it says so once.
            onCloseRequest = {
                val stays = graph.windowClosed(tray) {
                    graph.rings?.notifications?.notice(contractString { getString(Res.string.app_desk_closedNotice) }) == true
                }
                if (stays) visible = false else exitApplication()
            },
            visible = visible,
            title = "Larmu",
            icon = remember { LarmuMark.painter() },
            state = rememberWindowState(size = DpSize(480.dp, 800.dp)),
            onPreviewKeyEvent = { e ->
                e.type == KeyEventType.KeyDown && (e.key == Key.Escape || (e.isAltPressed && e.key == Key.DirectionLeft)) && graph.ports.back.back()
            },
        ) {
            LaunchedEffect(Unit) { window.minimumSize = Dimension(400, 640) }
            LaunchedEffect(visible) { if (visible) { window.toFront(); graph.sync.poke() } }
            DesktopAppContent(graph)
        }
        val theme = graph.settings.prefs.collectAsState().value.theme
        SignInWindow(graph.signIn, graph.ports, theme ?: if (isSystemInDarkTheme()) ThemeMode.ALWAYS_DARK else ThemeMode.FOLLOW_SKY)
        graph.rings?.let { rings ->
            RingWindows(rings, { graph.ringing }, graph.ports, graph.ports.connectivity.online) { graph.settings.prefs.value.theme }
        }
    }
    // Quit (the tray, settings, or closing with "ring with the window closed" off): engine, buses and the lock end here.
    graph.close()
    instance.close()
    exitProcess(0)
}

/** The shared app over the desktop ports; the mouse back button goes back too. A language change re-reads the strings. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DesktopAppContent(graph: DesktopGraph) {
    val language = graph.settings.prefs.collectAsState().value.language
    val mode = if (isSystemInDarkTheme()) ThemeMode.ALWAYS_DARK else ThemeMode.FOLLOW_SKY
    Box(Modifier.fillMaxSize().onPointerEvent(PointerEventType.Press) { e -> if (e.button == PointerButton.Back) graph.ports.back.back() }) {
        key(language) {
            applyLanguage(language)
            LarmuApp(graph.ports, mode, reduceMotion = false)
        }
    }
}

private val systemLocale: Locale = Locale.getDefault()

/** 계정·설정's language (A8) over the system's: Compose resources and java.time read the JVM default locale. */
fun applyLanguage(language: String?) {
    Locale.setDefault(language?.let { Locale.forLanguageTag(it) } ?: systemLocale)
}
