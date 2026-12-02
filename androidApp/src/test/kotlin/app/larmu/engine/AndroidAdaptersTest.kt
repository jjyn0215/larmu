package app.larmu.engine

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import android.os.Vibrator
import android.os.VibratorManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import app.larmu.shared.domain.CompactPhase
import app.larmu.storage.ReservationApi
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.ShadowPowerManager

/** Android adapters on Robolectric 4.16.1 (pinned). Behaviour on real devices is verified separately (emulator/redroid). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidAdaptersTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val alarms get() = context.getSystemService(AlarmManager::class.java)
    private val log = EngineLog { _, _ -> }

    @Before fun setUp() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        // Robolectric reads STREAM_ALARM as 0; a device's alarm volume is up unless a test turns it down (review M1 rule).
        context.getSystemService(android.media.AudioManager::class.java).setStreamVolume(android.media.AudioManager.STREAM_ALARM, 7, 0)
        RingingRegistry.rings.value.forEach { RingingRegistry.remove(it.request.occurrenceId) }
        RingScreenPresence.resetForTest() // the ringing screen is not in front here: the loud channel
    }

    @After fun tearDown() = EngineHost.resetForTest()

    private fun trigger(id: String, at: Instant = Instant.fromEpochMilliseconds(System.currentTimeMillis()) + 30.minutes, kind: TriggerKind = TriggerKind.PLANNED) =
        OsTrigger(id, "alarm-1", at, kind)

    private fun request(id: String = "occ-1", mode: RingingMode = RingingMode.VIBRATE_ONLY): RingRequest {
        val now = Clock.System.now()
        return RingRequest(id, "alarm-1", "cycle-1", now, now, now + 10.minutes, mode, 5, true, false, false, "Wake", false)
    }

    /** O9: only the user ending the 1-minute test on an unlocked device opens the app (들렸나요); other rings go back to what was there. */
    @Test fun theRingingScreenOpensTheAppOnlyAfterTheTestRing() {
        val tests = setOf("t1")
        assertTrue(AlarmActivity.opensAppAfter("t1", tests, unlocked = true, keyguardLocked = false))
        assertFalse(AlarmActivity.opensAppAfter("a1", tests, unlocked = true, keyguardLocked = false), "an ordinary alarm")
        assertFalse(AlarmActivity.opensAppAfter("t1", tests, unlocked = true, keyguardLocked = true), "not over the lock screen")
        assertFalse(AlarmActivity.opensAppAfter("t1", emptySet(), unlocked = false, keyguardLocked = true), "before the first unlock")
        assertFalse(AlarmActivity.opensAppAfter(null, tests, unlocked = true, keyguardLocked = false), "it rang out: nobody pressed anything")
        assertFalse(AlarmActivity.opensAppAfter("t1", tests, unlocked = true, keyguardLocked = false, vibrateOnly = true),
            "a test rung vibration only is not asked 들렸나요 (2026-12-02): nothing to open the app for")
    }

    @Test fun alarmClockPerOccurrenceWithImmutableIdempotentPendingIntent() {
        val port = AndroidAlarmPort(context, AndroidEnv(context))
        val first = trigger("occ-1")
        assertEquals(ReservationApi.ALARM_CLOCK, port.arm(first))
        assertEquals(ReservationApi.ALARM_CLOCK, port.arm(first.copy(kind = TriggerKind.SNOOZE, at = first.at + 5.minutes)))
        port.arm(trigger("occ-2"))
        val scheduled = shadowOf(alarms).scheduledAlarms
        assertEquals(2, scheduled.size, "re-registering the same occurrence replaces its alarm")
        val occ1 = scheduled.single { shadowOf(it.operation).savedIntent.data == AndroidAlarmPort.occurrenceUri("occ-1") }
        assertNotNull(occ1.alarmClockInfo, "user-visible alarm uses setAlarmClock")
        assertEquals((first.at + 5.minutes).toEpochMilliseconds(), occ1.triggerAtMs)
        assertTrue(shadowOf(occ1.operation).isImmutable)
        assertEquals(TriggerKind.SNOOZE.name, shadowOf(occ1.operation).savedIntent.getStringExtra(AndroidAlarmPort.EXTRA_KIND))
        port.disarm("occ-1")
        assertEquals(listOf(AndroidAlarmPort.occurrenceUri("occ-2")), shadowOf(alarms).scheduledAlarms.map { shadowOf(it.operation).savedIntent.data })
        port.disarm("never-armed")
    }

    @Test fun withoutExactPermissionTheInexactFallbackIsUsed() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val port = AndroidAlarmPort(context, AndroidEnv(context))
        assertEquals(ReservationApi.ALLOW_WHILE_IDLE, port.arm(trigger("occ-1")))
        val alarm = shadowOf(alarms).scheduledAlarms.single()
        assertNull(alarm.alarmClockInfo)
        assertTrue(alarm.isAllowWhileIdle)
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
    }

    @Test fun directBootStoreIsInDeviceProtectedStorageAndSurvivesCorruption() {
        val store = AtomicFileDirectBootStore(context, log)
        assertEquals(DeSnapshot(), store.load())
        val snapshot = DeSnapshot(entries = listOf(DeEntry("occ-1", "alarm-1", 1, 1_000, "2026-10-20", CompactPhase.SCHEDULED,
            mode = RingingMode.SOUND, snoozeMinutes = 5)), cancelled = listOf(DeCancel("occ-0", 9_000)))
        store.save(snapshot)
        val file = File(context.createDeviceProtectedStorageContext().filesDir, AtomicFileDirectBootStore.FILE_NAME)
        assertTrue(file.exists())
        assertEquals(snapshot, AtomicFileDirectBootStore(context, log).load(), "a new process reads what was fsync'ed")
        // 소리만 (2026-10-24): stored by name, so a copy written before the update still reads and the new mode round-trips.
        assertTrue("\"mode\":\"SOUND\"" in file.readText())
        val soundOnly = snapshot.copy(entries = snapshot.entries.map { it.copy(mode = RingingMode.SOUND_ONLY) })
        store.save(soundOnly)
        assertEquals(soundOnly, AtomicFileDirectBootStore(context, log).load())
        file.writeText("{not json")
        assertEquals(DeSnapshot(), AtomicFileDirectBootStore(context, log).load())
    }

    @Test fun ringingPortStartsTheForegroundServiceOnlyWithExactPermission() {
        val port = AndroidRingingPort(context, log)
        assertEquals(RingStart.FOREGROUND_SERVICE, port.start(request("occ-1")))
        val started = shadowOf(context).nextStartedService
        assertEquals(AlarmRingingService::class.java.name, started.component!!.className)
        assertEquals("occ-1", RingExtras.get(started)!!.occurrenceId)
        assertTrue(port.isActive("occ-1", "cycle-1"))

        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertEquals(RingStart.LIMITED_NOTIFICATION, port.start(request("occ-2")))
        assertNull(shadowOf(context).nextStartedService, "no FGS without the exact permission (M0)")
        val limited = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.single()
        assertEquals(RingingNotifications.CHANNEL_LIMITED_VIBRATE, limited.channelId, "a vibrate-only ring: the limited channel without sound")
        assertNotNull(limited.fullScreenIntent)
        assertTrue(RingingRegistry.get("occ-2")!!.limited)
        port.stop("occ-2", StopReason.DISMISS)
        assertEquals(0, shadowOf(context.getSystemService(NotificationManager::class.java)).size())
    }

    @Test fun serviceVibratesHoldsWakeLockAndReleasesEverythingOnStop() {
        val r = request("occ-1", RingingMode.VIBRATE_ONLY)
        RingingRegistry.put(RingingRegistry.ActiveRing(r, limited = false))
        val controller = Robolectric.buildService(AlarmRingingService::class.java, AlarmRingingService.startIntent(context, r)).create().startCommand(0, 1)
        val service = controller.get()
        val shadow = shadowOf(service)
        assertEquals(RingingNotifications.FGS_NOTIFICATION_ID, shadow.lastForegroundNotificationId)
        val notification = shadow.lastForegroundNotification
        assertEquals(RingingNotifications.CHANNEL_RINGING, notification.channelId)
        assertNotNull(notification.fullScreenIntent)
        assertEquals(2, notification.actions.size)
        val fgs = ShadowLog.getLogsForTag(AndroidEngineLog.TAG).map { it.msg }.single { "\"FGS_STARTED\"" in it }
        assertTrue("\"requestedType\":1024" in fgs, "API35 vibrate-only = systemExempted: $fgs")
        val vibrator = shadowOf(context.getSystemService(VibratorManager::class.java).defaultVibrator)
        assertTrue(vibrator.isVibrating)
        assertEquals(AlarmRingingService.VIBRATION_PATTERN.toList(), vibrator.pattern.toList())
        assertEquals(0, vibrator.repeat)
        val wake = ShadowPowerManager.getLatestWakeLock()
        assertTrue(wake.isHeld)

        service.stopRing("occ-1", StopReason.DISMISS)
        assertFalse(vibrator.isVibrating)
        assertFalse(wake.isHeld)
        assertTrue(shadow.isForegroundStopped)
        assertTrue(shadow.isStoppedBySelf)
        assertTrue(ShadowLog.getLogsForTag(AndroidEngineLog.TAG).any { "\"FGS_CLEANUP\"" in it.msg && "\"released_wakeLock\":true" in it.msg })
    }

    @Test @Config(sdk = [29]) fun api29VibrateOnlyNeverPassesSystemExempted() {
        val r = request("occ-1", RingingMode.VIBRATE_ONLY)
        RingingRegistry.put(RingingRegistry.ActiveRing(r, limited = false))
        Robolectric.buildService(AlarmRingingService::class.java, AlarmRingingService.startIntent(context, r)).create().startCommand(0, 1)
        val fgs = ShadowLog.getLogsForTag(AndroidEngineLog.TAG).map { it.msg }.single { "\"FGS_STARTED\"" in it }
        assertTrue("\"requestedType\":0" in fgs, fgs)
        assertTrue(shadowOf(context.getSystemService(Vibrator::class.java)).isVibrating)
    }

    @Test fun soundModeRequestsAlarmAudioFocus() {
        val r = request("occ-1", RingingMode.SOUND)
        RingingRegistry.put(RingingRegistry.ActiveRing(r, limited = false))
        Robolectric.buildService(AlarmRingingService::class.java, AlarmRingingService.startIntent(context, r)).create().startCommand(0, 1)
        shadowOf(Looper.getMainLooper()).idle()
        val focus = shadowOf(context.getSystemService(android.media.AudioManager::class.java)).lastAudioFocusRequest
        assertEquals(android.media.AudioAttributes.USAGE_ALARM, (focus.audioFocusRequest as android.media.AudioFocusRequest).audioAttributes.usage)
        val fgs = ShadowLog.getLogsForTag(AndroidEngineLog.TAG).map { it.msg }.single { "\"FGS_STARTED\"" in it }
        assertTrue("\"requestedType\":1026" in fgs, "API35 sound = systemExempted|mediaPlayback: $fgs")
    }

    /**
     * A5 (user decision 2026-10-23): focus refused in the background (Android 15+), the alarm plays without it after the
     * retries; once the ringing screen is in front it asks again and holds it — once.
     */
    @Test fun soundWithoutFocusAsksAgainWhenTheRingingScreenIsInFront() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo() }
        val shadow = shadowOf(audioManager)
        shadow.setNextFocusRequestResponse(android.media.AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val service = startService(request("occ-1", RingingMode.SOUND))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4))
        assertTrue(engineLogs().any { "\"AUDIO_FOCUS_DENIED\"" in it }, "played without focus after the retries")
        shadow.setNextFocusRequestResponse(android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        service.screenVisible()
        assertTrue(engineLogs().any { "\"AUDIO_FOCUS_REGAINED\"" in it })
        service.screenVisible()
        assertEquals(1, engineLogs().count { "\"AUDIO_FOCUS_REGAINED\"" in it || "\"AUDIO_FOCUS_DENIED_VISIBLE\"" in it }, "held: not asked again")
        assertFalse(AudioPolicy.askAgainWhenVisible(playing = true, holdsFocus = false, audioMode = android.media.AudioManager.MODE_IN_CALL), "never during a call")
        assertFalse(AudioPolicy.askAgainWhenVisible(playing = false, holdsFocus = false, audioMode = android.media.AudioManager.MODE_NORMAL), "nothing plays yet")
        service.stopRing("occ-1", StopReason.DISMISS)
    }

    /** 소리만 (2026-10-24): real audio on the alarm stream with the same FGS type as sound with vibration; the vibrator is never called. */
    @Test fun soundOnlyPlaysAlarmAudioAndNeverVibrates() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo() }
        val r = request("occ-1", RingingMode.SOUND_ONLY)
        RingingRegistry.put(RingingRegistry.ActiveRing(r, limited = false))
        val service = Robolectric.buildService(AlarmRingingService::class.java, AlarmRingingService.startIntent(context, r)).create().startCommand(0, 1).get()
        shadowOf(Looper.getMainLooper()).idle()
        val logs = ShadowLog.getLogsForTag(AndroidEngineLog.TAG).map { it.msg }
        assertTrue("\"requestedType\":1026" in logs.single { "\"FGS_STARTED\"" in it }, "API35 sound only = systemExempted|mediaPlayback")
        val focus = shadowOf(context.getSystemService(android.media.AudioManager::class.java)).lastAudioFocusRequest
        assertEquals(android.media.AudioAttributes.USAGE_ALARM, (focus.audioFocusRequest as android.media.AudioFocusRequest).audioAttributes.usage)
        assertTrue(logs.any { "\"AUDIO_STARTED\"" in it && "\"playing\":true" in it }, logs.toString())
        val vibrator = shadowOf(context.getSystemService(VibratorManager::class.java).defaultVibrator)
        assertFalse(vibrator.isVibrating, ShadowLog.getLogsForTag(AndroidEngineLog.TAG).map { it.msg }.toString())
        assertNull(vibrator.pattern, "the vibrator was never asked to vibrate")
        assertNull(vibrator.vibrationAttributesFromLastVibration)

        service.stopRing("occ-1", StopReason.DISMISS)
        assertTrue(logs.none { "\"AUDIO_FAILED\"" in it })
        assertTrue(ShadowLog.getLogsForTag(AndroidEngineLog.TAG).any { "\"FGS_CLEANUP\"" in it.msg && "\"released_audio\":true" in it.msg &&
            "\"released_vibration\":false" in it.msg })
        assertNotNull(shadowOf(context.getSystemService(android.media.AudioManager::class.java)).lastAbandonedAudioFocusRequest, "focus given back")
    }

    private val audioManager get() = context.getSystemService(android.media.AudioManager::class.java)
    private val defaultVibrator get() = shadowOf(context.getSystemService(VibratorManager::class.java).defaultVibrator)

    private fun startService(r: RingRequest): AlarmRingingService {
        RingingRegistry.put(RingingRegistry.ActiveRing(r, limited = false))
        return Robolectric.buildService(AlarmRingingService::class.java, AlarmRingingService.startIntent(context, r)).create().startCommand(0, 1).get()
    }

    private fun engineLogs() = ShadowLog.getLogsForTag(AndroidEngineLog.TAG).map { it.msg }

    /** Review M1: sound only during a call cannot be heard (no playback into the call), so a short pattern stands in until the sound starts. */
    @Test fun soundOnlyInACallVibratesShortlyUntilTheSoundStarts() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo() }
        audioManager.mode = android.media.AudioManager.MODE_IN_CALL
        try {
            startService(request("occ-1", RingingMode.SOUND_ONLY))
            assertTrue(engineLogs().any { "\"AUDIO_DEFERRED_IN_CALL\"" in it })
            assertTrue(defaultVibrator.isVibrating, "vibration stands in while the sound cannot be heard")
            assertEquals(AlarmRingingService.CALL_VIBRATION_PATTERN.toList(), defaultVibrator.pattern.toList(), "a short pattern in a call")
            audioManager.mode = android.media.AudioManager.MODE_NORMAL
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(AudioPolicy.CALL_CHECK_MS))
            assertTrue(engineLogs().any { "\"AUDIO_STARTED\"" in it && "\"playing\":true" in it })
            assertFalse(defaultVibrator.isVibrating, "the sound plays again: the stand-in stops")
        } finally {
            audioManager.mode = android.media.AudioManager.MODE_NORMAL
        }
    }

    /** Review M1: at alarm volume 0 the sound plays but is not heard; vibration stands in until the volume is up again. */
    @Test fun soundOnlyAtAlarmVolumeZeroVibratesUntilTheVolumeIsUp() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo() }
        audioManager.setStreamVolume(android.media.AudioManager.STREAM_ALARM, 0, 0)
        startService(request("occ-1", RingingMode.SOUND_ONLY))
        assertTrue(engineLogs().any { "\"AUDIO_STARTED\"" in it })
        assertTrue(defaultVibrator.isVibrating)
        assertEquals(AlarmRingingService.VIBRATION_PATTERN.toList(), defaultVibrator.pattern.toList())
        audioManager.setStreamVolume(android.media.AudioManager.STREAM_ALARM, 5, 0)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(AudioPolicy.CALL_CHECK_MS))
        assertFalse(defaultVibrator.isVibrating, "heard again: the stand-in stops")
    }

    /** Review M1: when no sound source plays (AUDIO_FAILED) the sound-only ring vibrates for the rest of the ring. */
    @Test fun soundOnlyWhosePlaybackFailedVibrates() {
        ShadowMediaPlayer.setMediaInfoProvider { null }
        val service = startService(request("occ-1", RingingMode.SOUND_ONLY))
        assertTrue(engineLogs().any { "\"AUDIO_FAILED\"" in it }, engineLogs().toString())
        assertTrue(defaultVibrator.isVibrating)
        assertEquals(AlarmRingingService.VIBRATION_PATTERN.toList(), defaultVibrator.pattern.toList())
        service.stopRing("occ-1", StopReason.DISMISS)
        assertFalse(defaultVibrator.isVibrating)
    }

    /** Review L4: the ring intent carries every mode by name (sound only included). */
    @Test fun ringIntentRoundTripsEveryMode() {
        val at = Instant.fromEpochMilliseconds(1_790_000_000_123) // the intent carries epoch ms
        for (mode in RingingMode.entries) {
            val r = request("occ-1", mode).copy(plannedAt = at, startedAt = at, ringUntil = at + 10.minutes)
            assertEquals(r, RingExtras.get(AlarmRingingService.startIntent(context, r)), mode.name)
        }
    }

    /** Two rings at once: the outputs are their union, and each goes when the last ring that wanted it stops. */
    @Test fun withSoundOnlyAndVibrateOnlyAtOnceEachOutputFollowsItsRings() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo() }
        val sound = request("occ-1", RingingMode.SOUND_ONLY)
        val vibrate = request("occ-2", RingingMode.VIBRATE_ONLY)
        RingingRegistry.put(RingingRegistry.ActiveRing(sound, limited = false))
        RingingRegistry.put(RingingRegistry.ActiveRing(vibrate, limited = false))
        val service = Robolectric.buildService(AlarmRingingService::class.java, AlarmRingingService.startIntent(context, sound)).create().startCommand(0, 1).get()
        val vibrator = shadowOf(context.getSystemService(VibratorManager::class.java).defaultVibrator)
        assertFalse(vibrator.isVibrating)
        service.onStartCommand(AlarmRingingService.startIntent(context, vibrate), 0, 2)
        assertTrue(vibrator.isVibrating, "the vibrate-only ring vibrates")
        val audio = shadowOf(context.getSystemService(android.media.AudioManager::class.java))
        service.stopRing("occ-2", StopReason.DISMISS)
        assertFalse(vibrator.isVibrating, "vibration stops with the last ring that wanted it")
        assertNull(audio.lastAbandonedAudioFocusRequest, "the sound-only ring keeps its audio")
        service.stopRing("occ-1", StopReason.DISMISS)
        assertNotNull(audio.lastAbandonedAudioFocusRequest)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun serviceStartedForAnAlreadyStoppedRingStillEntersAndLeavesForeground() {
        val r = request("occ-9")
        val controller = Robolectric.buildService(AlarmRingingService::class.java, AlarmRingingService.startIntent(context, r)).create().startCommand(0, 1)
        val shadow = shadowOf(controller.get())
        assertEquals(RingingNotifications.FGS_NOTIFICATION_ID, shadow.lastForegroundNotificationId, "startForeground honoured")
        assertTrue(shadow.isStoppedBySelf)
        assertFalse(shadowOf(context.getSystemService(VibratorManager::class.java).defaultVibrator).isVibrating)
    }

    @Test fun periodicReconcileIsOneUniqueFifteenMinuteWork() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        ReconcileScheduler.ensure(context)
        ReconcileScheduler.ensure(context)
        val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork(ReconcileScheduler.UNIQUE_WORK).get()
        assertEquals(1, infos.size)
        assertEquals(WorkInfo.State.ENQUEUED, infos.single().state)
        assertEquals(15.minutes.inWholeMilliseconds, infos.single().periodicityInfo!!.repeatIntervalMillis)
    }

    @Test fun lockedBootRecoveryOnlySchedulesFromDe() {
        // DE copy with one due-in-the-future occurrence; CE is not even opened by this path.
        val at = Clock.System.now() + 30.minutes
        AtomicFileDirectBootStore(context, log).save(DeSnapshot(entries = listOf(DeEntry("8c9b2b4e-5c1d-4a52-9d7d-2f6f0c1e1a01", "7c9e6679-7425-40de-944b-e07fc1f90ae7", 1,
            at.toEpochMilliseconds() / 1000 * 1000, "2026-10-20", CompactPhase.SCHEDULED, mode = RingingMode.SOUND, snoozeMinutes = 5))))
        val host = EngineHost.get(context)
        host.call { it.directBootReconcile("LOCKED_BOOT_COMPLETED", triggered = null) }
        val alarm = shadowOf(alarms).scheduledAlarms.single()
        assertEquals(at.toEpochMilliseconds() / 1000 * 1000, alarm.triggerAtMs)
        assertNull(shadowOf(context).nextStartedService, "boot path never starts the ringing service")
    }

    @Test fun manifestReceiversDeclareTheRecoveryActions() {
        val intent = Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED).setPackage(context.packageName)
        val receivers = context.packageManager.queryBroadcastReceivers(intent, 0).map { it.activityInfo.name }
        assertTrue(RecoveryReceiver::class.java.name in receivers, receivers.toString())
        assertTrue(context.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_USER_UNLOCKED).setPackage(context.packageName), 0)
            .any { it.activityInfo.name == RecoveryReceiver::class.java.name })
    }

    // ---------------- review (Gemini) items: written to fail first ----------------

    @Test fun reviewNullIntentRestartWithNothingToRestoreIsNotSticky() {
        val service = Robolectric.buildService(AlarmRingingService::class.java).create().get()
        assertEquals(android.app.Service.START_NOT_STICKY, service.onStartCommand(null, 0, 1))
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun reviewWithoutAnEligibleTypeTheServiceStillCallsStartForegroundBeforeStopping() {
        // Exact permission revoked between the trigger and the service start: stopping without startForeground would
        // crash the app (ActiveServices.bringDownServiceLocked -> SERVICE_FOREGROUND_CRASH_MSG, AOSP API29~35).
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val r = request("occ-1")
        RingingRegistry.put(RingingRegistry.ActiveRing(r, limited = false))
        val controller = Robolectric.buildService(AlarmRingingService::class.java, AlarmRingingService.startIntent(context, r)).create()
        shadowOf(controller.get()).setThrowInStartForeground(SecurityException("systemExempted needs the exact alarm permission"))
        controller.startCommand(0, 1)
        val shadow = shadowOf(controller.get())
        assertTrue(ShadowLog.getLogsForTag(AndroidEngineLog.TAG).any { "\"FGS_START_REJECTED\"" in it.msg && "SecurityException" in it.msg },
            "startForeground was attempted (and refused) before stopping")
        assertTrue(shadow.isStoppedBySelf)
        assertTrue(RingingRegistry.get("occ-1")!!.limited)
        assertEquals(RingingNotifications.CHANNEL_LIMITED_VIBRATE, shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.single().channelId)
    }

    @Test fun reviewDuringACallTheAlarmVibratesAndDefersAudioUntilTheCallEnds() {
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        audio.mode = android.media.AudioManager.MODE_IN_CALL
        val r = request("occ-1", RingingMode.SOUND)
        RingingRegistry.put(RingingRegistry.ActiveRing(r, limited = false))
        Robolectric.buildService(AlarmRingingService::class.java, AlarmRingingService.startIntent(context, r)).create().startCommand(0, 1)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(5))
        assertTrue(shadowOf(context.getSystemService(VibratorManager::class.java).defaultVibrator).isVibrating)
        assertNull(shadowOf(audio).lastAudioFocusRequest, "no focus request / forced playback during a call")
        assertTrue(ShadowLog.getLogsForTag(AndroidEngineLog.TAG).none { "\"AUDIO_STARTED\"" in it.msg || "\"AUDIO_FOCUS_DENIED\"" in it.msg })
        audio.mode = android.media.AudioManager.MODE_NORMAL
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(3))
        assertNotNull(shadowOf(audio).lastAudioFocusRequest, "audio resumes once the call ended")
    }

    // ---------------- 2026-12-02 S24+ 보고 "울림 방식 진동인데 소리와 진동이 같이 남" ----------------

    /** Limited mode (no FGS) follows the ringing mode: its alert is the channel's, so each mode has a channel of its own. */
    @Test fun theLimitedAlertFollowsTheRingingMode() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val port = AndroidRingingPort(context, log)
        val manager = context.getSystemService(NotificationManager::class.java)
        RingingMode.entries.forEachIndexed { i, mode ->
            assertEquals(RingStart.LIMITED_NOTIFICATION, port.start(request("occ-$i", mode)))
            val posted = shadowOf(manager).allNotifications.last()
            assertEquals(RingingNotifications.limitedChannel(mode), posted.channelId, mode.name)
            val channel = manager.getNotificationChannel(posted.channelId)
            assertEquals(mode.sound, channel.sound != null, "${mode.name}: sound only where the mode has it")
            assertEquals(mode.vibration, channel.shouldVibrate(), "${mode.name}: vibration only where the mode has it")
            // Silent or not, the alarm usage: a channel without attributes vibrates as a notification (muted by 알림 진동 끔, alarms-only DND).
            assertEquals(android.media.AudioAttributes.USAGE_ALARM, channel.audioAttributes?.usage, "${mode.name}: alarm usage")
            port.stop("occ-$i", StopReason.DISMISS)
        }
        assertEquals(3, RingingMode.entries.map(RingingNotifications::limitedChannel).toSet().size)
        assertEquals(RingingNotifications.CHANNEL_LIMITED, RingingNotifications.limitedChannel(RingingMode.SOUND), "sound with vibration keeps its channel")
        assertEquals(null, manager.getNotificationChannel(RingingNotifications.CHANNEL_RINGING).sound, "the ringing channel stays silent")
    }

    /** Vibrate only: the service vibrates and never asks for focus nor plays, however long it rings. */
    @Test fun vibrateOnlyNeverPlaysSound() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo() }
        startService(request("occ-1", RingingMode.VIBRATE_ONLY))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(10))
        assertTrue(defaultVibrator.isVibrating)
        assertNull(shadowOf(audioManager).lastAudioFocusRequest, "no focus request")
        assertTrue(engineLogs().none { "\"AUDIO_STARTED\"" in it || "\"AUDIO_FAILED\"" in it }, "no player")
        assertTrue(engineLogs().any { "\"RING_OUTPUTS\"" in it && "\"mode\":\"VIBRATE_ONLY\"" in it })
    }

    /** Sound with vibration joins a vibrate-only ring: sound while it rings, and when it ends the vibrate-only ring is silent again. */
    @Test fun aSoundRingJoiningAVibrateOnlyOneTakesItsSoundAlongWhenItEnds() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo() }
        val vibrate = request("occ-1", RingingMode.VIBRATE_ONLY)
        val sound = request("occ-2", RingingMode.SOUND)
        RingingRegistry.put(RingingRegistry.ActiveRing(sound, limited = false))
        val service = startService(vibrate)
        assertNull(shadowOf(audioManager).lastAudioFocusRequest)
        service.onStartCommand(AlarmRingingService.startIntent(context, sound), 0, 2)
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(shadowOf(audioManager).lastAudioFocusRequest, "the sound ring plays")
        service.stopRing("occ-2", StopReason.DISMISS)
        assertNotNull(shadowOf(audioManager).lastAbandonedAudioFocusRequest, "its sound goes with it")
        assertFalse(engineLogs().any { "\"FGS_CLEANUP\"" in it }, "the vibrate-only ring still rings")
        assertTrue(defaultVibrator.isVibrating, "and vibrates")
    }

    /** The engine failed at the trigger: the fail-open ring is rung the way the Direct Boot copy says (vibrate only stays so). */
    @Test fun theFailOpenRingFollowsTheDirectBootCopysMode() {
        val entry = DeEntry("occ-v", "alarm-v", 1, System.currentTimeMillis(), "2026-12-02", CompactPhase.SCHEDULED, mode = RingingMode.VIBRATE_ONLY, snoozeMinutes = 10)
        AtomicFileDirectBootStore(context, log).save(DeSnapshot(entries = listOf(entry)))
        val host = EngineHost.get(context)
        host.failOpen("occ-v", IllegalStateException("ledger"))
        val started = RingExtras.get(assertNotNull(shadowOf(context).nextStartedService))!!
        assertEquals("occ-v" to RingingMode.VIBRATE_ONLY, started.occurrenceId to started.mode)
        assertEquals(10, started.snoozeMinutes)
        host.failOpen("occ-unknown", IllegalStateException("ledger"))
        assertEquals(RingingMode.SOUND, RingExtras.get(shadowOf(context).nextStartedService)!!.mode, "not in the copy: with sound")
    }
}
