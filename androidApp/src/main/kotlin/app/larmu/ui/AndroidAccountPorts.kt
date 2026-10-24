package app.larmu.ui

import android.app.Activity
import android.content.Context
import app.larmu.client.ApiResult
import app.larmu.client.ExportDownload
import app.larmu.client.newIdempotencyKey
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineHost
import app.larmu.engine.TestRings
import app.larmu.net.AndroidNetwork
import app.larmu.net.IdToken
import app.larmu.shared.protocol.DeletionRequest
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.ReauthRequest
import app.larmu.shared.protocol.SuccessorChoice
import app.larmu.storage.RevocationKind
import app.larmu.ui.platform.AccountDataSummary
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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.datetime.Clock
import kotlin.coroutines.resume
import kotlinx.datetime.Instant

/**
 * 내 데이터 on Android (A8, I1). This device's part works signed out too: its counts, its data as JSON saved where the user
 * chooses (SAF, no server) and 이 기기 데이터 삭제 on the engine thread (tests and their answers too). Signed in, the server's
 * part (PRD 7.2, D8): `GET /account/data`, a Google re-auth (`POST /sessions/reauth`, 10 minutes), the export job polled until
 * ready and its file saved as the server sent it (link 15 minutes, 다시 받기 within it), and the deletion with the successors
 * shown — accepted, the account is gone from this device (signed out).
 */
class AndroidRightsPort(
    private val activity: Activity,
    private val files: FileSavePort,
    private val history: AndroidHistoryPort,
    private val network: AndroidNetwork.Graph,
    private val pollEvery: Duration = 1.seconds,
) : RightsPort {
    private val context = activity.applicationContext
    private var exportJob: String? = null
    private var exportUntil: Instant? = null

    override suspend fun localSummary(): LocalSummary = onEngine { core ->
        val alarms = core.alarmSummaries(TestRings.ids(context)).orEmpty().count { it.definition.groupId == null }
        LocalSummary(alarms, history.read(core).orEmpty().count { it.source == HistorySource.DEVICE })
    } ?: LocalSummary(0, 0)

    override suspend fun accountSummary(): AccountDataSummary? {
        if (network.store.session.value == null) return null
        val data = (network.api.accountData() as? ApiResult.Ok)?.value ?: return null
        return AccountDataSummary(data.personalAlarms.size, data.groups.size, data.devices.count { it.platform != Platform.WEB }, data.historyItems)
    }

    override suspend fun exportLocal(): Boolean {
        val json = onEngine { core ->
            val alarms = core.alarmSummaries(TestRings.ids(context)).orEmpty().filter { it.definition.groupId == null }.map { it.toItem() }
            localExportJson(Clock.System.now(), AndroidPrefs.read(context), alarms, history.read(core).orEmpty())
        } ?: return false
        return files.save("larmu-this-device.json", "application/json", json.encodeToByteArray())
    }

    override suspend fun reauthenticate(): RightsResult {
        if (network.store.session.value == null) return RightsResult.SignedOut
        val token = when (val t = network.tokens.token(activity, interactive = true)) {
            is IdToken.Fresh -> t
            IdToken.Cancelled, IdToken.NeedsUser -> return RightsResult.Cancelled
            IdToken.NoConnection -> return RightsResult.NeedsConnection
            is IdToken.Failed -> return RightsResult.Failed
        }
        return when (val r = network.api.reauth(ReauthRequest(token.token))) {
            is ApiResult.Ok -> RightsResult.Done
            is ApiResult.Failure -> r.rights()
        }
    }

    override suspend fun export(): ExportResult {
        if (network.store.session.value == null) return ExportResult.Not(RightsResult.SignedOut)
        val job = when (val r = network.api.requestExport(newIdempotencyKey())) {
            is ApiResult.Ok -> r.value.jobId
            is ApiResult.Failure -> return ExportResult.Not(r.rights())
        }
        exportJob = job
        return download(job)
    }

    override suspend fun exportAgain(): ExportResult {
        val job = exportJob ?: return ExportResult.Not(RightsResult.Expired)
        if (exportUntil?.let { Clock.System.now() >= it } != false) return ExportResult.Not(RightsResult.Expired)
        return download(job)
    }

    /** Polls the job (ready within moments for one account), then saves the file as it came (it is the user's own data only). */
    private suspend fun download(job: String): ExportResult {
        repeat(POLLS) {
            when (val r = network.api.exportFile(job)) {
                is ApiResult.Ok -> when (val d = r.value) {
                    is ExportDownload.Ready -> {
                        val until = d.expiresAt ?: (Clock.System.now() + 15.minutes)
                        exportUntil = until
                        val saved = files.save("larmu-my-data.json", "application/json", d.json.encodeToByteArray())
                        return if (saved) ExportResult.Ready(until) else ExportResult.Not(RightsResult.Failed)
                    }
                    is ExportDownload.Pending -> if (d.status.status == "FAILED") return ExportResult.Not(RightsResult.Failed)
                }
                is ApiResult.Failure -> return ExportResult.Not(if (r.status == 410) RightsResult.Expired else r.rights())
            }
            delay(pollEvery)
        }
        return ExportResult.Not(RightsResult.Failed)
    }

    override suspend fun deleteLocal(): Boolean = onEngine { core ->
        core.deleteLocalData().also { if (it) { TestRings.clear(context); AndroidAlarmsPort.get(context).publish(core) } }
    } ?: false

    override suspend fun requestDeletion(successors: Map<String, String>): RightsResult {
        if (network.store.session.value == null) return RightsResult.SignedOut
        val req = DeletionRequest(confirm = true, successors = successors.map { (g, u) -> SuccessorChoice(g, u) })
        return when (val r = network.api.requestDeletion(req, newIdempotencyKey())) {
            // Accepted: the server revoked this account's sessions; this device is signed out (design `requestDeletion`).
            is ApiResult.Ok -> { network.store.clear(); RightsResult.Done }
            is ApiResult.Failure -> r.rights()
        }
    }

    private fun ApiResult.Failure.rights(): RightsResult = when {
        code == "REAUTH_REQUIRED" || code == "REAUTH_STALE" -> RightsResult.NeedsReauth
        status == null -> RightsResult.NeedsConnection
        else -> RightsResult.Failed
    }

    private suspend fun <T> onEngine(block: (EngineCore) -> T): T? = suspendCancellableCoroutine { cont ->
        EngineHost.get(context).submit(onError = { cont.resume(null) }) { core -> cont.resume(block(core)) }
    }

    private companion object {
        const val POLLS = 30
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
