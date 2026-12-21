package app.larmu.core.alarm

import android.app.AlarmManager
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.data.ReservationApi
import app.larmu.core.data.TriggerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Duration
import java.time.Instant

/**
 * ADR 0016 and the old app's PendingIntent identity (android/README.md): what AlarmManager is asked; and what tells that it
 * forgot the app's alarms (the next alarm clock, the sentinel job).
 */
@RunWith(RobolectricTestRunner::class)
class AndroidOsAlarmsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val os = AndroidOsAlarms(context)
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val at = Instant.parse("2026-12-21T22:00:00Z")
    private val occurrence = "3b2c8f0a-8f4e-5c3d-9a1b-2c3d4e5f6a7b"

    @Test
    fun oneAlarmClockPerOccurrenceWithTheOldIdentity() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertEquals(ReservationApi.ALARM_CLOCK, os.arm(occurrence, "alarm", TriggerKind.PLANNED, at.minusSeconds(60)))
        assertEquals(ReservationApi.ALARM_CLOCK, os.arm(occurrence, "alarm", TriggerKind.PLANNED, at))

        val scheduled = alarms.scheduledAlarms.single()
        assertEquals("arming again replaces it", at.toEpochMilli(), scheduled.triggerAtMs)
        assertNotNull(scheduled.alarmClockInfo)
        val pending = shadowOf(scheduled.operation)
        assertTrue(pending.isBroadcast)
        assertEquals(0, pending.requestCode)
        assertTrue(pending.flags and android.app.PendingIntent.FLAG_IMMUTABLE != 0)
        val intent = pending.savedIntent
        assertEquals("app.larmu.action.ALARM_TRIGGER", intent.action)
        assertEquals("larmu://occurrence/$occurrence", intent.dataString)
        assertEquals("app.larmu.engine.AlarmReceiver", intent.component!!.className)
        assertEquals("PLANNED", intent.getStringExtra("kind"))
    }

    @Test
    fun disarmingCancelsOnlyThatOccurrence() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val other = "4c3d9a1b-9a5f-5d4e-8b2c-3d4e5f6a7b8c"
        os.arm(occurrence, "alarm", TriggerKind.PLANNED, at)
        os.arm(other, "alarm", TriggerKind.PLANNED, at.plusSeconds(86_400))
        os.disarm(occurrence)
        assertEquals(listOf("larmu://occurrence/$other"), alarms.scheduledAlarms.map { shadowOf(it.operation).savedIntent.dataString })
        os.disarm(occurrence) // nothing left to cancel: no error
    }

    @Test
    fun whetherThePendingIntentStillExists() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertFalse(os.isArmed(occurrence))
        os.arm(occurrence, "alarm", TriggerKind.PLANNED, at)
        assertTrue(os.isArmed(occurrence))
        os.disarm(occurrence)
        assertFalse(os.isArmed(occurrence))
    }

    @Test
    fun withoutTheExactPermissionTheInexactFallback() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertFalse(os.exactAllowed())
        assertEquals(ReservationApi.INEXACT, os.arm(occurrence, "alarm", TriggerKind.SNOOZE, at))
        val scheduled = alarms.scheduledAlarms.single()
        assertNull(scheduled.alarmClockInfo)
        assertTrue(scheduled.allowWhileIdle)
        assertEquals(AlarmManager.RTC_WAKEUP, scheduled.type)
    }

    @Test
    fun theNextAlarmClockIsTheOneAsked() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertNull(os.nextAlarmClock())
        os.arm(occurrence, "alarm", TriggerKind.PLANNED, at)
        assertEquals(at, os.nextAlarmClock())
    }

    @Test
    fun theSentinelIsAJobThatNeverComesAndDoesNotOutliveAReboot() {
        assertEquals(false, os.sentinelPresent())
        assertTrue(os.armSentinel())
        assertEquals(true, os.sentinelPresent())
        val job = context.getSystemService(JobScheduler::class.java).getPendingJob(AndroidOsAlarms.SENTINEL_JOB_ID)!!
        assertFalse("not persisted: a reboot drops it, as it drops the alarms", job.isPersisted)
        assertTrue(job.minLatencyMillis >= Duration.ofDays(3650).toMillis())
        assertEquals(ComponentName(context, AlarmSentinelService::class.java), job.service)
        // Its service is bound by JobScheduler only, and can be scheduled before the first unlock.
        val service = context.packageManager.getServiceInfo(job.service, PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE)
        assertEquals("android.permission.BIND_JOB_SERVICE", service.permission)
        assertFalse(service.exported)
        assertTrue(service.directBootAware)
    }

    @Test
    fun aRefusedSentinelIsTold() {
        shadowOf(context.getSystemService(JobScheduler::class.java)).failOnJob(AndroidOsAlarms.SENTINEL_JOB_ID)
        assertFalse(os.armSentinel())
        assertEquals(false, os.sentinelPresent())
    }
}
