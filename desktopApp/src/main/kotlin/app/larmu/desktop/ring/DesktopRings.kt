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
import app.larmu.ui.resources.app_ring_backBlocked
import app.larmu.ui.resources.app_ring_stop
import app.larmu.ui.resources.ring_generic
import app.larmu.ui.ring.RingHold
import app.larmu.ui.ring.RingItem
import app.larmu.ui.ring.reaching
import app.larmu.ui.ring.rememberReachJudgedAt
import app.larmu.ui.ring.scope
import app.larmu.ui.ring.selfOnly
import app.larmu.shared.domain.GroupReach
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
    /** After an own action: send what is due now (action-sync — the other devices stop within seconds). */
    private val onActed: () -> Unit = {},
    /** 나만 on a held group action: narrowed between two passes of the account's sender ([EngineCore.narrowHeld]). */
    private val narrow: suspend (occurrenceId: String) -> Boolean = { false },
    /** The account's group names (the ring shows its group; never on a locked screen). */
    private val groupNames: () -> Map<String, String> = { emptyMap() },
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

    /** A group action just taken from the window (ring-ux D): its seconds and 나만, the window stays until it is over. */
    val held = MutableStateFlow<RingHold?>(null)

    /**
     * 끄기 or 다시 from the ring window ([minutes]: this snooze's length as chosen there; none for a dismiss). [ring] is as the
     * window shows it (its scopes narrowed by the server's reach, [app.larmu.ui.ring.reaching]). One that goes to the group is
     * held: the window counts its seconds with 나만, the engine records it at once and holds only its send; when the hold is over
     * it is sent. The rest is sent at once — [selfOnly] (개정 10 보류 정확도): a group action the server said would reach no one
     * goes to this user's devices only.
     */
    fun take(ring: RingItem, type: ActionType, minutes: Int?, online: Boolean, selfOnly: Boolean = false) {
        val group = ring.scope(type) == ActionScope.CONSENTED_GROUP
        val hold = if (group) RingHold(ring, type, minutes ?: ring.snoozeMinutes, Clock.System.now() + HOLD_SHOWN, online) else null
        if (hold != null) held.value = hold
        scope.launch {
            val result = ringing().act(ring.occurrenceId, type, minutes, holdGroup = group, selfOnly = selfOnly)
            val until = (result as? app.larmu.engine.ActionResult.Applied)?.heldUntil
            // Not held after all (consent just revoked, rejected): nothing to count down.
            if (hold != null && until == null) held.compareAndSet(hold, null)
            onActed()
            if (until != null) {
                delay((hold!!.until - Clock.System.now()).inWholeMilliseconds.coerceAtLeast(0))
                held.compareAndSet(hold, null)
                delay((until - Clock.System.now()).inWholeMilliseconds.coerceAtLeast(0) + 100)
                onActed() // the hold is over: it goes as set (or narrowed by 나만)
            }
        }
    }

    /** 나만 on the held action: narrowed to this user's devices if it was not sent yet, then sent at once. */
    suspend fun justMe(): Boolean {
        val h = held.value ?: return false
        val narrowed = runCatching { narrow(h.ring.occurrenceId) }.getOrDefault(false)
        host.log.event("ALARM_UI_JUST_ME", "narrowed" to narrowed)
        if (narrowed) onActed()
        held.compareAndSet(h, null)
        return narrowed
    }

    /** The rings as the window shows them, with their groups' names (none when [locked]). */
    fun items(locked: Boolean): List<RingItem> = state.value.map { it.item(locked, if (locked) emptyMap() else groupNames()) }

    val notifications: RingNotifications? = if (useNotifications) RingNotifications(onAction = { key, action -> onNotificationAction(key, action) }, notificationsAddress) else null

    /** Whether the last ring could post its notification (readiness and the log). */
    @Volatile var notificationPosted: Boolean? = null
        private set

    override fun show(request: RingRequest): Boolean {
        val details = runCatching { host.core.ringDetails(request.occurrenceId) }.getOrNull()
        val ring = ActiveRing(request, details, request.alarmId in tests.ids())
        state.update { list -> list.filter { it.request.occurrenceId != request.occurrenceId } + ring }
        if (request.mode.sound) {
            val played = sound.start(request.sound) // the ring's sound (sound-plan); this PC has no sound of its own to pick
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
        val actions = notificationActions(ring, summary, getString(Res.string.app_ring_stop)) { min -> LarmuText.app_ring_again(min = min).load() }
        return n.post(r.occurrenceId, summary, time, actions)
    }

    private fun onNotificationAction(occurrenceId: String, action: String) {
        when (action) {
            DISMISS -> scope.launch { ringing().act(occurrenceId, ActionType.DISMISS); onActed() }
            SNOOZE -> scope.launch { ringing().act(occurrenceId, ActionType.SNOOZE); onActed() }
            else -> raise.value++
        }
    }

    override fun close() {
        sound.stop()
        notifications?.close()
        lock?.close()
    }

    internal companion object {
        const val DISMISS = "dismiss"
        const val SNOOZE = "snooze"

        /**
         * The notification's buttons (key to label): its body ([summary]), 해제 ([stop]) and — DI-02 (ring-fixes) — 다시 only as
         * the window offers it: when the alarm allows a snooze and the ring is not a 1-minute test (none there, none here).
         */
        suspend fun notificationActions(ring: ActiveRing, summary: String, stop: String, again: suspend (minutes: Int) -> String): List<Pair<String, String>> =
            buildList {
                add("default" to summary)
                add(DISMISS to stop)
                if (ring.request.snoozeAllowed && !ring.test) add(SNOOZE to again(ring.request.snoozeMinutes))
            }

        /** The seconds the window counts (the engine holds the send a little longer, [EngineCore.GROUP_HOLD]). */
        val HOLD_SHOWN = kotlin.time.Duration.parse("5s")
    }
}

/** The engine's ring with what the ledger adds; a locked screen shows no name nor group (PRD 4 울림 화면 원칙). */
fun ActiveRing.item(locked: Boolean, groupNames: Map<String, String> = emptyMap()): RingItem {
    val r = request
    val planned = r.plannedAt.toLocalDateTime(TimeZone.currentSystemDefault())
    return RingItem(
        occurrenceId = r.occurrenceId,
        time = planned.time,
        date = planned.date,
        expiresAt = r.plannedAt + app.larmu.shared.domain.RingingContract.OCCURRENCE_EXPIRY,
        title = if (locked) null else details?.title ?: r.title,
        // A group scope says it is a group alarm from the first frame (the details come later).
        kind = when {
            test -> RingItem.Kind.TEST
            details?.group == true || r.dismissScopeGroup || r.snoozeScopeGroup -> RingItem.Kind.GROUP
            else -> RingItem.Kind.PERSONAL
        },
        groupName = if (locked) null else details?.groupId?.let { groupNames[it] }?.takeIf { it.isNotBlank() },
        snoozeMinutes = r.snoozeMinutes,
        snoozesUsed = details?.snoozesUsed ?: 0,
        snoozeAllowed = r.snoozeAllowed,
        dismissScope = if (r.dismissScopeGroup) ActionScope.CONSENTED_GROUP else ActionScope.SELF_DEVICES,
        snoozeScope = if (r.snoozeScopeGroup) ActionScope.CONSENTED_GROUP else ActionScope.SELF_DEVICES,
        startedAt = r.startedAt,
        ringUntil = r.ringUntil,
    )
}

/** The ring window's place (review 2-3): up to 440×760 within the usable area of the screen it opens on, centred there. */
internal fun ringWindowBounds(area: java.awt.Rectangle): Pair<DpSize, WindowPosition> = app.larmu.desktop.fitWindow(area, 440, 760)

/**
 * The ring window (plan §3): the shared [RingScreen] in its own always-on-top window, centred on the screen the pointer is on
 * and sized to fit it (a 1366×768 screen at 150 % leaves about 480 dp: the screen keeps its buttons in view), not full screen.
 * Closing it does not stop the ring (it says how to: `ring.backBlocked`); only 해제 or 스누즈, recorded by the engine first, do.
 * No key acts by itself — only the focused button (Enter/Space), so a stray key press dismisses nothing. [theme] is the app's
 * setting as it is now (null: the system's), [language] the app's language (a change shows here at once, review L3).
 */
@Composable
fun RingWindows(rings: DesktopRings, ringing: () -> DesktopRinging, ports: PlatformPorts, online: StateFlow<Boolean>, theme: ThemeMode?,
                language: java.util.Locale, reachState: StateFlow<Map<String, GroupReach>> = MutableStateFlow(emptyMap())) {
    val active by rings.rings.collectAsState()
    val held by rings.held.collectAsState()
    // A held group action keeps the window until its seconds are over (or 나만), then it closes as before.
    if (active.isEmpty() && held == null) return
    val raise by rings.raise.collectAsState()
    val (size, position) = remember { ringWindowBounds(app.larmu.desktop.workArea()) }
    val state = rememberWindowState(position = position, size = size)
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Window(
        onCloseRequest = { scope.launch { notice = getString(Res.string.app_ring_backBlocked); delay(4_000); notice = null } },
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
        // What the server answered to this PC's RINGING reports: a group action that would reach no one is not held.
        val reaches by reachState.collectAsState()
        val reachAt = rememberReachJudgedAt(reaches)
        app.larmu.desktop.InAppLanguage(language) { ProvidePlatformPorts(ports) {
            val mode = theme ?: if (isSystemInDarkTheme()) ThemeMode.ALWAYS_DARK else ThemeMode.FOLLOW_SKY
            LarmuTheme(SkyStage.ofMinute(minute), mode, reduceMotion = false) {
                // As set; [shown] with the scope each would go with now — one judgment for the window, its toasts and a tap.
                val items = remember(active) { rings.items(locked = false) }
                val shown = items.map { it.reaching(reaches[it.occurrenceId], reachAt) }
                val feedback = shown.firstOrNull()?.let { ringFeedback(it, isOnline, next = shown.getOrNull(1)) }
                fun take(item: RingItem, type: ActionType, minutes: Int?) {
                    rings.take(item, type, minutes, isOnline, selfOnly(items.firstOrNull { it.occurrenceId == item.occurrenceId } ?: item, item, type))
                    if (items.size > 1) feedback?.nextStill?.let { notice = it }
                }
                LarmuRoot {
                    RingScreen(
                        shown, locked = false,
                        onDismiss = { take(it, ActionType.DISMISS, null) },
                        onSnooze = { ring, minutes -> take(ring, ActionType.SNOOZE, minutes) },
                        notice = notice,
                        snoozeSteps = app.larmu.shared.domain.Participation.SNOOZE_STEPS,
                        held = held,
                        onJustMe = { scope.launch { if (rings.justMe()) feedback?.notSent?.let { notice = it } } },
                    )
                }
            }
        } }
    }
}

private fun minuteNow() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).let { it.hour * 60 + it.minute }

/** For non-composable callers that need a contract string now. */
internal fun contractString(block: suspend () -> String): String = runCatching { runBlocking { block() } }.getOrDefault("Larmu")
