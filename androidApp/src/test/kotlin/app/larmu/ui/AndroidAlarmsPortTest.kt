package app.larmu.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineHost
import app.larmu.engine.RingingMode
import app.larmu.engine.TestRings
import app.larmu.ui.platform.RingStyle
import app.larmu.ui.platform.TestRingStart
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A2 오늘 on Android: the ledger's alarms reach the screens through the engine thread; the 1-minute test ring is not one of them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidAlarmsPortTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @After fun reset() { EngineHost.resetForTest(); AndroidAlarmsPort.resetForTest(); AndroidAppSettings.resetForTest() }

    /** Waits for everything queued on the engine thread before this call. */
    private fun drain() = EngineHost.get(context).call { }

    /** A2 review L1/M2: the test ring is marked before it is made (a crash cannot leave an unmarked one), reports the
     *  schedule, and is tombstoned once answered (its result stays for history). */
    @Test fun aTestRingIsMarkedFirstReportedAndTombstonedOnceAnswered() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val engine = AndroidEnginePort(context)
        val started = runBlocking { engine.startTestRing(withSound = true) }
        assertTrue(started is TestRingStart.Scheduled && started.at > Clock.System.now(), "$started")
        val id = TestRings.ids(context).single()
        fun exists() = EngineHost.get(context).call { core -> core.alarmSummaries()!!.any { it.definition.id == id } }
        assertTrue(exists())
        engine.answerTestRing(id, heard = true)
        drain()
        assertEquals(TestRings.Result.HEARD, TestRings.result(context, id))
        assertFalse(exists(), "tombstoned after the answer")
    }

    /** A2 re-check L-b: the answer was recorded and the process died before the test alarm went — the next start deletes it. */
    @Test fun anAnsweredTestRingLeftBehindIsDeletedOnTheNextStart() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        runBlocking { AndroidEnginePort(context).startTestRing(withSound = true) }
        val id = TestRings.ids(context).single()
        TestRings.record(context, id, TestRings.Result.NOT_HEARD) // then the process dies
        EngineHost.resetForTest()
        fun exists() = EngineHost.get(context).call { core -> core.alarmSummaries()!!.any { it.definition.id == id } }
        assertTrue(exists())
        assertEquals(1, EngineHost.get(context).call { core -> TestRings.deleteAnswered(context, core) })
        assertFalse(exists())
        assertEquals(0, EngineHost.get(context).call { core -> TestRings.deleteAnswered(context, core) }, "once")
        assertEquals(TestRings.Result.NOT_HEARD, TestRings.result(context, id), "its answer stays for 기록")
    }

    /**
     * 2026-12-02 (S24+ 보고 "울림 방식을 진동으로 해도 소리와 진동이 같이 남"): the save result's 1분 시험 울림 made its test alarm
     * with sound whatever the saved alarm's 울림 방식. It rings the way this device rings that alarm now; readiness's test stays
     * with sound, and an alarm this device does not know rings with sound.
     */
    @Test fun theSaveResultsTestRingsTheWayThisDeviceRingsTheAlarm() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val zone = TimeZone.currentSystemDefault()
        val today = Clock.System.now().toLocalDateTime(zone).date
        val engine = AndroidEnginePort(context)
        fun alarm(mode: RingingMode) = assertNotNull(EngineHost.get(context).call {
            it.createLocalAlarm(EngineCore.NewAlarm("Wake", ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, zone.id, today), mode))
        })
        fun testMode(start: suspend () -> TestRingStart): RingingMode {
            val before = TestRings.ids(context)
            assertTrue(runBlocking { start() } is TestRingStart.Scheduled)
            val test = (TestRings.ids(context) - before).single()
            return EngineHost.get(context).call { it.localAlarm(test)!!.mode }
        }
        for (mode in RingingMode.entries) {
            val id = alarm(mode)
            assertEquals(mode, testMode { engine.startTestRing(id) }, mode.name)
        }
        assertEquals(RingingMode.SOUND, testMode { engine.startTestRing(withSound = true) }, "readiness's test")
        assertEquals(RingingMode.SOUND, testMode { engine.startTestRing("00000000-0000-4000-8000-000000000000") }, "not known here")
    }

    @Test fun theListComesFromTheLedgerWithoutTestRingsAndTheSwitchWorks() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val zone = TimeZone.currentSystemDefault()
        val today = Clock.System.now().toLocalDateTime(zone).date
        val id = assertNotNull(EngineHost.get(context).call {
            it.createLocalAlarm(EngineCore.NewAlarm("Wake", ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, zone.id, today), RingingMode.SOUND))
        })
        runBlocking { AndroidEnginePort(context).startTestRing(withSound = true) }
        val port = AndroidAlarmsPort.get(context)
        assertNull(port.alarms.value, "nothing read yet")
        port.refresh()
        drain()
        val item = port.alarms.value!!.single()
        assertEquals(id, item.id, "the test ring is left out")
        assertEquals("Wake", item.title)
        assertEquals(LocalTime(7, 0), item.time)
        assertTrue(item.enabled && item.next != null && item.group == null && item.devices == 1)

        val off = runBlocking { port.setEnabled(id, false) }
        assertFalse(assertNotNull(off).enabled)
        assertNull(off.next)
        assertEquals(off, port.alarms.value!!.single(), "the change is published too")
        val on = assertNotNull(runBlocking { port.setEnabled(id, true) })
        assertTrue(on.enabled && on.next != null)
        assertNull(runBlocking { port.setEnabled("00000000-0000-4000-8000-000000000000", true) }, "an unknown alarm is refused")

        // A3 editor: read the editable fields, save them back changed, delete.
        val edit = assertNotNull(runBlocking { port.editable(id) })
        assertEquals(RingStyle.SOUND_AND_VIBRATION, edit.style)
        val changed = edit.copy(title = "Run", style = RingStyle.VIBRATION, snoozeMinutes = 15, rule = edit.rule.copy(localTime = LocalTime(6, 15)))
        val saved = assertNotNull(runBlocking { port.savePersonal(changed) })
        assertEquals("Run", saved.title)
        assertEquals(LocalTime(6, 15), saved.time)
        assertEquals(changed, runBlocking { port.editable(id) })
        // 소리만 (2026-10-24): the middle choice is its own engine mode and reads back as chosen.
        assertNotNull(runBlocking { port.savePersonal(changed.copy(style = RingStyle.SOUND_ONLY)) })
        assertEquals(RingStyle.SOUND_ONLY, runBlocking { port.editable(id) }!!.style)
        assertTrue(runBlocking { port.delete(id) })
        assertTrue(port.alarms.value!!.isEmpty())
        assertNull(runBlocking { port.editable(id) })
    }

    /**
     * DI-05 review (FR-001): a one-time alarm whose ring is behind it shows off on 오늘 and opens off in the editor, so saving an
     * edit of it does not switch it on; the switch does, moving it ahead.
     */
    @Test fun aOneTimeAlarmWhoseRingIsBehindItOpensOffAndAnEditDoesNotSwitchItOn() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val zone = TimeZone.currentSystemDefault()
        val today = Clock.System.now().toLocalDateTime(zone).date
        val yesterday = today.minus(1, DateTimeUnit.DAY)
        val id = assertNotNull(EngineHost.get(context).call {
            it.createLocalAlarm(EngineCore.NewAlarm("Once", ScheduleRule(LocalTime(7, 0), WeekdaySet.NONE, zone.id, yesterday), RingingMode.SOUND))
        })
        val port = AndroidAlarmsPort.get(context)
        port.refresh()
        drain()
        val item = port.alarms.value!!.single()
        assertFalse(item.enabled, "shown off")
        assertNull(item.next)
        val edit = assertNotNull(runBlocking { port.editable(id) })
        assertFalse(edit.rule.enabled, "opens off, as shown")
        val saved = assertNotNull(runBlocking { port.savePersonal(edit.copy(title = "Later", rule = edit.rule.copy(localTime = LocalTime(23, 59), startDate = today))) })
        assertFalse(saved.enabled, "an edit does not switch it on")
        assertNull(saved.next)
        val on = assertNotNull(runBlocking { port.setEnabled(id, true) })
        assertTrue(on.enabled && on.next != null, "the switch does")
    }
}
