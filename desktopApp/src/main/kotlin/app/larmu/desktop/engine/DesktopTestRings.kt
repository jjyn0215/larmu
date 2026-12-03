package app.larmu.desktop.engine

import app.larmu.desktop.PrefsFile
import app.larmu.engine.EngineCore
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

/**
 * The 1-minute test rings (FR-002) on the desktop, as Android's `TestRings` keeps them: which alarms are tests (left out of the
 * alarm list) and the answer to 들렸나요. Kept in the app's own file beside the ledger.
 */
class DesktopTestRings(private val prefs: PrefsFile) {
    enum class Result { HEARD, NOT_HEARD, NO_ANSWER, NOT_RUNG, SUPERSEDED }

    data class Answer(val result: Result, val at: Instant?)

    fun ids(): Set<String> = prefs.keys(ID).map { it.removePrefix(ID) }.toSet()

    /** Before the alarm exists: the mark is on disk first. */
    fun add(alarmId: String) = prefs.edit { it[ID + alarmId] = "1" }

    fun result(alarmId: String): Result? = prefs.get(RESULT + alarmId)?.let { runCatching { Result.valueOf(it) }.getOrNull() }

    fun unanswered(): Set<String> = ids().filter { result(it) == null }.toSet()

    fun record(alarmId: String, result: Result, at: Instant = Clock.System.now()) {
        if (alarmId in ids()) prefs.edit { it[RESULT + alarmId] = result.name; it[AT + alarmId] = at.toEpochMilliseconds().toString() }
    }

    fun answers(): Map<String, Answer> = ids().mapNotNull { id ->
        result(id)?.let { r -> id to Answer(r, prefs.get(AT + id)?.toLongOrNull()?.let(Instant::fromEpochMilliseconds)) }
    }.toMap()

    /** On the engine thread at start: an answered test whose alarm was not deleted yet goes now. */
    fun deleteAnswered(core: EngineCore): Int = answers().keys.count { core.deleteLocalAlarm(it) }

    fun clear() = prefs.edit { e -> prefs.keys().filter { it.startsWith(ID) || it.startsWith(RESULT) || it.startsWith(AT) }.forEach { e[it] = null } }

    private companion object {
        const val ID = "test.id."
        const val RESULT = "test.result."
        const val AT = "test.at."
    }
}
