package app.larmu.engine

import android.os.SystemClock

/**
 * Whether the ringing screen is in front (DI-01, S24+ 2026-12-02): while it is, the ringing notification goes on the quiet
 * channel ([RingingNotifications.CHANNEL_RINGING_SHOWN]) so no heads-up covers the screen; once it is not, the notification
 * heads-up again (or the screen goes full-screen from the lock screen) as before.
 *
 * [AlarmActivity] is shown from its start to its stop. [opening] covers the moment before that when the app itself, in front,
 * opens the screen ([RingingEntry]): a ring that starts while the app is open is posted quiet from the first post, so no
 * heads-up flashes up and down. Should the screen not come within [OPENING_MS], the service goes back to the loud channel.
 */
object RingScreenPresence {
    const val OPENING_MS = 3_000L

    @Volatile private var started = false
    @Volatile private var openingUntil = 0L

    /** The app's own screen is starting the ringing screen now. */
    fun opening(nowMs: Long = SystemClock.elapsedRealtime()) { openingUntil = nowMs + OPENING_MS }

    fun started() { started = true; openingUntil = 0L }

    fun stopped() { started = false; openingUntil = 0L }

    /**
     * [shown] and how long the screen is still awaited ([opening]; 0 when it is in front already or not awaited), judged at
     * one instant from one read of each field (review 2026-12-02: two reads of the clock could say shown with nothing awaited
     * at the boundary, leaving the notification quiet for good). Shown only by [opening] always means awaited.
     */
    class State(val shown: Boolean, val awaitingMs: Long)

    fun at(nowMs: Long = SystemClock.elapsedRealtime()): State {
        if (started) return State(shown = true, awaitingMs = 0)
        val left = openingUntil - nowMs
        return if (left > 0) State(shown = true, awaitingMs = left) else State(shown = false, awaitingMs = 0)
    }

    fun shown(nowMs: Long = SystemClock.elapsedRealtime()): Boolean = at(nowMs).shown

    fun awaitingMs(nowMs: Long = SystemClock.elapsedRealtime()): Long = at(nowMs).awaitingMs

    internal fun resetForTest() = stopped()
}
