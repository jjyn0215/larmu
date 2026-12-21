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

    /**
     * Registers the trigger of [occurrenceId] at [at]; null when AlarmManager refused. With the exact permission it is an alarm
     * clock ([ReservationApi.ALARM_CLOCK]) and, where that permission can be taken back, the inexact alarm with it
     * ([ReservationApi.BOTH]); without the permission the inexact alarm alone ([ReservationApi.INEXACT]). The two kinds have
     * PendingIntents of their own: asking for one replaces the earlier alarm of its kind and never the other kind's.
     *
     * An alarm of the kind not asked for now is cancelled afterwards, but for the alarm clock when [beside] says it was asked
     * for this same trigger and only the inexact alarm can be asked: whether that alarm clock is still held cannot be told
     * (the permission may have been revoked, which cancels it, or only [exactAllowed] changed, which does not), so the inexact
     * alarm is added beside it.
     */
    fun arm(occurrenceId: String, alarmId: String, kind: TriggerKind, at: Instant, beside: Boolean = false): ReservationApi?

    /** Cancels both kinds of alarm of [occurrenceId] and their PendingIntents. */
    fun disarm(occurrenceId: String)

    /**
     * Whether the PendingIntent [occurrenceId] was asked with still exists (`FLAG_NO_CREATE`): the alarm clock's when [api]
     * has one, else the inexact alarm's. False proves the alarm gone (AlarmManager holds the PendingIntent of every alarm it
     * keeps); Android 15+ cancels them at a force-stop. True proves nothing: the system keeps a PendingIntent while anything
     * holds it and lets it go some time after (a weak reference), so one may outlive the alarm a force-stop dropped before
     * Android 15, the alarm clock a revoked exact permission took, or its delivery.
     */
    fun isArmed(occurrenceId: String, api: ReservationApi): Boolean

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
 * PRD 6.3.3, ADR 0016·0035: `setAlarmClock` for every ring; without the exact permission (or when it goes between the check
 * and the call) the inexact `setAndAllowWhileIdle`, recorded as [ReservationApi.INEXACT] so the ring shows as limited, never
 * as on time.
 *
 * Two immutable PendingIntents per occurrence, one for each call: the alarm clock's has the old app's identity (action + data
 * URI, request code 0), the inexact alarm's request code 2. Arming again replaces the alarm of the same call, so a reconcile
 * never doubles one, and a reservation the old app made is replaced or cancelled too; the inexact alarm never replaces the
 * alarm clock. Each carries the moment it was asked for, which the receiver hands to the reconcile.
 *
 * On API 31–32 the exact permission is SCHEDULE_EXACT_ALARM, which the user can take back: AlarmManager then cancels the
 * app's exact alarms and ends its process, telling nothing. There the inexact alarm is asked with every alarm clock
 * ([ReservationApi.BOTH]), so an occurrence is never without a trigger. From API 33 the app holds USE_EXACT_ALARM, and below
 * 31 there is no such permission: the alarm clock is asked alone.
 */
@Singleton
class AndroidOsAlarms @Inject constructor(@ApplicationContext private val context: Context) : OsAlarms {
    private val alarmManager: AlarmManager get() = context.getSystemService(AlarmManager::class.java)

    override fun exactAllowed(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    override fun bootCount(): Int? =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1).takeIf { it >= 0 }

    override fun arm(occurrenceId: String, alarmId: String, kind: TriggerKind, at: Instant, beside: Boolean): ReservationApi? {
        if (exactAllowed()) {
            try {
                val operation = operation(context, occurrenceId, ALARM_CLOCK_CODE, PendingIntent.FLAG_UPDATE_CURRENT, kind, alarmId, at) ?: return null
                alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(at.toEpochMilli(), showIntent()), operation)
                if (EXACT_REVOCABLE && armInexact(occurrenceId, alarmId, kind, at)) return ReservationApi.BOTH
                // Not asked with this alarm clock (or refused): one of an earlier moment must not stay.
                cancel(occurrenceId, INEXACT_CODE)
                return ReservationApi.ALARM_CLOCK
            } catch (_: SecurityException) {
                // The exact permission went after the check.
            }
        }
        if (!armInexact(occurrenceId, alarmId, kind, at)) return null
        if (!beside) cancel(occurrenceId, ALARM_CLOCK_CODE)
        return ReservationApi.INEXACT
    }

    private fun armInexact(occurrenceId: String, alarmId: String, kind: TriggerKind, at: Instant): Boolean = runCatching {
        val operation = checkNotNull(operation(context, occurrenceId, INEXACT_CODE, PendingIntent.FLAG_UPDATE_CURRENT, kind, alarmId, at))
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), operation)
    }.isSuccess

    private fun cancel(occurrenceId: String, requestCode: Int) {
        operation(context, occurrenceId, requestCode, PendingIntent.FLAG_NO_CREATE)?.let {
            alarmManager.cancel(it)
            it.cancel()
        }
    }

    override fun disarm(occurrenceId: String) {
        cancel(occurrenceId, ALARM_CLOCK_CODE)
        cancel(occurrenceId, INEXACT_CODE)
    }

    override fun isArmed(occurrenceId: String, api: ReservationApi): Boolean =
        operation(context, occurrenceId, if (api.exact) ALARM_CLOCK_CODE else INEXACT_CODE, PendingIntent.FLAG_NO_CREATE) != null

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

        /** The moment the trigger was asked for (epoch milliseconds). */
        const val EXTRA_AT = "at"

        /** The alarm clock's PendingIntent: the old app's request code. */
        const val ALARM_CLOCK_CODE = 0
        private const val SHOW_REQUEST_CODE = 1

        /** The inexact alarm's PendingIntent. */
        const val INEXACT_CODE = 2

        /** Whether the user can take the exact permission back (SCHEDULE_EXACT_ALARM, API 31–32; the manifest asks it no higher). */
        val EXACT_REVOCABLE: Boolean get() = Build.VERSION.SDK_INT in Build.VERSION_CODES.S..Build.VERSION_CODES.S_V2

        /** The sentinel's job ID ("LARM"): far above the IDs WorkManager hands out from 0 (part 2 keeps its range below it). */
        const val SENTINEL_JOB_ID = 0x4C41524D

        /** The sentinel is never due: it is there only to be missing. */
        val SENTINEL_LATENCY: Duration = Duration.ofDays(3650)

        fun occurrenceUri(occurrenceId: String): Uri = Uri.parse("larmu://occurrence/$occurrenceId")

        /**
         * A PendingIntent of [occurrenceId]: identity is action + data + [requestCode] (extras are not part of it; with
         * `FLAG_NO_CREATE` they are left as they were).
         */
        fun operation(
            context: Context,
            occurrenceId: String,
            requestCode: Int,
            flags: Int,
            kind: TriggerKind? = null,
            alarmId: String? = null,
            at: Instant? = null,
        ): PendingIntent? {
            val intent = Intent(context, AlarmReceiver::class.java).setAction(ACTION_TRIGGER).setData(occurrenceUri(occurrenceId))
            kind?.let { intent.putExtra(EXTRA_KIND, it.name) }
            alarmId?.let { intent.putExtra(EXTRA_ALARM, it) }
            at?.let { intent.putExtra(EXTRA_AT, it.toEpochMilli()) }
            return PendingIntent.getBroadcast(context, requestCode, intent, flags or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
