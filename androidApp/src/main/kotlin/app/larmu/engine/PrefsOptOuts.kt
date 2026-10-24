package app.larmu.engine

import android.content.Context

/**
 * [LocalOptOuts] in credential-encrypted app storage, per owner namespace (the engine reads it only with the CE ledger
 * open). Writes are synchronous. Moves into the ledger with a participation outbox once shared/storage can carry it (I3).
 */
class PrefsOptOuts(context: Context) : LocalOptOuts {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun ids(ns: String): Set<String> = prefs.getStringSet(ns, emptySet()).orEmpty().toSet()

    override fun contains(ns: String, alarmId: String) = alarmId in ids(ns)

    override fun add(ns: String, alarmId: String) {
        prefs.edit().putStringSet(ns, ids(ns) + alarmId).commit()
    }

    override fun remove(ns: String, alarmId: String) {
        val left = ids(ns) - alarmId
        prefs.edit().apply { if (left.isEmpty()) remove(ns) else putStringSet(ns, left) }.commit()
    }

    override fun count(ns: String) = ids(ns).size

    private companion object {
        const val FILE = "larmu.opt_outs"
    }
}
