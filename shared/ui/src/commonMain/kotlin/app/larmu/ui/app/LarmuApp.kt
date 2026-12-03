package app.larmu.ui.app

import androidx.compose.foundation.layout.ime
import app.larmu.ui.components.SnackbarResult
import app.larmu.ui.editor.EditorScreen
import app.larmu.ui.editor.EditorViewModel
import app.larmu.ui.editor.GroupEditorScreen
import app.larmu.ui.editor.GroupEditorViewModel
import app.larmu.ui.format.TimeFormat
import app.larmu.ui.format.dayUiText
import app.larmu.ui.history.HistoryScreen
import app.larmu.ui.platform.AlarmSync
import app.larmu.ui.conflict.ConflictCase
import app.larmu.ui.conflict.ConflictScreen
import app.larmu.ui.platform.AppPrefs
import app.larmu.ui.platform.GroupAlarmEdit
import app.larmu.ui.platform.LocaleFormat
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import app.larmu.ui.platform.ScheduleDraft
import app.larmu.ui.resources.app_cf_applied
import app.larmu.ui.resources.app_cf_kept
import app.larmu.ui.resources.app_editor_groupForbidden
import app.larmu.ui.resources.app_editor_nothingSaved
import app.larmu.ui.resources.app_editor_saveFailed
import app.larmu.ui.resources.app_entry_underOpen
import app.larmu.ui.resources.app_entry_unknown
import app.larmu.ui.resources.app_entry_unknownKept
import app.larmu.ui.resources.app_savedJoinOff
import app.larmu.ui.resources.app_toast_unjoinedOnly
import app.larmu.ui.resources.app_toast_unjoinedRevokedOnly
import app.larmu.ui.resources.common_view
import app.larmu.ui.resources.da_toast
import app.larmu.ui.resources.login_done
import app.larmu.ui.resources.app_login_devices
import app.larmu.ui.resources.app_login_notReceiving
import app.larmu.ui.resources.res_snackOff
import app.larmu.ui.resources.res_undoStale
import app.larmu.ui.resources.res_undone
import app.larmu.ui.resources.snack_undo
import app.larmu.ui.resources.toast_unjoined
import app.larmu.ui.resources.toast_unjoinedRevoked
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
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
import app.larmu.ui.resources.common_ok
import app.larmu.ui.resources.app_ended_tail
import app.larmu.ui.resources.app_ended_title
import app.larmu.ui.resources.app_ended_unknown
import app.larmu.ui.resources.app_ended_replaced
import app.larmu.ui.resources.app_ended_accountDeleted
import app.larmu.ui.resources.app_ended_deviceRemoved
import app.larmu.ui.resources.app_ended_remote
import app.larmu.ui.resources.app_ended_signedOut
import app.larmu.ui.platform.AccountEnd
import app.larmu.ui.components.DialogText
import app.larmu.ui.components.DialogAction
import app.larmu.ui.components.LarmuDialog
import app.larmu.ui.components.LarmuSnackbarHost
import app.larmu.ui.components.LarmuSnackbarState
import app.larmu.ui.components.LocalOverlayHost
import app.larmu.ui.components.Overlay
import app.larmu.ui.components.OverlayLayer
import app.larmu.ui.components.SubBar
import app.larmu.ui.components.TabItem
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.longDateText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.readiness.HeardSheet
import app.larmu.ui.readiness.ReadinessSheet
import app.larmu.ui.readiness.RingReadinessAskEffect
import app.larmu.ui.glass.glass
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.nav.AppEntry
import app.larmu.ui.nav.EntryOutcome
import app.larmu.ui.nav.LarmuNavHost
import app.larmu.ui.nav.NavEntry
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.PairingTokens
import app.larmu.ui.nav.Route
import app.larmu.ui.nav.isTab
import app.larmu.ui.nav.rememberNavHostState
import app.larmu.ui.nav.rememberNavigator
import app.larmu.ui.nav.tabIndex
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.platform.PlatformPorts
import app.larmu.ui.platform.ProvidePlatformPorts
import app.larmu.ui.platform.TestRingStart
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_placeholder
import app.larmu.ui.resources.app_ready_noScreen
import app.larmu.ui.resources.app_test_failed
import app.larmu.ui.resources.app_test_locked
import app.larmu.ui.resources.edit_title
import app.larmu.ui.resources.edit_titleNew
import app.larmu.ui.resources.fab_add
import app.larmu.ui.resources.head_meOut
import app.larmu.ui.resources.heard_noToast
import app.larmu.ui.resources.heard_okToast
import app.larmu.ui.resources.hist_kicker
import app.larmu.ui.resources.hist_kickerLocal
import app.larmu.ui.resources.hist_title
import app.larmu.ui.resources.inv_declined
import app.larmu.ui.resources.offline_write
import app.larmu.ui.resources.ready_a11yOk
import app.larmu.ui.resources.set_title
import app.larmu.ui.resources.tabs_history
import app.larmu.ui.resources.tabs_today
import app.larmu.ui.resources.tabs_together
import app.larmu.ui.resources.tg_kickerOut
import app.larmu.ui.resources.tg_title
import app.larmu.ui.resources.toast_timeout
import app.larmu.ui.resources.today_title
import app.larmu.ui.result.DraftResultScreen
import app.larmu.ui.settings.DataScreen
import app.larmu.ui.settings.DeleteAccountScreen
import app.larmu.ui.settings.DevicesScreen
import app.larmu.ui.settings.PcSignInScreen
import app.larmu.ui.settings.SettingsScreen
import app.larmu.ui.text.UiText
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.result.ResultScreen
import app.larmu.ui.start.WelcomeScreen
import app.larmu.ui.theme.AppText
import app.larmu.ui.today.TodayScreen
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LarmuTheme
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.theme.pretendardFamily
import app.larmu.ui.together.AccountSheets
import app.larmu.ui.together.AccountSignIn
import app.larmu.ui.together.AccountStep
import app.larmu.ui.together.GroupNewScreen
import app.larmu.ui.together.GroupScreen
import app.larmu.ui.together.InviteScreen
import app.larmu.ui.together.MembersScreen
import app.larmu.ui.together.OpenInviteSheet
import app.larmu.ui.together.TogetherScreen
import app.larmu.ui.settings.LicensesScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource
import app.larmu.ui.today.TodaySelectionBar
import app.larmu.ui.today.rememberTodayModel
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics

/**
 * The app (m4-m5-plan A1): platform ports → the sky of the current hour → theme → root, then the screen host, the
 * floating tab bar with the FAB, snackbars and the online guard. [ports] must be one remembered instance. [inTheme]
 * runs inside the theme (Android: bar icon colours follow the sky). Screens of A2–A8 replace the placeholders.
 * [entry] is an outside way in (O9), applied once over the restored stack; [onEntry] gets its id once it is done.
 * [mode] is the host's starting theme; 계정·설정's choices (A8: theme, 12/24, week start) are applied over it here.
 * [timeChanges] fires when the device's zone or clock changed (Android: TIMEZONE_CHANGED, TIME_SET): now and [zone] are read
 * again at once, as on each return to the app, not at the next minute (DI-06).
 */
@Composable
fun LarmuApp(
    ports: PlatformPorts,
    mode: ThemeMode,
    reduceMotion: Boolean,
    navigator: Navigator = rememberNavigator(),
    clock: Clock = Clock.System,
    zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
    timeChanges: Flow<Unit> = emptyFlow(),
    fontFamily: FontFamily = pretendardFamily(),
    entry: AppEntry? = null,
    onEntry: (String) -> Unit = {},
    inTheme: @Composable () -> Unit = {},
) {
    val prefs = ports.settings.prefs.collectAsStateWithLifecycle().value
    val preferred = remember(ports, prefs.h24, prefs.weekStart) { ports.preferring(prefs) }
    ProvidePlatformPorts(preferred) {
        ProvideViewModelOwner {
            val wall = rememberWallClock(clock, zone, timeChanges)
            val minute = remember(wall) { derivedStateOf { wall.value.minuteOfDay } }
            // Every screen, the editors too, has now's sky (2026-12-02: the editor no longer shows the edited hour's).
            LarmuTheme(SkyStage.ofMinute(minute.value), prefs.theme ?: mode, reduceMotion, fontFamily = fontFamily) {
                inTheme()
                CompositionLocalProvider(LocalMinuteOfDay provides minute, LocalWallClock provides wall, LocalAppClock provides clock) {
                    LarmuRoot { Shell(navigator, entry, onEntry) }
                }
            }
        }
    }
}

/** Local wall-clock minute of the day, ticking on the minute (the sky stage follows it). */
val LocalMinuteOfDay = staticCompositionLocalOf<State<Int>> { error("LocalMinuteOfDay not provided") }

/** Now and the device zone, ticking on the minute: dates, remaining times and the dial's now dot follow it. */
val LocalWallClock = staticCompositionLocalOf<State<WallClock>> { mutableStateOf(WallClock(Clock.System.now(), TimeZone.currentSystemDefault())) } // previews: not ticking

/** The app's clock for state holders that stamp an event (a snackbar's remaining time). */
val LocalAppClock = staticCompositionLocalOf<Clock> { Clock.System }

@Immutable
data class WallClock(val now: Instant, val zone: TimeZone) {
    private val local = now.toLocalDateTime(zone)
    val date: LocalDate get() = local.date
    val minuteOfDay: Int get() = local.hour * 60 + local.minute
}

/**
 * Read on the minute, and at once when [changes] fires or the app comes back to the front (DI-06: a zone changed meanwhile
 * showed the old zone's times until the next minute, and a new alarm started in it).
 */
@Composable
private fun rememberWallClock(clock: Clock, zone: () -> TimeZone, changes: Flow<Unit>): State<WallClock> {
    val state = remember { mutableStateOf(WallClock(clock.now(), zone())) }
    val zoneNow by rememberUpdatedState(zone) // a new lambda from the host is the one read next
    val again = remember { Channel<Unit>(Channel.CONFLATED) }
    LaunchedEffect(changes) { changes.collect { again.trySend(Unit) } }
    LifecycleResumeEffect(again) {
        again.trySend(Unit)
        onPauseOrDispose {}
    }
    LaunchedEffect(clock) {
        while (true) {
            val now = clock.now()
            state.value = WallClock(now, zoneNow())
            val t = now.toLocalDateTime(state.value.zone).time
            withTimeoutOrNull((60_000L - (t.second * 1000L + t.nanosecond / 1_000_000)).coerceAtLeast(1L)) { again.receive() }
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
private fun Shell(navigator: Navigator, entry: AppEntry?, onEntry: (String) -> Unit) {
    val ports = LocalPlatformPorts.current
    val shell = viewModel { ShellViewModel(ports.engine) }
    LifecycleResumeEffect(shell, ports.alarms) {
        shell.onForeground()
        ports.alarms.refresh() // the alarm list again: a ring may have ended or another device changed it
        onPauseOrDispose { }
    }
    val snackbar = remember { LarmuSnackbarState() }
    val scope = rememberCoroutineScope()
    val offline = stringResource(Res.string.offline_write)
    val guard = remember(ports.connectivity, snackbar, scope, offline) { OnlineGuard(ports.connectivity.online, snackbar, scope, offline) }
    // Which readiness sheet is open (the header shield and the 오늘 strip open it; FIRST after the first save).
    var readiness by rememberSaveable { mutableStateOf(ReadinessSheetMode.CLOSED) }
    // The account path (A6): which sheet shows, and where it goes once signed in.
    var accountStep by rememberSaveable { mutableStateOf(AccountStep.NONE) }
    var accountThen by rememberSaveable { mutableStateOf(AccountThen.STAY) }
    // Signed in during this session: Android's notification prompt follows (RingReadinessAsk, P0 2026-12-02).
    var signedInNow by rememberSaveable { mutableStateOf(false) }
    val resources = rememberResourceEnvironment()
    val wall = LocalWallClock.current
    val format = rememberTimeFormat()
    val say: (UiText) -> Unit = { text -> scope.launch { snackbar.show(text.load(resources)) } }
    val snack: (UiText, UiText, suspend () -> Unit) -> Unit = { text, action, onAction ->
        scope.launch {
            if (snackbar.show(text.load(resources), action.load(resources)) == SnackbarResult.ACTION) onAction()
        }
    }
    // [alarmId]: the save result's test, rung the way this device rings that alarm; null: the readiness test, with sound.
    val startTest: (String?) -> Unit = { alarmId ->
        readiness = ReadinessSheetMode.CLOSED
        scope.launch {
            // A2 review M2: only a scheduled test says when it rings.
            say(
                when (val result = shell.startTestRing(alarmId)) {
                    is TestRingStart.Scheduled -> LarmuText.app_test_scheduled(time = format.text(result.at.toLocalDateTime(wall.value.zone).time))
                    TestRingStart.Refused -> UiText.of(Res.string.app_test_failed)
                    TestRingStart.Locked -> UiText.of(Res.string.app_test_locked)
                },
            )
        }
    }
    val start = startMode(ports)
    // 계정으로 시작 → Google at once (no age question since PRD rev 9): one at a time, remembered, not saved. A tap while one is
    // on its way is ignored, its destination too (the first tap's leads).
    val signIn = remember { AccountSignIn() }
    val startAccount: (AccountThen) -> Unit = { then -> signIn.start { accountThen = then } }
    val actions = ShellActions(navigator, shell, start, { readiness = it }, startTest, say, snack, scope, startAccount)
    val host = rememberNavHostState(navigator)
    CompositionLocalProvider(LocalSnackbar provides snackbar, LocalOnlineGuard provides guard) {
        LarmuNavHost(navigator, state = host) { entry -> Screen(entry, actions) }
        ConsentRejections(ports, actions)
        OutsideEntry(entry, navigator, say, onEntry)
        // What belongs to a screen outside the host (the bar, the FAB) leaves and comes with that screen as the host shows
        // it: from the frame it takes a change up, and with a back gesture's commit — not a frame or more ahead, with the stack.
        val top = host.top
        val tabs = listOf(
            TabItem(LarmuIcons.sunrise, stringResource(Res.string.tabs_today)),
            TabItem(LarmuIcons.users, stringResource(Res.string.tabs_together)),
            TabItem(LarmuIcons.history, stringResource(Res.string.tabs_history)),
        )
        val fabLabel = stringResource(Res.string.fab_add)
        Overlay(OverlayLayer.BAR, modal = false) {
            Box(Modifier.fillMaxSize()) {
                // A1 review L6: the keyboard covers the bottom, so the bar and the FAB step aside while it shows.
                val ime = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                val todayIsToday = start == StartMode.TODAY
                val arriving = host.arrivingByBack { showTabBar(it.route, todayIsToday, ime) }
                FloatingTabBar(
                    visible = showTabBar(top.route, todayIsToday = start == StartMode.TODAY, imeVisible = ime),
                    tabs = tabs,
                    selected = navigator.currentTab.tabIndex,
                    onSelect = { navigator.selectTab(Route.tabs[it]) },
                    arriving = arriving,
                    preview = host.tabPreview(navigator.top),
                    fab = {
                        // Pressed, it goes with its screen as the bar does (2026-12-01 사용자 결정: no morph into the dial).
                        Fab(fabLabel, { navigator.push(Route.Edit()) }, LarmuIcons.plus, visible = showFab(top.route, todayIsToday = start == StartMode.TODAY, imeVisible = ime),
                            arriving = arriving, modifier = Modifier.align(Alignment.CenterEnd))
                    },
                )
            }
        }
        ReadinessAndTest(shell, readiness, { readiness = it }, startTest, say)
        // P0 2026-12-02: the notification prompt once alarms ring here or right after sign-in; the readiness sheet when the
        // account brings one while notifications or full-screen alerts are off (a ring would show no screen). Neither over
        // another sheet or dialog (들렸나요, the account path, an invite, an ended account…).
        val idle = LocalOverlayHost.current?.modalOpen != true && readiness == ReadinessSheetMode.CLOSED && accountStep == AccountStep.NONE
        val onTop = navigator.top.route
        RingReadinessAskEffect(
            readiness = shell.readiness.collectAsStateWithLifecycle().value,
            items = ports.alarms.alarms.collectAsStateWithLifecycle().value,
            signedIn = signedInNow,
            saving = onTop is Route.Edit || onTop is Route.Result || onTop is Route.DraftResult || onTop is Route.Conflict,
            idle = idle,
            atRoot = idle && onTop.isTab,
            onPrompt = { ports.permissions.openFix(ReadinessIssue.NOTIFICATIONS) },
            onSheet = { readiness = ReadinessSheetMode.OPEN },
        )
        AccountEndedDialog()
        AccountSheets(accountStep, { accountStep = it }, signIn,
            onSignedIn = { moved, receiving ->
                signedInNow = true
                ports.settings.setOnboarded() // design `finishLogin`: signed in is past the first start
                when (accountThen) {
                    AccountThen.TODAY -> navigator.enter(Route.Today)
                    AccountThen.TOGETHER -> navigator.enter(Route.Together)
                    AccountThen.STAY -> Unit
                }
                // At the plan's limit this device signed in without receiving: said now, with the way to the devices to tidy up.
                if (!receiving) snack(UiText.of(Res.string.app_login_notReceiving), UiText.of(Res.string.app_login_devices)) { navigator.push(Route.Devices) }
                else say(if (moved > 0) LarmuText.login_moved(n = moved) else UiText.of(Res.string.login_done))
            },
        )
        LarmuSnackbarHost(snackbar, bottomOffset = if (top.route.isTab) 100.dp else 16.dp, screen = top.route)
    }
}

@Composable
private fun Screen(entry: NavEntry, actions: ShellActions) {
    val navigator = actions.navigator
    val shell = actions.shell
    val openReadiness = { actions.openReadiness(ReadinessSheetMode.OPEN) }
    when (val route = entry.route) {
        Route.Today -> when (actions.start) {
            StartMode.UNKNOWN -> Unit // the first read of the ledger: neither 첫 시작 nor 오늘 yet
            StartMode.WELCOME -> {
                var opening by rememberSaveable { mutableStateOf(false) }
                WelcomeScreen(onStart = { navigator.push(Route.Edit()) }, onAccount = { actions.startAccount(AccountThen.TODAY) }, onInvite = { opening = true })
                OpenInviteSheet(opening, { opening = false }) { ref -> opening = false; navigator.push(Route.Invite(ref)) }
            }
            StartMode.TODAY -> {
                val wall = LocalWallClock.current.value
                // design `todayKicker` without the sky's name (copy-diet 3 A): 10월 24일 토요일
                val kicker = longDateText(wall.date)
                val today = rememberTodayModel()
                // Selecting (2026-12-02): its bar takes the header's place, pinned while the list scrolls.
                val selecting = today.selection.collectAsStateWithLifecycle().value != null
                TabRoot(kicker, stringResource(Res.string.today_title), navigator, shell, openReadiness, pinned = if (selecting) ({ TodaySelectionBar(today) }) else null) {
                    val issues = shell.readinessIssues.collectAsStateWithLifecycle().value
                    val notices = shell.readiness.collectAsStateWithLifecycle().value.filter { (check, state) -> check.notice && state != ReadinessState.OK }.keys
                    val items = LocalPlatformPorts.current.alarms.alarms.collectAsStateWithLifecycle().value
                    // A change that met a newer one on the server opens its comparison first (I3-5).
                    TodayScreen(issues, onAdd = { navigator.push(Route.Edit()) }, onReadiness = openReadiness, onEdit = { id ->
                        navigator.push(if (items?.firstOrNull { it.id == id }?.sync == AlarmSync.CONFLICT) Route.Conflict(id) else Route.Edit(id))
                    }, model = today, notices = notices)
                }
            }
        }
        is Route.Result -> {
            val ports = LocalPlatformPorts.current
            val items = ports.alarms.alarms.collectAsStateWithLifecycle().value
            ResultScreen(
                item = items?.firstOrNull { it.id == route.alarmId },
                loaded = items != null,
                updated = route.updated,
                first = route.first,
                readiness = shell.readiness.collectAsStateWithLifecycle().value,
                signedIn = ports.account.account.collectAsStateWithLifecycle().value != null,
                onCheckReadiness = { navigator.selectTab(Route.Today); actions.openReadiness(ReadinessSheetMode.FIRST) },
                onDone = { navigator.selectTab(Route.Today) },
                onEditName = { navigator.push(Route.Edit(route.alarmId)) },
                onTest = { actions.startTest(route.alarmId) },
                onGone = { navigator.selectTab(Route.Today) },
            )
        }
        is Route.Conflict -> {
            val ports = LocalPlatformPorts.current
            var case by remember(route) { mutableStateOf<ConflictCase?>(null) }
            var loaded by remember(route) { mutableStateOf(false) }
            LaunchedEffect(route) { case = runCatching { ports.conflicts.conflict(route.alarmId) }.getOrNull(); loaded = true }
            if (!loaded) return
            val shown = case
            if (shown == null) { LaunchedEffect(Unit) { navigator.back() }; return } // sent or dropped meanwhile
            ConflictScreen(shown,
                onApply = { merged ->
                    actions.scope.launch {
                        if (ports.conflicts.apply(route.alarmId, merged)) { navigator.back(); actions.say(UiText.of(Res.string.app_cf_applied)) }
                        else actions.say(UiText.of(Res.string.app_editor_saveFailed))
                    }
                },
                onKeepLatest = {
                    actions.scope.launch {
                        if (ports.conflicts.keepLatest(route.alarmId)) { navigator.back(); actions.say(UiText.of(Res.string.app_cf_kept)) }
                        else actions.say(UiText.of(Res.string.app_editor_saveFailed))
                    }
                },
                // Back to the editor with my edit and its original base (DraftPolicy.reedit, web W2): saved again, the server compares again.
                onReedit = { navigator.back(); navigator.push(Route.Edit(route.alarmId, reedit = true)) },
            )
        }
        is Route.DraftResult -> {
            val ports = LocalPlatformPorts.current
            var shown by remember(route) { mutableStateOf<Pair<ScheduleDraft?, GroupAlarmEdit?>?>(null) }
            LaunchedEffect(route) { shown = ports.schedules.draft(route.alarmId) to (if (route.isNew) null else ports.participation.groupAlarm(route.alarmId)) }
            val (draft, alarm) = shown ?: return
            if (draft == null) { LaunchedEffect(Unit) { navigator.selectTab(Route.Today) }; return } // sent or dropped meanwhile
            DraftResultScreen(route.isNew, draft.rejected, draft.content.rule.localTime, alarm?.rule?.localTime, alarm?.revision, onDone = { navigator.selectTab(Route.Today) })
        }
        Route.Together -> {
            val ports = LocalPlatformPorts.current
            val signedIn = ports.account.account.collectAsStateWithLifecycle().value != null
            val groups = ports.groups.groups.collectAsStateWithLifecycle().value
            LifecycleResumeEffect(ports.groups, signedIn) {
                if (signedIn) ports.groups.refresh() // another member may have changed a group meanwhile
                onPauseOrDispose { }
            }
            var opening by rememberSaveable { mutableStateOf(false) }
            val kicker = if (signedIn) LarmuText.tg_kicker(n = groups?.size ?: 0).resolve() else stringResource(Res.string.tg_kickerOut)
            TabRoot(kicker, stringResource(Res.string.tg_title), navigator, shell, openReadiness) {
                TogetherScreen(
                    onStartAccount = { actions.startAccount(AccountThen.TOGETHER) },
                    onGroup = { navigator.push(Route.Group(it)) },
                    onNewGroup = { navigator.push(Route.GroupNew) },
                    onOpenLink = { opening = true },
                )
            }
            OpenInviteSheet(opening, { opening = false }) { ref -> opening = false; navigator.push(Route.Invite(ref)) }
        }
        is Route.Group -> GroupScreen(
            route.groupId,
            onBack = { navigator.back() },
            onMembers = { navigator.push(Route.Members(route.groupId)) },
            onAlarm = { navigator.push(Route.Edit(it)) },
            onLeft = { text -> navigator.back(); actions.say(text) },
            freshInvite = route.fresh,
        )
        is Route.Members -> MembersScreen(route.groupId, onBack = { navigator.back() })
        Route.GroupNew -> GroupNewScreen(onClose = { navigator.back() }, onCreated = { g -> navigator.replace(Route.Group(g.id, fresh = true)) })
        is Route.Invite -> InviteScreen(
            route.ref,
            onClose = { navigator.back() },
            onDeclined = { navigator.back(); actions.say(UiText.of(Res.string.inv_declined)) },
            onStartAccount = { actions.startAccount(AccountThen.STAY) }, // signed in, the invite shows its group
            onJoined = { id -> navigator.replace(Route.Group(id)) },
        )
        Route.History -> {
            val signedIn = LocalPlatformPorts.current.account.account.collectAsStateWithLifecycle().value != null
            TabRoot(stringResource(if (signedIn) Res.string.hist_kicker else Res.string.hist_kickerLocal), stringResource(Res.string.hist_title), navigator, shell, openReadiness) {
                HistoryScreen()
            }
        }
        Route.Settings -> SettingsScreen(
            readinessIssues = shell.readinessIssues.collectAsStateWithLifecycle().value.size,
            onBack = { navigator.back() },
            onStartAccount = { actions.startAccount(AccountThen.STAY) },
            onDevices = { navigator.push(Route.Devices) },
            onReadiness = openReadiness,
            onData = { navigator.push(Route.Data) },
            onLicenses = { navigator.push(Route.Licenses) },
            onAlarm = { navigator.push(Route.Edit(it)) },
            onSignedOut = { text -> navigator.selectTab(Route.Today); actions.say(text) },
        )
        Route.Devices -> DevicesScreen(onBack = { navigator.back() }, onPcSignIn = { navigator.push(Route.PcSignIn()) })
        is Route.PcSignIn -> PcSignInScreen(
            route.ref,
            onClose = { navigator.back() },
            onStartAccount = { actions.startAccount(AccountThen.STAY) },
            // Only while the camera is the top screen: a frame read as it leaves never replaces what is shown now (Q2 review 1).
            onScanned = { ref -> if (navigator.top.route == Route.PcSignIn()) navigator.replace(Route.PcSignIn(ref)) else PairingTokens.forget(ref) },
            onScanAgain = { if (navigator.top.route is Route.PcSignIn) navigator.replace(Route.PcSignIn()) },
            onDone = { text -> navigator.back(); actions.say(text) },
        )
        Route.Licenses -> LicensesScreen(onBack = { navigator.back() })
        Route.Data -> DataScreen(onBack = { navigator.back() }, onDeleteAccount = { navigator.push(Route.DeleteAccount) })
        Route.DeleteAccount -> DeleteAccountScreen(
            onBack = { navigator.back() },
            onExportFirst = { navigator.back() }, // design `del-export`: back to 내 데이터 (it opened this screen)
            onDone = { text -> navigator.selectTab(Route.Today); actions.say(text) },
        )
        is Route.Edit -> {
            val ports = LocalPlatformPorts.current
            val items = ports.alarms.alarms.collectAsStateWithLifecycle().value
            val signedIn = ports.account.account.collectAsStateWithLifecycle().value != null
            val readiness = shell.readiness.collectAsStateWithLifecycle().value
            val wall = LocalWallClock.current
            val format = rememberTimeFormat()
            val item = route.alarmId?.let { id -> items?.firstOrNull { it.id == id } }
            if (route.alarmId != null && items == null) return // which editor depends on the alarm: wait for the list
            if (route.alarmId != null && item?.group != null) {
                GroupEditorScreen(route.alarmId, item, onClose = { navigator.back() }, onOutcome = { outcome -> afterGroupEdit(outcome, actions, ports, wall.value, format) })
                return
            }
            EditorScreen(
                alarmId = route.alarmId,
                reedit = route.reedit,
                item = item,
                signedIn = signedIn,
                onClose = { navigator.back() },
                onOutcome = { outcome -> afterEdit(outcome, actions, ports, readiness, wall.value, format) },
                onStartAccount = { actions.startAccount(AccountThen.STAY) },
            )
        }
    }
}

/**
 * css `.scr.tabbed`: under the status bar, gutters, room for the tab bar at the bottom; the shield opens the readiness sheet.
 * [pinned] (오늘's selection bar): drawn over the top instead of the header, which keeps its room unseen so the list does not jump.
 */
@Composable
private fun TabRoot(
    kicker: String,
    title: String,
    navigator: Navigator,
    shell: ShellViewModel,
    openReadiness: () -> Unit,
    pinned: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit = { PlaceholderNote(Modifier.padding(top = Dimens.section)) },
) {
    val issues = shell.readinessIssues.collectAsStateWithLifecycle().value
    val account = LocalPlatformPorts.current.account.account.collectAsStateWithLifecycle().value
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.statusBars)
                .padding(start = Dimens.gutter, end = Dimens.gutter, top = 12.dp, bottom = bottom + 118.dp),
        ) {
            if (pinned != null) AppHead(kicker, title, Modifier.alpha(0f).clearAndSetSemantics { })
            else AppHead(kicker, title) {
                val readiness = if (issues.isEmpty()) stringResource(Res.string.ready_a11yOk) else LarmuText.ready_a11yIssues(n = issues.size).resolve()
                GlassIconButton(LarmuIcons.shield, readiness, openReadiness, pip = issues.isNotEmpty())
                val me = if (account == null) stringResource(Res.string.head_meOut) else LarmuText.head_meIn(name = UiText.Raw(account.displayName)).resolve()
                Avatar(account, me, { navigator.push(Route.Settings) })
            }
            content()
        }
        pinned?.invoke()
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

/** The readiness sheet's mode: closed, open, or open after the first save (ready.firstTitle). */
enum class ReadinessSheetMode { CLOSED, OPEN, FIRST }

/**
 * After the editor (design `completeSave`): the first save on this device, one that may not ring on time, or one the
 * OS refused to schedule (A2 review M1: never “예약했어요”) shows the result over 오늘 (readiness offered there); any
 * other save returns to 오늘 with “예약했어요 · {when}” and 실행 취소. Undo restores the saved fields as they were (a new
 * alarm is deleted again).
 */
private fun afterEdit(
    outcome: EditorViewModel.Outcome,
    actions: ShellActions,
    ports: PlatformPorts,
    readiness: Map<ReadinessIssue, ReadinessState>,
    wall: WallClock,
    format: TimeFormat,
) {
    val navigator = actions.navigator
    when (outcome) {
        is EditorViewModel.Outcome.Saved -> {
            val first = !ports.settings.onboarded.value
            ports.settings.setOnboarded()
            val risk = readiness.any { (check, state) -> check != ReadinessIssue.BATTERY_OPTIMIZATION && !check.notice && state != ReadinessState.OK }
            val refused = outcome.item.next?.failed == true || outcome.item.sync == AlarmSync.FAILED
            if (first || risk || refused) {
                navigator.resetTo(Route.Result(outcome.item.id, updated = outcome.updated, first = first))
                return
            }
            navigator.selectTab(Route.Today)
            val next = outcome.item.next
            val text = if (next == null) UiText.of(Res.string.res_snackOff) else {
                val local = next.at.toLocalDateTime(wall.zone)
                LarmuText.res_snack(`when` = LarmuText.app_when(day = dayUiText(local.date, wall.date, ports.localeFormat), time = format.text(local.time)))
            }
            actions.snack(text, UiText.of(Res.string.snack_undo)) {
                val id = outcome.item.id
                val undone = outcome.before?.let { ports.alarms.savePersonal(it) != null } ?: ports.alarms.delete(id)
                actions.say(UiText.of(if (undone) Res.string.res_undone else Res.string.res_undoStale))
            }
        }
        EditorViewModel.Outcome.Deleted -> {
            navigator.selectTab(Route.Today)
            actions.say(UiText.of(Res.string.da_toast))
        }
        EditorViewModel.Outcome.Gone -> navigator.back()
        EditorViewModel.Outcome.Failed -> actions.say(UiText.of(Res.string.app_editor_saveFailed))
        // A6: a new group alarm rings nowhere until members join it — its maker too (edit.groupHint).
        is EditorViewModel.Outcome.GroupCreated -> if (outcome.drafted) navigator.resetTo(Route.DraftResult(outcome.alarmId, isNew = true)) else {
            navigator.selectTab(Route.Today)
            val name = ports.groups.groups.value?.firstOrNull { it.id == outcome.groupId }?.name ?: "—"
            actions.say(LarmuText.app_groupCreated(group = name))
        }
        EditorViewModel.Outcome.Forbidden -> actions.say(UiText.of(Res.string.app_editor_groupForbidden))
    }
}

/**
 * After a group alarm's editor (A4): back to 오늘 with what happened — left (and whether the consents went with it), or the
 * next ring as after any save. No undo: a member's settings go back only through the server (design `save.needConnection`).
 * A change the server must make first keeps the editor open with why (`offline.write`).
 */
private fun afterGroupEdit(outcome: GroupEditorViewModel.Outcome, actions: ShellActions, ports: PlatformPorts, wall: WallClock, format: TimeFormat) {
    val navigator = actions.navigator
    when (outcome) {
        is GroupEditorViewModel.Outcome.Saved -> {
            navigator.selectTab(Route.Today)
            val item = ports.alarms.alarms.value?.firstOrNull { it.id == outcome.alarm.alarmId }
            val next = item?.next?.takeUnless { it.failed }
            actions.say(
                when {
                    // A4 review L2: leaving dropped the scope or snooze changes made with it — say so.
                    outcome.left && outcome.onlyLeft -> UiText.of(if (outcome.revoked) Res.string.app_toast_unjoinedRevokedOnly else Res.string.app_toast_unjoinedOnly)
                    outcome.left -> UiText.of(if (outcome.revoked) Res.string.toast_unjoinedRevoked else Res.string.toast_unjoined)
                    // A6 review L6: an Admin who has not joined saved the schedule — the alarm is on, it just does not ring here.
                    next == null && !outcome.alarm.mine.optedIn && outcome.alarm.rule.enabled -> UiText.of(Res.string.app_savedJoinOff)
                    next == null -> UiText.of(Res.string.res_snackOff)
                    else -> {
                        val local = next.at.toLocalDateTime(wall.zone)
                        LarmuText.res_snack(`when` = LarmuText.app_when(day = dayUiText(local.date, wall.date, ports.localeFormat), time = format.text(local.time)))
                    }
                },
            )
        }
        GroupEditorViewModel.Outcome.NeedsConnection -> actions.say(UiText.of(Res.string.offline_write))
        GroupEditorViewModel.Outcome.NothingSaved -> actions.say(UiText.of(Res.string.app_editor_nothingSaved))
        is GroupEditorViewModel.Outcome.Drafted -> navigator.resetTo(Route.DraftResult(outcome.alarmId, isNew = false))
        is GroupEditorViewModel.Outcome.Conflict -> navigator.resetTo(Route.Conflict(outcome.alarmId))
        GroupEditorViewModel.Outcome.Forbidden -> actions.say(UiText.of(Res.string.app_editor_groupForbidden))
        GroupEditorViewModel.Outcome.Failed -> actions.say(UiText.of(Res.string.app_editor_saveFailed))
        GroupEditorViewModel.Outcome.Gone -> navigator.back()
    }
}

/**
 * O9: an outside entry is applied once — after the saved stack was restored (rememberSaveable runs first), on top of it.
 * The ids already applied are saved too, so a recreated host that is handed the same entry again leaves it alone. It
 * never closes an open screen (A5 review M1): a tab goes under them, with a note. A link that could not be read opens
 * 오늘 with a note — or, with screens open, leaves them as they are and says that instead.
 */
@Composable
private fun OutsideEntry(entry: AppEntry?, navigator: Navigator, say: (UiText) -> Unit, onEntry: (String) -> Unit) {
    var applied by rememberSaveable { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(entry) {
        val e = entry ?: return@LaunchedEffect
        if (e.id !in applied) {
            val route = e.route?.takeIf(AppEntry::allowed)
            when {
                route == null && navigator.backStack.size > 1 -> say(UiText.of(Res.string.app_entry_unknownKept))
                route == null -> { navigator.enter(Route.Today); say(UiText.of(Res.string.app_entry_unknown)) }
                navigator.enter(route) == EntryOutcome.UNDER_OPEN_SCREENS -> say(UiText.of(Res.string.app_entry_underOpen))
            }
            applied = (applied + e.id).takeLast(8)
        }
        onEntry(e.id)
    }
}

/**
 * 재동의 미반영 as it happens (A4, design `onReconnect`): one sentence and 보기 (opens the editor); the card badge, the editor's
 * state line and the result screen say the rest. A refusal the result screen on top already shows is not said again (이관 2:
 * one or the other). Only changes seen while the app runs: what was refused before is on the badge.
 */
@Composable
private fun ConsentRejections(ports: PlatformPorts, actions: ShellActions) {
    val items = ports.alarms.alarms.collectAsStateWithLifecycle().value
    val known = remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(items) {
        val list = items ?: return@LaunchedEffect
        val rejected = list.filter { it.consentRejected }.map { it.id }.toSet()
        val before = known.value
        known.value = rejected
        if (before == null) return@LaunchedEffect
        val onResult = (actions.navigator.top.route as? Route.Result)?.alarmId
        val fresh = list.filter { it.id in rejected && it.id !in before && it.id != onResult }
        if (fresh.isEmpty()) return@LaunchedEffect
        val text = if (fresh.size > 1) LarmuText.consent_casRejectedN(n = fresh.size) else LarmuText.consent_casRejectedOne(name = fresh.single().title)
        actions.snack(text, UiText.of(Res.string.common_view)) { actions.navigator.push(Route.Edit(fresh.first().id)) }
    }
}

/**
 * The floating tab bar: on tab roots, not on 첫 시작 (오늘 not yet itself), and not while the keyboard shows (A1 review
 * L6: it would sit on the keyboard and hide the field).
 */
internal fun showTabBar(top: Route, todayIsToday: Boolean, imeVisible: Boolean): Boolean =
    top.isTab && !(top == Route.Today && !todayIsToday) && !imeVisible

/**
 * The FAB (새 알람): on every tab root (2026-11-29 decision: 오늘·함께·기록), hidden on pushed screens and while the keyboard
 * shows — and on the 오늘 root while it is 첫 시작 ([todayIsToday] false), whose own 알람 만들기 is the way in.
 */
internal fun showFab(top: Route, todayIsToday: Boolean, imeVisible: Boolean): Boolean = showTabBar(top, todayIsToday, imeVisible)

/** What the screens of the shell call back into: navigation, the readiness sheet, the test ring and snackbars. */
private class ShellActions(
    val navigator: Navigator,
    val shell: ShellViewModel,
    val start: StartMode,
    val openReadiness: (ReadinessSheetMode) -> Unit,
    val startTest: (String?) -> Unit,
    val say: (UiText) -> Unit,
    /** A snackbar with one action (실행 취소); the action runs in the shell's scope, after the screen may be gone. */
    val snack: (UiText, UiText, suspend () -> Unit) -> Unit,
    val scope: CoroutineScope,
    /** The account path (sign-in → which alarms move), then where to go; one at a time. */
    val startAccount: (AccountThen) -> Unit,
)

/** Where the account path goes once signed in (design `finishLogin` `then`): 오늘, 함께, or where it started. */
enum class AccountThen { TODAY, TOGETHER, STAY }

/** 오늘 as the first start (design `welcome`), as itself, or not known yet (the ledger is being read). */
private enum class StartMode { UNKNOWN, WELCOME, TODAY }

/** 첫 시작 while nothing was ever saved here and the ledger has no alarm (design: `onboarded || alarms.length`). */
@Composable
private fun startMode(ports: PlatformPorts): StartMode {
    val onboarded = ports.settings.onboarded.collectAsStateWithLifecycle().value
    val items = ports.alarms.alarms.collectAsStateWithLifecycle().value
    return when {
        onboarded -> StartMode.TODAY
        items == null -> StartMode.UNKNOWN
        items.isEmpty() -> StartMode.WELCOME
        else -> StartMode.TODAY
    }
}

/**
 * The readiness sheet and the 1-minute test (FR-002): 해결 opens the system prompt or screen (the state is read again
 * on return), [startTest] schedules the test and closes the sheet with when it rings; when a test has ended, 들렸나요 asks
 * once (a test that rang out unanswered only gets the 10-minute notice).
 */
@Composable
private fun ReadinessAndTest(shell: ShellViewModel, mode: ReadinessSheetMode, onMode: (ReadinessSheetMode) -> Unit, startTest: (String?) -> Unit, say: (UiText) -> Unit) {
    val ports = LocalPlatformPorts.current
    ReadinessSheet(
        visible = mode != ReadinessSheetMode.CLOSED,
        first = mode == ReadinessSheetMode.FIRST,
        states = shell.readiness.collectAsStateWithLifecycle().value,
        onFix = { check -> if (!ports.permissions.openFix(check)) say(UiText.of(Res.string.app_ready_noScreen)) },
        onTest = { startTest(null) },
        onClose = { onMode(ReadinessSheetMode.CLOSED) },
    )
    val ended = shell.endedTestRing.collectAsStateWithLifecycle().value
    LaunchedEffect(ended) {
        if (ended != null && ended.timedOut) {
            shell.answerTestRing(null)
            say(UiText.of(Res.string.toast_timeout))
        }
    }
    HeardSheet(
        visible = ended != null && !ended.timedOut,
        onAnswer = { heard ->
            shell.answerTestRing(heard)
            say(UiText.of(if (heard) Res.string.heard_okToast else Res.string.heard_noToast))
        },
        onDismiss = { shell.answerTestRing(null) },
    )
}

/** The ports with 계정·설정's 12/24 and week start over the platform's (A8); the same instance when neither is set. */
private fun PlatformPorts.preferring(prefs: AppPrefs): PlatformPorts {
    if (prefs.h24 == null && prefs.weekStart == null) return this
    val format = PreferredLocaleFormat(localeFormat, prefs)
    return object : PlatformPorts by this {
        override val localeFormat: LocaleFormat = format
    }
}

/** [base] is the platform's own (the region's default week start for 계정·설정's 지역 기본값). */
internal class PreferredLocaleFormat(val base: LocaleFormat, private val prefs: AppPrefs) : LocaleFormat by base {
    override fun is24Hour() = prefs.h24 ?: base.is24Hour()
    override fun firstDayOfWeek() = prefs.weekStart ?: base.firstDayOfWeek()
}

/** The platform's locale format under 계정·설정's choices. */
internal val LocaleFormat.system: LocaleFormat get() = (this as? PreferredLocaleFormat)?.base ?: this

/**
 * S1-d5: the account ended on this device without this device asking — signed out from another device, this device removed,
 * the account deleted: why, once, then gone ([AccountPort.acknowledgeEnd]). The alarms made before sign-in keep ringing.
 */
@Composable
private fun AccountEndedDialog() {
    val ports = LocalPlatformPorts.current
    val ended = ports.account.ended.collectAsStateWithLifecycle().value
    val why = when (ended?.reason) {
        AccountEnd.Reason.SIGNED_OUT -> Res.string.app_ended_signedOut
        AccountEnd.Reason.REMOTE_SIGN_OUT -> Res.string.app_ended_remote
        AccountEnd.Reason.DEVICE_REMOVED -> Res.string.app_ended_deviceRemoved
        AccountEnd.Reason.ACCOUNT_DELETED -> Res.string.app_ended_accountDeleted
        AccountEnd.Reason.REPLACED -> Res.string.app_ended_replaced
        AccountEnd.Reason.OTHER, null -> Res.string.app_ended_unknown
    }
    LarmuDialog(
        visible = ended != null,
        onDismissRequest = { ports.account.acknowledgeEnd() },
        title = stringResource(Res.string.app_ended_title),
        text = { DialogText(stringResource(why) + " " + stringResource(Res.string.app_ended_tail)) },
        confirm = DialogAction(stringResource(Res.string.common_ok), { ports.account.acknowledgeEnd() }),
    )
}

