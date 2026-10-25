package app.larmu.ui.platform

import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.Instant

/**
 * 내 데이터 (A8, design `data`·`delete`, PRD 7.2, D8): what is kept where, the export — signed out this device's data as a
 * file with no server; signed in a server job after a recent Google sign-in, its link good for 15 minutes — deleting this
 * device's data, and deleting the account (owned groups' successors first, D1; then a re-auth; then the server's steps).
 * The server parts are I1's; before sign-in they answer [RightsResult.SignedOut].
 */
interface RightsPort {
    /** This device's own data: alarms made before sign-in (or never moved) and this device's history lines. */
    suspend fun localSummary(): LocalSummary

    /** The account's data as the server counts it (`GET /account/data`); null signed out or unreadable. */
    suspend fun accountSummary(): AccountDataSummary?

    /** This device's data as JSON the user saves where they choose (SAF); nothing goes to the server. */
    suspend fun exportLocal(): Boolean

    /** D8: Google again, then `POST /sessions/reauth` (good for 10 minutes for the rights calls). */
    suspend fun reauthenticate(): RightsResult

    /** `POST /account/export` → the job → the file saved (SAF). [RightsResult.NeedsReauth] when the re-auth is too old. */
    suspend fun export(): ExportResult

    /** The same file again while its link lasts; after that a new re-auth and job ([RightsResult.Expired]). */
    suspend fun exportAgain(): ExportResult

    /** 이 기기 데이터 삭제: alarms made before sign-in and this device's history; reservations cancelled at once. */
    suspend fun deleteLocal(): Boolean

    /** `POST /account/deletion` with the successor picked per owned group (the others follow the automatic order, D1). */
    suspend fun requestDeletion(successors: Map<String, String>): RightsResult
}

data class LocalSummary(val alarms: Int, val history: Int)

data class AccountDataSummary(val alarms: Int, val groups: Int, val devices: Int, val history: Int)

sealed interface RightsResult {
    data object Done : RightsResult
    data object Cancelled : RightsResult
    data object NeedsReauth : RightsResult
    data object Expired : RightsResult
    data object NeedsConnection : RightsResult
    data object SignedOut : RightsResult
    data object Failed : RightsResult
}

/** [Ready]: the file is saved; [expiresAt] is when its link stops working (15 minutes). */
sealed interface ExportResult {
    data class Ready(val expiresAt: Instant) : ExportResult
    /** The file was ready but the save was closed: 다시 받기 while its link lasts (no new job, I1 review 6). */
    data class Unsaved(val expiresAt: Instant) : ExportResult
    data class Not(val why: RightsResult) : ExportResult
}

/**
 * Revocations still waiting after a failed attempt (`LocalLedger.revocationErrors`, s1-verification 10.6): already off on
 * this device. [status] null — no answer (offline, timeout): “연결되면 보내요”, not an error; [refused] — the server refused
 * it (400/409/422…): an error, update the app or ask; anything else (5xx, 429): being sent again.
 */
data class RevocationIssue(val kind: Kind, val target: String, val attempts: Long, val status: Int?, val refused: Int?) {
    enum class Kind { CONSENT, RECEIVE, SHARING }
}

/** What a logout would leave behind (design `logoutPending`): drafts are lost, revocations stay queued for this account. */
data class LogoutCheck(val drafts: Long, val revocations: Long)

/** What the outbox still holds for this account (A8): the revocations that failed, and what a logout would leave. */
interface PendingPort {
    val revocations: StateFlow<List<RevocationIssue>>
    fun refresh()
    suspend fun logoutCheck(): LogoutCheck
}
