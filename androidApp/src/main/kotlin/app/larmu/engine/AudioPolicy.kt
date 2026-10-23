package app.larmu.engine

import android.media.AudioManager

/**
 * Audio start policy of the ringing service (PRD 6.3.4 포커스 재시도, review item 6). Vibration is independent and always
 * runs. During a phone/VoIP call the alarm never plays without focus into the call: it waits (vibration only) and starts
 * once the call ended. Otherwise focus is retried briefly and after the retry window (~3 s) the alarm plays without focus
 * rather than going silent (recorded as AUDIO_FOCUS_DENIED). Android 15+ denies focus to a background FGS of an app with
 * targetSdk >= 35 (AOSP HardeningEnforcer; P2 emulator run f50cab0, the targetSdk 35 control too), so the retries do not
 * help there: A5 asks for focus again once the ringing screen is visible (user decision 2026-10-23).
 */
object AudioPolicy {
    enum class Step { WAIT_FOR_CALL_END, PLAY, RETRY_FOCUS, PLAY_WITHOUT_FOCUS }

    const val FOCUS_ATTEMPTS = 30
    const val FOCUS_RETRY_MS = 100L
    const val CALL_CHECK_MS = 2_000L

    fun inCall(audioMode: Int): Boolean = audioMode == AudioManager.MODE_IN_CALL || audioMode == AudioManager.MODE_IN_COMMUNICATION

    /** [focusGranted] = null when focus was not requested yet in this step (only the call state is known). */
    fun next(audioMode: Int, focusGranted: Boolean?, attempt: Int): Step = when {
        inCall(audioMode) -> Step.WAIT_FOR_CALL_END
        focusGranted == true -> Step.PLAY
        attempt < FOCUS_ATTEMPTS -> Step.RETRY_FOCUS
        else -> Step.PLAY_WITHOUT_FOCUS
    }
}
