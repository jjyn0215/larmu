package app.larmu.engine

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Looper
import android.os.VibrationAttributes
import android.os.Vibrator
import android.os.VibratorManager
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.Duration
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.Clock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowMediaPlayer

/**
 * Release 0.2.1 on the S24+ (Android 17, 2026-12-02, docs/m4-verification.md DI-01·02·09). Robolectric checks what the app
 * asks of the system; what the system then does (the vibrator's screen-off cancel, SystemUI's heads-up) is checked on devices.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RingDeviceFixesTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val notifications get() = context.getSystemService(NotificationManager::class.java)

    @Before fun setUp() {
        context.getSystemService(android.media.AudioManager::class.java).setStreamVolume(android.media.AudioManager.STREAM_ALARM, 7, 0)
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo() }
        RingingRegistry.rings.value.forEach { RingingRegistry.remove(it.request.occurrenceId) }
        RingScreenPresence.resetForTest()
    }

    /** Services started here are destroyed after each test (receiver, outputs, [AlarmRingingService.current]); no ring is left behind. */
    private val services = mutableListOf<org.robolectric.android.controller.ServiceController<AlarmRingingService>>()

    @After fun tearDown() {
        services.forEach { runCatching { it.destroy() } }
        RingingRegistry.rings.value.forEach { RingingRegistry.remove(it.request.occurrenceId) }
        RingScreenPresence.resetForTest()
        EngineHost.resetForTest()
    }

    private fun request(id: String = "occ-1", mode: RingingMode = RingingMode.VIBRATE_ONLY, alarmId: String = "alarm-1", snoozeAllowed: Boolean = true): RingRequest {
        val now = Clock.System.now()
        return RingRequest(id, alarmId, "cycle-$id", now, now, now + 10.minutes, mode, 5, snoozeAllowed, false, false, "Wake", false)
    }

    private fun start(r: RingRequest): AlarmRingingService {
        RingingRegistry.put(RingingRegistry.ActiveRing(r, limited = false))
        return Robolectric.buildService(AlarmRingingService::class.java, AlarmRingingService.startIntent(context, r)).create().startCommand(0, 1)
            .also { services += it }.get()
    }

    private fun idleFor(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun logs() = ShadowLog.getLogsForTag(AndroidEngineLog.TAG).map { it.msg }

    /** The ringing notification as last posted: an update through the notification manager, else the startForeground one. */
    private fun posted(service: AlarmRingingService): Notification =
        shadowOf(notifications).getNotification(RingingNotifications.FGS_NOTIFICATION_ID) ?: shadowOf(service).lastForegroundNotification

    private val vibrator35 get() = shadowOf(context.getSystemService(VibratorManager::class.java).defaultVibrator)

    // DI-09 ----------------------------------------------------------------------------------------------------------------

    /** The system ended the vibration as the screen went off (`cancelled_by_screen_off`): the same waveform starts again. */
    @Test fun aVibrationEndedByTheScreenGoingOffStartsAgain() {
        val service = start(request(mode = RingingMode.VIBRATE_ONLY))
        assertTrue(vibrator35.isVibrating)
        context.getSystemService(VibratorManager::class.java).defaultVibrator.cancel() // what the vibrator service does at SCREEN_OFF
        assertFalse(vibrator35.isVibrating)

        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idleFor(AlarmRingingService.SCREEN_OFF_RESTART_MS)
        assertTrue(vibrator35.isVibrating, logs().toString())
        assertEquals(AlarmRingingService.VIBRATION_PATTERN.toList(), vibrator35.pattern.toList())
        assertEquals(0, vibrator35.repeat, "repeating, as before")
        assertEquals(VibrationAttributes.USAGE_ALARM, (vibrator35.vibrationAttributesFromLastVibration as VibrationAttributes).usage)
        val restarted = logs().single { "\"VIBRATION_RESTARTED\"" in it }
        assertTrue("\"reason\":\"SCREEN_OFF\"" in restarted && "\"haptics\":\"ALARM\"" in restarted, restarted)

        service.stopRing("occ-1", StopReason.DISMISS)
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idleFor(AlarmRingingService.SCREEN_OFF_RESTART_MS)
        assertFalse(vibrator35.isVibrating, "nothing rings any more: nothing starts again")
        assertEquals(1, logs().count { "\"VIBRATION_RESTARTED\"" in it })
    }

    /** Sound with vibration: only the vibration is started again (the sound plays on). */
    @Test fun soundWithVibrationGetsItsVibrationBackAfterScreenOff() {
        start(request(mode = RingingMode.SOUND))
        assertTrue(logs().any { "\"RING_OUTPUTS\"" in it && "\"haptics\":\"ALARM\"" in it }, logs().toString())
        context.getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idleFor(AlarmRingingService.SCREEN_OFF_RESTART_MS)
        assertTrue(vibrator35.isVibrating)
        assertTrue(logs().any { "\"AUDIO_STARTED\"" in it })
    }

    /** Dismissed, snoozed or timed out within the wait after SCREEN_OFF: the vibration does not come back. */
    @Test fun aRingThatEndsBeforeTheRestartStaysEnded() {
        for (reason in listOf(StopReason.DISMISS, StopReason.SNOOZE, StopReason.TIMEOUT)) {
            val id = "occ-${reason.name}"
            val service = start(request(id = id, mode = RingingMode.VIBRATE_ONLY))
            assertTrue(vibrator35.isVibrating, reason.name)
            context.getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
            context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            idleFor(AlarmRingingService.SCREEN_OFF_RESTART_MS / 2)
            service.stopRing(id, reason)
            idleFor(AlarmRingingService.SCREEN_OFF_RESTART_MS)
            assertFalse(vibrator35.isVibrating, reason.name)
        }
        assertTrue(logs().none { "\"VIBRATION_RESTARTED\"" in it }, logs().toString())
    }

    /** Of two rings the vibrating one ends within the wait; the other plays sound only (heard): nothing vibrates again. */
    @Test fun theVibratingRingEndingBeforeTheRestartLeavesNoVibration() {
        start(request(id = "occ-sound", mode = RingingMode.SOUND_ONLY))
        val service = start(request(id = "occ-vibrate", mode = RingingMode.VIBRATE_ONLY))
        assertTrue(vibrator35.isVibrating)
        context.getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idleFor(AlarmRingingService.SCREEN_OFF_RESTART_MS / 2)
        service.stopRing("occ-vibrate", StopReason.DISMISS)
        idleFor(AlarmRingingService.SCREEN_OFF_RESTART_MS)
        assertFalse(vibrator35.isVibrating)
        assertTrue(logs().none { "\"VIBRATION_RESTARTED\"" in it })
    }

    /** Sound only at alarm volume 0 vibrates in its stead (ringmode review M1): that vibration starts again too. */
    @Test fun soundOnlyStandInVibrationStartsAgainAfterScreenOff() {
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        audio.setStreamVolume(android.media.AudioManager.STREAM_ALARM, 0, 0)
        start(request(mode = RingingMode.SOUND_ONLY))
        assertEquals(AlarmRingingService.VIBRATION_PATTERN.toList(), vibrator35.pattern.toList())
        context.getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idleFor(AlarmRingingService.SCREEN_OFF_RESTART_MS)
        assertTrue(vibrator35.isVibrating)
        assertEquals(AlarmRingingService.VIBRATION_PATTERN.toList(), vibrator35.pattern.toList())
        assertTrue(logs().any { "\"VIBRATION_RESTARTED\"" in it && "\"haptics\":\"ALARM\"" in it }, logs().toString())
    }

    /** Sound only during a call taps shortly instead (review M1): the same short pattern starts again, not the alarm one. */
    @Test fun soundOnlyCallPatternStartsAgainAfterScreenOff() {
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        audio.mode = android.media.AudioManager.MODE_IN_CALL
        try {
            start(request(mode = RingingMode.SOUND_ONLY))
            assertEquals(AlarmRingingService.CALL_VIBRATION_PATTERN.toList(), vibrator35.pattern.toList())
            context.getSystemService(VibratorManager::class.java).defaultVibrator.cancel()
            context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            idleFor(AlarmRingingService.SCREEN_OFF_RESTART_MS)
            assertTrue(vibrator35.isVibrating)
            assertEquals(AlarmRingingService.CALL_VIBRATION_PATTERN.toList(), vibrator35.pattern.toList())
            assertTrue(logs().any { "\"VIBRATION_RESTARTED\"" in it && "\"haptics\":\"CALL\"" in it }, logs().toString())
        } finally {
            audio.mode = android.media.AudioManager.MODE_NORMAL
        }
    }

    /** Sound only with its sound heard never vibrates, so a screen-off starts nothing. */
    @Test fun soundOnlyStartsNoVibrationAtScreenOff() {
        start(request(mode = RingingMode.SOUND_ONLY))
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idleFor(AlarmRingingService.SCREEN_OFF_RESTART_MS)
        assertNull(vibrator35.pattern, "the vibrator was never asked")
        assertTrue(logs().none { "\"VIBRATION_RESTARTED\"" in it })
    }

    /** Android 10–12L cancel at their own SCREEN_OFF receiver (no start-time check): the restart comes after it. */
    @Test @Config(sdk = [29]) fun api29VibrationStartsAgainAfterScreenOff() {
        start(request(mode = RingingMode.VIBRATE_ONLY))
        val vibrator = context.getSystemService(Vibrator::class.java)
        vibrator.cancel()
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        idleFor(AlarmRingingService.SCREEN_OFF_RESTART_MS - 1)
        assertFalse(shadowOf(vibrator).isVibrating, "not before the system's own cancel")
        idleFor(1)
        assertTrue(shadowOf(vibrator).isVibrating)
    }

    // DI-01 ----------------------------------------------------------------------------------------------------------------

    /** Rung from the lock screen or another app: the loud channel (heads-up / full-screen); quiet while the screen is in front. */
    @Test fun theNotificationIsQuietWhileTheRingingScreenIsInFront() {
        val service = start(request(mode = RingingMode.SOUND))
        assertEquals(RingingNotifications.CHANNEL_RINGING, posted(service).channelId)
        assertNotNull(posted(service).fullScreenIntent)

        RingScreenPresence.started()
        service.ringScreenChanged("SCREEN_SHOWN")
        val quiet = posted(service)
        assertEquals(RingingNotifications.CHANNEL_RINGING_SHOWN, quiet.channelId)
        assertTrue(quiet.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(2, quiet.actions.size, "the same buttons in the shade")
        assertTrue(logs().any { "\"RING_NOTICE\"" in it && "\"shown\":true" in it && "\"SCREEN_SHOWN\"" in it })

        RingScreenPresence.stopped() // home, or the screen went off, while it still rings
        service.ringScreenChanged("SCREEN_HIDDEN")
        val loud = posted(service)
        assertEquals(RingingNotifications.CHANNEL_RINGING, loud.channelId)
        assertEquals(0, loud.flags and Notification.FLAG_ONLY_ALERT_ONCE, "may heads-up again")
        assertEquals(2, logs().count { "\"RING_NOTICE\"" in it })
        service.ringScreenChanged("SCREEN_HIDDEN")
        assertEquals(2, logs().count { "\"RING_NOTICE\"" in it }, "the same channel is not posted again")
    }

    /** The app in front opens the screen (RingingEntry): the first post is quiet already, no heads-up comes and goes. */
    @Test fun aRingThatStartsInTheAppIsPostedQuietFromTheStart() {
        RingScreenPresence.opening()
        val service = start(request(mode = RingingMode.SOUND))
        assertEquals(RingingNotifications.CHANNEL_RINGING_SHOWN, posted(service).channelId)
        assertTrue(logs().any { "\"RING_OUTPUTS\"" in it && "\"screenShown\":true" in it })
        RingScreenPresence.started()
        service.ringScreenChanged("SCREEN_SHOWN")
        idleFor(RingScreenPresence.OPENING_MS + 10)
        assertEquals(RingingNotifications.CHANNEL_RINGING_SHOWN, posted(service).channelId, "it came: stays quiet")
        assertTrue(logs().none { "\"RING_NOTICE\"" in it })
    }

    /**
     * Review 2026-12-02: shown only because the screen is on its way always comes with time left to wait, judged at one
     * instant — so the wait's end is always looked at again and the notification cannot stay quiet for good.
     */
    @Test fun shownByTheOpeningAloneIsAlwaysAwaited() {
        RingScreenPresence.opening(nowMs = 1_000)
        val end = 1_000 + RingScreenPresence.OPENING_MS
        for (now in end - 5..end + 5) {
            val state = RingScreenPresence.at(now)
            assertTrue(!state.shown || state.awaitingMs > 0, "at $now")
            assertEquals(now < end, state.shown, "at $now")
        }
        assertEquals(1, RingScreenPresence.at(end - 1).awaitingMs)
        RingScreenPresence.started()
        assertTrue(RingScreenPresence.at(end + 5).shown)
        assertEquals(0, RingScreenPresence.at(end + 5).awaitingMs, "in front: nothing awaited")
    }

    /** A ring that starts on the last millisecond of the wait is posted quiet and goes loud right after; one after it is loud. */
    @Test fun aRingStartingAtTheEndOfTheWaitDoesNotStayQuiet() {
        RingScreenPresence.opening()
        idleFor(RingScreenPresence.OPENING_MS - 1)
        val service = start(request(mode = RingingMode.SOUND))
        assertEquals(RingingNotifications.CHANNEL_RINGING_SHOWN, posted(service).channelId)
        idleFor(5)
        assertEquals(RingingNotifications.CHANNEL_RINGING, posted(service).channelId)
        assertTrue(logs().any { "\"RING_NOTICE\"" in it && "\"SCREEN_NOT_OPENED\"" in it })

        RingScreenPresence.opening()
        idleFor(RingScreenPresence.OPENING_MS)
        val later = start(request(id = "occ-2", mode = RingingMode.SOUND))
        assertEquals(RingingNotifications.CHANNEL_RINGING, shadowOf(later).lastForegroundNotification.channelId, "the wait is over: loud from the start")
    }

    /** The screen never came: once the wait is over the notification alerts as usual. */
    @Test fun aScreenThatNeverOpensGivesTheLoudNotificationBack() {
        RingScreenPresence.opening()
        val service = start(request(mode = RingingMode.SOUND))
        assertEquals(RingingNotifications.CHANNEL_RINGING_SHOWN, posted(service).channelId)
        idleFor(RingScreenPresence.OPENING_MS + 10)
        assertEquals(RingingNotifications.CHANNEL_RINGING, posted(service).channelId)
        assertTrue(logs().any { "\"RING_NOTICE\"" in it && "\"SCREEN_NOT_OPENED\"" in it }, logs().toString())
    }

    @Test fun theQuietChannelMakesNoSoundNorVibrationAndCannotHeadsUp() {
        RingingNotifications.ensureChannels(context)
        val quiet = notifications.getNotificationChannel(RingingNotifications.CHANNEL_RINGING_SHOWN)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, quiet.importance, "below HIGH: SystemUI neither peeks nor launches full screen")
        assertNull(quiet.sound)
        assertFalse(quiet.shouldVibrate())
        assertEquals(NotificationManager.IMPORTANCE_HIGH, notifications.getNotificationChannel(RingingNotifications.CHANNEL_RINGING).importance)
    }

    // DI-02 ----------------------------------------------------------------------------------------------------------------

    /** The buttons say what the ringing screen's say (ui-contract `app.ring.stop`, `app.ring.again`), in ko and en. */
    @Test fun notificationButtonsSayWhatTheScreenSays() {
        val contract = Json.parseToJsonElement(File("../ui-contract/i18n/strings.json").readText()).jsonObject
        fun text(key: String, lang: String) = contract.getValue(key).jsonObject.getValue(lang).jsonPrimitive.content
        for (lang in listOf("ko", "en")) {
            val localized = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) })
            val n = RingingNotifications.ringing(localized, request(mode = RingingMode.SOUND).copy(snoozeMinutes = 7), 1)
            assertEquals(listOf(text("app.ring.stop", lang), text("app.ring.again", lang).replace("{min}", "7")), n.actions.map { it.title.toString() }, lang)
            n.actions.forEach { assertFalse("·" in it.title, "no middle dot (ui-copy rule)") }
        }
    }

    /** The 1-minute test has no snooze on its screen, so none in its notification either; nor once snoozing is spent. */
    @Test fun theNotificationOffersSnoozeOnlyWhereTheScreenDoes() {
        TestRings.add(context, "test-alarm")
        assertEquals(1, RingingNotifications.ringing(context, request(alarmId = "test-alarm"), 1).actions.size, "a test ring")
        assertEquals(2, RingingNotifications.ringing(context, request(alarmId = "alarm-1"), 1).actions.size)
        assertEquals(1, RingingNotifications.ringing(context, request(alarmId = "alarm-1", snoozeAllowed = false), 1).actions.size, "spent or too late")
        assertFalse(RingingNotifications.offersSnooze(request(), test = true))
        assertTrue(RingingNotifications.offersSnooze(request(), test = false))
    }

    @Test fun theLimitedNotificationOffersTheSameButtons() {
        TestRings.add(context, "test-alarm")
        RingingNotifications.showLimited(context, request(id = "occ-9", alarmId = "test-alarm"))
        val limited = shadowOf(notifications).allNotifications.single()
        assertEquals(listOf(context.getString(app.larmu.R.string.dismiss)), limited.actions.map { it.title.toString() })
    }

}
