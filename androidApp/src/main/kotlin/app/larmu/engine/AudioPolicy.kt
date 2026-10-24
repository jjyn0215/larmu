package app.larmu.engine

import android.media.AudioManager

/**
 * Audio start policy of the ringing service (PRD 6.3.4 포커스 재시도, review item 6). Vibration follows [haptics]. During a
 * phone/VoIP call the alarm never plays without focus into the call: it waits (vibrating) and starts once the call ended.
 * Otherwise focus is retried briefly and after the retry window (~3 s) the alarm plays without focus rather than going
 * silent (recorded as AUDIO_FOCUS_DENIED). Android 15+ denies focus to a background FGS of an app with targetSdk >= 35
 * (AOSP HardeningEnforcer; P2 emulator run f50cab0, the targetSdk 35 control too), so the retries do not help there: A5
 * asks for focus again once the ringing screen is visible (user decision 2026-10-23).
 */
object AudioPolicy {
    enum class Step { WAIT_FOR_CALL_END, PLAY, RETRY_FOCUS, PLAY_WITHOUT_FOCUS }

    const val FOCUS_ATTEMPTS = 30
    const val FOCUS_RETRY_MS = 100L
    const val CALL_CHECK_MS = 2_000L

    fun inCall(audioMode: Int): Boolean = audioMode == AudioManager.MODE_IN_CALL || audioMode == AudioManager.MODE_IN_COMMUNICATION

    /** What the service vibrates: nothing, the alarm waveform, or the short stand-in during a call. */
    enum class Haptics { NONE, ALARM, CALL }

    /** Where the sound the rings asked for stands: the first focus attempts still run, it plays, or nothing plays. */
    enum class Sound { STARTING, PLAYING, SILENT }

    /**
     * A ring that wants vibration vibrates as before. Sound only has no vibration of its own, so while its sound cannot be
     * heard vibration stands in (ringmode review M1, orchestrator decision 2026-10-24): in a call (no playback into it, the
     * short pattern), at alarm volume 0, or when nothing plays after the focus retries (AUDIO_FAILED included). Once the
     * sound is heard it stops. While the first focus attempts run (≤ 3 s, [Sound.STARTING]) nothing stands in yet.
     */
    fun haptics(wantsVibration: Boolean, soundOnly: Boolean, audioMode: Int, alarmVolume: Int, sound: Sound): Haptics = when {
        wantsVibration -> Haptics.ALARM
        !soundOnly -> Haptics.NONE
        inCall(audioMode) -> Haptics.CALL
        alarmVolume <= 0 || sound == Sound.SILENT -> Haptics.ALARM
        else -> Haptics.NONE
    }

    /**
     * The ringing screen came to the front (A5): sound that went on without focus (Android 15+ refuses it to a background
     * FGS) asks again now that the app is visible. Not during a call, not while the first attempts still run, not twice.
     */
    fun askAgainWhenVisible(playing: Boolean, holdsFocus: Boolean, audioMode: Int): Boolean = playing && !holdsFocus && !inCall(audioMode)

    /** [focusGranted] = null when focus was not requested yet in this step (only the call state is known). */
    fun next(audioMode: Int, focusGranted: Boolean?, attempt: Int): Step = when {
        inCall(audioMode) -> Step.WAIT_FOR_CALL_END
        focusGranted == true -> Step.PLAY
        attempt < FOCUS_ATTEMPTS -> Step.RETRY_FOCUS
        else -> Step.PLAY_WITHOUT_FOCUS
    }
}
