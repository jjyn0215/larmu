package app.larmu.engine

import android.content.Context

/**
 * Alarms the app made for the 1-minute test ring (FR-002) and what came of them. They ring through the real engine
 * path, but they are not the user's alarms, so the alarm list leaves them out. The answer to 들렸나요 is kept per test
 * (history, A7): only [Result.HEARD] counts as a successful test; once there is a result the test alarm itself is deleted
 * (tombstone) and only this record stays. Credential-encrypted app storage (the app's screens run after unlock); writes
 * are synchronous. The mark lives here, not in the ledger, until the ledger can carry it (frozen shared/storage, I1).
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
    private const val AT = "at."

    /** A test's result and when it was recorded (null for results kept before A7). */
    data class Answer(val result: Result, val at: kotlinx.datetime.Instant?)

    fun ids(context: Context): Set<String> = prefs(context).getStringSet(IDS, emptySet()).orEmpty().toSet()

    /** Synchronous (commit), before the alarm exists: the mark must be on disk first (A2 review L1). */
    fun add(context: Context, alarmId: String) {
        prefs(context).edit().putStringSet(IDS, ids(context) + alarmId).commit()
    }

    fun result(context: Context, alarmId: String): Result? =
        prefs(context).getString(RESULT + alarmId, null)?.let { runCatching { Result.valueOf(it) }.getOrNull() }

    /** Tests without a result yet. */
    fun unanswered(context: Context): Set<String> = ids(context).filter { result(context, it) == null }.toSet()

    fun record(context: Context, alarmId: String, result: Result, at: kotlinx.datetime.Instant = kotlinx.datetime.Clock.System.now()) {
        if (alarmId in ids(context)) prefs(context).edit().putString(RESULT + alarmId, result.name).putLong(AT + alarmId, at.toEpochMilliseconds()).commit()
    }

    /** Every test with a result (history, A7). */
    fun answers(context: Context): Map<String, Answer> = ids(context).mapNotNull { id ->
        result(context, id)?.let { r -> id to Answer(r, prefs(context).getLong(AT + id, -1L).takeIf { it >= 0 }?.let(kotlinx.datetime.Instant::fromEpochMilliseconds)) }
    }.toMap()

    /**
     * On the engine thread, at each start of the app's screens (A2 re-check L-b): a test whose answer was recorded but whose
     * alarm was not deleted yet (the process died in between) is deleted now. Its answer stays. Returns how many went.
     */
    fun deleteAnswered(context: Context, core: EngineCore): Int = answers(context).keys.count { core.deleteLocalAlarm(it) }

    /** 이 기기 데이터 삭제 (A8): the tests and their answers go with this device's history. */
    fun clear(context: Context) {
        prefs(context).edit().clear().commit()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
