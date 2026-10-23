package app.larmu.ui.app

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import app.larmu.ui.components.AppHead
import app.larmu.ui.components.Avatar
import app.larmu.ui.components.Fab
import app.larmu.ui.components.FloatingTabBar
import app.larmu.ui.components.GlassIconButton
import app.larmu.ui.components.LarmuRoot
import app.larmu.ui.components.LarmuSnackbarHost
import app.larmu.ui.components.LarmuSnackbarState
import app.larmu.ui.components.Overlay
import app.larmu.ui.components.OverlayLayer
import app.larmu.ui.components.SubBar
import app.larmu.ui.components.TabItem
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.glass.glass
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.nav.LarmuNavHost
import app.larmu.ui.nav.LocalSharedTransitionScope
import app.larmu.ui.nav.NavEntry
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.nav.isTab
import app.larmu.ui.nav.rememberNavigator
import app.larmu.ui.nav.tabIndex
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.platform.PlatformPorts
import app.larmu.ui.platform.ProvidePlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_placeholder
import app.larmu.ui.resources.edit_title
import app.larmu.ui.resources.edit_titleNew
import app.larmu.ui.resources.fab_add
import app.larmu.ui.resources.head_meOut
import app.larmu.ui.resources.hist_kicker
import app.larmu.ui.resources.hist_kickerLocal
import app.larmu.ui.resources.hist_title
import app.larmu.ui.resources.offline_write
import app.larmu.ui.resources.phase_dawn
import app.larmu.ui.resources.phase_day
import app.larmu.ui.resources.phase_dusk
import app.larmu.ui.resources.phase_night
import app.larmu.ui.resources.ready_a11yOk
import app.larmu.ui.resources.set_title
import app.larmu.ui.resources.tabs_history
import app.larmu.ui.resources.tabs_today
import app.larmu.ui.resources.tabs_together
import app.larmu.ui.resources.tg_kickerOut
import app.larmu.ui.resources.tg_title
import app.larmu.ui.resources.today_title
import app.larmu.ui.text.UiText
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LarmuTheme
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.theme.pretendardFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource

/**
 * The app (m4-m5-plan A1): platform ports → the sky of the current hour → theme → root, then the screen host, the
 * floating tab bar with the FAB, snackbars and the online guard. [ports] must be one remembered instance. [inTheme]
 * runs inside the theme (Android: bar icon colours follow the sky). Screens of A2–A8 replace the placeholders.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun LarmuApp(
    ports: PlatformPorts,
    mode: ThemeMode,
    reduceMotion: Boolean,
    navigator: Navigator = rememberNavigator(),
    clock: Clock = Clock.System,
    zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
    fontFamily: FontFamily = pretendardFamily(),
    inTheme: @Composable () -> Unit = {},
) {
    ProvidePlatformPorts(ports) {
        ProvideViewModelOwner {
            val minute = rememberMinuteOfDay(clock, zone)
            LarmuTheme(SkyStage.ofMinute(minute.value), mode, reduceMotion, fontFamily = fontFamily) {
                inTheme()
                CompositionLocalProvider(LocalMinuteOfDay provides minute) {
                    // One shared transition scope over screens and overlays: the FAB (overlay) can morph into a screen's dial.
                    SharedTransitionLayout(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                            LarmuRoot { Shell(navigator) }
                        }
                    }
                }
            }
        }
    }
}

/** Local wall-clock minute of the day, ticking on the minute (the sky stage and the 오늘 kicker follow it). */
val LocalMinuteOfDay = staticCompositionLocalOf<State<Int>> { error("LocalMinuteOfDay not provided") }

@Composable
private fun rememberMinuteOfDay(clock: Clock, zone: () -> TimeZone): State<Int> {
    fun now(): Pair<Int, Long> {
        val instant = clock.now()
        val t = instant.toLocalDateTime(zone()).time
        return (t.hour * 60 + t.minute) to (60_000L - (t.second * 1000L + t.nanosecond / 1_000_000))
    }
    val state = remember { mutableIntStateOf(now().first) }
    LaunchedEffect(clock) {
        while (true) {
            val (minute, untilNext) = now()
            state.intValue = minute
            delay(untilNext.coerceAtLeast(1L))
        }
    }
    return state
}

/** Android gives the activity's owner; desktop previews and tests get one for this composition. */
@Composable
private fun ProvideViewModelOwner(content: @Composable () -> Unit) {
    if (LocalViewModelStoreOwner.current != null) return content()
    val owner = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}

/** Snackbars of the current screen (one queue for the app, above the tab bar when it shows). */
val LocalSnackbar = staticCompositionLocalOf<LarmuSnackbarState> { error("LocalSnackbar not provided") }

/**
 * design/final `M.requireOnline`: server-only writes (group create/invite/roles/succession/leave, invite accept,
 * device or sharing on, group alarm delete, sign-in) are blocked offline with a reason instead of looking done. Turning
 * things off is never blocked (local first + revocation outbox).
 */
@Stable
class OnlineGuard internal constructor(private val online: StateFlow<Boolean>, private val snackbar: LarmuSnackbarState, private val scope: CoroutineScope, private val offline: String) {
    /** Reasons queued or on screen: repeated taps do not stack the same snackbar (A1 review L2). Main thread only. */
    private val pending = mutableSetOf<String>()

    fun requireOnline(message: String = offline): Boolean {
        if (online.value) return true
        if (snackbar.current?.text == message || !pending.add(message)) return false
        scope.launch {
            try { snackbar.show(message) } finally { pending -= message }
        }
        return false
    }
}

val LocalOnlineGuard = staticCompositionLocalOf<OnlineGuard> { error("LocalOnlineGuard not provided") }

@Composable
private fun Shell(navigator: Navigator) {
    val ports = LocalPlatformPorts.current
    val shell = viewModel { ShellViewModel(ports.engine) }
    LifecycleResumeEffect(shell) {
        shell.onForeground()
        onPauseOrDispose { }
    }
    val snackbar = remember { LarmuSnackbarState() }
    val scope = rememberCoroutineScope()
    val offline = stringResource(Res.string.offline_write)
    val guard = remember(ports.connectivity, snackbar, scope, offline) { OnlineGuard(ports.connectivity.online, snackbar, scope, offline) }
    CompositionLocalProvider(LocalSnackbar provides snackbar, LocalOnlineGuard provides guard) {
        LarmuNavHost(navigator) { entry -> Screen(entry, navigator, shell) }
        val top = navigator.top
        val tabs = listOf(
            TabItem(LarmuIcons.sunrise, stringResource(Res.string.tabs_today)),
            TabItem(LarmuIcons.users, stringResource(Res.string.tabs_together)),
            TabItem(LarmuIcons.history, stringResource(Res.string.tabs_history)),
        )
        val fabLabel = stringResource(Res.string.fab_add)
        Overlay(OverlayLayer.BAR, modal = false) {
            Box(Modifier.fillMaxSize()) {
                FloatingTabBar(
                    visible = top.route.isTab,
                    tabs = tabs,
                    selected = navigator.currentTab.tabIndex,
                    onSelect = { navigator.selectTab(Route.tabs[it]) },
                    fab = { Fab(fabLabel, { navigator.push(Route.Edit()) }, LarmuIcons.plus, visible = top.route == Route.Today) },
                )
            }
        }
        LarmuSnackbarHost(snackbar, bottomOffset = if (top.route.isTab) 100.dp else 16.dp)
    }
}

@Composable
private fun Screen(entry: NavEntry, navigator: Navigator, shell: ShellViewModel) {
    when (val route = entry.route) {
        Route.Today -> TabRoot(phaseName(SkyStage.ofMinute(LocalMinuteOfDay.current.value)), stringResource(Res.string.today_title), navigator, shell)
        Route.Together -> TabRoot(stringResource(Res.string.tg_kickerOut), stringResource(Res.string.tg_title), navigator, shell)
        Route.History -> {
            val signedIn = LocalPlatformPorts.current.account.account.collectAsStateWithLifecycle().value != null
            TabRoot(stringResource(if (signedIn) Res.string.hist_kicker else Res.string.hist_kickerLocal), stringResource(Res.string.hist_title), navigator, shell)
        }
        Route.Settings -> SubScreen(stringResource(Res.string.set_title), navigator)
        is Route.Edit -> SubScreen(stringResource(if (route.alarmId == null) Res.string.edit_titleNew else Res.string.edit_title), navigator)
    }
}

@Composable
private fun phaseName(stage: SkyStage): String = stringResource(
    when (stage) {
        SkyStage.NIGHT -> Res.string.phase_night
        SkyStage.DAWN -> Res.string.phase_dawn
        SkyStage.DAY -> Res.string.phase_day
        SkyStage.DUSK -> Res.string.phase_dusk
    },
)

/** css `.scr.tabbed`: under the status bar, gutters, room for the tab bar at the bottom. */
@Composable
private fun TabRoot(kicker: String, title: String, navigator: Navigator, shell: ShellViewModel) {
    val issues = shell.readinessIssues.collectAsStateWithLifecycle().value
    val account = LocalPlatformPorts.current.account.account.collectAsStateWithLifecycle().value
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val pending = stringResource(Res.string.app_placeholder)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.statusBars)
            .padding(start = Dimens.gutter, end = Dimens.gutter, top = 12.dp, bottom = bottom + 118.dp),
    ) {
        AppHead(kicker, title) {
            val readiness = if (issues.isEmpty()) stringResource(Res.string.ready_a11yOk) else LarmuText.ready_a11yIssues(n = issues.size).resolve()
            // A2 opens the readiness sheet from here.
            GlassIconButton(LarmuIcons.shield, readiness, { scope.launch { snackbar.show(pending) } }, pip = issues.isNotEmpty())
            val me = if (account == null) stringResource(Res.string.head_meOut) else LarmuText.head_meIn(name = UiText.Raw(account.displayName)).resolve()
            Avatar(account, me, { navigator.push(Route.Settings) })
        }
        PlaceholderNote(Modifier.padding(top = Dimens.section))
    }
}

@Composable
private fun SubScreen(title: String, navigator: Navigator) {
    Column(Modifier.fillMaxSize()) {
        SubBar(title, onBack = { navigator.back() })
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Dimens.gutter)) {
            PlaceholderNote(Modifier.padding(top = 12.dp))
        }
    }
}

/** Until the A task that owns the screen lands. */
@Composable
private fun PlaceholderNote(modifier: Modifier) {
    AppText(
        stringResource(Res.string.app_placeholder),
        modifier.fillMaxWidth().glass(Dimens.backdrop.glass, RoundedCornerShape(20.dp)).padding(16.dp),
        style = LocalAppTypography.current.label,
        color = LocalLiveColors.current.ink2,
    )
}
