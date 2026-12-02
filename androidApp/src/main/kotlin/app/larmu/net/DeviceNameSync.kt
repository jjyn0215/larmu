package app.larmu.net

import android.content.Context
import app.larmu.client.ApiResult
import app.larmu.client.newIdempotencyKey
import app.larmu.shared.protocol.DeviceUpdate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * This phone's name on the account's device lists follows the phone's own name ([DeviceIdentity.name], 2026-12-02 devices
 * cleanup): a sign-in sends it, and with every sync the row is renamed when it still has a name the phone gave itself — none,
 * the model code earlier versions sent ("SM-S926N"), or the last one sent from here. A name the person chose elsewhere (renamed
 * on the web) stays. Once per account, device and name: the list is read only when the name or the account changed.
 */
class DeviceNameSync(context: Context, private val network: AndroidNetwork.Graph) {
    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val running = Mutex()

    /** True when the server has this phone's name now or keeps one the person chose. */
    suspend fun sync(): Boolean = running.withLock {
        val s = network.store.session.value ?: return false
        val name = DeviceIdentity.name(context) ?: return false
        val mark = "${s.userId}:${s.deviceId}:$name"
        if (prefs.getString(DONE, null) == mark) return true
        val list = (network.api.devices { l -> l.devices.forEach { network.ledger.serverReceive(s.userId, it.deviceId, it.alarmEnabled) } } as? ApiResult.Ok)?.value
            ?: return false
        if (network.store.session.value?.userId != s.userId) return false
        val mine = list.devices.firstOrNull { it.current && it.deviceId == s.deviceId } ?: return false
        // The name is this phone's own when the server already has it or takes it now; a name chosen elsewhere is left, and is
        // never recorded as one sent from here.
        val own = when {
            mine.displayName == name -> true
            automatic(mine.displayName) -> {
                val r = network.api.updateDevice(mine.deviceId, DeviceUpdate(displayName = name), newIdempotencyKey()) { d ->
                    network.ledger.serverReceive(s.userId, d.deviceId, d.alarmEnabled)
                }
                if (r !is ApiResult.Ok) return false
                true
            }
            else -> false
        }
        prefs.edit().apply { if (own) putString(AUTO, name) }.putString(DONE, mark).commit()
        true
    }

    /** A name this phone gave itself: none yet, the model code (earlier versions' name), or the last one sent from here. */
    private fun automatic(stored: String?): Boolean = stored == null || stored == DeviceIdentity.modelName() || stored == prefs.getString(AUTO, null)

    private companion object {
        const val FILE = "larmu.devicename"
        const val AUTO = "auto"
        const val DONE = "done"
    }
}
