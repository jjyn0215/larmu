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
import app.larmu.core.data.TriggerKind
import app.larmu.engine.AlarmReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** One of the two alarms an occurrence may have in AlarmManager, each with a PendingIntent of its own (PRD 6.3.3, ADR 0035). */
enum class OsAlarm { ALARM_CLOCK, INEXACT }

/** What AlarmManager did with a request for an alarm. */
enum class Asked {
    SET,

    /** The exact permission is not there (it went after the check). */
    NOT_ALLOWED,

    /**
     * Refused: the app holds as many alarms as AlarmManager lets one app have (500, `IllegalStateException`), or the call
     * failed otherwise. AlarmManager checks that limit before it takes out the alarm the PendingIntent had, so a replacement
     * is refused as well and the earlier alarm stays.
     */
    REFUSED,
}

/**
 * AlarmManager as the alarm core uses it (a fake in tests), with what tells that it forgot the app's alarms: AlarmManager
 * cannot be asked what it holds.
 */
interface OsAlarms {
    /** Whether exact alarms may be set (API 31+: `canScheduleExactAlarms`; always below). */
    fun exactAllowed(): Boolean

    /**
     * Whether the user can take the exact permission back (SCHEDULE_EXACT_ALARM, API 31–32; the manifest asks it no higher,
     * and from API 33 the app holds USE_EXACT_ALARM). AlarmManager then cancels the app's exact alarms and ends its process,
     * telling nothing.
     */
    fun exactRevocable(): Boolean

    /** `Settings.Global.BOOT_COUNT`, readable before the first unlock; null when the device has none. */
    fun bootCount(): Int?

    /**
     * Asks for [alarm] of [occurrenceId] at [at]: the alarm clock (`setAlarmClock`) or the inexact alarm
     * (`setAndAllowWhileIdle`). It replaces the earlier alarm of that kind and never touches the other kind's. A request that
     * is not taken ([Asked.NOT_ALLOWED], [Asked.REFUSED]) changes nothing: an alarm held before is still held, its trigger
     * telling what it told (kind, moment), and no PendingIntent is left that was not there.
     */
    fun arm(alarm: OsAlarm, occurrenceId: String, alarmId: String, kind: TriggerKind, at: Instant): Asked

    /** Cancels [alarm] of [occurrenceId] and its PendingIntent; the other kind's is not touched. */
    fun cancel(alarm: OsAlarm, occurrenceId: String)

    /** Cancels both alarms of [occurrenceId] and their PendingIntents. */
    fun disarm(occurrenceId: String) = OsAlarm.entries.forEach { cancel(it, occurrenceId) }

    /**
     * Whether the PendingIntent of [alarm] of [occurrenceId] still exists (`FLAG_NO_CREATE`). False proves the alarm gone
     * (AlarmManager holds the PendingIntent of every alarm it keeps); Android 15+ cancels them at a force-stop. True proves
     * nothing: the system keeps a PendingIntent while anything holds it and lets it go some time after (a weak reference), so
     * one may outlive the alarm a force-stop dropped before Android 15, the alarm clock a revoked exact permission took, or
     * its delivery.
     */
    fun isArmed(alarm: OsAlarm, occurrenceId: String): Boolean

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
 * PRD 6.3.3, ADR 0016·0035: `setAlarmClock` for every ring, and the inexact `setAndAllowWhileIdle` where the alarm core asks
 * for it (no exact permission, or beside the alarm clock where that permission can be taken back). Which is asked when is
 * the alarm core's (`AlarmEngine`); here each is one call that touches nothing of the other.
 *
 * Two immutable PendingIntents per occurrence, one for each call: the alarm clock's has the old app's identity (action + data
 * URI, request code 0), the inexact alarm's request code 2. Arming again replaces the alarm of the same call, so a reconcile
 * never doubles one, and a reservation the old app made is replaced or cancelled too. Each carries the moment it was asked
 * for, which the receiver hands to the reconcile. That is written once AlarmManager took the alarm: a replacement it does not
 * take leaves the alarm held before and what its trigger tells as they were.
 */
@Singleton
class AndroidOsAlarms @Inject constructor(@ApplicationContext private val context: Context, private val log: EngineLog) : OsAlarms {
    private val alarmManager: AlarmManager get() = context.getSystemService(AlarmManager::class.java)

    override fun exactAllowed(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    override fun exactRevocable(): Boolean = Build.VERSION.SDK_INT in Build.VERSION_CODES.S..Build.VERSION_CODES.S_V2

    override fun bootCount(): Int? =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1).takeIf { it >= 0 }

    override fun arm(alarm: OsAlarm, occurrenceId: String, alarmId: String, kind: TriggerKind, at: Instant): Asked {
        // AlarmManager is asked with the PendingIntent as it is when there is one, and that tells of the new trigger only once
        // the alarm is taken: an alarm held meanwhile, or after a refusal, comes with what it was asked for.
        val held = operation(context, occurrenceId, alarm.requestCode, PendingIntent.FLAG_NO_CREATE)
        var made: PendingIntent? = null
        val asked = try {
            if (held == null) made = operation(context, occurrenceId, alarm.requestCode, 0, kind, alarmId, at)
            val pending = checkNotNull(held ?: made)
            when (alarm) {
                OsAlarm.ALARM_CLOCK -> alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(at.toEpochMilli(), showIntent()), pending)
                OsAlarm.INEXACT -> alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), pending)
            }
            if (held != null) operation(context, occurrenceId, alarm.requestCode, PendingIntent.FLAG_UPDATE_CURRENT, kind, alarmId, at)
            Asked.SET
        } catch (_: SecurityException) {
            // The exact permission went after the check.
            Asked.NOT_ALLOWED
        } catch (error: RuntimeException) {
            // IllegalStateException: the app holds 500 alarms already. Anything else AlarmManager throws is a refusal too: a
            // reconcile goes on to the other occurrences and tries this one again next time.
            log.event("ALARM_REFUSED", "occurrenceId" to occurrenceId, "alarm" to alarm.name, "error" to error.javaClass.simpleName)
            Asked.REFUSED
        }
        // A PendingIntent made for an alarm AlarmManager did not take would tell of an alarm that is not there.
        if (asked != Asked.SET) made?.cancel()
        return asked
    }

    override fun cancel(alarm: OsAlarm, occurrenceId: String) {
        operation(context, occurrenceId, alarm.requestCode, PendingIntent.FLAG_NO_CREATE)?.let {
            alarmManager.cancel(it)
            it.cancel()
        }
    }

    override fun isArmed(alarm: OsAlarm, occurrenceId: String): Boolean =
        operation(context, occurrenceId, alarm.requestCode, PendingIntent.FLAG_NO_CREATE) != null

    private val OsAlarm.requestCode: Int
        get() = when (this) {
            OsAlarm.ALARM_CLOCK -> ALARM_CLOCK_CODE
            OsAlarm.INEXACT -> INEXACT_CODE
        }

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
