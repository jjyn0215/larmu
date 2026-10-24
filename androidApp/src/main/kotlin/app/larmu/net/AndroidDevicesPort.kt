package app.larmu.net

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import app.larmu.client.ApiResult
import app.larmu.client.newIdempotencyKey
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.DeviceUpdate
import app.larmu.shared.protocol.Platform
import app.larmu.ui.platform.DeviceKind
import app.larmu.ui.platform.DeviceOverview
import app.larmu.ui.platform.DeviceRow
import app.larmu.ui.platform.DeviceWrite
import app.larmu.ui.platform.DevicesPort
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 기기 on Android (I1, FR-004). Signed out: this installation only. Signed in: `GET /devices` (the client's fenced read) — the
 * plan's `alarmDeviceLimit`, alarm devices first with this one at the top, browsers last. Turning one on is `PATCH /devices/{id}`
 * within the limit (422 says turn one off); turning one off offline waits for I3's revocation outbox, so for now it needs a
 * connection. A browser's 이 브라우저에서 울리기 goes off with `PUT /devices/{id}/ringer`. The answers are for display: what this
 * device stores of its receiving comes with I3's sync (the client fence keeps the order).
 */
class AndroidDevicesPort(context: Context, private val network: AndroidNetwork.Graph) : DevicesPort {
    private val thisDevice = thisDevice(context.applicationContext)
    private val state = MutableStateFlow<DeviceOverview?>(local())
    override val devices: StateFlow<DeviceOverview?> = state.asStateFlow()

    init {
        network.scope.launch { network.store.session.collect { s -> if (s == null) state.value = local() else refresh() } }
    }

    private fun local() = DeviceOverview(false, listOf(thisDevice), 1, 3)

    override fun refresh() {
        if (network.store.session.value == null) { state.value = local(); return }
        network.scope.launch {
            (network.api.devices {} as? ApiResult.Ok)?.value?.let { list ->
                val rows = list.devices.sortedWith(compareBy<DeviceDto>({ !it.current }, { it.platform == Platform.WEB })).map { it.row() }
                state.value = DeviceOverview(true, rows, list.activeAlarmDevices, list.alarmDeviceLimit, freePlan = true,
                    webRingerLimit = list.webRingerLimit, webSessionLimit = list.webSessionLimit)
            }
        }
    }

    override suspend fun setReceiving(deviceId: String, on: Boolean): DeviceWrite {
        if (network.store.session.value == null) return DeviceWrite.Failed
        return when (val r = network.api.updateDevice(deviceId, DeviceUpdate(alarmEnabled = on), newIdempotencyKey())) {
            is ApiResult.Ok -> DeviceWrite.Done.also { refresh() }
            is ApiResult.Failure -> when {
                r.code == "DEVICE_LIMIT_EXCEEDED" -> DeviceWrite.LimitReached
                r.status == null -> DeviceWrite.NeedsConnection
                else -> DeviceWrite.Failed.also { refresh() }
            }
        }
    }

    override suspend fun ringerOff(deviceId: String): DeviceWrite {
        if (network.store.session.value == null) return DeviceWrite.Failed
        return when (val r = network.api.setRinger(deviceId, enabled = false, key = newIdempotencyKey())) {
            is ApiResult.Ok -> DeviceWrite.Done.also { refresh() }
            is ApiResult.Failure -> if (r.status == null) DeviceWrite.NeedsConnection else DeviceWrite.Failed.also { refresh() }
        }
    }

    private fun DeviceDto.row() = DeviceRow(
        id = deviceId,
        name = displayName ?: if (current) thisDevice.name else platform.name.lowercase().replaceFirstChar { it.uppercase() },
        kind = when { platform == Platform.WEB -> DeviceKind.WEB; current -> thisDevice.kind; else -> DeviceKind.PHONE },
        os = osVersion,
        lastSeen = lastSeenAt,
        current = current,
        receiving = alarmEnabled,
        ringer = ringerEnabled == true,
        pendingAlarms = pendingAlarms ?: 0,
        failedAlarms = failedAlarms ?: 0,
    )

    companion object {
        fun thisDevice(context: Context): DeviceRow {
            val c = context.resources.configuration
            val tablet = c.smallestScreenWidthDp >= 600 || c.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK >= Configuration.SCREENLAYOUT_SIZE_LARGE
            return DeviceRow("this", Build.MODEL, if (tablet) DeviceKind.TABLET else DeviceKind.PHONE, "Android ${Build.VERSION.RELEASE}", current = true, receiving = true)
        }
    }
}
