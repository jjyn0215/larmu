package app.larmu.debug

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import app.larmu.core.alarm.AlarmEngine
import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.AlarmRepository
import app.larmu.core.data.AlarmSettings
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import javax.inject.Inject

/**
 * The load probe of ADR 0037 (PRD 6.3.2), in debug builds only and only from adb (android.permission.DUMP):
 *
 * - `app.larmu.debug.LOAD` (`--ei same 100 --ei count 500 --ei step 2 --es first HH:mm`): daily alarms titled `Load n`,
 *   `same` of them at `first` (default: the next whole minute plus 3) and `count` more every `step` minutes after; then a
 *   reconcile, which logs `RECONCILED` (armed, deferred, tookMs) under `LarmuEngine`.
 * - `app.larmu.debug.CLEAR`: deletes the `Load n` alarms, then reconciles.
 * - `app.larmu.debug.PROBE_LIMIT`: asks AlarmManager for inexact alarms a year out until it refuses, logs how many it took,
 *   and cancels them: with what the app held before, AlarmManager's limit for this app on this device.
 */
@AndroidEntryPoint
class LoadProbeReceiver : BroadcastReceiver() {
    @Inject lateinit var repository: AlarmRepository
    @Inject lateinit var engine: Lazy<AlarmEngine>
    @Inject lateinit var clock: Clock
    @Inject @AlarmScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        scope.launch {
            try {
                when (intent.action) {
                    LOAD -> load(intent)
                    CLEAR -> clear()
                    PROBE_LIMIT -> probeLimit(context)
                }
            } catch (e: Exception) {
                Log.e(TAG, "probe failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun load(intent: Intent) {
        val same = intent.getIntExtra("same", 100)
        val count = intent.getIntExtra("count", 500)
        val step = intent.getIntExtra("step", 2).toLong()
        val zone = ZoneId.systemDefault()
        val first = intent.getStringExtra("first")?.let(LocalTime::parse)
            ?: LocalTime.now(clock.withZone(zone)).truncatedTo(ChronoUnit.MINUTES).plusMinutes(4)
        val every = DayOfWeek.entries.toSet()
        val started = System.nanoTime()
        for (n in 0 until same + count) {
            val time = if (n < same) first else first.plusMinutes(step * (n - same + 1))
            repository.create(AlarmDraft("Load $n", time, every, AlarmSettings()), zone, clock.instant())
        }
        val stored = (System.nanoTime() - started) / 1_000_000
        val report = engine.get().reconcileAll("DEBUG_LOAD")
        Log.i(
            TAG,
            "LOAD same=$same count=$count first=$first step=$step storedMs=$stored armed=${report.armed.size} " +
                "deferred=${report.deferred.size} failed=${report.failed.size}",
        )
    }

    private suspend fun clear() {
        val now = clock.instant()
        val loads = repository.allForReconcile().filter { it.deletedAt == null && it.title.startsWith("Load ") }
        loads.forEach { repository.delete(it.id, it.revision, now) }
        val report = engine.get().reconcileAll("DEBUG_CLEAR")
        Log.i(TAG, "CLEAR deleted=${loads.size} disarmed=${report.disarmed.size} armed=${report.armed.size}")
    }

    private fun probeLimit(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val at = System.currentTimeMillis() + Duration.ofDays(365).toMillis()
        val asked = mutableListOf<PendingIntent>()
        var refusal: String? = null
        while (asked.size < PROBE_CAP) {
            val probe = PendingIntent.getBroadcast(
                context, 0,
                Intent(PROBE).setClass(context, LoadProbeReceiver::class.java).setData(Uri.parse("larmu-probe://${asked.size}")),
                PendingIntent.FLAG_IMMUTABLE,
            )
            try {
                alarms.set(AlarmManager.RTC, at, probe)
            } catch (e: IllegalStateException) {
                refusal = e.message
                probe.cancel()
                break
            }
            asked += probe
        }
        asked.forEach { alarms.cancel(it); it.cancel() }
        Log.i(TAG, "PROBE_LIMIT took=${asked.size} refused=${refusal != null} message=$refusal")
    }

    private companion object {
        const val TAG = "LarmuLoad"
        const val LOAD = "app.larmu.debug.LOAD"
        const val CLEAR = "app.larmu.debug.CLEAR"
        const val PROBE_LIMIT = "app.larmu.debug.PROBE_LIMIT"
        const val PROBE = "app.larmu.debug.PROBE"
        const val PROBE_CAP = 1000
    }
}
