package app.larmu.core.alarm

import android.os.SystemClock
import android.util.Log
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The alarm core's event log: one JSON line per event in Logcat (tag `LarmuEngine`), with wall and elapsed time, so a device
 * run can be read back (`adb logcat -s LarmuEngine`). Field values are IDs, times and codes only: no titles.
 */
interface EngineLog {
    fun event(name: String, vararg fields: Pair<String, Any?>)
}

@Singleton
class LogcatEngineLog @Inject constructor() : EngineLog {
    override fun event(name: String, vararg fields: Pair<String, Any?>) {
        Log.i(TAG, line(name, System.currentTimeMillis(), SystemClock.elapsedRealtime(), fields.toList()))
    }

    companion object {
        const val TAG = "LarmuEngine"

        fun line(name: String, wallMs: Long, elapsedMs: Long, fields: List<Pair<String, Any?>>): String = buildString {
            append("{\"event\":").append(quote(name)).append(",\"wallMs\":").append(wallMs).append(",\"elapsedMs\":").append(elapsedMs)
            fields.forEach { (key, value) ->
                append(',').append(quote(key)).append(':')
                when (value) {
                    null -> append("null")
                    is Int, is Long, is Boolean -> append(value.toString())
                    else -> append(quote(value.toString()))
                }
            }
            append('}')
        }

        private fun quote(text: String): String = buildString {
            append('"')
            text.forEach { c ->
                when {
                    c == '"' -> append("\\\"")
                    c == '\\' -> append("\\\\")
                    c < ' ' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
                    else -> append(c)
                }
            }
            append('"')
        }
    }
}
