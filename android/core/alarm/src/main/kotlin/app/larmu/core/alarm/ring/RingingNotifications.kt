package app.larmu.core.alarm.ring

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import app.larmu.core.data.RingMode
import app.larmu.engine.AlarmActionReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The ringing notifications (PRD 5.2·6.3.4·6.3.5, ADR 0016), on the old app's channel IDs: a person's sound and importance
 * settings of a channel stay with an update (native-migration-plan 2.2). Channel settings and Do Not Disturb are never overridden.
 *
 * They never name the alarm, locked or not: the generic name (`ring.generic`) is their title, the alarm's shows on the ringing
 * screen only (PRD 4, decided 2026-12-30). A private notification's public version is what the lock screen shows only when the
 * person hid sensitive content there; Android's default shows all of it, and a channel's lock screen visibility set by the
 * app is cleared by the system. The public version and [Notification.VISIBILITY_PRIVATE] stay, for what Android does with them.
 *
 * - The ringing service's notification: full-screen intent to the ringing screen, snooze and dismiss. Its channel is silent
 *   (the service plays). While the ringing screen is in front it goes on [CHANNEL_RINGING_SHOWN], with no heads-up over it.
 * - Limited (no ringing service): one notification per ring on the channel of its mode, whose one alert is all it sounds
 *   (the system alarm sound, not a loop: a channel's sound is fixed, so the alarm's own sound is not used).
 *
 * A button's PendingIntent is the ring's own: its cycle is part of its identity ([actionUri]), so the button of an earlier
 * cycle (a snooze, then the ring again) tells that cycle and the alarm core refuses it (`STALE_CYCLE`). A ring's buttons are
 * cancelled once it ends ([cancelActions]).
 */
@Singleton
class RingingNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
    private val texts: RingingTexts,
) {
    private val manager: NotificationManager get() = context.getSystemService(NotificationManager::class.java)

    fun ensureChannels() {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_RINGING, texts.channelName(CHANNEL_RINGING), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_RINGING_SHOWN, texts.channelName(CHANNEL_RINGING_SHOWN), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
        RingMode.entries.forEach { mode ->
            val id = limitedChannel(mode)
            manager.createNotificationChannel(
                NotificationChannel(id, texts.channelName(id), NotificationManager.IMPORTANCE_HIGH).apply {
                    // The alarm usage also for vibration only: the channel's attributes are what its vibration is judged by.
                    setSound(if (mode != RingMode.VIBRATE_ONLY) RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) else null, ALARM_AUDIO)
                    enableVibration(mode != RingMode.SOUND_ONLY)
                    if (mode != RingMode.SOUND_ONLY) vibrationPattern = LIMITED_VIBRATION
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                },
            )
        }
    }

    /** The ringing service's notification for [front], with [count] rings under way; [shown]: the ringing screen is in front. */
    fun ringing(front: Ring, count: Int, shown: Boolean): Notification {
        ensureChannels()
        val channel = if (shown) CHANNEL_RINGING_SHOWN else CHANNEL_RINGING
        return builder(channel, front, if (count > 1) texts.alsoRinging(count - 1) else texts.ringing())
            .setOngoing(true)
            .build()
    }

    /** What the ringing service shows when it must come to the foreground and nothing rings any more (it stops at once). */
    fun placeholder(): Notification {
        ensureChannels()
        return Notification.Builder(context, CHANNEL_RINGING_SHOWN)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(texts.generic())
            .setCategory(Notification.CATEGORY_ALARM)
            .build()
    }

    /** A limited ring: its notification alone (ADR 0016), gone by itself at [Ring.until]. */
    fun showLimited(ring: Ring) {
        ensureChannels()
        val left = Duration.between(Instant.now(), ring.until).toMillis().coerceAtLeast(1)
        val notification = builder(limitedChannel(ring.mode), ring, texts.ringing())
            .setTimeoutAfter(left)
            .setAutoCancel(false)
            .build()
        manager.notify(limitedId(ring.occurrenceId), notification)
    }

    fun cancelLimited(occurrenceId: String) = manager.cancel(limitedId(occurrenceId))

    private fun builder(channel: String, ring: Ring, text: String): Notification.Builder {
        val screen = PendingIntent.getActivity(context, SCREEN_REQUEST, RingScreen.intent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(texts.generic())
            .setContentText(text)
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(
                Notification.Builder(context, channel)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle(texts.generic())
                    .setContentText(text)
                    .setCategory(Notification.CATEGORY_ALARM)
                    .build(),
            )
            .setWhen(ring.startedAt.toEpochMilli())
            .setShowWhen(true)
            .setContentIntent(screen)
            .setFullScreenIntent(screen, true)
        if (ring.canSnooze) builder.addAction(action(ring, RingAction.SNOOZE, texts.snooze(ring.snoozeMinutes)))
        builder.addAction(action(ring, RingAction.DISMISS, texts.dismiss()))
        return builder
    }

    private fun action(ring: Ring, action: RingAction, label: String): Notification.Action =
        Notification.Action.Builder(null, label, checkNotNull(actionIntent(ring, action, 0))).build()

    /** The ring's buttons answer nothing once it ended (answered, run out): their PendingIntents are cancelled. */
    fun cancelActions(ring: Ring) = RingAction.entries.forEach { actionIntent(ring, it, PendingIntent.FLAG_NO_CREATE)?.cancel() }

    /** The PendingIntent of [ring]'s [action] button, one per occurrence, cycle and action: nothing of another ring updates it. */
    private fun actionIntent(ring: Ring, action: RingAction, flags: Int): PendingIntent? {
        val intent = Intent(context, AlarmActionReceiver::class.java)
            .setAction(ACTION_ALARM)
            .setData(actionUri(action, ring.occurrenceId, ring.cycleId))
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or flags)
    }

    companion object {
        /** The ringing service's notification (silent channel, the service plays). */
        const val CHANNEL_RINGING = "alarm_ringing_v1"

        /** The same while the ringing screen is in front: no heads-up over it. */
        const val CHANNEL_RINGING_SHOWN = "alarm_ringing_shown_v1"

        /** Limited, sound with vibration (the channel of every limited ring in the old app before 2026-12-02). */
        const val CHANNEL_LIMITED = "alarm_limited_v1"
        const val CHANNEL_LIMITED_SOUND = "alarm_limited_sound_v1"
        const val CHANNEL_LIMITED_VIBRATE = "alarm_limited_vibrate_v1"

        /** The ringing service's notification ID. */
        const val RINGING_ID = 0x4C52

        /** The old app's action of the notification buttons ([AlarmActionReceiver]). */
        const val ACTION_ALARM = "app.larmu.action.ALARM_ACTION"

        /** The cycle as the old app's buttons told it, beside an identity without one; ours tell it in their identity. */
        const val EXTRA_CYCLE = "cycleId"
        private const val SCREEN_REQUEST = 3

        private val LIMITED_VIBRATION = longArrayOf(0, 800, 600, 800, 600, 800)

        private val ALARM_AUDIO: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        fun limitedChannel(mode: RingMode): String = when (mode) {
            RingMode.SOUND -> CHANNEL_LIMITED
            RingMode.SOUND_ONLY -> CHANNEL_LIMITED_SOUND
            RingMode.VIBRATE_ONLY -> CHANNEL_LIMITED_VIBRATE
        }

        /** A limited ring's notification ID (one per occurrence, away from [RINGING_ID]). */
        fun limitedId(occurrenceId: String): Int = occurrenceId.hashCode().let { if (it == RINGING_ID) it + 1 else it }

        /**
         * The button's identity: `larmu://action/<SNOOZE|DISMISS>/<occurrenceId>/<cycleId>`, one PendingIntent per ring and
         * action. The old app's had no cycle segment ([EXTRA_CYCLE]).
         */
        fun actionUri(action: RingAction, occurrenceId: String, cycleId: String): Uri =
            Uri.parse("larmu://action/${action.name}/$occurrenceId/$cycleId")
    }
}
