package app.larmu.engine

import android.app.KeyguardManager
import android.os.Bundle
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import android.os.SystemClock
import android.os.UserManager
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.GroupReach
import app.larmu.shared.domain.MemberActionGate
import app.larmu.shared.domain.RingingContract
import app.larmu.shared.domain.Participation
import app.larmu.ui.AndroidPrefs
import app.larmu.ui.AppEntries
import app.larmu.ui.RingingScreenPorts
import app.larmu.ui.components.LarmuRoot
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.ProvidePlatformPorts
import app.larmu.ui.platform.SystemBarsFollowSky
import app.larmu.ui.platform.VolumeKeyAction
import app.larmu.ui.platform.enableLarmuEdgeToEdge
import app.larmu.ui.platform.rememberAndroidConnectivity
import app.larmu.ui.platform.rememberAndroidGlassCapability
import app.larmu.ui.platform.rememberSystemReduceMotion
import app.larmu.ui.ring.RingItem
import app.larmu.ui.ring.RingHold
import app.larmu.ui.ring.RingScreen
import app.larmu.ui.ring.RingFeedback
import app.larmu.ui.ring.ringFeedback
import app.larmu.ui.theme.LarmuTheme
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.theme.isLight
import kotlinx.coroutines.delay
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * Dedicated ringing screen (PRD 6.3.5, 4 울림 화면 원칙): own task affinity, excluded from recents, shown over the lock
 * screen and turning the screen on; finishes with finishAndRemoveTask when nothing rings. Back is consumed (it only says
 * how the screen closes): only an explicit dismiss/snooze (recorded first by the engine) stops a ring. From targetSdk 36
 * Back arrives only as a predictive back callback (no onBackPressed/KEYCODE_BACK), which the always-enabled
 * OnBackPressedCallback receives through androidx (manifest opt-in makes API33~35 the same).
 *
 * The screen is the shared [RingScreen] (design/ring-ux D, user decision 2026-12-02) under this hour's sky, with [RingingScreenPorts] only: it
 * also runs before the first unlock, where only the DE copy is readable (no name — PRD 4). Each ring's name
 * and snooze count come from the engine ([EngineCore.ringDetails]); the lock state is read again every second, so details
 * appear once the user unlocks over it. After the last ring ends here a short system toast says what was done when it matters
 * (a group action or a snooze — not a plain dismiss).
 *
 * Into the app (O9): when the user ends the 1-minute test ring here and the device is unlocked, the app opens on 오늘,
 * where 들렸나요 is asked (design: dismissing the test ring returns to the app with the heard sheet). Other rings return to
 * whatever was there before.
 */
class AlarmActivity : ComponentActivity() {
    private val session = RingSession()
    private var notice by mutableStateOf<String?>(null)
    /** A group action just taken here, its send held for 나만 (PRD 4·6.4 개정 10); the screen stays until it ends. */
    private var held by mutableStateOf<RingHold?>(null)
    /** `app.ring.notSent`, read while a ring was on screen: the toast once 나만 took the group send back. */
    private var notSentText: String? = null
    /** 나만 is being answered: the hold's own timer must not end it first (the closing toast would say it went to the group). */
    private var narrowing by mutableStateOf(false)
    private var noticeId = 0
    private var backNotice: String? = null
    /** What the volume keys do to the ring on top (A8, set in 계정·설정): its snooze (when it may) and its dismiss. */
    private class KeyActions(val occurrenceId: String, val snooze: (() -> Unit)?, val dismiss: () -> Unit)
    private var keyActions: KeyActions? = null
    /** This snooze's length as last set with − / + on the screen, per ring (the volume key snoozes by it too). */
    private val chosenMinutes = mutableMapOf<String, Int>()
    /** The ring a volume key last acted on, and when (A8 review M2: quick presses act once, not on the next ring too). */
    private var keyActedOn: String? = null
    private var keyActedAt = Long.MIN_VALUE / 2 // nothing yet: the first press always acts

    /** The per-app language before Android 13 (A8), read from DE storage so it holds before the first unlock too. */
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(app.larmu.ui.AppLanguage.wrap(newBase))

    /**
     * The volume keys while ringing (user decision 2026-10-24): nothing by default (the system's volume, a press in a pocket
     * stops nothing), else snooze or dismiss the ring on top as its button does — once per press. Read from DE storage.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isVolume(keyCode)) return super.onKeyDown(keyCode, event)
        val action = AndroidPrefs.read(this).volumeKeys
        val keys = keyActions
        if (action == VolumeKeyAction.NONE || keys == null) return super.onKeyDown(keyCode, event)
        val now = SystemClock.uptimeMillis()
        // One action per press, and per ring: presses before the first is handled, or right after it, do nothing more.
        if (event.repeatCount == 0 && keys.occurrenceId != keyActedOn && now - keyActedAt >= KEY_QUIET_MS) {
            keyActedOn = keys.occurrenceId
            keyActedAt = now
            AndroidEngineLog.event("ALARM_UI_VOLUME_KEY", mapOf("action" to action.name))
            when (action) {
                VolumeKeyAction.SNOOZE -> keys.snooze?.invoke() // spent or not allowed: the key does nothing (as the button)
                VolumeKeyAction.DISMISS -> keys.dismiss()
                VolumeKeyAction.NONE -> Unit
            }
        }
        return true
    }

    /** The release is taken too while the keys act (A8 review M2): no system volume panel or tone over the ringing screen. */
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (isVolume(keyCode) && keyActions != null && AndroidPrefs.read(this).volumeKeys != VolumeKeyAction.NONE) return true
        return super.onKeyUp(keyCode, event)
    }

    private fun isVolume(keyCode: Int) = keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableLarmuEdgeToEdge(lightSky = true) // transparent bars on API 29–34 too; the sky sets the icon colours below
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = show(backNotice) // design `ring.backBlocked`
        })
        val keyguard = getSystemService(KeyguardManager::class.java)
        AndroidEngineLog.event("ALARM_UI", mapOf("rings" to RingingRegistry.rings.value.size, "locked" to keyguard.isKeyguardLocked))
        setContent {
            val glass = rememberAndroidGlassCapability()
            val connectivity = rememberAndroidConnectivity()
            val ports = remember(glass, connectivity) { RingingScreenPorts(this, glass, connectivity) }
            val registered by RingingRegistry.rings.collectAsState()
            // Rings past their deadline leave as they do in the app (RingingEntry): a limited one has no service timer.
            var deadlineSeen by remember { mutableStateOf(Clock.System.now()) }
            LaunchedEffect(registered) {
                while (true) {
                    val next = registered.map { it.request.ringUntil }.filter { it > deadlineSeen }.minOrNull() ?: break
                    delay((next - Clock.System.now()).inWholeMilliseconds.coerceAtLeast(0) + 1)
                    deadlineSeen = Clock.System.now()
                }
            }
            val rings = RingingEntry.ringing(registered, deadlineSeen)
            var locked by remember { mutableStateOf(keyguard.isKeyguardLocked) }
            var minute by remember { mutableStateOf(minuteNow()) }
            LaunchedEffect(Unit) {
                while (true) {
                    locked = keyguard.isKeyguardLocked
                    minute = minuteNow()
                    delay(1_000)
                }
            }
            // A held group action keeps the screen until its seconds are over (or 나만), then it closes as before.
            LaunchedEffect(rings.isEmpty(), held == null) { if (rings.isEmpty() && held == null) leave() }
            LaunchedEffect(held) {
                val h = held ?: return@LaunchedEffect
                delay((h.until - Clock.System.now()).inWholeMilliseconds.coerceAtLeast(0))
                if (held === h && !narrowing) held = null // a 나만 in flight ends it itself ([justMe])
            }
            val details = remember { mutableStateMapOf<String, EngineCore.RingDetails>() }
            // Read again for every new ring cycle (a snooze that rings again counts one more) and once unlocked (the name).
            val keys = rings.map { "${it.request.occurrenceId}/${it.request.cycleId}/$locked" }
            LaunchedEffect(keys) {
                rings.forEach { ring ->
                    val id = ring.request.occurrenceId
                    EngineHost.get(this@AlarmActivity).submit { core -> core.ringDetails(id)?.let { runOnUiThread { details[id] = it } } }
                }
            }
            // TestRings lives in credential-encrypted storage: read only after the first unlock.
            val tests = remember(locked, keys) { if (getSystemService(UserManager::class.java).isUserUnlocked) TestRings.ids(this) else emptySet() }
            // The groups' names as the last group list had them (CE storage, after the first unlock; none on the lock screen).
            val groupNames = remember(locked, keys) {
                if (locked || !getSystemService(UserManager::class.java).isUserUnlocked) emptyMap()
                else app.larmu.net.SessionStore.get(this).session.value?.userId?.let { app.larmu.net.MembershipEpochs(this).names(it) }.orEmpty()
            }
            val online = connectivity.online.collectAsState().value
            // What the server answered to this phone's RINGING reports: a group action that would reach no one is not held.
            val reaches by GroupReaches.all.collectAsState()
            // Judged again when the oldest answer would age out, so what the screen shows is what a tap does.
            var reachJudged by remember { mutableStateOf(Clock.System.now()) }
            LaunchedEffect(reaches, reachJudged) {
                val next = reaches.values.map { it.at + GroupReach.MAX_AGE }.filter { it >= reachJudged }.minOrNull() ?: return@LaunchedEffect
                delay((next - Clock.System.now()).inWholeMilliseconds.coerceAtLeast(0) + 1)
                reachJudged = Clock.System.now()
            }
            ProvidePlatformPorts(ports) {
                // ANDROID-CONVENTIONS 16, like the app: a dark system theme rings under the dark sky.
                val mode = AndroidPrefs.read(this@AlarmActivity).theme ?: if (isSystemInDarkTheme()) ThemeMode.ALWAYS_DARK else ThemeMode.FOLLOW_SKY
                LarmuTheme(SkyStage.ofMinute(minute), mode, rememberSystemReduceMotion()) {
                    SystemBarsFollowSky(this, LocalAppColors.current.isLight)
                    // As set (the ring request); [shown] with the scope it would go with now — one judgment for the screen, its toasts
                    // and what a tap sends ([take]).
                    val items = rings.map { it.item(details[it.request.occurrenceId], it.request.alarmId in tests, locked, groupNames) }
                    val shown = maxOf(Clock.System.now(), reachJudged).let { now -> items.map { it.reaching(reaches[it.occurrenceId], now) } }
                    val feedback = shown.firstOrNull()?.let { ringFeedback(it, online, next = shown.getOrNull(1)) }
                    backNotice = feedback?.back
                    feedback?.notSent?.let { notSentText = it }
                    /**
                     * The ring's dismiss or snooze ([minutes] chosen on the screen). One that goes to the group is held: the screen
                     * shows its seconds and 나만 (the engine records it at once and holds only the send, [EngineCore.localAction]).
                     */
                    fun take(ring: RingItem, type: ActionType, minutes: Int?) {
                        // From the ring request (known from the first frame, the details come later): only a group's consented
                        // scope is ever CONSENTED_GROUP, and the engine holds only what really goes to the group.
                        // [ring] is as shown: the same judgment as the toast below. 개정 10 보류 정확도: the server said no one else
                        // would get it — my devices only, at once, nothing held (the engine only ever narrows, never widens).
                        val set = (items.firstOrNull { it.occurrenceId == ring.occurrenceId } ?: ring).scope(type)
                        val group = ring.scope(type) == ActionScope.CONSENTED_GROUP
                        val selfOnly = set == ActionScope.CONSENTED_GROUP && !group
                        val said = if (type == ActionType.DISMISS) feedback?.dismissed else feedback?.snoozed?.invoke(minutes ?: ring.snoozeMinutes)
                        val hold = if (group) RingHold(ring, type, minutes ?: ring.snoozeMinutes, Clock.System.now() + HOLD_SHOWN, online) else null
                        if (hold != null) held = hold
                        act(ring, said, feedback, last = items.size == 1, onResult = { result ->
                            // Not held after all (consent just revoked, before the first unlock, rejected): nothing to take back.
                            if (hold != null && (result as? ActionResult.Applied)?.heldUntil == null) runOnUiThread { if (held === hold) held = null }
                        }) { core -> app.larmu.net.ActionSend.act(applicationContext, core, ring.occurrenceId, type, minutes, holdGroup = true, selfOnly = selfOnly) }
                    }
                    // The P2 direct_boot probe checks this before the first unlock: shared strings read from APK assets (A5).
                    LaunchedEffect(feedback?.back.isNullOrBlank()) {
                        if (feedback != null) AndroidEngineLog.event("ALARM_UI_STRINGS", mapOf("sharedStrings" to feedback.back.isNotBlank(),
                            "unlocked" to getSystemService(UserManager::class.java).isUserUnlocked))
                    }
                    val top = shown.firstOrNull()
                    SideEffect {
                        keyActions = top?.let { ring ->
                            // As the screen's pill: not when even the shortest snooze would end after the occurrence closes.
                            val canSnooze = ring.snoozeAllowed && ring.snoozesUsed < MemberActionGate.MAX_TOTAL_SNOOZES &&
                                ring.expiresAt?.let { Clock.System.now() + Participation.SNOOZE_STEPS.first().minutes < it } != false
                            KeyActions(
                                ring.occurrenceId,
                                // The length on screen; none set there yet, the engine fits the set one (EngineCore.fittingSnooze).
                                if (canSnooze) ({ take(ring, ActionType.SNOOZE, chosenMinutes[ring.occurrenceId]) }) else null,
                                { take(ring, ActionType.DISMISS, null) },
                            )
                        }
                    }
                    LarmuRoot {
                        RingScreen(
                            shown, locked,
                            onDismiss = { take(it, ActionType.DISMISS, null) },
                            onSnooze = { ring, minutes -> take(ring, ActionType.SNOOZE, minutes) },
                            notice = notice,
                            snoozeSteps = Participation.SNOOZE_STEPS,
                            onSnoozeMinutes = { ring, minutes -> chosenMinutes[ring.occurrenceId] = minutes },
                            held = held,
                            onJustMe = ::justMe,
                        )
                    }
                }
            }
        }
    }

    /** DI-01: in front, the ringing notification goes quiet (no heads-up over the name and time) — [RingScreenPresence]. */
    override fun onStart() {
        super.onStart()
        RingScreenPresence.started()
        AlarmRingingService.current?.ringScreenChanged("SCREEN_SHOWN")
    }

    override fun onResume() {
        super.onResume()
        AlarmRingingService.current?.screenVisible() // A5: ask for audio focus again now that the app is in front
    }

    /** Gone from the front while it still rings (home, screen off): the notification alerts again. Not for a recreation. */
    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        RingScreenPresence.stopped()
        AlarmRingingService.current?.ringScreenChanged("SCREEN_HIDDEN")
    }

    private fun minuteNow() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).let { it.hour * 60 + it.minute }

    /** A line over the buttons for a few seconds. */
    private fun show(text: String?) {
        notice = text ?: return
        val id = ++noticeId
        window.decorView.postDelayed({ if (noticeId == id) notice = null }, 4_000)
    }

    /** [last]: nothing else rings here, so the screen closes after it and [said] is the toast; else which one still rings. */
    private fun act(ring: RingItem, said: String?, feedback: RingFeedback?, last: Boolean, onResult: (ActionResult) -> Unit = {}, action: (EngineCore) -> ActionResult) {
        val request = RingingRegistry.get(ring.occurrenceId)?.request
        session.acted(request?.alarmId, said, last, feedback?.nextStill, vibrateOnly = request?.mode == RingingMode.VIBRATE_ONLY)?.let(::show)
        EngineHost.get(this).submit { core ->
            val result = action(core)
            if (result is ActionResult.Rejected) AndroidEngineLog.event("ALARM_UI_REJECTED", mapOf("reason" to result.reason))
            onResult(result)
        }
    }

    /**
     * 나만 on a held group action: the engine narrows it to this user's devices if it was not sent yet (it is the same action,
     * already recorded). The hold ends once the engine has answered, so the closing toast says what really happened.
     */
    private fun justMe() {
        val h = held ?: return
        if (narrowing) return
        narrowing = true
        lifecycleScope.launch {
            val narrowed = app.larmu.net.ActionSend.narrow(applicationContext, h.ring.occurrenceId)
            AndroidEngineLog.event("ALARM_UI_JUST_ME", mapOf("narrowed" to narrowed))
            if (narrowed) {
                session.narrowed(notSentText)
                // Another still rings (the band): say it here, the screen stays.
                if (RingingRegistry.rings.value.isNotEmpty()) show(notSentText)
            }
            narrowing = false
            if (held === h) held = null
        }
    }

    private fun leave() {
        val actedOn = session.actedOn
        AndroidEngineLog.event("ALARM_UI_CLOSED", mapOf("acted" to (actedOn != null)))
        val unlocked = getSystemService(UserManager::class.java).isUserUnlocked
        val tests = if (unlocked) TestRings.ids(this) else emptySet()
        if (opensAppAfter(actedOn, tests, unlocked, getSystemService(KeyguardManager::class.java).isKeyguardLocked, session.actedVibrateOnly)) {
            startActivity(AppEntries.intent(this, Route.Today))
        } else {
            session.farewell?.let { Toast.makeText(applicationContext, it, Toast.LENGTH_SHORT).show() }
        }
        finishAndRemoveTask()
    }

    companion object {
        /** The seconds the screen counts for 나만; the engine holds the send a second longer ([EngineCore.GROUP_HOLD]). */
        private val HOLD_SHOWN = kotlin.time.Duration.parse("5s")

        /** After a volume key acted, presses this soon after do nothing (a quick double press is one). */
        private const val KEY_QUIET_MS = 1_000L

        /**
         * The user ended the 1-minute test here on an unlocked device: back to the app, which asks 들렸나요. A test rung vibration
         * only ([vibrateOnly], the save result's test of a 진동 alarm) is not asked (nothing to hear): it goes back to what was there.
         */
        internal fun opensAppAfter(actedOn: String?, testRings: Set<String>, unlocked: Boolean, keyguardLocked: Boolean, vibrateOnly: Boolean = false): Boolean =
            actedOn != null && unlocked && !keyguardLocked && actedOn in testRings && !vibrateOnly
    }
}

/**
 * What the ringing screen keeps of the user's actions (A5 review L2). Only the action that ends the last ring counts for
 * closing: it gives the toast and, for the 1-minute test, the way back to the app. Acting on one of several says which
 * still rings (`ring.nextStill`) and leaves nothing behind — a test dismissed first does not open the app when the other
 * one later stops by itself.
 */
internal class RingSession {
    /** The alarm of the ring whose action ended the last ring here. */
    var actedOn: String? = null
        private set
    /** That ring was vibration only. */
    var actedVibrateOnly: Boolean = false
        private set
    /** What to say once nothing rings any more: that action's toast. */
    var farewell: String? = null
        private set

    /** 나만 took a held group send back: the closing toast says nothing went to the group (when this was the last action). */
    fun narrowed(said: String?) {
        if (actedOn != null && said != null) farewell = said
    }

    /** Returns the line to show now (another still rings), or null when the screen closes with [said]. */
    fun acted(alarmId: String?, said: String?, last: Boolean, nextStill: String?, vibrateOnly: Boolean = false): String? {
        if (!last) return nextStill
        actedOn = alarmId
        actedVibrateOnly = vibrateOnly
        farewell = said
        return null
    }
}

private fun RingItem.scope(type: ActionType) = if (type == ActionType.DISMISS) dismissScope else snoozeScope

/** This ring with the scopes its actions would go with at [now] ([GroupReach.scope]: narrowed only, never widened). */
private fun RingItem.reaching(reach: GroupReach?, now: kotlinx.datetime.Instant): RingItem =
    copy(dismissScope = GroupReach.scope(dismissScope, ActionType.DISMISS, reach, now), snoozeScope = GroupReach.scope(snoozeScope, ActionType.SNOOZE, reach, now))

/** The engine's ring request with what the ledger adds when it is readable; [locked] (or before unlock): no name, no days. */
private fun RingingRegistry.ActiveRing.item(details: EngineCore.RingDetails?, test: Boolean, locked: Boolean, groupNames: Map<String, String>): RingItem {
    val r = request
    return RingItem(
        occurrenceId = r.occurrenceId,
        time = r.plannedAt.toLocalDateTime(TimeZone.currentSystemDefault()).time,
        date = r.plannedAt.toLocalDateTime(TimeZone.currentSystemDefault()).date,
        expiresAt = r.plannedAt + RingingContract.OCCURRENCE_EXPIRY,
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
        limited = limited,
    )
}
