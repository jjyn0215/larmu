package app.larmu.core.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.data.TriggerKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Duration
import java.time.Instant

/**
 * ADR 0016·0035 and the PendingIntent identities (android/README.md): what AlarmManager is asked, the alarm clock and the
 * inexact alarm each with a PendingIntent of its own and each asked or cancelled without touching the other; what a refusal
 * leaves; and what tells that AlarmManager forgot the app's alarms (the next alarm clock, the sentinel job).
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [StrictAlarmManager::class])
class AndroidOsAlarmsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val events = mutableListOf<Pair<String, Map<String, Any?>>>()
    private val os = AndroidOsAlarms(
        context,
        object : EngineLog {
            override fun event(name: String, vararg fields: Pair<String, Any?>) {
                events += name to fields.toMap()
            }
        },
    )
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val at = Instant.parse("2026-12-21T22:00:00Z")
    private val occurrence = "3b2c8f0a-8f4e-5c3d-9a1b-2c3d4e5f6a7b"

    @After
    fun reset() {
        StrictAlarmManager.limit = Int.MAX_VALUE
        StrictAlarmManager.denyExact = false
    }

    private fun arm(alarm: OsAlarm, at: Instant = this.at, kind: TriggerKind = TriggerKind.PLANNED, occurrenceId: String = occurrence) =
        os.arm(alarm, occurrenceId, "alarm", kind, at)

    /** The alarms AlarmManager holds, by the request code of their PendingIntent. */
    private fun byRequestCode() = alarms.scheduledAlarms.associateBy { shadowOf(it.operation).requestCode }.also {
        assertEquals("one alarm for each PendingIntent", it.size, alarms.scheduledAlarms.size)
    }

    @Test
    fun oneAlarmClockPerOccurrenceWithTheOldIdentity() {
        assertEquals(Asked.SET, arm(OsAlarm.ALARM_CLOCK, at.minusSeconds(60)))
        assertEquals(Asked.SET, arm(OsAlarm.ALARM_CLOCK))

        val scheduled = alarms.scheduledAlarms.single()
        assertEquals("arming again replaces it", at.toEpochMilli(), scheduled.triggerAtMs)
        assertNotNull(scheduled.alarmClockInfo)
        val pending = shadowOf(scheduled.operation)
        assertTrue(pending.isBroadcast)
        assertEquals(0, pending.requestCode)
        assertTrue(pending.flags and PendingIntent.FLAG_IMMUTABLE != 0)
        val intent = pending.savedIntent
        assertEquals("app.larmu.action.ALARM_TRIGGER", intent.action)
        assertEquals("larmu://occurrence/$occurrence", intent.dataString)
        assertEquals("app.larmu.engine.AlarmReceiver", intent.component!!.className)
        assertEquals("PLANNED", intent.getStringExtra("kind"))
        assertEquals("the moment it was asked for", at.toEpochMilli(), intent.getLongExtra("at", -1))
    }

    @Test
    fun theInexactAlarmHasAPendingIntentOfItsOwn() {
        assertEquals(Asked.SET, arm(OsAlarm.INEXACT, at.minusSeconds(60), TriggerKind.SNOOZE))
        assertEquals(Asked.SET, arm(OsAlarm.INEXACT, at, TriggerKind.SNOOZE))

        val scheduled = alarms.scheduledAlarms.single()
        assertEquals("arming again replaces it", at.toEpochMilli(), scheduled.triggerAtMs)
        assertNull(scheduled.alarmClockInfo)
        assertTrue(scheduled.allowWhileIdle)
        assertEquals(AlarmManager.RTC_WAKEUP, scheduled.type)
        val pending = shadowOf(scheduled.operation)
        assertEquals("it never replaces the alarm clock", 2, pending.requestCode)
        assertTrue(pending.flags and PendingIntent.FLAG_IMMUTABLE != 0)
        assertEquals("larmu://occurrence/$occurrence", pending.savedIntent.dataString)
        assertEquals("app.larmu.engine.AlarmReceiver", pending.savedIntent.component!!.className)
        assertEquals("SNOOZE", pending.savedIntent.getStringExtra("kind"))
        assertEquals(at.toEpochMilli(), pending.savedIntent.getLongExtra("at", -1))
        assertTrue(os.isArmed(OsAlarm.INEXACT, occurrence))
        assertFalse(os.isArmed(OsAlarm.ALARM_CLOCK, occurrence))
    }

    @Test
    fun askingForOneAlarmLeavesTheOtherAsItIs() {
        arm(OsAlarm.ALARM_CLOCK)
        arm(OsAlarm.INEXACT)
        assertEquals(setOf(0, 2), byRequestCode().keys)
        val inexact = byRequestCode().getValue(2)
        val alarmClock = byRequestCode().getValue(0)

        // AlarmManager let the alarm clock go and the system its PendingIntent; it is asked again two seconds before 07:00.
        os.cancel(OsAlarm.ALARM_CLOCK, occurrence)
        assertSame("cancelling one leaves the other", inexact, alarms.scheduledAlarms.single())
        assertFalse(os.isArmed(OsAlarm.ALARM_CLOCK, occurrence))
        assertTrue(os.isArmed(OsAlarm.INEXACT, occurrence))
        assertEquals(Asked.SET, arm(OsAlarm.ALARM_CLOCK))
        // The inexact alarm is the very one that was held: not set again (that would put it at least 5 seconds out).
        assertSame(inexact, byRequestCode().getValue(2))
        assertEquals(at.toEpochMilli(), byRequestCode().getValue(0).triggerAtMs)

        // And the other way round.
        val again = byRequestCode().getValue(0)
        assertTrue(again !== alarmClock)
        os.cancel(OsAlarm.INEXACT, occurrence)
        assertSame(again, alarms.scheduledAlarms.single())
        assertEquals(Asked.SET, arm(OsAlarm.INEXACT))
        assertSame(again, byRequestCode().getValue(0))
        assertEquals(setOf(0, 2), byRequestCode().keys)
    }

    @Test
    fun atAlarmManagersLimitARequestIsRefusedAndWhatWasHeldStays() {
        assertEquals(Asked.SET, arm(OsAlarm.ALARM_CLOCK, at.minusSeconds(60)))
        val held = alarms.scheduledAlarms.single()
        // The app holds as many alarms as AlarmManager lets it (500 on a device).
        StrictAlarmManager.limit = 1

        // Another alarm: refused, nothing thrown, and no PendingIntent is left that would tell of an alarm.
        assertEquals(Asked.REFUSED, arm(OsAlarm.INEXACT))
        assertFalse(os.isArmed(OsAlarm.INEXACT, occurrence))
        val other = "4c3d9a1b-9a5f-5d4e-8b2c-3d4e5f6a7b8c"
        assertEquals(Asked.REFUSED, arm(OsAlarm.ALARM_CLOCK, occurrenceId = other))
        assertFalse(os.isArmed(OsAlarm.ALARM_CLOCK, other))
        // A replacement is refused too (the limit is checked first), and the alarm held before stays with its PendingIntent,
        // which still tells the trigger that alarm was asked for: it comes as what it is.
        assertEquals(Asked.REFUSED, arm(OsAlarm.ALARM_CLOCK, at, TriggerKind.LATE))
        assertSame(held, alarms.scheduledAlarms.single())
        assertEquals(at.minusSeconds(60).toEpochMilli(), held.triggerAtMs)
        assertTrue(os.isArmed(OsAlarm.ALARM_CLOCK, occurrence))
        assertEquals("PLANNED", shadowOf(held.operation).savedIntent.getStringExtra("kind"))
        assertEquals(at.minusSeconds(60).toEpochMilli(), shadowOf(held.operation).savedIntent.getLongExtra("at", -1))

        assertEquals(listOf("ALARM_REFUSED", "ALARM_REFUSED", "ALARM_REFUSED"), events.map { it.first })
        assertEquals(mapOf("occurrenceId" to occurrence, "alarm" to "INEXACT", "error" to "IllegalStateException"), events.first().second)

        // With room again it is taken.
        StrictAlarmManager.limit = Int.MAX_VALUE
        assertEquals(Asked.SET, arm(OsAlarm.INEXACT))
        assertEquals(setOf(0, 2), byRequestCode().keys)
    }

    @Test
    fun anAlarmClockWithoutTheExactPermissionIsNotAllowed() {
        // The permission went after the check: setAlarmClock throws SecurityException.
        StrictAlarmManager.denyExact = true
        assertEquals(Asked.NOT_ALLOWED, arm(OsAlarm.ALARM_CLOCK))
        assertEquals(emptyList<Any>(), alarms.scheduledAlarms)
        assertFalse(os.isArmed(OsAlarm.ALARM_CLOCK, occurrence))
        // The inexact alarm needs no permission.
        assertEquals(Asked.SET, arm(OsAlarm.INEXACT))
        assertEquals(emptyList<Any>(), events)
    }

    @Test
    fun anAlarmClockNotAllowedLeavesTheOneHeldAsItWas() {
        assertEquals(Asked.SET, arm(OsAlarm.ALARM_CLOCK, at.minusSeconds(60)))
        val held = alarms.scheduledAlarms.single()
        // Only the battery exemption went: AlarmManager keeps the alarm clock and takes no other.
        StrictAlarmManager.denyExact = true
        assertEquals(Asked.NOT_ALLOWED, arm(OsAlarm.ALARM_CLOCK, at, TriggerKind.LATE))
        assertSame(held, alarms.scheduledAlarms.single())
        assertEquals(at.minusSeconds(60).toEpochMilli(), held.triggerAtMs)
        assertEquals("PLANNED", shadowOf(held.operation).savedIntent.getStringExtra("kind"))
        assertEquals(at.minusSeconds(60).toEpochMilli(), shadowOf(held.operation).savedIntent.getLongExtra("at", -1))
    }

    @Test
    fun anAlarmThatReplacesAnotherTellsOfTheNewTrigger() {
        for (alarm in OsAlarm.entries) {
            assertEquals(Asked.SET, arm(alarm, at.minusSeconds(60)))
            val before = byRequestCode().getValue(if (alarm == OsAlarm.ALARM_CLOCK) 0 else 2)
            // Ten minutes late the ring is asked for now, with the PendingIntent the earlier alarm had.
            val late = at.plusSeconds(600)
            assertEquals(Asked.SET, arm(alarm, late, TriggerKind.LATE))
            val after = byRequestCode().getValue(if (alarm == OsAlarm.ALARM_CLOCK) 0 else 2)
            assertEquals(late.toEpochMilli(), after.triggerAtMs)
            assertSame("the same PendingIntent: AlarmManager replaced the alarm", before.operation, after.operation)
            assertEquals("LATE", shadowOf(after.operation).savedIntent.getStringExtra("kind"))
            assertEquals(late.toEpochMilli(), shadowOf(after.operation).savedIntent.getLongExtra("at", -1))
            assertEquals("alarm", shadowOf(after.operation).savedIntent.getStringExtra("alarmId"))
        }
    }

    @Test
    fun anAlarmAskedWithALeftoverPendingIntentTellsOfItsOwnTrigger() {
        // AlarmManager no longer holds the alarm (it came) and its PendingIntent is still there (the system lets it go later):
        // asked again, the new alarm is held by that PendingIntent and tells what it was asked for.
        assertEquals(Asked.SET, arm(OsAlarm.INEXACT, at.minusSeconds(60)))
        context.getSystemService(AlarmManager::class.java).cancel(alarms.scheduledAlarms.single().operation!!)
        assertEquals(emptyList<Any>(), alarms.scheduledAlarms)
        assertTrue(os.isArmed(OsAlarm.INEXACT, occurrence))
        assertEquals(Asked.SET, arm(OsAlarm.INEXACT, at, TriggerKind.SNOOZE))
        val pending = shadowOf(alarms.scheduledAlarms.single().operation).savedIntent
        assertEquals("SNOOZE", pending.getStringExtra("kind"))
        assertEquals(at.toEpochMilli(), pending.getLongExtra("at", -1))
    }

    @Test
    fun theExactCheckIsAlarmManagers() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertFalse(os.exactAllowed())
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertTrue(os.exactAllowed())
    }

    @Test
    @Config(sdk = [31, 32])
    fun onAndroid12ThePermissionCanBeRevoked() {
        assertTrue(os.exactRevocable())
    }

    @Test
    @Config(sdk = [30, 34])
    fun belowAndroid12AndFromAndroid13ItCannot() {
        assertFalse(os.exactRevocable())
    }

    @Test
    @Config(sdk = [30])
    fun belowAndroid12ThereIsNoExactPermissionToHold() {
        assertTrue(os.exactAllowed())
        assertEquals(Asked.SET, arm(OsAlarm.ALARM_CLOCK))
        assertNotNull(alarms.scheduledAlarms.single().alarmClockInfo)
    }

    @Test
    fun disarmingCancelsBothAlarmsOfThatOccurrenceOnly() {
        val other = "4c3d9a1b-9a5f-5d4e-8b2c-3d4e5f6a7b8c"
        arm(OsAlarm.ALARM_CLOCK)
        arm(OsAlarm.INEXACT)
        arm(OsAlarm.ALARM_CLOCK, at.plusSeconds(86_400), occurrenceId = other)
        os.disarm(occurrence)
        assertEquals(listOf("larmu://occurrence/$other"), alarms.scheduledAlarms.map { shadowOf(it.operation).savedIntent.dataString })
        assertFalse(os.isArmed(OsAlarm.ALARM_CLOCK, occurrence))
        assertFalse(os.isArmed(OsAlarm.INEXACT, occurrence))
        os.disarm(occurrence) // nothing left to cancel: no error
    }

    @Test
    fun whetherThePendingIntentStillExists() {
        assertFalse(os.isArmed(OsAlarm.ALARM_CLOCK, occurrence))
        arm(OsAlarm.ALARM_CLOCK)
        assertTrue(os.isArmed(OsAlarm.ALARM_CLOCK, occurrence))
        assertFalse("each kind has its own", os.isArmed(OsAlarm.INEXACT, occurrence))
        os.cancel(OsAlarm.ALARM_CLOCK, occurrence)
        assertFalse(os.isArmed(OsAlarm.ALARM_CLOCK, occurrence))
    }

    @Test
    fun theNextAlarmClockIsTheOneAsked() {
        assertNull(os.nextAlarmClock())
        arm(OsAlarm.INEXACT, at.minusSeconds(60))
        assertNull("an inexact alarm is no alarm clock", os.nextAlarmClock())
        arm(OsAlarm.ALARM_CLOCK)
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

/**
 * AlarmManager with what Robolectric's shadow leaves out: the number of alarms an app may hold, checked before the alarm a
 * PendingIntent already had is taken out (AOSP `AlarmManagerService.setImpl`, Android 10–16: `IllegalStateException`), and
 * the exact permission missing at the call (`SecurityException`).
 */
@Implements(AlarmManager::class)
class StrictAlarmManager : ShadowAlarmManager() {
    @Implementation
    protected override fun setAlarmClock(info: AlarmManager.AlarmClockInfo, operation: PendingIntent?) {
        if (denyExact) throw SecurityException("Caller app.larmu needs to hold android.permission.SCHEDULE_EXACT_ALARM to set exact alarms.")
        refuseAtTheLimit()
        super.setAlarmClock(info, operation)
    }

    @Implementation
    protected override fun setAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
        refuseAtTheLimit()
        super.setAndAllowWhileIdle(type, triggerAtMs, operation)
    }

    private fun refuseAtTheLimit() {
        check(scheduledAlarms.size < limit) { "Maximum limit of concurrent alarms $limit reached for uid: u0a1, callingPackage: app.larmu" }
    }

    companion object {
        @JvmStatic
        var limit = Int.MAX_VALUE

        @JvmStatic
        var denyExact = false
    }
}
