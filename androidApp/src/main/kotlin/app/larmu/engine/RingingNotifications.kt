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
    const val CHANNEL_LIMITED = "alarm_limited_v1"
    const val FGS_NOTIFICATION_ID = 1001

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_RINGING, context.getString(R.string.channel_ringing), NotificationManager.IMPORTANCE_HIGH).apply {
            // The service plays sound/vibration itself; the channel stays silent so it never doubles them.
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        manager.createNotificationChannel(NotificationChannel(CHANNEL_LIMITED, context.getString(R.string.channel_limited), NotificationManager.IMPORTANCE_HIGH).apply {
            // No FGS in limited mode: the one-shot channel alert is the only sound (not a loop).
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 800, 600, 800)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
    }

    fun ringing(context: Context, request: RingRequest, activeCount: Int): Notification {
        ensureChannels(context)
        val ui = activityIntent(context, request.occurrenceId)
        val text = context.getString(R.string.ringing_at, time(context, request))
        val builder = Notification.Builder(context, CHANNEL_RINGING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(request.title ?: context.getString(R.string.alarm_generic))
            .setContentText(if (activeCount > 1) context.getString(R.string.ringing_count, activeCount) else text)
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .setContentIntent(ui)
            .setFullScreenIntent(ui, true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(context, CHANNEL_RINGING, text))
            .addAction(action(context, request, ActionType.DISMISS))
        if (request.snoozeAllowed) builder.addAction(action(context, request, ActionType.SNOOZE))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return builder.build()
    }

    /** Last-resort foreground notification when building the full one failed: startForeground must still be called. */
    fun minimal(context: Context): Notification {
        ensureChannels(context)
        return Notification.Builder(context, CHANNEL_RINGING).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(context.getString(R.string.alarm_generic)).setCategory(Notification.CATEGORY_ALARM).setOngoing(true).build()
    }

    fun showLimited(context: Context, request: RingRequest) {
        ensureChannels(context)
        val ui = activityIntent(context, request.occurrenceId)
        val text = context.getString(R.string.limited_text, time(context, request))
        val builder = Notification.Builder(context, CHANNEL_LIMITED)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(request.title ?: context.getString(R.string.alarm_generic))
            .setContentText(text)
            .setCategory(Notification.CATEGORY_ALARM)
            .setContentIntent(ui)
            .setFullScreenIntent(ui, true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(context, CHANNEL_LIMITED, text))
            .setTimeoutAfter((request.ringUntil.toEpochMilliseconds() - System.currentTimeMillis()).coerceAtLeast(1_000))
            .addAction(action(context, request, ActionType.DISMISS))
        if (request.snoozeAllowed) builder.addAction(action(context, request, ActionType.SNOOZE))
        context.getSystemService(NotificationManager::class.java).notify(limitedId(request.occurrenceId), builder.build())
    }

    fun cancelLimited(context: Context, occurrenceId: String) =
        context.getSystemService(NotificationManager::class.java).cancel(limitedId(occurrenceId))

    private fun limitedId(occurrenceId: String) = 2000 + (occurrenceId.hashCode() and 0x7fff)

    private fun publicVersion(context: Context, channel: String, text: String) = Notification.Builder(context, channel)
        .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle(context.getString(R.string.alarm_generic)).setContentText(text)
        .setCategory(Notification.CATEGORY_ALARM).build()

    private fun time(context: Context, request: RingRequest) =
        DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(request.plannedAt.toEpochMilliseconds()))

    fun activityIntent(context: Context, occurrenceId: String): PendingIntent = PendingIntent.getActivity(context, 0,
        Intent(context, AlarmActivity::class.java).setData(Uri.parse("larmu://ring/$occurrenceId")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun action(context: Context, request: RingRequest, type: ActionType): Notification.Action {
        val intent = Intent(context, AlarmActionReceiver::class.java).setAction(AlarmActionReceiver.ACTION)
            .setData(Uri.parse("larmu://action/${type.name}/${request.occurrenceId}"))
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val label = if (type == ActionType.DISMISS) context.getString(R.string.dismiss)
            else context.getString(R.string.snooze_minutes, request.snoozeMinutes)
        return Notification.Action.Builder(null, label, pending).build()
    }
}
