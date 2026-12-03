package app.larmu.desktop.ring

import app.larmu.desktop.DesktopPaths
import app.larmu.desktop.PrefsFile
import app.larmu.desktop.engine.DesktopEngineHost
import app.larmu.desktop.engine.DesktopRinging
import app.larmu.desktop.engine.DesktopTestRings
import app.larmu.engine.RingRequest
import app.larmu.engine.RingingMode
import app.larmu.engine.StopReason
import kotlinx.datetime.Clock
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** M10 L7b: what a ring shows — the window's list and the tone (sound modes only), stopped with the last ring. */
class DesktopRingsTest {
    private class FakeSound : AlarmSound {
        var starts = 0
        val sounds = mutableListOf<String>()
        override var playing = false
        override fun start(sound: String): Boolean { starts++; sounds += sound; playing = true; return true }
        override fun stop() { playing = false }
    }

    private val dir = Files.createTempDirectory("larmu-rings")
    private val sound = FakeSound()
    private lateinit var ringing: DesktopRinging
    private lateinit var rings: DesktopRings
    private val host = DesktopEngineHost(null, { h -> DesktopRinging(h) { rings }.also { ringing = it } }, log = { _, _ -> })
    private val tests = DesktopTestRings(PrefsFile(dir.resolve("t.properties")))

    init { rings = DesktopRings(host, { ringing }, tests, sound, lock = null, useNotifications = false) }

    @AfterTest fun clean() { host.close(); dir.toFile().deleteRecursively() }

    private fun request(id: String, mode: RingingMode): RingRequest {
        val now = Clock.System.now()
        return RingRequest(id, "a-$id", "c-$id", now, now, now + 10.minutes, mode, 5, true, false, false, "Wake $id", false)
    }

    /** Sound-plan L7b: the ring's own sound goes to the player. */
    @Test fun theRingsSoundIsPlayed() {
        ringing.start(request("3", RingingMode.SOUND).copy(sound = "larmu_blackbird"))
        assertEquals(listOf("larmu_blackbird"), sound.sounds)
    }

    @Test fun soundOnlyForSoundModesAndUntilTheLastRingStops() {
        ringing.start(request("1", RingingMode.VIBRATE_ONLY))
        assertFalse(sound.playing, "a vibrate-only ring is the window and the notification only on a desktop")
        ringing.start(request("2", RingingMode.SOUND))
        assertTrue(sound.playing)
        assertEquals(listOf("1", "2"), rings.rings.value.map { it.request.occurrenceId })
        assertEquals("Wake 2", rings.rings.value.last().item(locked = false).title)
        assertEquals(null, rings.rings.value.last().item(locked = true).title, "no name on a locked screen")
        ringing.stop("2", StopReason.DISMISS)
        assertFalse(sound.playing, "the only sound ring stopped")
        assertEquals(listOf("1"), rings.rings.value.map { it.request.occurrenceId })
        ringing.stop("1", StopReason.TIMEOUT)
        assertTrue(rings.rings.value.isEmpty())
        assertTrue(ringing.ringing().isEmpty())
    }

    /**
     * DI-02 on the desktop (ring-fixes): a ring of a 1-minute test is one ([DesktopTestRings]) and its notification offers what its
     * window does — 해제, no snooze; an alarm that allows a snooze offers it there too.
     */
    @Test fun aTestRingsNotificationHasNoSnooze() = kotlinx.coroutines.runBlocking {
        tests.add("a-9")
        ringing.start(request("9", RingingMode.SOUND))
        ringing.start(request("10", RingingMode.SOUND))
        val (test, alarm) = rings.rings.value.let { list -> list.single { it.request.occurrenceId == "9" } to list.single { it.request.occurrenceId == "10" } }
        assertTrue(test.test)
        assertFalse(alarm.test)
        val again: suspend (Int) -> String = { min -> "again $min" }
        assertEquals(listOf("default" to "Wake", "dismiss" to "stop"), DesktopRings.notificationActions(test, "Wake", "stop", again))
        assertEquals(listOf("default" to "Wake", "dismiss" to "stop", "snooze" to "again 5"), DesktopRings.notificationActions(alarm, "Wake", "stop", again))
        assertEquals(listOf("default" to "Wake", "dismiss" to "stop"),
            DesktopRings.notificationActions(alarm.copy(request = alarm.request.copy(snoozeAllowed = false)), "Wake", "stop", again), "none allowed: none offered")
    }

    /**
     * ringing-report on the desktop: a ring the PC shows is reported from its start to its end (the shared RingReporter's beats
     * last while [DesktopRinging.showing] says so); one it could not show (no display) is not, nor is a stop of another cycle.
     */
    @Test fun aShownRingIsReportedFromStartToEnd() {
        val said = mutableListOf<String>()
        val reports = object : app.larmu.desktop.engine.RingReports {
            override fun started(request: RingRequest) { said += "start:${request.occurrenceId}" }
            override fun stopped(request: RingRequest, reason: StopReason) { said += "stop:${request.occurrenceId}:${reason.name}" }
        }
        var shows = true
        val presenter = object : app.larmu.desktop.engine.RingPresenter {
            override fun show(request: RingRequest) = shows
            override fun hide(occurrenceId: String, reason: StopReason) = Unit
        }
        lateinit var port: DesktopRinging
        val h = DesktopEngineHost(null, { hh -> DesktopRinging(hh, { reports }) { presenter }.also { port = it } }, log = { _, _ -> })
        try {
            val shown = request("7", RingingMode.SOUND)
            port.start(shown)
            assertTrue(port.showing(shown))
            assertFalse(port.showing(shown.copy(cycleId = "other")), "another cycle is not this one")
            port.stop("7", StopReason.SNOOZE)
            assertFalse(port.showing(shown))
            shows = false
            val hidden = request("8", RingingMode.SOUND)
            port.start(hidden)
            assertFalse(port.showing(hidden), "nothing shown: nothing rings here, nothing is reported")
            port.stop("8", StopReason.TIMEOUT)
            assertEquals(listOf("start:7", "stop:7:SNOOZE"), said)
        } finally {
            h.close()
        }
    }
}
