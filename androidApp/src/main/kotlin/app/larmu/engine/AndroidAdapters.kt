package app.larmu.engine

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.UserManager
import android.util.AtomicFile
import android.util.Log
import app.larmu.MainActivity
import app.larmu.storage.ReservationApi
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException

class AndroidEnv(private val context: Context) : EngineEnv {
    override fun exactAlarmAllowed(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() else true

    override fun isUserUnlocked(): Boolean = context.getSystemService(UserManager::class.java).isUserUnlocked

    override fun elapsedRealtimeMs(): Long = android.os.SystemClock.elapsedRealtime()

    /** Settings.Global.BOOT_COUNT (DE-readable); null if unavailable, then snooze countdowns use UTC. */
    override fun bootCount(): Int? =
        runCatching { android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1) }
            .getOrDefault(-1).takeIf { it >= 0 }
}

/**
 * AlarmManager adapter (PRD 6.3.3). setAlarmClock for every user-visible ring; without the exact permission (or when it
 * is revoked between check and call) the explicit inexact fallback is used and reported as ALLOW_WHILE_IDLE so it stays
 * outside the 5s KPI and shows as limited. One immutable PendingIntent per occurrence ID (data URI, fixed request code):
 * re-registering replaces it, so repeated reconciles never duplicate an alarm.
 */
class AndroidAlarmPort(private val context: Context, private val env: EngineEnv) : OsAlarmPort {
    private val alarms get() = context.getSystemService(AlarmManager::class.java)

    override fun arm(trigger: OsTrigger): ReservationApi? {
        val operation = operation(context, trigger.occurrenceId, PendingIntent.FLAG_UPDATE_CURRENT, trigger) ?: return null
        val at = trigger.at.toEpochMilliseconds()
        return try {
            if (env.exactAlarmAllowed()) {
                alarms.setAlarmClock(AlarmManager.AlarmClockInfo(at, showIntent(context)), operation)
                ReservationApi.ALARM_CLOCK
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                ReservationApi.ALLOW_WHILE_IDLE
            }
        } catch (error: SecurityException) {
            runCatching { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation); ReservationApi.ALLOW_WHILE_IDLE }.getOrNull()
        }
    }

    override fun disarm(occurrenceId: String) {
        operation(context, occurrenceId, PendingIntent.FLAG_NO_CREATE, null)?.let { alarms.cancel(it); it.cancel() }
    }

    companion object {
        const val ACTION_TRIGGER = "app.larmu.action.ALARM_TRIGGER"
        const val EXTRA_KIND = "kind"
        const val EXTRA_ALARM = "alarmId"
        private const val REQUEST_CODE = 0

        fun occurrenceUri(occurrenceId: String): Uri = Uri.parse("larmu://occurrence/$occurrenceId")

        /** Identity = action + data (extras are not part of PendingIntent identity). */
        fun operation(context: Context, occurrenceId: String, flags: Int, trigger: OsTrigger?): PendingIntent? {
            val intent = Intent(context, AlarmReceiver::class.java).setAction(ACTION_TRIGGER).setData(occurrenceUri(occurrenceId))
            trigger?.let { intent.putExtra(EXTRA_KIND, it.kind.name).putExtra(EXTRA_ALARM, it.alarmId) }
            return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags or PendingIntent.FLAG_IMMUTABLE)
        }

        private fun showIntent(context: Context): PendingIntent =
            PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}

/** DE file (`createDeviceProtectedStorageContext`), fsync'ed through AtomicFile; cached because only the engine thread writes. */
class AtomicFileDirectBootStore(context: Context, private val log: EngineLog) : DirectBootStore {
    private val file = AtomicFile(File(context.createDeviceProtectedStorageContext().filesDir, FILE_NAME))
    private var cached: DeSnapshot? = null

    override fun load(): DeSnapshot {
        cached?.let { return it }
        val loaded = try {
            if (!file.baseFile.exists()) DeSnapshot() else DeSnapshot.CODEC.decodeFromString(DeSnapshot.serializer(), file.readFully().decodeToString())
        } catch (error: Exception) {
            // CE stays the authority; an unreadable DE copy only loses pre-unlock rings until the next CE projection.
            log.event("DE_READ_FAILED", "error" to error.javaClass.simpleName)
            DeSnapshot()
        }
        cached = loaded
        return loaded
    }

    override fun save(snapshot: DeSnapshot) {
        val out = file.startWrite()
        try {
            out.write(DeSnapshot.CODEC.encodeToString(DeSnapshot.serializer(), snapshot).encodeToByteArray())
            file.finishWrite(out)
            cached = snapshot
        } catch (error: IOException) {
            file.failWrite(out)
            cached = null
            throw error
        }
    }

    companion object { const val FILE_NAME = "engine-direct-boot.json" }
}

object AndroidEngineLog : EngineLog {
    const val TAG = "LarmuEngine"

    override fun event(name: String, fields: Map<String, Any?>) {
        Log.i(TAG, json(name, fields))
    }

    fun json(name: String, fields: Map<String, Any?>): String = buildJsonObject {
        put("event", name)
        put("wallMs", System.currentTimeMillis())
        put("elapsedMs", android.os.SystemClock.elapsedRealtime())
        fields.forEach { (key, value) ->
            when (value) {
                null -> put(key, JsonNull)
                is Number -> put(key, value)
                is Boolean -> put(key, value)
                else -> put(key, value.toString())
            }
        }
    }.toString()
}
