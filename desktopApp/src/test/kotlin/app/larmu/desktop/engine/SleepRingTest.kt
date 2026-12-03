package app.larmu.desktop.engine

import app.larmu.engine.EngineCore
import app.larmu.engine.EngineEnv
import app.larmu.engine.RingRequest
import app.larmu.engine.StopReason
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.engine.ActionResult
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * M10 L6 (plan §2, §8): the desktop engine over the in-process timer with fake clocks — on time, after sleeping 5 minutes (one
 * late ring), 15 minutes or 2 hours (missed, never rung), the 10-minute end, and a snooze that crosses a sleep.
 */
class SleepRingTest {
    private class Clocks(var wall: Instant) : Clock {
        var mono = 0L
        override fun now() = wall
        fun pass(d: Duration) { wall += d; mono += d.inWholeNanoseconds }
        fun sleep(d: Duration) { wall += d }
    }

    private class Shown : RingPresenter {
        val shown = mutableListOf<RingRequest>()
        val hidden = mutableListOf<Pair<String, StopReason>>()
        override fun show(request: RingRequest): Boolean { shown += request; return true }
        override fun hide(occurrenceId: String, reason: StopReason) { hidden += occurrenceId to reason }
    }

    private val planned = Instant.parse("2026-12-01T22:00:00Z") // 07:00 in Seoul
    private val clocks = Clocks(planned - 5.minutes)
    private val shown = Shown()
    private val env = object : EngineEnv {
        override fun exactAlarmAllowed() = true
        override fun isUserUnlocked() = true
    }
    private lateinit var ringing: DesktopRinging
    private val host = DesktopEngineHost(null, { h -> DesktopRinging(h) { shown }.also { ringing = it } }, env, clocks, log = { _, _ -> }, monotonicNanos = { clocks.mono })

    @AfterTest fun close() = host.close()

    private fun alarm(): String {
        val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 12, 1))
        val id = host.call { it.createLocalAlarm(EngineCore.NewAlarm("Wake", rule)) }!!
        host.call { it.reconcileAll("START") }
        host.timer.tick()
        return id
    }

    /** One timer pass, then everything it handed to the engine thread is done. */
    private fun pass() { host.timer.tick(); host.call { } ; host.call { } }

    private fun status(alarmId: String): MemberStatus? = host.call { core -> core.history(planned - 1.hours)?.firstOrNull { it.alarmId == alarmId }?.member?.status(clocks.wall) }

    @Test fun ringsOnTime() {
        alarm()
        clocks.pass(5.minutes); pass()
        assertEquals(1, shown.shown.size)
        assertTrue(shown.shown.single().startedAt - planned < 1.seconds)
    }

    @Test fun afterAFiveMinuteSleepItRingsOnceLate() {
        val id = alarm()
        clocks.sleep(10.minutes) // 07:05
        pass()
        assertEquals(1, shown.shown.size, "one late ring")
        assertEquals(5.minutes, shown.shown.single().startedAt - planned)
        clocks.pass(30.seconds); pass()
        assertEquals(1, shown.shown.size, "never twice")
        assertEquals(MemberStatus.RINGING, status(id))
    }

    @Test fun afterFifteenMinutesOrTwoHoursItIsMissedNotRung() {
        for (asleep in listOf(20.minutes, 2.hours + 5.minutes)) {
            val c = Clocks(planned - 5.minutes)
            val s = Shown()
            val h = DesktopEngineHost(null, { DesktopRinging(it) { s } }, env, c, log = { _, _ -> }, monotonicNanos = { c.mono })
            try {
                val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 12, 1))
                val id = h.call { it.createLocalAlarm(EngineCore.NewAlarm("Wake", rule)) }!!
                h.call { it.reconcileAll("START") }; h.timer.tick()
                c.sleep(asleep)
                h.timer.tick(); h.call { }; h.call { }
                assertTrue(s.shown.isEmpty(), "$asleep asleep: not rung")
                val st = h.call { core -> core.history(planned - 1.hours)?.firstOrNull { it.alarmId == id }?.member?.status(c.wall) }
                // Within the hour it is recorded as missed; past the occurrence's expiry nothing was ever recorded for it.
                assertTrue(st == null || st.isTerminal, "$asleep asleep: $st")
                if (asleep < 1.hours) assertEquals(MemberStatus.MISSED, st)
            } finally { h.close() }
        }
    }

    @Test fun anUnansweredRingEndsAfterTenMinutes() {
        val id = alarm()
        clocks.pass(5.minutes); pass()
        assertEquals(1, shown.shown.size)
        clocks.pass(10.minutes); pass()
        assertEquals(listOf(shown.shown.single().occurrenceId to StopReason.TIMEOUT), shown.hidden)
        assertTrue(status(id) != MemberStatus.RINGING)
    }

    @Test fun aSnoozeThatCrossesASleepRingsOnceAfterWaking() = runBlocking {
        alarm()
        clocks.pass(5.minutes); pass()
        val occurrence = shown.shown.single().occurrenceId
        assertIs<ActionResult.Applied>(ringing.act(occurrence, ActionType.SNOOZE))
        assertEquals(StopReason.SNOOZE, shown.hidden.single().second)
        clocks.sleep(7.minutes) // snooze (5 min) fell due while asleep
        pass()
        assertEquals(2, shown.shown.size, "the snooze rings once after waking")
        assertEquals(occurrence, shown.shown.last().occurrenceId)
    }
}
