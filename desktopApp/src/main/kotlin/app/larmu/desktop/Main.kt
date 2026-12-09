package app.larmu.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.WindowState
import app.larmu.desktop.auth.SignInWindow
import app.larmu.desktop.linux.X11Activation
import app.larmu.desktop.ring.LarmuMark
import app.larmu.desktop.ring.RingWindows
import app.larmu.desktop.ring.contractString
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_desk_closedNotice
import app.larmu.ui.resources.app_desk_open
import app.larmu.ui.resources.app_desk_quit
import org.jetbrains.compose.resources.getString
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.text.LanguageTags
import app.larmu.ui.text.ProvideAppLanguage
import app.larmu.ui.theme.ThemeMode
import java.awt.Dimension
import java.util.Locale
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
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
    val instance = try {
        SingleInstance.acquire(paths.runtime) ?: return // the running one shows its window
    } catch (e: IllegalStateException) {
        System.err.println("larmu: ${e.message}") // the runtime directory is not this user's own (review 2-6): not started
        exitProcess(1)
    }
    useDesktopId()
    val graph = DesktopGraph(paths, verbose = options.verbose)
    applyLanguage(graph.settings.prefs.value.language)
    graph.start()
    val raise = WindowRaise()
    instance.listen { startupId -> raise.request(startupId) }
    application(exitProcessOnExit = false) {
        var visible by remember { mutableStateOf(!options.background) }
        val raised by raise.requests.collectAsState()
        LaunchedEffect(raised) { if (raised > 0) visible = true }
        LaunchedEffect(Unit) {
            graph.quit = ::exitApplication
            // No window open (hidden to the tray, --background) is not the end: alarms ring from the engine until 종료. The
            // application's recomposer ends once no effect runs, so this one stays until exitApplication removes it.
            awaitCancellation()
        }
        // The app's language for every window, the main one and those over it (ring, sign-in, quit) — each is its own composition,
        // so each is wrapped (review L3): a change in 설정 shows in all of them at once. The JVM default first (Compose resources
        // and java.time read it), here so it holds while the main window is hidden too.
        val prefs by graph.settings.prefs.collectAsState()
        val shown = remember(prefs.language) { applyLanguage(prefs.language) }
        val tray = trayIcon(shown, onOpen = raise::request, onQuit = graph::requestQuit, log = { name -> graph.host.log.event(name, emptyMap()) })
        // Up to 480×800, never larger than the usable area of the screen it opens on (1366×768 at 150 %: about 911×480).
        val area = remember { workArea() }
        val windowState = remember { fitWindow(area, 480, 800).let { (size, position) -> WindowState(size = size, position = position) } }
        // Review 2-10: hidden (closed to the tray, started with --background) the window and its composition are gone, so
        // nothing draws or animates while only the engine runs; shown again, the app starts at 오늘.
        if (visible) Window(
            // U1: the process stays so alarms ring; without "ring with the window closed" closing quits. Where there is no tray to
            // show the app is still there, it says so once.
            onCloseRequest = {
                val stays = graph.windowClosed(tray) {
                    graph.rings?.notifications?.notice(contractString { getString(Res.string.app_desk_closedNotice) }) == true
                }
                if (stays) visible = false else exitApplication()
            },
            title = "Larmu",
            icon = remember { LarmuMark.painter() },
            state = windowState,
            onPreviewKeyEvent = { e ->
                e.type == KeyEventType.KeyDown && (e.key == Key.Escape || (e.isAltPressed && e.key == Key.DirectionLeft)) && graph.ports.back.back()
            },
        ) {
            LaunchedEffect(Unit) { window.minimumSize = mainMinimum(area) }
            // Shown, or asked again while shown (behind other windows, minimized): to the front — and, asked by a later start
            // or 열기, activated as the window manager allows it (GNOME only flags a window that raises itself).
            LaunchedEffect(raised) {
                windowState.isMinimized = false
                window.toFront()
                window.requestFocus()
                if (raised > 0) activate(window, raise.takeStartupId())
                graph.sync.poke()
            }
            DesktopAppContent(graph, shown)
        }
        val theme = prefs.theme
        val mode = theme ?: if (isSystemInDarkTheme()) ThemeMode.ALWAYS_DARK else ThemeMode.FOLLOW_SKY
        SignInWindow(graph.signIn, graph.ports, mode, shown)
        QuitDialog(graph, mode, shown)
        graph.rings?.let { rings ->
            RingWindows(rings, { graph.ringing }, graph.ports, graph.ports.connectivity.online, theme, shown, graph.ringReports.reaches)
        }
    }
    // Quit (the tray, settings, or closing with "ring with the window closed" off): engine, buses and the lock end here.
    graph.close()
    instance.close()
    exitProcess(0)
}

/**
 * The tray icon with 열기 and Larmu 종료 (an AWT tray icon, so a tray that refuses it — none running, a broken one — only means no
 * icon: review 2-10), its menu in the app's language [language] (again when it changes). True while it is shown.
 */
@Composable
private fun trayIcon(language: Locale, onOpen: () -> Unit, onQuit: () -> Unit, log: (String) -> Unit): Boolean {
    var menu by remember { mutableStateOf<Pair<java.awt.MenuItem, java.awt.MenuItem>?>(null) }
    DisposableEffect(Unit) {
        var items: Pair<java.awt.MenuItem, java.awt.MenuItem>? = null
        val icon = runCatching {
            check(java.awt.SystemTray.isSupported()) { "no tray" }
            val open = java.awt.MenuItem(contractString { getString(Res.string.app_desk_open) }).apply { addActionListener { onOpen() } }
            val quit = java.awt.MenuItem(contractString { getString(Res.string.app_desk_quit) }).apply { addActionListener { onQuit() } }
            val image = LarmuMark.painter().toAwtImage(Density(1f), LayoutDirection.Ltr, Size(64f, 64f))
            val popup = java.awt.PopupMenu().apply { add(open); add(quit) }
            java.awt.TrayIcon(image, "Larmu", popup).apply { isImageAutoSize = true; addActionListener { onOpen() } }
                .also { java.awt.SystemTray.getSystemTray().add(it); items = open to quit }
        }.onFailure { log("TRAY_UNAVAILABLE") }.getOrNull()
        menu = items
        onDispose { icon?.let { runCatching { java.awt.SystemTray.getSystemTray().remove(it) } } }
    }
    LaunchedEffect(language, menu) {
        val (open, quit) = menu ?: return@LaunchedEffect
        open.label = getString(Res.string.app_desk_open)
        quit.label = getString(Res.string.app_desk_quit)
    }
    return menu != null
}

/**
 * [X11Activation] for [window], with [startupId] the later start's launch. A window just shown (it was hidden to the tray or
 * started with --background) is first left a moment to be mapped and managed: a request about an unmanaged window is dropped.
 */
private suspend fun activate(window: java.awt.Window, startupId: String?) {
    if (!window.isShowing) {
        withTimeoutOrNull(2.seconds) { while (!window.isShowing) delay(20) } ?: return
        delay(200)
    }
    X11Activation.activate(window, startupId)
}

/** A window's content in the app's language [shown] (lang-flicker's [ProvideAppLanguage]; each window is its own composition). */
@Composable
internal fun InAppLanguage(shown: Locale, content: @Composable () -> Unit) = ProvideAppLanguage(shown.toLanguageTag(), layoutDirection(shown), content)

/**
 * Review 2-5: the windows carry the app's desktop ID as their WM_CLASS (`app.larmu`, the menu entry's StartupWMClass), so the
 * shell groups them under Larmu's entry and icon. AWT's X11 toolkit keeps it in a private field (opened for it by the launcher's
 * `--add-opens java.desktop/sun.awt.X11`); without it the default class stays.
 */
private fun useDesktopId() {
    runCatching {
        val toolkit = java.awt.Toolkit.getDefaultToolkit()
        val field = toolkit.javaClass.getDeclaredField("awtAppClassName")
        field.isAccessible = true
        field.set(toolkit, DESKTOP_ID)
    }
}

const val DESKTOP_ID = "app.larmu"

/**
 * The shared app over the desktop ports; the mouse back button goes back too. A language change composes the screens again in
 * it and keeps what they remember — the open screen, its scroll (lang-flicker's [ProvideAppLanguage], no longer a `key` that
 * started the app over at 오늘). A zone change or a wake reads now and the zone again at once ([DesktopGraph.timeChanges];
 * the window coming to the front does too, its lifecycle resumes).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DesktopAppContent(graph: DesktopGraph, shown: Locale) {
    val mode = if (isSystemInDarkTheme()) ThemeMode.ALWAYS_DARK else ThemeMode.FOLLOW_SKY
    Box(Modifier.fillMaxSize().onPointerEvent(PointerEventType.Press) { e -> if (e.button == PointerButton.Back) graph.ports.back.back() }) {
        InAppLanguage(shown) {
            LarmuApp(graph.ports, mode, reduceMotion = false, timeChanges = graph.timeChanges)
        }
    }
}

private val systemLocale: Locale = Locale.getDefault()

/** 계정·설정's language (A8) over the system's as the JVM default ([appLocale]): Compose resources and java.time read it. */
fun applyLanguage(language: String?): Locale = appLocale(language, systemLocale).also { Locale.setDefault(it) }

/**
 * The locale the app runs in (i18n S1, docs/i18n-plan.md 2.3): a chosen app language ID as its platform tag
 * ([LanguageTags.platformTag]: Chinese with a region of its script, the system's when it is one, since Compose resources have
 * no script qualifier); none, or one this build does not offer, follows [system] — Chinese whose region is the other script's
 * corrected ([LanguageTags.followSystem]: zh-Hans-HK → zh-Hans-CN), anything else as the system has it.
 */
internal fun appLocale(language: String?, system: Locale): Locale {
    val id = language?.let { LanguageTags.resolve(it) }
    val tag = if (id != null) LanguageTags.platformTag(id, system.country) else LanguageTags.followSystem(system.toLanguageTag())
    return tag?.let(Locale::forLanguageTag) ?: system
}

/** [locale]'s text direction, for the composition (the window keeps the one it was made with). */
internal fun layoutDirection(locale: Locale): LayoutDirection =
    if (java.awt.ComponentOrientation.getOrientation(locale).isLeftToRight) LayoutDirection.Ltr else LayoutDirection.Rtl
