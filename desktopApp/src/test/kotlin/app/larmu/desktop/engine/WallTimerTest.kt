package app.larmu.desktop.engine

import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** M10 L6: the desktop timer judges by the wall clock and reports sleep and clock changes (plan §2, §8). */
class WallTimerTest {
    private class Clocks(var wall: Instant) : Clock {
        var mono = 0L
        override fun now() = wall
        /** Awake: both clocks move. */
        fun pass(d: Duration) { wall += d; mono += d.inWholeNanoseconds }
        /** Asleep: CLOCK_MONOTONIC stops, the wall clock does not. */
        fun sleep(d: Duration) { wall += d }
    }

    private val t0 = Instant.parse("2026-12-01T21:55:00Z")
    private val clocks = Clocks(t0)
    private val jumps = mutableListOf<Duration>()
    private val timer = WallTimer(clocks, { clocks.mono }, onJump = { jumps += it })

    @Test fun firesAtTheWallClockAndWaitsAtMostThirtySeconds() {
        val fired = mutableListOf<String>()
        timer.set("a", t0 + 5.minutes) { fired += "a" }
        assertEquals(30.seconds, timer.tick(), "never longer than 30 s")
        clocks.pass(4.minutes + 50.seconds)
        assertEquals(10.seconds, timer.tick())
        assertTrue(fired.isEmpty())
        clocks.pass(10.seconds)
        timer.tick()
        assertEquals(listOf("a"), fired)
        assertEquals(emptyList(), jumps)
    }

    @Test fun sleepIsAJumpAndWhatFellDueFiresAtOnceInOrder() {
        val fired = mutableListOf<String>()
        timer.set("later", t0 + 20.minutes) { fired += "later" }
        timer.set("first", t0 + 5.minutes) { fired += "first" }
        timer.tick()
        for (asleep in listOf(5.minutes, 15.minutes, 2.hours)) {
            jumps.clear()
            clocks.sleep(asleep)
            timer.tick()
            assertEquals(1, jumps.size, "a $asleep sleep is seen")
            assertEquals(asleep, jumps.single())
        }
        assertEquals(listOf("first", "later"), fired, "both, earliest first")
    }

    @Test fun aClockSetBackOrForwardIsAJumpAndSmallDriftIsNot() {
        timer.tick()
        clocks.pass(30.seconds); clocks.wall += 3.seconds // NTP slew
        timer.tick()
        assertEquals(emptyList(), jumps)
        clocks.pass(30.seconds); clocks.wall -= 1.hours
        timer.tick()
        assertEquals(listOf(-1.hours), jumps)
        clocks.pass(30.seconds); clocks.wall += 10.minutes
        timer.tick()
        assertEquals(listOf(-1.hours, 10.minutes), jumps)
    }

    @Test fun replacedAndCancelledEntries() {
        val fired = mutableListOf<String>()
        timer.set("k", t0 + 1.minutes) { fired += "old" }
        timer.set("k", t0 + 2.minutes) { fired += "new" }
        timer.set("gone", t0 + 1.minutes) { fired += "gone" }
        timer.cancel("gone")
        clocks.pass(1.minutes); timer.tick()
        assertTrue(fired.isEmpty())
        clocks.pass(1.minutes); timer.tick()
        assertEquals(listOf("new"), fired)
        assertEquals(30.seconds, timer.tick(), "nothing left: the longest wait")
    }
}
