package app.larmu.desktop.ring

import app.larmu.ui.platform.SoundPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 소리 고르기 on the desktop (sound-plan, the L7b share): a bundled sound plays for a few seconds ([seconds]) at its full level, a
 * new preview replacing the one playing; a ring keeps its own player. No system alarm sound (`system_default` plays the
 * fallback, as a ring does) and no picker for a sound of this PC's own.
 */
class DesktopSoundPort(private val player: AlarmSound, private val seconds: Long = 5) : SoundPort, AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    @Synchronized override fun preview(sound: String) {
        job?.cancel()
        player.stop()
        job = scope.launch {
            // Under this port's lock and only while this preview is still the current one: a replaced preview whose start ran
            // late would otherwise start after the newer one (the player keeps whatever plays first, so the old sound won), and
            // one ended by stopPreview would play on.
            synchronized(this@DesktopSoundPort) { if (!isActive) return@launch; player.start(sound) }
            delay(seconds * 1000)
            synchronized(this@DesktopSoundPort) { if (isActive) player.stop() }
        }
    }

    @Synchronized override fun stopPreview() {
        job?.cancel()
        job = null
        player.stop()
    }

    override fun close() {
        stopPreview()
        scope.cancel()
    }
}
