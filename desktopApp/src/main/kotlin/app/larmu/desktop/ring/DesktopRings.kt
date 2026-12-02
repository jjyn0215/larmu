package app.larmu.desktop.ring

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import app.larmu.desktop.engine.DesktopEngineHost
import app.larmu.desktop.engine.DesktopRinging
import app.larmu.desktop.engine.DesktopTestRings
import app.larmu.desktop.engine.RingPresenter
import app.larmu.desktop.linux.RingNotifications
import app.larmu.desktop.linux.SessionLock
import app.larmu.engine.EngineCore
import app.larmu.engine.RingRequest
import app.larmu.engine.StopReason
import app.larmu.engine.event
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.platform.ProvidePlatformPorts
import app.larmu.ui.platform.PlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.ring_backBlocked
import app.larmu.ui.resources.ring_dismiss
import app.larmu.ui.resources.ring_generic
import app.larmu.ui.ring.RingItem
import app.larmu.ui.ring.RingScreen
import app.larmu.ui.ring.ringFeedback
import app.larmu.ui.components.LarmuRoot
import app.larmu.ui.text.load
import app.larmu.ui.theme.LarmuTheme
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.getString

/** One ring as the desktop shows it: the engine's request and what the ledger adds (name, group, snoozes used). */
data class ActiveRing(val request: RingRequest, val details: EngineCore.RingDetails?, val test: Boolean)

/**
 * The desktop's [RingPresenter] (plan §3): each ring goes to the ring window ([rings]), the tone ([sound], for a ring with sound)
 * and a critical notification with 해제 and 스누즈 ([notifications]: the first signal on Wayland, where the window may open behind
 * others). A press in the notification acts as the window's button would. A locked screen ([lock]) gets the generic name only.
 * Called on the engine thread.
 */
class DesktopRings(
    private val host: DesktopEngineHost,
    private val ringing: () -> DesktopRinging,
    private val tests: DesktopTestRings,
    sound: AlarmSound? = null,
    notificationsAddress: String? = null,
    private val lock: SessionLock? = SessionLock(),
    useNotifications: Boolean = true,
    /** Where the external players' copy of the tone goes (the app's runtime directory). */
    toneDir: java.nio.file.Path? = null,
) : RingPresenter, AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sound: AlarmSound = sound ?: TonePlayer(toneDir = toneDir, onLost = { soundLost() })

    /** The last ring with sound found nothing to play it (readiness: 알람 음량), until one plays again. */
    @Volatile var soundFailed: Boolean = false
        private set

    private fun soundLost() {
        soundFailed = true
        host.log.event("RING_SOUND_FAILED", "occurrenceId" to state.value.firstOrNull { it.request.mode.sound }?.request?.occurrenceId)
    }
    private val state = MutableStateFlow<List<ActiveRing>>(emptyList())
    val rings: StateFlow<List<ActiveRing>> = state.asStateFlow()

    /** Raised to bring the ring window to the front (a notification's body was clicked). */
    val raise = MutableStateFlow(0)

    val notifications: RingNotifications? = if (useNotifications) RingNotifications(onAction = { key, action -> onNotificationAction(key, action) }, notificationsAddress) else null

    /** Whether the last ring could post its notification (readiness and the log). */
    @Volatile var notificationPosted: Boolean? = null
        private set

    override fun show(request: RingRequest): Boolean {
        val details = runCatching { host.core.ringDetails(request.occurrenceId) }.getOrNull()
        val ring = ActiveRing(request, details, request.alarmId in tests.ids())
        state.update { list -> list.filter { it.request.occurrenceId != request.occurrenceId } + ring }
        if (request.mode.sound) {
            val played = sound.start()
            soundFailed = !played
            if (!played) host.log.event("RING_SOUND_FAILED", "occurrenceId" to request.occurrenceId)
        }
        scope.launch { notificationPosted = notify(ring) }
        return true
    }

    override fun hide(occurrenceId: String, reason: StopReason) {
        state.update { list -> list.filter { it.request.occurrenceId != occurrenceId } }
        if (state.value.none { it.request.mode.sound }) sound.stop()
        scope.launch { notifications?.close(occurrenceId) }
    }

    private suspend fun notify(ring: ActiveRing): Boolean {
        val n = notifications ?: return false
        val r = ring.request
        val locked = lock?.locked() ?: true
        val title = if (locked) null else ring.details?.title ?: r.title
        val summary = title?.takeIf { it.isNotBlank() } ?: getString(Res.string.ring_generic)
        val time = r.plannedAt.toLocalDateTime(TimeZone.currentSystemDefault()).time.toString().take(5)
        val actions = buildList {
            add("default" to summary)
            add(DISMISS to getString(Res.string.ring_dismiss))
            if (r.snoozeAllowed) add(SNOOZE to LarmuText.ring_snooze(min = r.snoozeMinutes).load())
        }
        return n.post(r.occurrenceId, summary, time, actions)
    }

    private fun onNotificationAction(occurrenceId: String, action: String) {
        when (action) {
            DISMISS -> scope.launch { ringing().act(occurrenceId, ActionType.DISMISS) }
            SNOOZE -> scope.launch { ringing().act(occurrenceId, ActionType.SNOOZE) }
            else -> raise.value++
        }
    }

    override fun close() {
        sound.stop()
        notifications?.close()
        lock?.close()
    }

    private companion object {
        const val DISMISS = "dismiss"
        const val SNOOZE = "snooze"
    }
}

/** The engine's ring with what the ledger adds; a locked screen shows no name (PRD 4 울림 화면 원칙). */
fun ActiveRing.item(locked: Boolean): RingItem {
    val r = request
    return RingItem(
        occurrenceId = r.occurrenceId,
        time = r.plannedAt.toLocalDateTime(TimeZone.currentSystemDefault()).time,
        title = if (locked) null else details?.title ?: r.title,
        kind = when {
            test -> RingItem.Kind.TEST
            details?.group == true -> RingItem.Kind.GROUP
            else -> RingItem.Kind.PERSONAL
        },
        snoozeMinutes = r.snoozeMinutes,
        snoozesUsed = details?.snoozesUsed ?: 0,
        snoozeAllowed = r.snoozeAllowed,
        dismissScope = if (r.dismissScopeGroup) ActionScope.CONSENTED_GROUP else ActionScope.SELF_DEVICES,
        snoozeScope = if (r.snoozeScopeGroup) ActionScope.CONSENTED_GROUP else ActionScope.SELF_DEVICES,
        startedAt = r.startedAt,
        ringUntil = r.ringUntil,
    )
}

/**
 * The ring window's place (review 2-3): up to 440×760, never larger than the usable part ([area]: the screen less panels and
 * docks) of the screen it opens on, with [MARGIN] round it, centred there.
 */
internal fun ringWindowBounds(area: java.awt.Rectangle): Pair<DpSize, WindowPosition> {
    val w = minOf(RING_WIDTH, area.width - 2 * MARGIN).coerceAtLeast(MIN_SIDE)
    val h = minOf(RING_HEIGHT, area.height - 2 * MARGIN).coerceAtLeast(MIN_SIDE)
    return DpSize(w.dp, h.dp) to WindowPosition((area.x + (area.width - w) / 2).dp, (area.y + (area.height - h) / 2).dp)
}

/** The usable area of the screen the pointer is on (where the person is), else the default screen's; in window units (dp). */
internal fun workArea(): java.awt.Rectangle = runCatching {
    val device = java.awt.MouseInfo.getPointerInfo()?.device ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
    val conf = device.defaultConfiguration
    val b = conf.bounds
    val i = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(conf)
    java.awt.Rectangle(b.x + i.left, b.y + i.top, b.width - i.left - i.right, b.height - i.top - i.bottom)
}.getOrDefault(java.awt.Rectangle(0, 0, RING_WIDTH + 2 * MARGIN, RING_HEIGHT + 2 * MARGIN))

private const val RING_WIDTH = 440
private const val RING_HEIGHT = 760
private const val MARGIN = 16
private const val MIN_SIDE = 320

/**
 * The ring window (plan §3): the shared [RingScreen] in its own always-on-top window, centred on the screen the pointer is on
 * and sized to fit it (a 1366×768 screen at 150 % leaves about 480 dp: the screen keeps its buttons in view), not full screen.
 * Closing it does not stop the ring (it says how to: `ring.backBlocked`); only 해제 or 스누즈, recorded by the engine first, do.
 * No key acts by itself — only the focused button (Enter/Space), so a stray key press dismisses nothing. [theme] is the app's
 * setting as it is now (null: the system's).
 */
@Composable
fun RingWindows(rings: DesktopRings, ringing: () -> DesktopRinging, ports: PlatformPorts, online: StateFlow<Boolean>, theme: ThemeMode?) {
    val active by rings.rings.collectAsState()
    if (active.isEmpty()) return
    val raise by rings.raise.collectAsState()
    val (size, position) = remember { ringWindowBounds(workArea()) }
    val state = rememberWindowState(position = position, size = size)
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Window(
        onCloseRequest = { scope.launch { notice = getString(Res.string.ring_backBlocked); delay(4_000); notice = null } },
        state = state,
        title = "Larmu",
        icon = remember { LarmuMark.painter() },
        alwaysOnTop = true,
        resizable = true,
    ) {
        LaunchedEffect(raise, active.size) { window.toFront(); window.requestFocus() }
        var minute by remember { mutableStateOf(minuteNow()) }
        LaunchedEffect(Unit) { while (true) { minute = minuteNow(); delay(1_000) } }
        val isOnline by online.collectAsState()
        ProvidePlatformPorts(ports) {
            val mode = theme ?: if (isSystemInDarkTheme()) ThemeMode.ALWAYS_DARK else ThemeMode.FOLLOW_SKY
            LarmuTheme(SkyStage.ofMinute(minute), mode, reduceMotion = false) {
                val items = active.map { it.item(locked = false) }
                val feedback = items.firstOrNull()?.let { ringFeedback(it, items.size, isOnline, next = items.getOrNull(1)) }
                fun act(item: RingItem, type: ActionType?) {
                    scope.launch {
                        if (type == null) ringing().dismissHere(item.occurrenceId) else ringing().act(item.occurrenceId, type)
                        if (active.size > 1) feedback?.nextStill?.let { notice = it }
                    }
                }
                LarmuRoot {
                    RingScreen(
                        items, locked = false, online = isOnline,
                        onDismiss = { act(it, ActionType.DISMISS) },
                        onSnooze = { act(it, ActionType.SNOOZE) },
                        onDismissHere = { act(it, null) },
                        onDismissAllHere = { items.forEach { ring -> act(ring, null) } },
                        notice = notice,
                    )
                }
            }
        }
    }
}

private fun minuteNow() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).let { it.hour * 60 + it.minute }

/** For non-composable callers that need a contract string now. */
internal fun contractString(block: suspend () -> String): String = runCatching { runBlocking { block() } }.getOrDefault("Larmu")
