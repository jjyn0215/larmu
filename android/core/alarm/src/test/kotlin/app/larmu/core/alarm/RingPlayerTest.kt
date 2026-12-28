package app.larmu.core.alarm

import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.alarm.ring.BundledSounds
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.alarm.ring.RingPlayer
import app.larmu.core.data.RingMode
import app.larmu.core.logic.sound.AlarmSounds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import java.time.Instant

/** ADR 0016 on the device: the vibration of a ring starts first, and neither audio focus nor the player holds it back. */
@RunWith(RobolectricTestRunner::class)
class RingPlayerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audio = context.getSystemService(AudioManager::class.java)

    /** Each event with whether audio focus had been asked when it was logged. */
    private val events = mutableListOf<Triple<String, Map<String, Any?>, Boolean>>()
    private val log = object : EngineLog {
        override fun event(name: String, vararg fields: Pair<String, Any?>) {
            events += Triple(name, fields.toMap(), shadowOf(audio).lastAudioFocusRequest != null)
        }
    }
    private val player = RingPlayer(context, BundledSounds(context), log)
    private val now = Instant.now()

    @Before
    fun volume() = audio.setStreamVolume(AudioManager.STREAM_ALARM, 5, 0)

    @After
    fun stop() = player.stop()

    private fun ring(mode: RingMode) = Ring(
        occurrenceId = "occurrence", alarmId = "alarm", cycleId = "cycle", title = "Wake", plannedAt = now, startedAt = now,
        until = now.plus(Duration.ofMinutes(10)), mode = mode, soundId = AlarmSounds.DEFAULT, snoozeMinutes = 5, snoozesLeft = 3,
        canSnooze = true,
    )

    private fun index(name: String) = events.indexOfFirst { it.first == name }

    @Test
    fun theVibrationStartsBeforeAudioFocusIsAskedAndTheSoundIsPrepared() {
        player.update(listOf(ring(RingMode.SOUND)))
        val vibration = index("VIBRATION")
        val focus = index("AUDIO_FOCUS_GRANTED")
        assertTrue(vibration >= 0)
        assertEquals("ALARM", events[vibration].second["kind"])
        assertFalse("no focus asked before it", events[vibration].third)
        assertTrue("then focus, then the player", focus > vibration)
        assertTrue(events.drop(focus + 1).any { it.first == "AUDIO_STARTED" || it.first == "AUDIO_FAILED" })
    }

    @Test
    fun aSoundOnlyRingDoesNotVibrateWhileItsSoundStarts() {
        player.update(listOf(ring(RingMode.SOUND_ONLY)))
        val focus = index("AUDIO_FOCUS_GRANTED")
        assertTrue(focus >= 0)
        assertTrue(events.take(focus).none { it.first == "VIBRATION" && it.second["kind"] != "NONE" })
    }
}
