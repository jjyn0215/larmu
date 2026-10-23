package app.larmu.engine

import android.content.Context

/**
 * Alarms the app made for the 1-minute test ring (FR-002) and what came of them. They ring through the real engine
 * path, but they are not the user's alarms, so the alarm list leaves them out. The answer to 들렸나요 is kept per test
 * (history, A7): only [Result.HEARD] counts as a successful test. Credential-encrypted app storage (the app's screens
 * run after unlock); written on the engine thread or the main thread, SharedPreferences serializes them.
 */
object TestRings {
    enum class Result {
        /** 네, 들렸어요. */
        HEARD,

        /** 아니요, 안 들렸어요. */
        NOT_HEARD,

        /** No answer: it rang out unanswered, or 들렸나요 was closed. */
        NO_ANSWER,

        /** It never got to ring (cancelled or expired before ringing). */
        NOT_RUNG,

        /** A later test ended first; only the latest one is asked about. */
        SUPERSEDED,
    }

    private const val FILE = "larmu.test_rings"
    private const val IDS = "ids"
    private const val RESULT = "result."

    fun ids(context: Context): Set<String> = prefs(context).getStringSet(IDS, emptySet()).orEmpty().toSet()

    fun add(context: Context, alarmId: String) {
        prefs(context).edit().putStringSet(IDS, ids(context) + alarmId).apply()
    }

    fun result(context: Context, alarmId: String): Result? =
        prefs(context).getString(RESULT + alarmId, null)?.let { runCatching { Result.valueOf(it) }.getOrNull() }

    /** Tests without a result yet. */
    fun unanswered(context: Context): Set<String> = ids(context).filter { result(context, it) == null }.toSet()

    fun record(context: Context, alarmId: String, result: Result) {
        if (alarmId in ids(context)) prefs(context).edit().putString(RESULT + alarmId, result.name).apply()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
