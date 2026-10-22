package app.larmu.engine

import android.app.Instrumentation
import android.content.Intent
import android.util.Log
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * PRD 9.2 Android 계측: SQLDelight → AlarmManager → AlarmReceiver → AlarmRingingService → shared action → next state on a
 * real Android runtime. The alarm really fires through AlarmManager; nothing here is evidence of audible sound or felt
 * vibration (emulators have no speaker/vibrator check).
 */
@RunWith(AndroidJUnit4::class)
class EngineDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val host get() = EngineHost.get(context)

    @Before @After fun clean() {
        host.call { core -> core.status().open.forEach { core.localAction(it.occurrenceId, ActionType.DISMISS) }; core.status().alarms.forEach { core.deleteLocalAlarm(it) } }
    }

    private fun nextMinute(after: Duration): Instant =
        (Clock.System.now() + after).let { t -> Instant.fromEpochSeconds((t.epochSeconds + (if (t.nanosecondsOfSecond > 0) 1 else 0) + 59) / 60 * 60) }

    private fun createOneTime(planned: Instant, mode: RingingMode): String {
        val zone = TimeZone.currentSystemDefault()
        val local = planned.toLocalDateTime(zone)
        return assertNotNull(host.call { it.createLocalAlarm(EngineCore.NewAlarm("device-test", ScheduleRule(LocalTime(local.hour, local.minute), WeekdaySet.NONE, zone.id, local.date), mode)) })
    }

    private fun <T : Any> waitFor(timeout: Duration, probe: () -> T?): T? {
        val end = System.currentTimeMillis() + timeout.inWholeMilliseconds
        while (System.currentTimeMillis() < end) {
            probe()?.let { return it }
            Thread.sleep(200)
        }
        return null
    }

    @Test fun realAlarmTriggerRingsAndDismissIsRecordedThenCleanedUp() {
        val planned = nextMinute(5.seconds)
        val alarmId = createOneTime(planned, RingingMode.VIBRATE_ONLY)
        val open = host.call { it.status() }.open.single { it.alarmId == alarmId }
        assertEquals("ALARM_CLOCK", open.api)
        assertEquals(planned, open.triggerAt)
        val de = File(context.createDeviceProtectedStorageContext().filesDir, AtomicFileDirectBootStore.FILE_NAME)
        assertTrue(de.readText().contains(open.occurrenceId), "DE copy written to device-protected storage")
        val outboxBefore = host.call { it.status() }.pendingOutbox

        val ring = assertNotNull(waitFor(planned - Clock.System.now() + 60.seconds) { RingingRegistry.get(open.occurrenceId) }, "alarm fired")
        Log.i(AndroidEngineLog.TAG, "DEVICE_TEST_RING lateMs=${(ring.request.startedAt - planned).inWholeMilliseconds} limited=${ring.limited}")
        assertTrue(!ring.limited)
        assertNotNull(waitFor(15.seconds) { AlarmRingingService.current }, "ringing FGS running")
        assertEquals(MemberStatus.RINGING, host.call { it.status() }.open.single { it.occurrenceId == open.occurrenceId }.status)

        assertIs<ActionResult.Applied>(host.call { it.localAction(open.occurrenceId, ActionType.DISMISS) })
        assertNotNull(waitFor(10.seconds) { if (AlarmRingingService.current == null) true else null }, "service stopped after dismiss")
        val after = host.call { it.status() }
        assertTrue(after.open.none { it.occurrenceId == open.occurrenceId })
        assertEquals(outboxBefore + 1, after.pendingOutbox, "dismiss queued for upload (M3)")
        assertTrue(!de.readText().contains(open.occurrenceId), "finished occurrence removed from DE")
    }

    @Test fun snoozeRearmsAnExactAlarmClockAtSnoozeUntil() {
        val planned = nextMinute(5.seconds)
        val alarmId = createOneTime(planned, RingingMode.VIBRATE_ONLY)
        val occurrence = host.call { it.status() }.open.single { it.alarmId == alarmId }.occurrenceId
        assertNotNull(waitFor(planned - Clock.System.now() + 60.seconds) { RingingRegistry.get(occurrence) }, "alarm fired")
        val snoozed = assertIs<ActionResult.Applied>(host.call { it.localAction(occurrence, ActionType.SNOOZE) })
        val until = assertNotNull(snoozed.snoozeUntil)
        assertTrue(until - Clock.System.now() in 4.minutes..5.minutes)
        val open = host.call { it.status() }.open.single { it.occurrenceId == occurrence }
        assertEquals("SNOOZE_ARMED", open.desired)
        assertEquals(until, open.triggerAt)
        assertEquals("ALARM_CLOCK", open.api)
        assertEquals(MemberStatus.SNOOZED, open.status)
    }

    /**
     * targetSdk 36+: KEYCODE_BACK is no longer dispatched and onBackPressed is not called; the ringing screen must still
     * swallow Back (only dismiss/snooze stop a ring). The injected key goes through the platform back path of each API.
     */
    @Test fun backKeyKeepsTheRingingScreenAndTheRing() {
        val planned = nextMinute(5.seconds)
        val alarmId = createOneTime(planned, RingingMode.VIBRATE_ONLY)
        val occurrence = host.call { it.status() }.open.single { it.alarmId == alarmId }.occurrenceId
        assertNotNull(waitFor(planned - Clock.System.now() + 60.seconds) { RingingRegistry.get(occurrence) }, "alarm fired")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        context.startActivity(Intent(context, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val activity = assertNotNull(waitFor(30.seconds) { resumedAlarmActivity(instrumentation) }, "ringing screen resumed")

        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        instrumentation.waitForIdleSync()
        Thread.sleep(1_000)
        assertTrue(!activity.isFinishing, "Back did not finish the ringing screen")
        assertEquals(activity, resumedAlarmActivity(instrumentation), "ringing screen still resumed after Back")
        assertNotNull(RingingRegistry.get(occurrence), "ring still active after Back")
        assertEquals(MemberStatus.RINGING, host.call { it.status() }.open.single { it.occurrenceId == occurrence }.status)

        assertIs<ActionResult.Applied>(host.call { it.localAction(occurrence, ActionType.DISMISS) })
        assertNotNull(waitFor(10.seconds) { if (activity.isFinishing || activity.isDestroyed) true else null }, "ringing screen closed after dismiss")
    }

    private fun resumedAlarmActivity(instrumentation: Instrumentation): AlarmActivity? {
        var found: AlarmActivity? = null
        instrumentation.runOnMainSync {
            found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<AlarmActivity>().firstOrNull()
        }
        return found
    }
}
