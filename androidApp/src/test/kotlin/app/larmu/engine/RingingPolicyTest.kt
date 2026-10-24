package app.larmu.engine

import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK as MEDIA
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED as EXEMPTED
import kotlin.test.*

class RingingPolicyTest {
    @Test fun api29to33NeverPassesSystemExempted() {
        for (sdk in 29..33) {
            assertEquals(FgsPlan(RingingPolicy.TYPE_NONE, false), RingingPolicy.fgsPlan(sdk, RingingMode.VIBRATE_ONLY, true))
            assertEquals(FgsPlan(MEDIA, true), RingingPolicy.fgsPlan(sdk, RingingMode.SOUND, true))
            assertEquals(FgsPlan(MEDIA, true), RingingPolicy.fgsPlan(sdk, RingingMode.SOUND_ONLY, true), "sound only is real audio too")
        }
    }

    @Test fun api34PlusUsesSystemExemptedAndAddsMediaOnlyForAudio() {
        for (sdk in 34..36) {
            assertEquals(FgsPlan(EXEMPTED, false), RingingPolicy.fgsPlan(sdk, RingingMode.VIBRATE_ONLY, true))
            assertEquals(FgsPlan(EXEMPTED or MEDIA, true), RingingPolicy.fgsPlan(sdk, RingingMode.SOUND, true))
            assertEquals(FgsPlan(EXEMPTED or MEDIA, true), RingingPolicy.fgsPlan(sdk, RingingMode.SOUND_ONLY, true), "sound only is real audio too")
        }
    }

    /** 소리만 (2026-10-24): the stored names stay; each mode says what it outputs. */
    @Test fun modesNameTheirOutputs() {
        assertEquals(listOf("VIBRATE_ONLY", "SOUND", "SOUND_ONLY"), RingingMode.entries.map { it.name })
        assertEquals(listOf(false to true, true to true, true to false), RingingMode.entries.map { it.sound to it.vibration })
    }

    @Test fun withoutExactAlarmNoModeGetsAnFgs() {
        // RingingCapabilities reports exact=true below API31, but the policy must not depend on that.
        for (sdk in 29..36) for (mode in RingingMode.entries) assertNull(RingingPolicy.fgsPlan(sdk, mode, false), "$sdk $mode")
    }
}

class AudioPolicyTest {
    @Test fun neverPlaysIntoACallAndOtherwiseNeverGoesSilent() {
        for (mode in listOf(android.media.AudioManager.MODE_IN_CALL, android.media.AudioManager.MODE_IN_COMMUNICATION)) {
            for (granted in listOf(null, true, false)) for (attempt in listOf(1, 29, 30, 99)) {
                assertEquals(AudioPolicy.Step.WAIT_FOR_CALL_END, AudioPolicy.next(mode, granted, attempt), "$mode $granted $attempt")
            }
        }
        val normal = android.media.AudioManager.MODE_NORMAL
        assertEquals(AudioPolicy.Step.PLAY, AudioPolicy.next(normal, true, 1))
        assertEquals(AudioPolicy.Step.RETRY_FOCUS, AudioPolicy.next(normal, false, 1))
        assertEquals(AudioPolicy.Step.RETRY_FOCUS, AudioPolicy.next(normal, false, AudioPolicy.FOCUS_ATTEMPTS - 1))
        assertEquals(AudioPolicy.Step.PLAY_WITHOUT_FOCUS, AudioPolicy.next(normal, false, AudioPolicy.FOCUS_ATTEMPTS))
        assertEquals(AudioPolicy.Step.PLAY, AudioPolicy.next(android.media.AudioManager.MODE_RINGTONE, true, 1))
    }

    /** Review M1: sound only vibrates only while its sound cannot be heard; a vibrating mode always vibrates. */
    @Test fun soundOnlyVibratesOnlyWhileItsSoundCannotBeHeard() {
        val normal = android.media.AudioManager.MODE_NORMAL
        val call = android.media.AudioManager.MODE_IN_CALL
        val voip = android.media.AudioManager.MODE_IN_COMMUNICATION
        fun soundOnly(mode: Int = normal, volume: Int = 7, sound: AudioPolicy.Sound = AudioPolicy.Sound.PLAYING) =
            AudioPolicy.haptics(wantsVibration = false, soundOnly = true, audioMode = mode, alarmVolume = volume, sound = sound)
        assertEquals(AudioPolicy.Haptics.NONE, soundOnly(), "heard: no vibration")
        assertEquals(AudioPolicy.Haptics.NONE, soundOnly(sound = AudioPolicy.Sound.STARTING), "the first focus attempts: not yet")
        assertEquals(AudioPolicy.Haptics.CALL, soundOnly(call, sound = AudioPolicy.Sound.STARTING))
        assertEquals(AudioPolicy.Haptics.CALL, soundOnly(voip, sound = AudioPolicy.Sound.PLAYING), "paused in a call")
        assertEquals(AudioPolicy.Haptics.ALARM, soundOnly(volume = 0))
        assertEquals(AudioPolicy.Haptics.ALARM, soundOnly(volume = 0, sound = AudioPolicy.Sound.STARTING), "volume 0 is known at once")
        assertEquals(AudioPolicy.Haptics.ALARM, soundOnly(sound = AudioPolicy.Sound.SILENT), "nothing plays (AUDIO_FAILED)")
        for (mode in listOf(normal, call)) for (volume in listOf(0, 7)) for (sound in AudioPolicy.Sound.entries) {
            assertEquals(AudioPolicy.Haptics.ALARM, AudioPolicy.haptics(true, true, mode, volume, sound), "a vibrating ring keeps its waveform")
            assertEquals(AudioPolicy.Haptics.ALARM, AudioPolicy.haptics(true, false, mode, volume, sound))
            assertEquals(AudioPolicy.Haptics.NONE, AudioPolicy.haptics(false, false, mode, volume, sound), "no sound-only ring: nothing stands in")
        }
    }
}
