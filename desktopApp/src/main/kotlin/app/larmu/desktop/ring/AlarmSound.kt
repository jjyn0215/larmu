package app.larmu.desktop.ring

import java.io.BufferedInputStream
import java.nio.file.Files
import java.nio.file.Path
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
 * [rampMillis]); the system volume, mute and Do Not Disturb are never touched. When no mixer opens, an external player
 * (`pw-play`, then `paplay`) loops a copy of the file instead.
 */
class TonePlayer(
    private val players: List<List<String>> = listOf(listOf("pw-play"), listOf("paplay")),
    private val startGainDb: Float = -18f,
    private val rampMillis: Long = 20_000,
) : AlarmSound {
    @Volatile private var clip: Clip? = null
    @Volatile private var external: Thread? = null
    @Volatile private var process: Process? = null
    override val playing: Boolean get() = clip?.isRunning == true || external != null

    @Synchronized override fun start(): Boolean {
        if (playing) return true
        return startClip() || startExternal()
    }

    private fun startClip(): Boolean = runCatching {
        val stream = AudioSystem.getAudioInputStream(BufferedInputStream(requireNotNull(TonePlayer::class.java.getResourceAsStream(TONE))))
        val c = AudioSystem.getClip()
        c.open(stream)
        val gain = runCatching { c.getControl(FloatControl.Type.MASTER_GAIN) as FloatControl }.getOrNull()
        gain?.value = startGainDb.coerceAtLeast(gain?.minimum ?: startGainDb)
        c.loop(Clip.LOOP_CONTINUOUSLY)
        clip = c
        if (gain != null) Thread({ ramp(c, gain) }, "larmu-tone-ramp").apply { isDaemon = true }.start()
        true
    }.getOrDefault(false)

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

    private fun startExternal(): Boolean {
        val player = players.firstOrNull { cmd -> runCatching { ProcessBuilder("sh", "-c", "command -v ${cmd.first()}").start().waitFor() == 0 }.getOrDefault(false) }
            ?: return false
        val file = runCatching { toneFile() }.getOrNull() ?: return false
        val t = Thread({
            while (external === Thread.currentThread()) {
                val p = runCatching { ProcessBuilder(player + file.toString()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }.getOrNull() ?: break
                process = p
                runCatching { p.waitFor() }
                if (p.exitValue() != 0 && external === Thread.currentThread()) Thread.sleep(1_000)
            }
        }, "larmu-tone")
        external = t
        t.isDaemon = true
        t.start()
        return true
    }

    @Synchronized override fun stop() {
        clip?.let { c -> clip = null; runCatching { c.stop(); c.close() } }
        external = null
        process?.destroy()
        process = null
    }

    private fun toneFile(): Path {
        val file = Files.createTempFile("larmu-tone", ".wav")
        file.toFile().deleteOnExit()
        TonePlayer::class.java.getResourceAsStream(TONE)!!.use { Files.copy(it, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
        return file
    }

    companion object { const val TONE = "/app/larmu/desktop/alarm_tone.wav" }
}
