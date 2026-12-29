package app.larmu.engine

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.BundledSounds
import app.larmu.core.alarm.ring.FgsTypes
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.alarm.ring.RingController
import app.larmu.core.alarm.ring.RingPlayer
import app.larmu.core.alarm.ring.RingingNotifications
import app.larmu.core.data.RingMode
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The ringing foreground service (`app.larmu.engine.AlarmRingingService`, the old app's name; PRD 5.2·6.3.4, ADR 0016): one for
 * every ring under way, sound and vibration alike. It follows [ActiveRings]: plays what rings ([RingPlayer]), shows the ring
 * at the front in its notification (the screen's channel while the ringing screen is in front), and stops once nothing rings.
 *
 * Every start comes to the foreground at once (`startForegroundService` is always followed by `startForeground`). Should that
 * fail (an ineligible type, a start the system no longer allows), its rings go on as limited notifications.
 */
@AndroidEntryPoint
class AlarmRingingService : Service() {
    @Inject lateinit var rings: ActiveRings
    @Inject lateinit var notifications: RingingNotifications
    @Inject lateinit var controller: RingController
    @Inject lateinit var sounds: BundledSounds
    @Inject lateinit var log: EngineLog

    private val scope = MainScope()
    private lateinit var player: RingPlayer
    private var following: Job? = null
    private var type = -1

    override fun onCreate() {
        super.onCreate()
        player = RingPlayer(this, sounds, log)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val audible = rings.rings.value.filterNot { it.limited }
        if (!foreground(audible)) {
            controller.demote("FGS_FOREGROUND_FAILED")
            finish()
            return START_NOT_STICKY
        }
        if (audible.isEmpty()) {
            finish()
            return START_NOT_STICKY
        }
        if (following == null) {
            following = scope.launch {
                combine(rings.rings, rings.screenShown) { all, shown -> all.filterNot { it.limited } to shown }.collect { (now, shown) -> render(now, shown) }
            }
        }
        return START_NOT_STICKY
    }

    /** Comes to the foreground with the type [audible] needs; false when the system refused. */
    private fun foreground(audible: List<Ring>): Boolean {
        val wanted = FgsTypes.of(Build.VERSION.SDK_INT, audible.any { it.mode != RingMode.VIBRATE_ONLY })
        val notification = audible.firstOrNull()?.let { notifications.ringing(it, audible.size, rings.screenShown.value) } ?: notifications.placeholder()
        return try {
            startForeground(RingingNotifications.RINGING_ID, notification, wanted)
            if (wanted != type) log.event("FGS_FOREGROUND", "type" to wanted, "rings" to audible.size, "sdk" to Build.VERSION.SDK_INT)
            type = wanted
            true
        } catch (error: RuntimeException) {
            log.event("FGS_FOREGROUND_FAILED", "type" to wanted, "error" to error.javaClass.simpleName, "sdk" to Build.VERSION.SDK_INT)
            false
        }
    }

    private var screenWasShown = false

    private fun render(audible: List<Ring>, shown: Boolean) {
        if (audible.isEmpty()) {
            finish()
            return
        }
        // A ring with sound joining rings that had none needs the media type too.
        if (FgsTypes.of(Build.VERSION.SDK_INT, audible.any { it.mode != RingMode.VIBRATE_ONLY }) != type && !foreground(audible)) {
            controller.demote("FGS_FOREGROUND_FAILED")
            finish()
            return
        }
        getSystemService(NotificationManager::class.java).notify(RingingNotifications.RINGING_ID, notifications.ringing(audible.first(), audible.size, shown))
        player.update(audible)
        if (shown && !screenWasShown) player.screenShown()
        screenWasShown = shown
    }

    private fun finish() {
        following?.cancel()
        following = null
        player.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        player.stop()
        scope.cancel()
        super.onDestroy()
    }
}
