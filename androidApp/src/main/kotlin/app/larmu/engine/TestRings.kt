package app.larmu.engine

import android.content.Context

/**
 * Alarms the app made for the 1-minute test ring (FR-002): they ring through the real engine path, but they are not the
 * user's alarms, so the alarm list leaves them out. Credential-encrypted app storage (the app's screens run after
 * unlock); written on the engine thread right after the alarm is created.
 */
object TestRings {
    private const val FILE = "larmu.test_rings"
    private const val IDS = "ids"

    fun ids(context: Context): Set<String> = prefs(context).getStringSet(IDS, emptySet()).orEmpty().toSet()

    fun add(context: Context, alarmId: String) {
        prefs(context).edit().putStringSet(IDS, ids(context) + alarmId).apply()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
