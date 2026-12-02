package app.larmu.net

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import app.larmu.BuildConfig
import app.larmu.client.ApiResult
import app.larmu.client.newIdempotencyKey
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.DeviceList
import app.larmu.shared.protocol.DeviceUpdate
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.storage.RevocationKind
import app.larmu.ui.platform.DeviceKind
import app.larmu.ui.platform.DeviceOverview
import app.larmu.ui.platform.DeviceRow
import app.larmu.ui.platform.DeviceWrite
import app.larmu.ui.platform.DevicesPort
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 기기 on Android (I1, FR-004). Signed out: this installation only. Signed in: `GET /devices` (the client's fenced read, its
 * receiving stored in the account's ledger under the fence) — the plan's `alarmDeviceLimit`, alarm devices first with this one
 * at the top, browsers last. Turning one on is `PATCH /devices/{id}` within the limit (online; 422 says turn one off). Turning
 * one off is a revocation (FR-025, design/final 철회 outbox): off here at once, queued in the ledger (`DEVICE_RECEIVE_OFF`), sent
 * first and ended only with its answer — offline it waits ([DeviceWrite.Queued]) and the row says so. A browser's 이 브라우저에서
 * 울리기 goes off with `PUT /devices/{id}/ringer` (online). Another device can be removed (`DELETE /devices/{id}`, online). What
 * the engine rings for the account follows with the sync (I3).
 */
class AndroidDevicesPort(context: Context, private val network: AndroidNetwork.Graph) : DevicesPort {
    private val thisDevice = thisDevice(context.applicationContext)
    private val state = MutableStateFlow<DeviceOverview?>(local())
    override val devices: StateFlow<DeviceOverview?> = state.asStateFlow()
    /** The last server list, kept to show a queued off at once; dropped with the account. */
    @Volatile private var last: Pair<String, DeviceList>? = null

    init {
        // Another account (or none) is another set of devices: nothing of the last one is kept (I1 review 5).
        network.scope.launch {
            network.store.session.distinctUntilChangedBy { it?.userId }.collect { s ->
                last = null
                state.value = if (s == null) local() else null
                if (s != null) refresh()
            }
        }
    }

    private fun local() = DeviceOverview(false, listOf(thisDevice), 1, 3)

    override fun refresh() {
        val s = network.store.session.value ?: run { state.value = local(); return }
        network.scope.launch {
            val read = network.api.devices { list -> list.devices.forEach { network.ledger.serverReceive(s.userId, it.deviceId, it.alarmEnabled) } }
            (read as? ApiResult.Ok)?.value?.let { list -> if (network.store.session.value?.userId == s.userId) show(s.userId, list) }
        }
    }

    /** The server's list with what waits here: a queued off shows as off (offPending), and is not counted as receiving. */
    private fun show(userId: String, list: DeviceList) {
        last = userId to list
        val pending = list.devices.filter { network.ledger.offPending(userId, RevocationKind.DEVICE_RECEIVE_OFF, it.deviceId) }.map { it.deviceId }.toSet()
        val rows = list.devices.sortedWith(compareBy<DeviceDto>({ !it.current }, { it.platform == Platform.WEB })).map { it.row(it.deviceId in pending) }
        val active = list.activeAlarmDevices - list.devices.count { it.deviceId in pending && it.alarmEnabled }
        state.value = DeviceOverview(true, rows, active, list.alarmDeviceLimit,
            freePlan = list.alarmDeviceLimit == FREE_DEVICES && list.webRingerLimit == FREE_RINGERS && list.webSessionLimit == FREE_WEB_SESSIONS,
            webRingerLimit = list.webRingerLimit, webSessionLimit = list.webSessionLimit)
    }

    /** Off the main thread: the ledger is the engine thread's. */
    override suspend fun setReceiving(deviceId: String, on: Boolean): DeviceWrite = withContext(Dispatchers.IO) { receiving(deviceId, on) }

    private suspend fun receiving(deviceId: String, on: Boolean): DeviceWrite {
        val s = network.store.session.value ?: return DeviceWrite.Failed
        if (!on) {
            val body = ProtocolJson.strict.encodeToString(DeviceUpdate.serializer(), DeviceUpdate(alarmEnabled = false))
            if (!network.ledger.queueOff(s.userId, RevocationKind.DEVICE_RECEIVE_OFF, deviceId, body, newIdempotencyKey())) return DeviceWrite.Failed
            last?.takeIf { it.first == s.userId }?.let { show(s.userId, it.second) }
            network.flush()
            refresh()
            return if (network.ledger.offPending(s.userId, RevocationKind.DEVICE_RECEIVE_OFF, deviceId)) DeviceWrite.Queued else DeviceWrite.Done
        }
        // On: a queued off of this device goes first; while it cannot, turning on waits for the connection too.
        network.flush()
        if (network.ledger.offPending(s.userId, RevocationKind.DEVICE_RECEIVE_OFF, deviceId)) return DeviceWrite.NeedsConnection
        val r = network.api.updateDevice(deviceId, DeviceUpdate(alarmEnabled = true), newIdempotencyKey()) { d -> network.ledger.serverReceive(s.userId, d.deviceId, d.alarmEnabled) }
        return when (r) {
            is ApiResult.Ok -> DeviceWrite.Done.also { refresh() }
            is ApiResult.Failure -> when {
                r.code == "DEVICE_LIMIT_EXCEEDED" -> DeviceWrite.LimitReached
                r.status == null -> DeviceWrite.NeedsConnection
                else -> DeviceWrite.Failed.also { refresh() }
            }
        }
    }

    /**
     * `DELETE /devices/{id}` (online): that device is signed out (its app is told, SESSION_REVOKED DEVICE_REMOVED) and leaves the
     * list and the plan's count. Never this device: it signs out from 설정. Already gone (404) reads as done after a refresh.
     */
    override suspend fun remove(deviceId: String): DeviceWrite = withContext(Dispatchers.IO) {
        val s = network.store.session.value ?: return@withContext DeviceWrite.Failed
        if (deviceId == s.deviceId) return@withContext DeviceWrite.Failed
        when (val r = network.api.deleteDevice(deviceId, newIdempotencyKey())) {
            is ApiResult.Ok -> DeviceWrite.Done.also { refresh() }
            is ApiResult.Failure -> when {
                r.status == 404 -> DeviceWrite.Done.also { refresh() }
                r.status == null -> DeviceWrite.NeedsConnection
                else -> DeviceWrite.Failed.also { refresh() }
            }
        }
    }

    override suspend fun ringerOff(deviceId: String): DeviceWrite = withContext(Dispatchers.IO) {
        if (network.store.session.value == null) return@withContext DeviceWrite.Failed
        when (val r = network.api.setRinger(deviceId, enabled = false, key = newIdempotencyKey())) {
            is ApiResult.Ok -> DeviceWrite.Done.also { refresh() }
            is ApiResult.Failure -> if (r.status == null) DeviceWrite.NeedsConnection else DeviceWrite.Failed.also { refresh() }
        }
    }

    private fun DeviceDto.row(offPending: Boolean) = DeviceRow(
        id = deviceId,
        name = displayName ?: if (current) thisDevice.name else platform.name.lowercase().replaceFirstChar { it.uppercase() },
        kind = when { platform == Platform.WEB -> DeviceKind.WEB; platform == Platform.DESKTOP -> DeviceKind.DESKTOP; current -> thisDevice.kind; else -> DeviceKind.PHONE },
        os = osVersion,
        lastSeen = lastSeenAt,
        current = current,
        receiving = alarmEnabled && !offPending,
        ringer = ringerEnabled == true,
        offPending = offPending,
        pendingAlarms = pendingAlarms ?: 0,
        failedAlarms = failedAlarms ?: 0,
        addedAt = createdAt,
        // A debug build marks the rows of debug builds (the same phone often has both); a release shows nothing of it.
        tag = if (BuildConfig.DEBUG && appVersion?.endsWith(DEBUG_VERSION_SUFFIX) == true) "debug" else null,
    )

    companion object {
        /** The free plan's values (`PlanTable`, PRD 개정 8) — the web reads the plan the same way (W7/W8). */
        const val FREE_DEVICES = 3
        const val FREE_RINGERS = 1
        const val FREE_WEB_SESSIONS = 1
        /** `versionNameSuffix` of the debug build type: its rows' `appVersion` ends with it. */
        const val DEBUG_VERSION_SUFFIX = "-debug"

        fun thisDevice(context: Context): DeviceRow {
            val c = context.resources.configuration
            val tablet = c.smallestScreenWidthDp >= 600 || c.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK >= Configuration.SCREENLAYOUT_SIZE_LARGE
            return DeviceRow("this", DeviceIdentity.name(context) ?: Build.MODEL, if (tablet) DeviceKind.TABLET else DeviceKind.PHONE, "Android ${Build.VERSION.RELEASE}",
                current = true, receiving = true)
        }
    }
}
