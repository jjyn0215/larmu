package app.larmu.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.UserManager
import app.larmu.R
import app.larmu.shared.domain.ActionType
import java.text.DateFormat
import java.util.Date

/**
 * Alarm notifications (PRD 5.2 전체 화면, 6.3.5). The FGS notification carries the full-screen intent to [AlarmActivity];
 * on the lock screen only a generic name is public (PRD 4 울림 화면 원칙). DND and channel settings are never overridden.
 */
object RingingNotifications {
    const val CHANNEL_RINGING = "alarm_ringing_v1"
    /**
     * The same ringing notification while the ringing screen is in front (DI-01, S24+ 2026-12-02: the heads-up of
     * [CHANNEL_RINGING] covered the screen's name and time). Below high importance SystemUI neither peeks nor launches the
     * full-screen intent, and an update onto it takes a heads-up already showing down (AOSP HeadsUpCoordinator.onEntryUpdated);
     * it stays in the shade. An app cannot change a channel's importance once made, hence a channel of its own.
     */
    const val CHANNEL_RINGING_SHOWN = "alarm_ringing_shown_v1"
    /** Limited mode, sound with vibration (the channel of every limited alarm before 2026-12-02). */
    const val CHANNEL_LIMITED = "alarm_limited_v1"
    /** Limited mode, sound only. */
    const val CHANNEL_LIMITED_SOUND = "alarm_limited_sound_v1"
    /** Limited mode, vibration only: no sound at all. */
    const val CHANNEL_LIMITED_VIBRATE = "alarm_limited_vibrate_v1"
    const val FGS_NOTIFICATION_ID = 1001
    private val LIMITED_VIBRATION = longArrayOf(0, 800, 600, 800)
    private val ALARM_AUDIO: AudioAttributes =
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    /**
     * The limited alert follows how this device rings the alarm (2026-12-02, S24+ 보고 "진동인데 소리도 남"): its sound and
     * vibration are the channel's and a channel's never change once made, so each ringing mode has its own channel.
     */
    fun limitedChannel(mode: RingingMode): String = when (mode) {
        RingingMode.SOUND -> CHANNEL_LIMITED
        RingingMode.SOUND_ONLY -> CHANNEL_LIMITED_SOUND
        RingingMode.VIBRATE_ONLY -> CHANNEL_LIMITED_VIBRATE
    }

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_RINGING, context.getString(R.string.channel_ringing), NotificationManager.IMPORTANCE_HIGH).apply {
            // The service plays sound/vibration itself; the channel stays silent so it never doubles them.
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        manager.createNotificationChannel(NotificationChannel(CHANNEL_RINGING_SHOWN, context.getString(R.string.channel_ringing_shown), NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        // No FGS in limited mode: the one-shot channel alert is the only sound (not a loop), and only where the mode has sound.
        RingingMode.entries.forEach { mode ->
            val name = context.getString(when (mode) {
                RingingMode.SOUND -> R.string.channel_limited
                RingingMode.SOUND_ONLY -> R.string.channel_limited_sound
                RingingMode.VIBRATE_ONLY -> R.string.channel_limited_vibrate
            })
            manager.createNotificationChannel(NotificationChannel(limitedChannel(mode), name, NotificationManager.IMPORTANCE_HIGH).apply {
                // No sound for vibrate only, but the alarm usage stays: the channel's attributes are what its vibration is judged by
                // (null = notification usage, muted by 알림 진동 끔 and by Do Not Disturb that lets only alarms through).
                setSound(if (mode.sound) RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) else null, ALARM_AUDIO)
                enableVibration(mode.vibration)
                if (mode.vibration) vibrationPattern = LIMITED_VIBRATION
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            })
        }
    }

    /**
     * The ringing FGS notification. [shown]: the ringing screen is in front, so it goes on [CHANNEL_RINGING_SHOWN] (no heads-up
     * over the screen); back on [CHANNEL_RINGING] it heads-up again where the system allows (no only-alert-once).
     */
    fun ringing(context: Context, request: RingRequest, activeCount: Int, shown: Boolean = false): Notification {
        ensureChannels(context)
        val ui = activityIntent(context, request.occurrenceId)
        val text = context.getString(R.string.ringing_at, time(context, request))
        val channel = if (shown) CHANNEL_RINGING_SHOWN else CHANNEL_RINGING
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_dawn_bell_notification)
            .setContentTitle(request.title ?: context.getString(R.string.alarm_generic))
            .setContentText(if (activeCount > 1) context.getString(R.string.ringing_count, activeCount) else text)
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .setContentIntent(ui)
            .setFullScreenIntent(ui, true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(context, channel, text))
            .addAction(action(context, request, ActionType.DISMISS))
        if (offersSnooze(request, isTest(context, request))) builder.addAction(action(context, request, ActionType.SNOOZE))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return builder.build()
    }

    /** Last-resort foreground notification when building the full one failed: startForeground must still be called. */
    fun minimal(context: Context): Notification {
        ensureChannels(context)
        return Notification.Builder(context, CHANNEL_RINGING).setSmallIcon(R.drawable.ic_dawn_bell_notification)
            .setContentTitle(context.getString(R.string.alarm_generic)).setCategory(Notification.CATEGORY_ALARM).setOngoing(true).build()
    }

    fun showLimited(context: Context, request: RingRequest) {
        ensureChannels(context)
        val ui = activityIntent(context, request.occurrenceId)
        val text = context.getString(R.string.limited_text, time(context, request))
        val channel = limitedChannel(request.mode)
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_dawn_bell_notification)
            .setContentTitle(request.title ?: context.getString(R.string.alarm_generic))
            .setContentText(text)
            .setCategory(Notification.CATEGORY_ALARM)
            .setContentIntent(ui)
            .setFullScreenIntent(ui, true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(context, channel, text))
            .setTimeoutAfter((request.ringUntil.toEpochMilliseconds() - System.currentTimeMillis()).coerceAtLeast(1_000))
            .addAction(action(context, request, ActionType.DISMISS))
        if (offersSnooze(request, isTest(context, request))) builder.addAction(action(context, request, ActionType.SNOOZE))
        context.getSystemService(NotificationManager::class.java).notify(limitedId(request.occurrenceId), builder.build())
    }

    fun cancelLimited(context: Context, occurrenceId: String) =
        context.getSystemService(NotificationManager::class.java).cancel(limitedId(occurrenceId))

    private fun limitedId(occurrenceId: String) = 2000 + (occurrenceId.hashCode() and 0x7fff)

    private fun publicVersion(context: Context, channel: String, text: String) = Notification.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_dawn_bell_notification).setContentTitle(context.getString(R.string.alarm_generic)).setContentText(text)
        .setCategory(Notification.CATEGORY_ALARM).build()

    private fun time(context: Context, request: RingRequest) =
        DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(request.plannedAt.toEpochMilliseconds()))

    fun activityIntent(context: Context, occurrenceId: String): PendingIntent = PendingIntent.getActivity(context, 0,
        Intent(context, AlarmActivity::class.java).setData(Uri.parse("larmu://ring/$occurrenceId")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /**
     * DI-02 (S24+ 2026-12-02): the notification offers what the ringing screen offers. The engine's [RingRequest.snoozeAllowed]
     * already counts the snoozes used and the occurrence's end; a test ring has no snooze on the screen (RingItem.canSnooze),
     * so none here either.
     */
    fun offersSnooze(request: RingRequest, test: Boolean): Boolean = request.snoozeAllowed && !test

    /** A 1-minute test ([TestRings], credential-encrypted: before the first unlock none can be read, nor was one set then). */
    private fun isTest(context: Context, request: RingRequest): Boolean =
        context.getSystemService(UserManager::class.java).isUserUnlocked && runCatching { request.alarmId in TestRings.ids(context) }.getOrDefault(false)

    /** The buttons say what the ringing screen's do (`app.ring.stop`, `app.ring.again`; engine copies in res/values*). */
    private fun action(context: Context, request: RingRequest, type: ActionType): Notification.Action {
        val intent = Intent(context, AlarmActionReceiver::class.java).setAction(AlarmActionReceiver.ACTION)
            .setData(Uri.parse("larmu://action/${type.name}/${request.occurrenceId}"))
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val label = if (type == ActionType.DISMISS) context.getString(R.string.dismiss)
            else context.getString(R.string.snooze_minutes, request.snoozeMinutes)
        return Notification.Action.Builder(null, label, pending).build()
    }
}
