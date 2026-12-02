package app.larmu.desktop.ring

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Review 2-2: the external players of the tone — one counts only once it plays, a failing one gives way to the next, a stop
 * never leaves a process behind, one copy of the tone serves every ring. Players here are `sh -c` scripts (the tone's path is
 * their `$1`); the mixer is never tried.
 */
class TonePlayerTest {
    private val dir: Path = Files.createTempDirectory("larmu-tone-test")
    @AfterTest fun clean() { dir.toFile().deleteRecursively() }

    /** A player that fails at once (no device, no server). */
    private val failing = listOf("sh", "-c", "exit 3", "sh")
    /** A player that plays for a while, writing its PID to [file] first. */
    private fun playing(file: Path, seconds: Int = 30) = listOf("sh", "-c", "echo $$ >> '$file'; exec sleep $seconds", "sh")
    private fun pids(file: Path): List<Long> = if (Files.exists(file)) Files.readAllLines(file).mapNotNull { it.trim().toLongOrNull() } else emptyList()
    private fun alive(pid: Long) = ProcessHandle.of(pid).map { it.isAlive }.orElse(false)

    private fun player(vararg players: List<String>, onLost: () -> Unit = {}) =
        TonePlayer(players.toList(), mixer = false, toneDir = dir, probeMillis = 300, onLost = onLost)

    @Test fun nothingPlayingIsAFailure() {
        val tone = player(failing, listOf("larmu-no-such-player"))
        assertFalse(tone.start(), "no player plays: RING_SOUND_FAILED")
        assertFalse(tone.playing)
    }

    @Test fun aFailingPlayerGivesWayToTheNext() {
        val pidFile = dir.resolve("second.pid")
        val tone = player(failing, playing(pidFile))
        assertTrue(tone.start())
        assertTrue(tone.playing)
        val pid = pids(pidFile).single()
        assertTrue(alive(pid))
        tone.stop()
        Thread.sleep(200)
        assertFalse(alive(pid), "stopped")
    }

    @Test fun aPlayerThatStopsWorkingIsReplacedAndAllFailingEndsTheLoop() {
        val first = dir.resolve("first.pid")
        // Plays a second, then fails: the next player takes over.
        val flaky = listOf("sh", "-c", "echo $$ >> '$first'; sleep 1; exit 1", "sh")
        val second = dir.resolve("second.pid")
        val tone = player(flaky, playing(second))
        assertTrue(tone.start())
        val until = System.currentTimeMillis() + 5_000
        while (pids(second).isEmpty() && System.currentTimeMillis() < until) Thread.sleep(50)
        assertEquals(1, pids(second).size, "the second player took over")
        tone.stop()

        var lost = 0
        val dying = player(listOf("sh", "-c", "sleep 1; exit 1", "sh"), onLost = { lost++ })
        assertTrue(dying.start(), "it played at first")
        val end = System.currentTimeMillis() + 10_000
        while (lost == 0 && System.currentTimeMillis() < end) Thread.sleep(50)
        assertEquals(1, lost, "every player failing: the loop ends and says so")
        assertFalse(dying.playing)
    }

    @Test fun startAndStopRacesLeaveNoProcess() {
        val pidFile = dir.resolve("race.pid")
        val tone = player(playing(pidFile))
        repeat(15) { i ->
            val starter = Thread { tone.start() }
            starter.start()
            if (i % 2 == 0) Thread.sleep(i * 20L)
            tone.stop()
            starter.join()
            tone.stop()
        }
        Thread.sleep(300)
        val left = pids(pidFile).filter(::alive)
        assertTrue(left.isEmpty(), "players left running: $left")
    }

    /** Sound-plan L7b: every bundled sound is packaged; system_default (no system sound here) and unknown ids play the fallback. */
    @Test fun theBundledSoundsAndTheFallback() {
        for (id in app.larmu.shared.domain.AlarmSound.BUNDLED) {
            assertEquals(id, TonePlayer.playable(id))
            assertTrue(TonePlayer::class.java.getResource(TonePlayer.resource(id)) != null, id)
        }
        assertEquals(app.larmu.shared.domain.AlarmSound.FALLBACK, TonePlayer.playable(app.larmu.shared.domain.AlarmSound.SYSTEM_DEFAULT))
        assertEquals(app.larmu.shared.domain.AlarmSound.FALLBACK, TonePlayer.playable("larmu_from_a_later_version"))
    }

    @Test fun oneCopyOfTheToneServesEveryRing() {
        val pidFile = dir.resolve("copy.pid")
        val tone = player(playing(pidFile))
        repeat(3) { assertTrue(tone.start()); tone.stop() }
        assertTrue(tone.start("larmu_blackbird")); tone.stop()
        val copies = Files.list(dir).use { files -> files.filter { it.fileName.toString().startsWith("larmu-tone") }.count() }
        assertEquals(2L, copies, "one copy per sound played")
    }

    /** Sound-plan L7b: the sound sheet's preview plays the chosen sound, a new one replaces it, stop ends it. */
    @Test fun thePreviewPlaysTheChosenSound() {
        val started = java.util.concurrent.CopyOnWriteArrayList<String>()
        var stops = 0
        val fake = object : AlarmSound {
            override var playing = false
            override fun start(sound: String): Boolean { started += sound; playing = true; return true }
            override fun stop() { stops++; playing = false }
        }
        DesktopSoundPort(fake, seconds = 1).use { port ->
            port.preview("larmu_blackbird")
            port.preview("larmu_steel_drum")
            val until = System.currentTimeMillis() + 2_000
            while ("larmu_steel_drum" !in started && System.currentTimeMillis() < until) Thread.sleep(10)
            assertEquals("larmu_steel_drum", started.last(), "the newer preview replaced the first")
            port.stopPreview()
            assertFalse(fake.playing)
        }
    }
}
