package app.larmu.ui.platform

import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.Instant

/**
 * 기기 (A8, design `devices`, FR-004): my devices as the server has them (`GET /devices`) — signed out, this installation
 * only. Alarm devices count against the plan's [DeviceOverview.limit] (`alarmDeviceLimit`, free 3); an account already over
 * it keeps them (no automatic removal) and only new activations are refused (422 DEVICE_LIMIT_EXCEEDED). A browser is never
 * an alarm device; its 이 브라우저에서 울리기 can be turned off from here (`PUT /devices/{id}/ringer`).
 */
interface DevicesPort {
    /** Null while the first read runs. */
    val devices: StateFlow<DeviceOverview?>
    fun refresh()

    /** On: a server write within the plan (online only). Off: at once here, sent like a revoke (queued offline). */
    suspend fun setReceiving(deviceId: String, on: Boolean): DeviceWrite

    /** A browser's 이 브라우저에서 울리기, off from this app (online). */
    suspend fun ringerOff(deviceId: String): DeviceWrite

    /**
     * Another device of the account taken off the list (`DELETE /devices/{id}`, online): signed out there, not receiving, no
     * longer counted. This device itself is never removed here — it signs out instead.
     */
    suspend fun remove(deviceId: String): DeviceWrite
}

data class DeviceOverview(
    val signedIn: Boolean,
    /** This device first, then the others; browsers last. */
    val devices: List<DeviceRow>,
    /** Alarm devices receiving now (may exceed [limit] for an account that had them before). */
    val active: Int,
    val limit: Int,
    val freePlan: Boolean = true,
    val webRingerLimit: Int? = null,
    val webSessionLimit: Int? = null,
)

/** [DESKTOP]: the PC app (M10), an alarm device like a phone. */
enum class DeviceKind { PHONE, TABLET, DESKTOP, WEB }

/**
 * One device. [offPending]: turned off here, the server not told yet. [pendingAlarms]/[failedAlarms]: alarms not applied
 * there yet / that it could not schedule (G1). [addedAt]: when the account first had it (tells same-named phones apart).
 * [tag]: a short platform note on the row (a debug build's own rows in a debug build), none for the person using a release.
 */
data class DeviceRow(
    val id: String,
    val name: String,
    val kind: DeviceKind,
    val os: String? = null,
    val lastSeen: Instant? = null,
    val current: Boolean = false,
    val receiving: Boolean = false,
    val ringer: Boolean = false,
    val offPending: Boolean = false,
    val pendingAlarms: Int = 0,
    val failedAlarms: Int = 0,
    val addedAt: Instant? = null,
    val tag: String? = null,
)

sealed interface DeviceWrite {
    data object Done : DeviceWrite
    /** Off offline: this device stops at once / another one keeps ringing until the server hears of it. */
    data object Queued : DeviceWrite
    /** 422 DEVICE_LIMIT_EXCEEDED: another device must be turned off first (never chosen for the user). */
    data object LimitReached : DeviceWrite
    data object NeedsConnection : DeviceWrite
    data object Failed : DeviceWrite
}
