package app.larmu.core.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.larmu.core.data.ReservationApi
import app.larmu.core.data.TriggerKind
import app.larmu.engine.AlarmReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * AlarmManager as the alarm core uses it (a fake in tests), with what tells that it forgot the app's alarms: AlarmManager
 * cannot be asked what it holds.
 */
interface OsAlarms {
    /** Whether exact alarms may be set (API 31+: `canScheduleExactAlarms`; always below). */
    fun exactAllowed(): Boolean

    /** `Settings.Global.BOOT_COUNT`, readable before the first unlock; null when the device has none. */
    fun bootCount(): Int?

    /** Registers the trigger of [occurrenceId] at [at], replacing any earlier one; null when AlarmManager refused. */
    fun arm(occurrenceId: String, alarmId: String, kind: TriggerKind, at: Instant): ReservationApi?

    fun disarm(occurrenceId: String)

    /**
     * Whether the PendingIntent of [occurrenceId] still exists (`FLAG_NO_CREATE`). False proves the alarm gone (AlarmManager
     * holds the PendingIntent of every alarm it keeps); Android 15+ cancels them at a force-stop. True proves nothing: before
     * Android 15 the PendingIntent outlives the alarm a force-stop dropped, and one just delivered lives until collected.
     */
    fun isArmed(occurrenceId: String): Boolean

    /**
     * When the next alarm clock of any app on this user is due (`getNextAlarmClock`), null when there is none. Null or later
     * than an alarm clock of ours that is still to come proves ours gone; earlier proves nothing (another app's may be first).
     */
    fun nextAlarmClock(): Instant?

    /**
     * Whether the sentinel job is still scheduled, null when JobScheduler did not answer. It shares the alarms' fate: a
     * force-stop cancels the app's jobs and alarms together (also before Android 15, when the PendingIntents stay), a reboot
     * drops both (the job is not persisted); a process that merely ends (reclaimed, swiped from Recents, the Task Manager's
     * Stop) or an update leaves both. Disabling the app cancels it too (whatever becomes of the alarms), and so does
     * uninstalling it.
     */
    fun sentinelPresent(): Boolean?

    /** Schedules the sentinel job (it never runs); false when JobScheduler refused. */
    fun armSentinel(): Boolean
}

/**
 * PRD 6.3.3, ADR 0016: `setAlarmClock` for every ring; without the exact permission (or when it goes between the check and the
 * call) the inexact `setAndAllowWhileIdle`, recorded as [ReservationApi.INEXACT] so the ring shows as limited, never as on
 * time. One immutable PendingIntent per occurrence, its identity the old app's (action + data URI, request code 0): arming
 * again replaces it, so a reconcile never doubles an alarm, and a reservation the old app made is replaced or cancelled too.
 */
@Singleton
class AndroidOsAlarms @Inject constructor(@ApplicationContext private val context: Context) : OsAlarms {
    private val alarmManager: AlarmManager get() = context.getSystemService(AlarmManager::class.java)

    override fun exactAllowed(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    override fun bootCount(): Int? =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1).takeIf { it >= 0 }

    override fun arm(occurrenceId: String, alarmId: String, kind: TriggerKind, at: Instant): ReservationApi? {
        val operation = operation(context, occurrenceId, PendingIntent.FLAG_UPDATE_CURRENT, kind, alarmId) ?: return null
        val ms = at.toEpochMilli()
        return try {
            if (exactAllowed()) {
                alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(ms, showIntent()), operation)
                ReservationApi.ALARM_CLOCK
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, operation)
                ReservationApi.INEXACT
            }
        } catch (_: SecurityException) {
            // The exact permission went after the check.
            runCatching { alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, operation) }.map { ReservationApi.INEXACT }.getOrNull()
        }
    }

    override fun disarm(occurrenceId: String) {
        operation(context, occurrenceId, PendingIntent.FLAG_NO_CREATE, null, null)?.let {
            alarmManager.cancel(it)
            it.cancel()
        }
    }

    override fun isArmed(occurrenceId: String): Boolean = operation(context, occurrenceId, PendingIntent.FLAG_NO_CREATE, null, null) != null

    override fun nextAlarmClock(): Instant? = alarmManager.nextAlarmClock?.let { Instant.ofEpochMilli(it.triggerTime) }

    override fun sentinelPresent(): Boolean? = runCatching { jobScheduler.getPendingJob(SENTINEL_JOB_ID) != null }.getOrNull()

    override fun armSentinel(): Boolean = runCatching {
        val job = JobInfo.Builder(SENTINEL_JOB_ID, ComponentName(context, AlarmSentinelService::class.java))
            .setMinimumLatency(SENTINEL_LATENCY.toMillis())
            .setPersisted(false)
            .build()
        jobScheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
    }.getOrDefault(false)

    private val jobScheduler: JobScheduler get() = context.getSystemService(JobScheduler::class.java)

    /** What the system's next-alarm display opens: the app's launcher Activity. */
    private fun showIntent(): PendingIntent? = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
        PendingIntent.getActivity(context, SHOW_REQUEST_CODE, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        const val ACTION_TRIGGER = "app.larmu.action.ALARM_TRIGGER"
        const val EXTRA_KIND = "kind"
        const val EXTRA_ALARM = "alarmId"
        private const val REQUEST_CODE = 0
        private const val SHOW_REQUEST_CODE = 1

        /** The sentinel's job ID ("LARM"): far above the IDs WorkManager hands out from 0 (part 2 keeps its range below it). */
        const val SENTINEL_JOB_ID = 0x4C41524D

        /** The sentinel is never due: it is there only to be missing. */
        val SENTINEL_LATENCY: Duration = Duration.ofDays(3650)

        fun occurrenceUri(occurrenceId: String): Uri = Uri.parse("larmu://occurrence/$occurrenceId")

        /** The PendingIntent of [occurrenceId]: identity is action + data (extras are not part of it). */
        fun operation(context: Context, occurrenceId: String, flags: Int, kind: TriggerKind?, alarmId: String?): PendingIntent? {
            val intent = Intent(context, AlarmReceiver::class.java).setAction(ACTION_TRIGGER).setData(occurrenceUri(occurrenceId))
            kind?.let { intent.putExtra(EXTRA_KIND, it.name) }
            alarmId?.let { intent.putExtra(EXTRA_ALARM, it) }
            return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
