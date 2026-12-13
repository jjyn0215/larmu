package app.larmu.desktop

import app.larmu.desktop.engine.DesktopEngineHost
import app.larmu.desktop.engine.DesktopEngineLog
import app.larmu.desktop.engine.DesktopRinging
import app.larmu.desktop.engine.DesktopTestRings
import app.larmu.desktop.engine.RingPresenter
import app.larmu.desktop.linux.Autostart
import app.larmu.desktop.linux.Commands
import app.larmu.desktop.linux.DesktopReadiness
import app.larmu.desktop.linux.LogindSleepWatcher
import app.larmu.desktop.linux.ZoneWatcher
import app.larmu.desktop.ring.DesktopRings
import app.larmu.desktop.ui.DesktopAlarmsPort
import app.larmu.desktop.ui.DesktopAppSettings
import app.larmu.desktop.ui.DesktopEnginePort
import app.larmu.desktop.ui.DesktopPlatformPorts
import app.larmu.desktop.ui.PermissionPort
import app.larmu.client.EventStream
import app.larmu.desktop.auth.DesktopSignIn
import app.larmu.desktop.auth.QrSignIn
import app.larmu.desktop.auth.SecretStore
import app.larmu.desktop.net.DesktopAccountGraph
import app.larmu.desktop.net.DesktopAccountPort
import app.larmu.desktop.net.DesktopNetwork
import app.larmu.desktop.net.DesktopConnectivity
import app.larmu.desktop.net.DesktopSync
import app.larmu.desktop.net.DesktopRingReports
import app.larmu.desktop.net.FileMemberships
import app.larmu.desktop.net.UpdateCheck
import app.larmu.desktop.ui.runner
import app.larmu.engine.EngineCore
import app.larmu.engine.RingRequest
import app.larmu.net.AccountDevicesPort
import app.larmu.net.AccountGroupSchedulePort
import app.larmu.net.AccountGroupsPort
import app.larmu.net.IdTokenSource
import app.larmu.ui.AccountPendingPort
import app.larmu.ui.AccountRightsPort
import app.larmu.ui.EngineConflictPort
import app.larmu.ui.ThisDeviceData
import app.larmu.ui.EngineParticipationPort
import app.larmu.ui.platform.DeviceKind
import app.larmu.ui.platform.DeviceRow
import io.ktor.client.HttpClient
import app.larmu.ui.platform.DesktopLinkPort
import app.larmu.ui.platform.LinkPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import app.larmu.engine.StopReason
import app.larmu.engine.event
import app.larmu.ui.platform.DesktopSettings
import app.larmu.ui.platform.ReadinessIssue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.file.Path

/**
 * The desktop app's process-wide objects (plan §1): files, the engine and its ledger, the ring presentation, the ports the
 * screens use. [ledger] null keeps the ledger in memory (`--self-check`, tests); [systemWatchers] false leaves logind, the
 * time zone, D-Bus notifications and the sound out (tests, `--self-check`).
 */
class DesktopGraph(
    val paths: DesktopPaths,
    ledger: Path? = paths.ledger,
    verbose: Boolean = false,
    private val systemWatchers: Boolean = true,
    commands: Commands = Commands.SYSTEM,
    /** The account side's transport and sign-in (tests: a mock server, dev tokens). */
    http: HttpClient = DesktopNetwork.defaultHttp(),
    baseUrl: String = DesktopBuildConfig.API_BASE_URL,
    tokens: IdTokenSource? = null,
    secrets: SecretStore? = null,
    refreshRetries: List<kotlin.time.Duration>? = null,
    /** How pages and mails open, in the scope given (tests: steps faked); the desktop's `xdg-open`, else AWT. */
    linkPort: (CoroutineScope) -> LinkPort = { DesktopLinkPort(it) },
) : AutoCloseable {
    /**
     * The openings' scope (the policies, the contact, the sign-in's browser): the app's, so they outlive the screen that asked
     * ([LinkPort]), and ended first in [close], so none goes on to AWT while the app shuts down (review of legal-followup, M2).
     */
    private val linkScope: CoroutineScope = DesktopLinkPort.newScope()
    val links: LinkPort = linkPort(linkScope)

    val appPrefs = PrefsFile(paths.config.resolve("settings.properties"))
    val tests = DesktopTestRings(PrefsFile(paths.data.resolve("tests.properties")))

    lateinit var ringing: DesktopRinging
        private set

    /** Until [rings] exists (or without a display): a ring is only recorded. */
    private val quiet = object : RingPresenter {
        override fun show(request: RingRequest) = false
        override fun hide(occurrenceId: String, reason: StopReason) = Unit
    }
    @Volatile private var presenter: RingPresenter = quiet

    @Volatile private var signedIn: (String) -> Boolean = { false }

    /** Set once the account side exists ([ringReports]); a ring before that is not reported. */
    @Volatile private var reports: app.larmu.desktop.engine.RingReports? = null

    val host = DesktopEngineHost(
        ledgerFile = ledger?.also { DesktopPaths.privateDir(it.parent) },
        ringing = { h -> DesktopRinging(h, { reports }) { presenter }.also { ringing = it } },
        log = DesktopEngineLog(paths.state.resolve("engine.log"), verbose),
        signedIn = { ns -> signedIn(ns) },
    )

    /** The window, the sound and the notification of each ring (null: not shown, `--self-check` and tests). */
    val rings: DesktopRings? = if (systemWatchers) DesktopRings(host, { ringing }, tests, toneDir = paths.runtime,
        onActed = { account.send() }, narrow = { id -> narrowHeld(id) }, groupNames = { groupNames() }).also { presenter = it } else null

    val autostart = Autostart(paths.autostart)

    private val keepRunningState = MutableStateFlow(appPrefs.get(KEEP_RUNNING) != "false")
    /** U1: closing the window keeps the app (and its alarms) running; on by default. */
    val keepRunning: StateFlow<Boolean> = keepRunningState.asStateFlow()

    fun setKeepRunning(on: Boolean) {
        appPrefs.edit { it[KEEP_RUNNING] = on.toString() }
        keepRunningState.value = on
    }

    /** Set by the window layer: ends the app (the tray's and the settings' 종료, once confirmed). */
    @Volatile var quit: () -> Unit = {}

    private val quitAskedState = MutableStateFlow(false)
    /** Review 2-9: 'Larmu 종료' was chosen while an alarm would ring here — the window layer asks first. */
    val quitAsked: StateFlow<Boolean> = quitAskedState.asStateFlow()

    /** 'Larmu 종료' (tray, settings): at once when nothing would ring here, else asked first (quit, nothing rings). */
    fun requestQuit() { if (alarmsAhead()) quitAskedState.value = true else quit() }

    fun answerQuit(quitNow: Boolean) {
        quitAskedState.value = false
        if (quitNow) quit()
    }

    /** An alarm is set to ring on this PC (on, with a next ring the engine scheduled). */
    fun alarmsAhead(): Boolean = alarms.alarms.value.orEmpty().any { it.enabled && it.next?.failed == false }

    /**
     * Plan §6.1: 새 버전이 있어요 — a packaged app reads the Linux repository's updates/linux.json once a day (null: a Gradle run,
     * an AppImage, tests and `--self-check`).
     */
    val updates: UpdateCheck? = if (systemWatchers && UpdateCheck.installedFromPackage()) UpdateCheck.urlFor(baseUrl)?.let { url ->
        UpdateCheck(http, url, DesktopBuildConfig.APP_VERSION, appPrefs, onFound = { v -> host.log.event("UPDATE_AVAILABLE", mapOf("version" to v)) })
    } else null

    private val autostartState = MutableStateFlow(autostart.enabled())
    val desktopSettings: DesktopSettings = object : DesktopSettings {
        override val keepRunning: StateFlow<Boolean> = this@DesktopGraph.keepRunning
        override fun setKeepRunning(on: Boolean) = this@DesktopGraph.setKeepRunning(on)
        override val autostart: StateFlow<Boolean> = autostartState.asStateFlow()
        override val autostartAvailable: Boolean get() = this@DesktopGraph.autostart.available
        override fun setAutostart(on: Boolean): Boolean = this@DesktopGraph.autostart.set(on).also { autostartState.value = this@DesktopGraph.autostart.enabled() }
        override fun quit() = this@DesktopGraph.requestQuit()
        override val secretsInFile: Boolean get() = network.secrets.kind == app.larmu.desktop.auth.SecretStore.Kind.FILE
        override val newVersion: StateFlow<String?> = updates?.newVersion ?: MutableStateFlow(null)
    }
    val settings = DesktopAppSettings(appPrefs, DesktopBuildConfig.APP_VERSION, desktopSettings)

    val readiness = DesktopReadiness({ rings?.notifications }, { autostart.enabled() }, { keepRunning.value }, commands, soundFailed = { rings?.soundFailed == true })

    /** The account: session, API client, sign-in core (L8), the shared sync and server-backed ports over it (L9). */
    val network: DesktopNetwork = DesktopNetwork(paths, appPrefs, host, { settings.prefs.value }, http, secrets ?: SecretStore.open(paths.config), baseUrl, tokens, refreshRetries,
        links = links)
    val memberships = FileMemberships(PrefsFile(paths.data.resolve("memberships.properties")))
    val alarms: DesktopAlarmsPort = DesktopAlarmsPort(host, tests, groupNames = ::groupNames, writes = { account.send() })
    val account: DesktopAccountGraph = DesktopAccountGraph(network, memberships) { alarms.refresh(); history.refresh() }
    /** PRD 7.3: the rings shown here reported to the server (ringing-report), and its answers' group reach for the ring window. */
    val ringReports: DesktopRingReports = DesktopRingReports(network.scope, host, network.store, network.ledger, { network.api.acks(it) },
        send = { account.send() }, stillRinging = { r -> ringing.showing(r) }, log = host.log)
    val sync: DesktopSync = DesktopSync(network.scope, account, EventStream(network.http, baseUrl, network.account), log = { name, fields -> host.log.event(name, fields) })
    /** Q3: the sign-in window — the QR a signed-in phone approves, Google in the browser below it. */
    val signIn: DesktopSignIn = DesktopSignIn(network, QrSignIn({ network.api }, network::facts, { network.store.installationId }))
    val enginePort: DesktopEnginePort = DesktopEnginePort(host, tests, readiness::states)
    private val history: app.larmu.desktop.ui.DesktopHistoryPort get() = ports.history

    private fun groupNames(): Map<String, String> = network.store.session.value?.let { memberships.names(it.userId) }.orEmpty()

    /**
     * 나만 on a held group action (ring-ux D): narrowed between two passes of the signed-in account's sender (never while a pass
     * may be sending that row), as Android's ActionSend.narrow; false once it was due or sent.
     */
    private suspend fun narrowHeld(occurrenceId: String): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val narrow = { host.call { core -> core.narrowHeld(occurrenceId) } }
        val userId = network.store.session.value?.userId
        if (userId == null) narrow() else network.outbox(userId).betweenPasses(kotlin.time.Duration.parse("3s"), narrow) ?: false
    }

    /** 소리 고르기's preview: its own player, so a ring that comes meanwhile keeps its sound. */
    val soundPreview: app.larmu.desktop.ring.DesktopSoundPort? =
        if (systemWatchers) app.larmu.desktop.ring.DesktopSoundPort(app.larmu.desktop.ring.TonePlayer(toneDir = paths.runtime, ramped = false)) else null

    /** Review 2-10: online as NetworkManager (or the interfaces) say; the system watchers off (tests), always online. */
    val connectivity: DesktopConnectivity? = if (systemWatchers) DesktopConnectivity.system() else null

    val ports: DesktopPlatformPorts = DesktopPlatformPorts(
        host, tests, settings, enginePort, alarms,
        permissions = PermissionPort { check -> fix(check, commands) },
        connectivity = connectivity ?: app.larmu.desktop.ui.AlwaysOnline,
        sounds = soundPreview ?: app.larmu.ui.platform.SoundPort.None,
        links = links,
        account = DesktopAccountPort(network, tests, signIn, onSignedIn = { sync.poke() }, onSent = { account.send() }),
        participation = EngineParticipationPort(host.runner(), alarms, ::groupNames),
        groups = AccountGroupsPort(account),
        schedules = AccountGroupSchedulePort(account),
        devices = AccountDevicesPort(DeviceRow("this", DesktopNetwork.hostName(), DeviceKind.DESKTOP, DesktopNetwork.osName(), current = true, receiving = true), account),
        conflicts = EngineConflictPort(host.runner(), alarms) { account.send() },
        pending = AccountPendingPort(account),
        rights = { p ->
            AccountRightsPort(account, host.runner(), p.files, object : ThisDeviceData {
                override fun testIds() = tests.ids()
                override fun history(core: EngineCore) = p.history.read(core)
                override fun prefs() = settings.prefs.value
                override fun localDeleted(core: EngineCore) { tests.clear(); alarms.publish(core) }
                override fun accountDeleted() = javax.swing.SwingUtilities.invokeLater { app.larmu.ui.nav.InviteTokens.clear(); app.larmu.ui.nav.PairingTokens.clear() }
            }, signInHost = { null })
        },
    )

    init {
        // Until the stored session is read (review 2-8: a locked keyring may take a while) the ledger's own account stays signed
        // in, so its alarms keep their reservations; then the session store decides.
        signedIn = { ns -> !network.store.loaded || network.store.session.value?.userId?.let(EngineCore::accountNs) == ns }
        reports = ringReports
        network.onEnded = { userId -> memberships.clear(userId); host.submit { alarms.publish(it) } }
        // logout-list (DI-10): an account that ends or begins here leaves or reaches 오늘 in the same engine step.
        network.shown = { core -> alarms.publish(core) }
    }

    /** 설정 열기 in the readiness sheet: the app's own switches turn on here; the system's open its settings where there is a tool. */
    private fun fix(check: ReadinessIssue, commands: Commands): Boolean = when (check) {
        ReadinessIssue.AUTOSTART -> desktopSettings.setAutostart(true)
        ReadinessIssue.BACKGROUND -> { setKeepRunning(true); true }
        ReadinessIssue.NOTIFICATIONS, ReadinessIssue.DO_NOT_DISTURB -> openSettings(commands, "notifications", "kcm_notifications")
        ReadinessIssue.ALARM_VOLUME -> openSettings(commands, "sound", "kcm_pulseaudio")
        else -> false
    }

    private fun openSettings(commands: Commands, gnome: String, kde: String): Boolean {
        val tries = listOf(listOf("gnome-control-center", gnome), listOf("systemsettings", kde))
        return tries.any { cmd -> commands.run("sh", "-c", "command -v ${cmd.first()}") != null && runCatching { ProcessBuilder(cmd).start() }.isSuccess }
    }

    private val timeChangesFlow = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /**
     * DI-06 on the desktop: the system's zone changed ([ZoneWatcher]) or the PC woke (its clock may have moved) — the screens
     * read now and the zone again at once (`LarmuApp(timeChanges)`), as Android does on TIMEZONE_CHANGED and TIME_SET.
     */
    val timeChanges: kotlinx.coroutines.flow.SharedFlow<Unit> = timeChangesFlow

    private val sleep = LogindSleepWatcher(onWake = { host.log.event("WOKE", emptyMap()); host.reconcile("WAKE"); host.timer.wake(); sync.poke(); timeChangesFlow.tryEmit(Unit) })
    private val zone = ZoneWatcher { id -> host.log.event("ZONE_CHANGED", mapOf("zone" to id)); host.reconcile("ZONE_CHANGED"); alarms.refresh(); timeChangesFlow.tryEmit(Unit) }

    /**
     * U2: start at login is on by default — set once, at the first start of an installed app (the person turns it off in settings);
     * the plan's first-run question is this default without the question (docs/worklog.md M10).
     */
    private fun firstStart() {
        if (appPrefs.get(AUTOSTART_SET) != null || !autostart.available) return
        desktopSettings.setAutostart(true)
        appPrefs.edit { it[AUTOSTART_SET] = "true" }
    }

    /** Whether the closed-window notice was shown (once, where there is no tray to say the app is still there). */
    var closedNoticeShown: Boolean
        get() = appPrefs.get(CLOSED_NOTICE) != null
        set(v) { appPrefs.edit { it[CLOSED_NOTICE] = if (v) "true" else null } }

    /**
     * The window's close button (U1): false = quit (ring with the window closed is off); true = only the window goes. Without a tray
     * the first such close says once that alarms still ring ([notice] posts it, false when no notification server took it).
     */
    fun windowClosed(trayAvailable: Boolean, notice: () -> Boolean): Boolean {
        if (!keepRunning.value) return false
        if (!trayAvailable && !closedNoticeShown) {
            closedNoticeShown = true
            host.log.event("CLOSED_NOTICE", mapOf("posted" to notice()))
        }
        return true
    }

    fun start() {
        if (systemWatchers) firstStart()
        host.submit { tests.deleteAnswered(it) }
        if (systemWatchers) host.timer.onPass = { zone.check() }
        host.start()
        // I3: the engine rings the account the session store has now, then its alarms come with the sync.
        network.scope.launch {
            runCatching { network.store.load() }
            runCatching { network.account.align() }
            host.submit { alarms.publish(it) }
        }
        if (systemWatchers) sync.start()
        updates?.start(network.scope)
        // Back online: read the log now rather than at the next backup.
        connectivity?.let { c -> network.scope.launch { var was = c.online.value; c.online.collect { now -> if (now && !was) sync.poke(); was = now } } }
        if (systemWatchers) {
            // Off the start path: without a system bus dbus-java takes seconds to give up.
            kotlin.concurrent.thread(isDaemon = true, name = "larmu-logind") { if (!sleep.start()) host.log.event("LOGIND_UNAVAILABLE", emptyMap()) }
            readiness.refresh()
        }
    }

    override fun close() {
        linkScope.cancel()
        soundPreview?.close()
        connectivity?.close()
        sync.stop()
        sleep.close()
        ringReports.dropAll() // nothing rings here any more: no beat may say otherwise
        rings?.close()
        network.close()
        host.close()
    }

    private companion object {
        const val KEEP_RUNNING = "desktop.keepRunning"
        const val AUTOSTART_SET = "desktop.autostartDefaultSet"
        const val CLOSED_NOTICE = "desktop.closedNoticeShown"
    }
}
