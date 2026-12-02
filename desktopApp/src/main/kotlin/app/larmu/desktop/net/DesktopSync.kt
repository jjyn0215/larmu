package app.larmu.desktop.net

import app.larmu.client.EventStream
import app.larmu.client.OutboxSender
import app.larmu.desktop.PrefsFile
import app.larmu.engine.EngineAccess
import app.larmu.engine.event
import app.larmu.net.AccountCore
import app.larmu.net.AppGraph
import app.larmu.net.IdTokenSource
import app.larmu.net.AccountLedger
import app.larmu.net.MessageHandler
import app.larmu.net.Memberships
import app.larmu.net.SessionStore
import app.larmu.net.SyncFetcher
import app.larmu.shared.protocol.GroupDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The account's group epochs and names in the app's own file (Android keeps them in its preferences). */
class FileMemberships(private val prefs: PrefsFile) : Memberships {
    private fun read(key: String) = prefs.get(key)?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }

    override fun epochs(userId: String): Map<String, Long> = read(EPOCHS + userId)?.mapValues { it.value.jsonPrimitive.content.toLong() }.orEmpty()

    override fun names(userId: String): Map<String, String> = read(NAMES + userId)?.mapValues { it.value.jsonPrimitive.content }.orEmpty()

    override fun replaceGroups(userId: String, groups: List<GroupDto>) = prefs.edit {
        it[EPOCHS + userId] = JsonObject(groups.associate { g -> g.groupId to JsonPrimitive(g.membershipEpoch.toString()) }).toString()
        it[NAMES + userId] = JsonObject(groups.associate { g -> g.groupId to JsonPrimitive(g.name) }).toString()
    }

    override fun put(userId: String, groupId: String, epoch: Long) = prefs.edit {
        it[EPOCHS + userId] = JsonObject((epochs(userId) + (groupId to epoch)).mapValues { (_, e) -> JsonPrimitive(e.toString()) }).toString()
    }

    override fun clear(userId: String) = prefs.edit { it[EPOCHS + userId] = null; it[NAMES + userId] = null }

    private companion object {
        const val EPOCHS = "memberships."
        const val NAMES = "groupNames."
    }
}

/** The desktop's [AppGraph]: the shared message handling, sync and server-backed screens over [DesktopNetwork]. */
class DesktopAccountGraph(private val net: DesktopNetwork, override val memberships: Memberships, private val onShown: () -> Unit) : AppGraph {
    override val store: SessionStore get() = net.store
    override val ledger: AccountLedger get() = net.ledger
    override val api get() = net.api
    override val engine: EngineAccess get() = net.host
    override val scope: CoroutineScope get() = net.scope
    override val account: AccountCore get() = net.account
    override val tokens: IdTokenSource get() = net.tokens
    override suspend fun revokedHere(token: String, reason: String?): Boolean = net.account.revokedHere(token, reason)
    override fun send(resume: Boolean) { net.scope.launch { flush(resume)?.let { if (it.sent > 0 || it.ended > 0) shown() } } }
    override fun shown() = onShown()

    val messages = MessageHandler(this)
    override val fetcher = SyncFetcher(this, messages)

    override suspend fun flush(resume: Boolean): OutboxSender.Report? {
        val userId = store.session.value?.userId ?: return null
        val sender = net.outbox(userId)
        return runCatching { if (resume) sender.resume() else sender.flush() }.getOrNull()
    }

    override fun sync() {
        net.scope.launch {
            if (store.session.value == null) return@launch
            flush(resume = true)
            fetcher.fetch()
            flush()
            shown()
        }
    }
}

/**
 * The desktop's sync (plan §4): live with `GET /events` — every event only says "read the log", so the shared [SyncFetcher] reads
 * it from the account's cursor, applies it through the engine and queues the ACKs, exactly as Android after a push — and REST as
 * the backup: at start, every [backup] (15 minutes), on waking and when the stream cannot stay open. A 401 is the REST client's to
 * renew or end; 410 FULL_SYNC_REQUIRED takes a snapshot; 429 SSE_LIMIT (3 streams per account: the web's tabs) falls back to
 * polling and tries the stream again later. The outbox (own actions, ACKs, RINGING reports) goes after each read.
 */
class DesktopSync(
    private val scope: CoroutineScope,
    private val graph: DesktopAccountGraph,
    private val stream: EventStream,
    private val log: (String, Map<String, Any?>) -> Unit = { _, _ -> },
    private val backup: Duration = 15.minutes,
    private val limited: Duration = 5.minutes,
) {
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private var jobs: List<Job> = emptyList()

    /** Read the log now (woke, back online, the app came to the front, something was changed here). */
    fun poke() { requests.trySend(Unit) }

    fun start() {
        if (jobs.isNotEmpty()) return
        jobs = listOf(
            scope.launch { for (r in requests) read() },
            scope.launch { while (isActive) { poke(); delay(backup) } },
            scope.launch { live() },
        )
    }

    fun stop() { jobs.forEach { it.cancel() }; jobs = emptyList() }

    internal suspend fun read() {
        val s = graph.store.session.value ?: return
        // U14: a DESKTOP session is traded for a new one while it still holds (a QR sign-in cannot sign in silently again).
        if (refreshDue(s.expiresAt, kotlinx.datetime.Clock.System.now())) log("SESSION_REFRESH", mapOf("ok" to graph.account.refreshSession()))
        graph.flush(resume = true)
        val r = graph.fetcher.fetch()
        graph.flush()
        log("SYNC_READ", mapOf("result" to r::class.simpleName))
        // What the read applied reaches the open screens (the alarms list, the history), as every other change does (review 2-1).
        graph.shown()
    }

    private suspend fun live() {
        var wait = 1.seconds
        while (scope.isActive) {
            val s = graph.store.session.value ?: graph.store.session.first { it != null }!!
            // A snapshot first: the stream starts after the cursor it makes.
            val cursor = graph.ledger.cursor(s.userId) ?: run { read(); graph.ledger.cursor(s.userId) }
            if (cursor == null) { delay(wait); wait = backoff(wait); continue }
            val end = stream.stream(cursor, onOpen = { wait = 1.seconds; log("SSE_OPEN", emptyMap()) }) { event -> handle(event, s.token) }
            log("SSE_END", mapOf("end" to end.toString()))
            when (end) {
                is EventStream.End.Refused -> when (end.status) {
                    401 -> { read(); delay(wait); wait = backoff(wait) } // the REST read renews the session or ends it
                    410 -> { graph.ledger.resetCursor(s.userId); read() }
                    429 -> pollFor(limited) // the account's streams are full (web tabs): poll a while, then try again
                    else -> { delay(wait); wait = backoff(wait) }
                }
                EventStream.End.NoSession -> Unit
                else -> { poke(); delay(wait); wait = backoff(wait) }
            }
        }
    }

    /** One event of the stream opened with [token]. */
    internal suspend fun handle(event: EventStream.Event, token: String) {
        when (event) {
            is EventStream.Event.Envelope, is EventStream.Event.Hint -> poke()
            // Only an end with a reason is the account's (signed out, removed, replaced). Without one the token itself stopped
            // (expired, or traded by a refresh just now — Q3 review 3): the REST read renews it or ends it.
            is EventStream.Event.Revoked -> if (event.reason != null) graph.revokedHere(token, event.reason) else poke()
        }
    }

    private suspend fun pollFor(time: Duration) {
        val until = kotlin.time.TimeSource.Monotonic.markNow() + time
        while (until.hasNotPassedNow()) { poke(); withTimeoutOrNull(60.seconds) { delay(60.seconds) } }
    }

    internal companion object {
        /** Refresh the session when fewer days than this remain (of 90). */
        val REFRESH_WITHIN = kotlin.time.Duration.parse("7d")

        fun refreshDue(expiresAt: kotlinx.datetime.Instant, now: kotlinx.datetime.Instant) = expiresAt - now < REFRESH_WITHIN
    }

    /** Doubling up to a minute, with up to a second of jitter so streams do not reconnect in step. */
    private fun backoff(d: Duration): Duration = (d * 2).coerceAtMost(60.seconds) + kotlin.random.Random.nextLong(0, 1_000).milliseconds
}
