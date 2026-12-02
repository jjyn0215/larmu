package app.larmu.desktop.ring

import java.io.BufferedInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.FloatControl
import kotlin.math.log10

/** Plays the alarm tone while something rings with sound (plan §3). */
interface AlarmSound {
    /** Starts the loop if it is not playing; false when nothing could play it. */
    fun start(): Boolean
    fun stop()
    val playing: Boolean
}

/**
 * The tone (`alarm_tone.wav`, Android's raw resource copied at build time) looped through javax.sound's default mixer — ALSA,
 * which PipeWire and PulseAudio serve through their ALSA plugin. Only this app's own gain rises (from [startGainDb] to 0 dB over
 * [rampMillis]); the system volume, mute and Do Not Disturb are never touched.
 *
 * When no mixer opens ([mixer] false: never tried), an external player loops one copy of the file ([toneDir], made once per
 * process): `pw-play`, then `paplay`. A player counts only once it plays — one that exits with an error within [probeMillis]
 * (no device, no server) gives way to the next, and none playing is a failure the caller reports (`RING_SOUND_FAILED`). One
 * that stops working later is replaced by the next as well; when every player keeps failing the loop ends and [onLost] says so.
 * Starting and stopping a player process happen under this object's lock, so a stop never leaves one running.
 */
class TonePlayer(
    private val players: List<List<String>> = listOf(listOf("pw-play"), listOf("paplay")),
    private val startGainDb: Float = -18f,
    private val rampMillis: Long = 20_000,
    private val mixer: Boolean = true,
    private val toneDir: Path? = null,
    private val probeMillis: Long = 700,
    private val onLost: () -> Unit = {},
) : AlarmSound {
    @Volatile private var clip: Clip? = null
    @Volatile private var external: Thread? = null
    private var process: Process? = null
    @Volatile private var tone: Path? = null
    override val playing: Boolean get() = clip?.isRunning == true || external != null

    @Synchronized override fun start(): Boolean {
        if (playing) return true
        return (mixer && startClip()) || startExternal()
    }

    private fun startClip(): Boolean {
        var stream: AudioInputStream? = null
        var c: Clip? = null
        return try {
            stream = AudioSystem.getAudioInputStream(BufferedInputStream(requireNotNull(TonePlayer::class.java.getResourceAsStream(TONE))))
            c = AudioSystem.getClip()
            c.open(stream)
            val gain = runCatching { c.getControl(FloatControl.Type.MASTER_GAIN) as FloatControl }.getOrNull()
            gain?.value = startGainDb.coerceAtLeast(gain?.minimum ?: startGainDb)
            c.loop(Clip.LOOP_CONTINUOUSLY)
            clip = c
            val playingClip = c
            if (gain != null) Thread({ ramp(playingClip, gain) }, "larmu-tone-ramp").apply { isDaemon = true }.start()
            true
        } catch (e: Exception) {
            // Nothing half-open stays behind (a mixer line held would keep the next try from opening it).
            runCatching { c?.close() }
            false
        } finally {
            runCatching { stream?.close() }
        }
    }

    private fun ramp(c: Clip, gain: FloatControl) {
        val steps = 40
        for (i in 1..steps) {
            Thread.sleep(rampMillis / steps)
            if (clip !== c) return
            // Linear in amplitude, so the rise sounds even.
            val from = Math.pow(10.0, startGainDb / 20.0)
            val amp = from + (1.0 - from) * i / steps
            runCatching { gain.value = (20 * log10(amp)).toFloat().coerceIn(gain.minimum, 0f) }
        }
    }

    private fun installed(cmd: List<String>): Boolean =
        runCatching { ProcessBuilder("sh", "-c", "command -v \"$1\"", "sh", cmd.first()).start().waitFor() == 0 }.getOrDefault(false)

    /**
     * The first of [candidates] (indices into [available]) still playing [file] after [probeMillis], or null. Each process is
     * started under the lock and becomes [process] at once, so [stop] ends it whenever it comes; [owner] is the loop thread that
     * asks (null: [start], which holds the lock throughout), and a stop meanwhile ends the search.
     */
    private fun firstPlaying(available: List<List<String>>, candidates: List<Int>, file: Path, owner: Thread?): Pair<Int, Process>? {
        for (i in candidates) {
            val p = synchronized(this) {
                if (owner != null && external !== owner) return null
                runCatching { ProcessBuilder(available[i] + file.toString()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }
                    .getOrNull()?.also { process = it }
            } ?: continue
            val ended = runCatching { p.waitFor(probeMillis, TimeUnit.MILLISECONDS) }.getOrDefault(true)
            if (!ended || p.exitValue() == 0) return i to p
        }
        return null
    }

    private fun startExternal(): Boolean {
        val available = players.filter(::installed)
        if (available.isEmpty()) return false
        val file = runCatching { toneFile() }.getOrNull() ?: return false
        val (first, _) = firstPlaying(available, available.indices.toList(), file, owner = null) ?: run { process = null; return false }
        val t = Thread({ loop(available, first, file) }, "larmu-tone")
        external = t
        t.isDaemon = true
        t.start()
        return true
    }

    /** Plays the file again each time it ends; a player that fails is replaced by the others, in order. */
    private fun loop(available: List<List<String>>, first: Int, file: Path) {
        val me = Thread.currentThread()
        var current = first
        var failures = 0
        while (true) {
            val p = synchronized(this) { if (external !== me) return; process } ?: return
            val ok = runCatching { p.waitFor() == 0 }.getOrDefault(false)
            if (external !== me) return
            failures = if (ok) 0 else failures + 1
            // A player that played on plays again; one that failed gives way to the next (wrapping round).
            val order = if (ok) listOf(current) + available.indices.filter { it != current } else available.indices.map { (current + 1 + it) % available.size }
            val next = if (failures > available.size * 2) null else firstPlaying(available, order, file, owner = me)
            synchronized(this) {
                if (external !== me) return
                if (next == null) {
                    external = null; process = null
                    onLost()
                    return
                }
                current = next.first
            }
        }
    }

    @Synchronized override fun stop() {
        clip?.let { c -> clip = null; runCatching { c.stop(); c.close() } }
        external = null
        process?.let { p ->
            p.destroy()
            if (!runCatching { p.waitFor(500, TimeUnit.MILLISECONDS) }.getOrDefault(false)) p.destroyForcibly()
        }
        process = null
    }

    /** One copy of the tone for the external players, made once and reused for every ring (removed when the app ends). */
    private fun toneFile(): Path = tone ?: run {
        val file = if (toneDir != null) Files.createTempFile(toneDir, "larmu-tone", ".wav") else Files.createTempFile("larmu-tone", ".wav")
        file.toFile().deleteOnExit()
        TonePlayer::class.java.getResourceAsStream(TONE)!!.use { Files.copy(it, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
        file.also { tone = it }
    }

    companion object { const val TONE = "/app/larmu/desktop/alarm_tone.wav" }
}
