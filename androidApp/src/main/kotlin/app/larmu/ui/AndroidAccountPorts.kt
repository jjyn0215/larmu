package app.larmu.ui

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineHost
import app.larmu.engine.TestRings
import app.larmu.storage.RevocationKind
import app.larmu.ui.platform.AccountDataSummary
import app.larmu.ui.platform.DeviceKind
import app.larmu.ui.platform.DeviceOverview
import app.larmu.ui.platform.DeviceRow
import app.larmu.ui.platform.DeviceWrite
import app.larmu.ui.platform.DevicesPort
import app.larmu.ui.platform.ExportResult
import app.larmu.ui.platform.FileSavePort
import app.larmu.ui.platform.HistorySource
import app.larmu.ui.platform.LocalSummary
import app.larmu.ui.platform.LogoutCheck
import app.larmu.ui.platform.PendingPort
import app.larmu.ui.platform.RevocationIssue
import app.larmu.ui.platform.RightsPort
import app.larmu.ui.platform.RightsResult
import app.larmu.ui.settings.localExportJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.datetime.Clock
import kotlin.coroutines.resume

/**
 * 기기 before sign-in (A8, design `devices` signed out): this installation only (`dev.localOnly`); the account's device list,
 * the receive switches and turning a browser's ringer off come with the session (I1, `LarmuApi.devices`·`updateDevice`·
 * `setRinger`).
 */
class SignedOutDevices(context: Context) : DevicesPort {
    private val state = MutableStateFlow<DeviceOverview?>(DeviceOverview(false, listOf(thisDevice(context.applicationContext)), 1, 3))
    override val devices: StateFlow<DeviceOverview?> = state.asStateFlow()
    override fun refresh() = Unit
    override suspend fun setReceiving(deviceId: String, on: Boolean) = DeviceWrite.Failed
    override suspend fun ringerOff(deviceId: String) = DeviceWrite.Failed

    private companion object {
        fun thisDevice(context: Context): DeviceRow {
            val tablet = context.resources.configuration.smallestScreenWidthDp >= 600 ||
                context.resources.configuration.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK >= Configuration.SCREENLAYOUT_SIZE_LARGE
            return DeviceRow("this", Build.MODEL, if (tablet) DeviceKind.TABLET else DeviceKind.PHONE, "Android ${Build.VERSION.RELEASE}", current = true, receiving = true)
        }
    }
}

/**
 * 내 데이터 on Android (A8). Before sign-in: this device's counts, its data as JSON saved where the user chooses (SAF, no
 * server) and 이 기기 데이터 삭제 on the engine thread (tests and their answers too). The server parts (`/account/…`, re-auth)
 * are I1's: they answer [RightsResult.SignedOut].
 */
class AndroidRightsPort(context: Context, private val files: FileSavePort, private val history: AndroidHistoryPort) : RightsPort {
    private val context = context.applicationContext

    override suspend fun localSummary(): LocalSummary = onEngine { core ->
        val alarms = core.alarmSummaries(TestRings.ids(context)).orEmpty().count { it.definition.groupId == null }
        LocalSummary(alarms, history.read(core).orEmpty().count { it.source == HistorySource.DEVICE })
    } ?: LocalSummary(0, 0)

    override suspend fun accountSummary(): AccountDataSummary? = null

    override suspend fun exportLocal(): Boolean {
        val json = onEngine { core ->
            val alarms = core.alarmSummaries(TestRings.ids(context)).orEmpty().filter { it.definition.groupId == null }.map { it.toItem() }
            localExportJson(Clock.System.now(), AndroidPrefs.read(context), alarms, history.read(core).orEmpty())
        } ?: return false
        return files.save("larmu-this-device.json", "application/json", json.encodeToByteArray())
    }

    override suspend fun reauthenticate() = RightsResult.SignedOut
    override suspend fun export() = ExportResult.Not(RightsResult.SignedOut)
    override suspend fun exportAgain() = ExportResult.Not(RightsResult.SignedOut)

    override suspend fun deleteLocal(): Boolean = onEngine { core ->
        core.deleteLocalData().also { if (it) { TestRings.clear(context); AndroidAlarmsPort.get(context).publish(core) } }
    } ?: false

    override suspend fun requestDeletion(successors: Map<String, String>) = RightsResult.SignedOut

    private suspend fun <T> onEngine(block: (EngineCore) -> T): T? = suspendCancellableCoroutine { cont ->
        EngineHost.get(context).submit(onError = { cont.resume(null) }) { core -> cont.resume(block(core)) }
    }
}

/** The outbox's failed revocations and what a logout would leave, read on the engine thread (A8). */
class AndroidPendingPort(context: Context) : PendingPort {
    private val context = context.applicationContext
    private val state = MutableStateFlow<List<RevocationIssue>>(emptyList())
    override val revocations: StateFlow<List<RevocationIssue>> = state.asStateFlow()

    override fun refresh() = EngineHost.get(context).submit { core ->
        core.revocationErrors()?.let { list ->
            state.value = list.map { e ->
                RevocationIssue(when (e.kind) {
                    RevocationKind.CONSENT_REVOKE -> RevocationIssue.Kind.CONSENT
                    RevocationKind.DEVICE_RECEIVE_OFF -> RevocationIssue.Kind.RECEIVE
                    RevocationKind.SHARE_OFF -> RevocationIssue.Kind.SHARING
                }, e.aggregateId, e.attempts, e.status, e.refusedStatus)
            }
        }
    }

    override suspend fun logoutCheck(): LogoutCheck = suspendCancellableCoroutine { cont ->
        EngineHost.get(context).submit(onError = { cont.resume(LogoutCheck(0, 0)) }) { core ->
            cont.resume(core.logoutWarning()?.let { LogoutCheck(it.drafts, it.revocations) } ?: LogoutCheck(0, 0))
        }
    }
}
