package app.larmu.ui

import app.larmu.client.ApiResult
import app.larmu.client.ExportDownload
import app.larmu.client.newIdempotencyKey
import app.larmu.engine.EngineCore
import app.larmu.net.AccountLedger
import app.larmu.net.AppGraph
import app.larmu.net.IdToken
import app.larmu.net.SignInHost
import app.larmu.shared.protocol.DeletionRequest
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.ReauthRequest
import app.larmu.shared.protocol.SuccessorChoice
import app.larmu.storage.RevocationKind
import app.larmu.ui.platform.AccountDataSummary
import app.larmu.ui.platform.AppPrefs
import app.larmu.ui.platform.ExportResult
import app.larmu.ui.platform.FileSavePort
import app.larmu.ui.platform.HistoryEntry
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

/** This device's own data as 내 데이터 reads and clears it (the platform's test marks, history, preferences). */
interface ThisDeviceData {
    fun testIds(): Set<String>
    /** On the engine thread. */
    fun history(core: EngineCore): List<HistoryEntry>?
    fun prefs(): AppPrefs
    /** On the engine thread, after this device's data was deleted: its test marks go and the alarm list is published. */
    fun localDeleted(core: EngineCore)
    /** The account was deleted from here: what the UI held for it goes (an invite, a PC sign-in link). */
    fun accountDeleted()
}

/**
 * 내 데이터 (A8, I1; M10 L9: shared by Android and the desktop, this device's own data through [ThisDeviceData]). This device's part works signed out too: its counts, its data as JSON saved where the user
 * chooses (SAF, no server) and 이 기기 데이터 삭제 on the engine thread (tests and their answers too). Signed in, the server's
 * part (PRD 7.2, D8): `GET /account/data`, a Google re-auth (`POST /sessions/reauth`, 10 minutes), the export job polled until
 * ready and its file saved as the server sent it (link 15 minutes, 다시 받기 within it), and the deletion with the successors
 * shown — accepted, the account is gone from this device (signed out).
 */
class AccountRightsPort(
    private val network: AppGraph,
    private val engine: EngineRunner,
    private val files: FileSavePort,
    private val device: ThisDeviceData,
    /** Where the Google re-auth shows itself (Android: the activity; desktop: none, the browser). */
    private val signInHost: () -> SignInHost?,
    private val pollEvery: Duration = 1.seconds,
) : RightsPort {
    /** The last export job, for the account that asked for it only (I1 review 5: never another account's file). */
    private var exportJob: String? = null
    private var exportUntil: Instant? = null
    private var exportFor: String? = null

    override suspend fun localSummary(): LocalSummary = onEngine { core ->
        // This install's alarms only (its own namespace): the account's personal alarms are the account card's (emulator 2026-10-29).
        val alarms = core.localAlarmSummaries(device.testIds()).orEmpty().size
        LocalSummary(alarms, device.history(core).orEmpty().count { it.source == HistorySource.DEVICE })
    } ?: LocalSummary(0, 0)

    override suspend fun accountSummary(): AccountDataSummary? {
        if (network.store.session.value == null) return null
        val data = (network.api.accountData() as? ApiResult.Ok)?.value ?: return null
        return AccountDataSummary(data.personalAlarms.size, data.groups.size, data.devices.count { it.platform != Platform.WEB }, data.historyItems)
    }

    override suspend fun exportLocal(): Boolean {
        val json = onEngine { core ->
            val alarms = core.localAlarmSummaries(device.testIds()).orEmpty().map { it.toItem() }
            localExportJson(Clock.System.now(), device.prefs(), alarms, device.history(core).orEmpty())
        } ?: return false
        return files.save("larmu-this-device.json", "application/json", json.encodeToByteArray())
    }

    override suspend fun reauthenticate(): RightsResult {
        if (network.store.session.value == null) return RightsResult.SignedOut
        val token = when (val t = network.tokens.token(signInHost(), interactive = true)) {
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
        exportFor = network.store.session.value?.userId
        exportUntil = null
        return download(job)
    }

    override suspend fun exportAgain(): ExportResult {
        val job = exportJob?.takeIf { exportFor != null && exportFor == network.store.session.value?.userId } ?: return ExportResult.Not(RightsResult.Expired)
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
                        // A closed save is not a failure: the same file again while its link lasts (I1 review 6).
                        return if (saved) ExportResult.Ready(until) else ExportResult.Unsaved(until)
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
        core.deleteLocalData().also { if (it) device.localDeleted(core) }
    } ?: false

    override suspend fun requestDeletion(successors: Map<String, String>): RightsResult {
        val userId = network.store.session.value?.userId ?: return RightsResult.SignedOut
        val req = DeletionRequest(confirm = true, successors = successors.map { (g, u) -> SuccessorChoice(g, u) })
        return network.account.endingOwn(userId) { deletion(userId, req) }
    }

    private suspend fun deletion(userId: String, req: DeletionRequest): RightsResult {
        return when (val r = network.api.requestDeletion(req, newIdempotencyKey())) {
            // Accepted: the server revoked this account's sessions; the account ends on this device too (design `requestDeletion`):
            // its namespace, its session, an invite held for it.
            is ApiResult.Ok -> {
                network.account.endHere(userId, deleted = true) // nothing will be sent for it again (its session may be a renewed one)
                exportJob = null; exportFor = null; exportUntil = null
                device.accountDeleted() // an invite or a PC sign-in link held for it (the UI's, on its thread)
                RightsResult.Done
            }
            is ApiResult.Failure -> r.rights()
        }
    }

    private fun ApiResult.Failure.rights(): RightsResult = when {
        revokedSession -> RightsResult.SignedOut // S1-d5: ended elsewhere (the account ends here, the reason is told)
        code == "REAUTH_REQUIRED" || code == "REAUTH_STALE" -> RightsResult.NeedsReauth
        status == null -> RightsResult.NeedsConnection
        else -> RightsResult.Failed
    }

    private suspend fun <T> onEngine(block: (EngineCore) -> T): T? = engine.onEngine(block)

    private companion object {
        const val POLLS = 30
    }
}

/**
 * The outbox's failed revocations and what a logout would leave (A8), read on the engine thread: this device's namespace and,
 * signed in, the account's — where the receive and sharing offs wait (I1 review 4).
 */
class AccountPendingPort(private val network: AppGraph) : PendingPort {
    private val state = MutableStateFlow<List<RevocationIssue>>(emptyList())
    override val revocations: StateFlow<List<RevocationIssue>> = state.asStateFlow()

    override fun refresh() {
        network.scope.launch {
            val userId = network.store.session.value?.userId
            val engine = network.engine
            val local = engine.call { it.revocationErrors() }.orEmpty() // every namespace the engine rings (I3: the account's too)
            val account = userId?.takeIf { engine.call { e -> e.accountNamespace() } != AccountLedger.ns(it) }?.let { network.ledger.revocationErrors(it) }.orEmpty()
            state.value = (local + account).map { e ->
                RevocationIssue(when (e.kind) {
                    RevocationKind.CONSENT_REVOKE -> RevocationIssue.Kind.CONSENT
                    RevocationKind.DEVICE_RECEIVE_OFF -> RevocationIssue.Kind.RECEIVE
                    RevocationKind.SHARE_OFF -> RevocationIssue.Kind.SHARING
                }, e.aggregateId, e.attempts, e.status, e.refusedStatus)
            }
        }
    }

    /** Drafts, and revocations with unsent opt-outs, of both namespaces (A4 review L4). */
    override suspend fun logoutCheck(): LogoutCheck = withContext(Dispatchers.IO) {
        val engine = network.engine
        val local = runCatching { engine.call { it.logoutWarning() } }.getOrNull() // every namespace the engine rings (I3: the account's too)
        val account = network.store.session.value?.userId?.takeIf { engine.call { e -> e.accountNamespace() } != AccountLedger.ns(it) }
            ?.let { network.ledger.logoutWarning(it) }
        LogoutCheck((local?.drafts ?: 0) + (account?.drafts ?: 0),
            (local?.revocations ?: 0) + (account?.let { it.revocations + it.optOuts } ?: 0))
    }
}
