package app.larmu.net

import app.larmu.client.OutboxSender
import kotlinx.coroutines.CoroutineScope

/**
 * A platform's account side as the server-backed screens use it (M10 L9): the shared [AccountGraph] plus its process scope, the
 * sync, the sign-in core and what refreshes the screens. Android's AndroidNetwork.Graph and the desktop's graph are one each.
 */
interface AppGraph : AccountGraph {
    /** Process-lifetime work of the ports (state derived from the session). */
    val scope: CoroutineScope
    val fetcher: SyncFetcher
    val account: AccountCore
    val tokens: IdTokenSource

    /** Sends the signed-in account's queued rows now; [resume]: those waiting out a backoff too. Null signed out. */
    suspend fun flush(resume: Boolean = false): OutboxSender.Report?

    /** The account brought up to date without waiting: queued rows, then the sync, then what the sync queued. */
    fun sync()

    /** What the sync, a message or a write's answer changed reaches the screens that are open. */
    fun shown()
}
