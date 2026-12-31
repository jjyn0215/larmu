package app.larmu.core.data.sync

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.data.account.AccountRepository
import app.larmu.core.data.account.FACTS
import app.larmu.core.data.account.FakeTokens
import app.larmu.core.data.account.IdTokenSource
import app.larmu.core.data.account.MemorySessionStore
import app.larmu.core.data.account.POLICY
import app.larmu.core.data.account.Session
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.net.ApiClient
import app.larmu.core.data.sync.SyncFixtures.ALARM
import app.larmu.core.data.sync.SyncFixtures.ALARM2
import app.larmu.core.data.sync.SyncFixtures.DEVICE
import app.larmu.core.data.sync.SyncFixtures.KEY
import app.larmu.core.data.sync.SyncFixtures.GROUP
import app.larmu.core.data.sync.SyncFixtures.OTHER_DEVICE
import app.larmu.core.data.sync.SyncFixtures.T0
import app.larmu.core.data.sync.SyncFixtures.USER
import app.larmu.core.data.sync.SyncFixtures.definition
import app.larmu.core.data.sync.SyncFixtures.effect
import app.larmu.core.data.sync.SyncFixtures.element
import app.larmu.core.data.sync.SyncFixtures.envelope
import app.larmu.core.data.sync.SyncFixtures.group
import app.larmu.core.data.sync.SyncFixtures.page
import app.larmu.core.data.sync.SyncFixtures.participation
import app.larmu.core.data.sync.SyncFixtures.snapshot
import app.larmu.core.data.sync.SyncFixtures.snapshotAlarm
import app.larmu.core.data.sync.SyncFixtures.snapshotJson
import app.larmu.core.logic.protocol.AlarmUpsertBody
import app.larmu.core.logic.protocol.MessageType
import app.larmu.core.logic.protocol.ParticipationChangedBody
import app.larmu.core.logic.protocol.RemoteEffectRevokedBody
import app.larmu.core.logic.protocol.SyncFetchHintBody
import dagger.Lazy
import java.time.Clock
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The sync run (R3-2, ADR 0044) against a scripted server: snapshot, pages, 410, a hint, an unknown group, ACKs. */
@RunWith(RobolectricTestRunner::class)
class AccountSyncTest {
    private val server = MockWebServer()
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val ledger = AccountLedger(Lazy { db })
    private val store = MemorySessionStore()
    private lateinit var accounts: AccountRepository

    /** The alarm core as sync sees it: takes the inbox and lets the held ACKs go (R3-2b); [coreWorks] false: it cannot. */
    private val handoff = AccountHandoff(Lazy { db }, RoomLedgerStore(Lazy { db }), AccountAlarms(Lazy { db }, store))
    private val coreCalls = mutableListOf<String>()
    private var coreWorks = true
    private val core = AccountCore { cause ->
        coreCalls += cause
        coreWorks.also { if (it) { handoff.drain(T0); handoff.release() } }
    }

    @Before
    fun setUp() {
        server.start()
        accounts = AccountRepository(ApiClient.create(server.url("/api/v1/").toString()), store, listOf(FakeTokens()), { FACTS }, POLICY)
        store.save(Session("t1", USER, DEVICE, "1", "2027-03-30T00:00:00Z", IdTokenSource.DEV, "alice", "Alice", null, true, "g1"))
    }

    @After
    fun tearDown() {
        server.close()
        db.close()
    }

    private fun sync(strict: Boolean = false, limit: Int? = null) = AccountSync(accounts, ledger, core, Clock.fixed(T0, ZoneOffset.UTC), strict = strict, pageLimit = limit)

    private fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun acked(n: Int) = json("""{"acks":$n,"executions":0,"ignored":0,"alarms":0}""")

    private fun error(code: Int, errorCode: String) = json("""{"code":"$errorCode","messageKey":"x","requestId":"r1"}""", code)

    private fun upsertBody(revision: Long, title: String) =
        AlarmUpsertBody(MessageType.ALARM_UPSERT, definition(revision, title = title), participation(), null, emptyList(), emptyList())

    private fun upsert(revision: Long, title: String, seq: Long, id: String = ALARM, groupId: String? = null, epoch: Long? = null) =
        AlarmUpsertBody(MessageType.ALARM_UPSERT, definition(revision, title = title, id = id, groupId = groupId), participation(id = id), null, emptyList(), emptyList())
            .let { element(envelope(it, seq, aggregate = id, revision = revision, groupId = groupId, membershipEpoch = epoch)) }

    /** The next request; a test fails (rather than hangs) when none comes. */
    private fun take(): RecordedRequest = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS)) { "no request came" }

    private fun RecordedRequest.acks(): List<JsonObject> =
        Json.parseToJsonElement(body!!.utf8()).jsonObject.getValue("acks").jsonArray.map { it.jsonObject }

    private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.content

    private suspend fun signedInWithCursor(cursor: Long) {
        server.enqueue(json(snapshotJson(snapshot(cursor))))
        server.enqueue(json(page(cursor)))
        sync().sync()
        repeat(2) { take() }
    }

    @Test
    fun theFirstRunTakesASnapshotThenReadsOnFromItsCursorAndAcks() = runTest {
        server.enqueue(json(snapshotJson(snapshot(10, alarms = listOf(snapshotAlarm(definition(1, title = "Snap")))))))
        server.enqueue(json(page(12, upsert(2, "Two", 11), element(envelope(ParticipationChangedBody(MessageType.PARTICIPATION_CHANGED, participation(2, snooze = 15)), 12)))))
        server.enqueue(acked(2))

        assertEquals(SyncResult.Done(snapshots = 1, events = 2, acked = 2, acksLeft = 0), sync().sync())

        assertEquals("/api/v1/sync/snapshot", take().url.encodedPath)
        val read = take()
        assertEquals("/api/v1/sync", read.url.encodedPath)
        assertEquals("10", read.url.queryParameter("cursor"))
        assertEquals("Bearer t1", read.headers["Authorization"])
        val ack = take()
        assertEquals("/api/v1/sync/acks", ack.url.encodedPath)
        // Taken by the ledger and by the alarm core's pass after it (R3-2b): APPLIED at each envelope's revision.
        assertEquals(listOf("APPLIED" to "2", "APPLIED" to "1"), ack.acks().map { it.text("status") to it.text("appliedRevision") })
        assertTrue("the alarm core ran before the ACKs went", coreCalls.isNotEmpty() && coreCalls.all { it == AccountSync.CAUSE })
        assertEquals(listOf("eeeeeeee-0000-4000-8000-000000000011", "eeeeeeee-0000-4000-8000-000000000012"), ack.acks().map { it.text("eventId") })
        val view = ledger.view()
        assertEquals("Two", view.alarms.single().title)
        assertEquals(15, view.participations.single().snoozeMinutes)
        assertEquals(12L, ledger.state()!!.cursor)
        assertTrue(ledger.pendingAcks(10).isEmpty())
    }

    /**
     * R3-2b review: a revocation's ACK goes with the server's event ID. The server here answers as Go does (`ack`): an ACK
     * naming an event it sent this account is taken, any other is ignored — and none is.
     */
    @Test
    fun aRevocationIsAcknowledgedWithTheServersEventId() = runTest {
        val family = snapshotAlarm(definition(id = ALARM2, groupId = GROUP), participation = participation(id = ALARM2), membershipEpoch = 3)
        ledger.open(KEY)
        assertTrue(ledger.replace(KEY, snapshot(10, alarms = listOf(family), groups = listOf(group(epoch = 3)))))
        val o = AccountHandoff.window(AccountAlarms(Lazy { db }, store).planned(ALARM2, KEY)!!.first, T0).first()
        val e = effect("effe0000-0000-4000-8000-000000000021", o.id)
        assertTrue(ledger.replace(KEY, snapshot(10, alarms = listOf(family.copy(effects = listOf(e))), groups = listOf(group(epoch = 3)))))
        val revoked = RemoteEffectRevokedBody(MessageType.REMOTE_EFFECT_REVOKED, o.id, listOf(e.effectId))
        val sent = envelope(revoked, 11, aggregate = o.id, revision = 2, groupId = GROUP, membershipEpoch = 3)
        answering { r ->
            when (r.url.encodedPath) {
                "/api/v1/sync" -> json(page(11, element(sent)))
                "/api/v1/sync/acks" -> {
                    val (known, unknown) = r.acks().partition { it.text("eventId") == sent.eventId }
                    json("""{"acks":${known.size},"executions":0,"ignored":${unknown.size},"alarms":0}""")
                }
                else -> error(404, "NOT_FOUND")
            }
        }

        assertEquals(SyncResult.Done(snapshots = 0, events = 1, acked = 1, acksLeft = 0, ignored = 0), sync().sync())

        take()
        val acks = take().acks()
        assertEquals(listOf(Triple(sent.eventId, "APPLIED", "2")), acks.map { Triple(it.text("eventId"), it.text("status"), it.text("appliedRevision")) })
    }

    /** An ACK the server ignores (an event it does not have for this account) is not sent again: removed, and counted. */
    @Test
    fun anAckTheServerIgnoresIsRemovedAndCounted() = runTest {
        signedInWithCursor(10)
        server.enqueue(json(page(11, upsert(1, "One", 11))))
        server.enqueue(json("""{"acks":0,"executions":0,"ignored":1,"alarms":0}"""))

        assertEquals(SyncResult.Done(snapshots = 0, events = 1, acked = 0, acksLeft = 0, ignored = 1), sync().sync())

        assertTrue(ledger.pendingAcks(10).isEmpty())
    }

    @Test
    fun aLaterRunReadsOnFromTheCursorAndFollowsMorePages() = runTest {
        signedInWithCursor(10)
        server.enqueue(json(page(11, upsert(1, "One", 11), more = true)))
        server.enqueue(acked(1))
        server.enqueue(json(page(12, upsert(2, "Two", 12))))
        server.enqueue(acked(1))

        assertEquals(SyncResult.Done(0, 2, 2, 0), sync(limit = 1).sync())

        val first = take()
        assertEquals("10", first.url.queryParameter("cursor"))
        assertEquals("1", first.url.queryParameter("limit"))
        take()
        assertEquals("11", take().url.queryParameter("cursor"))
        assertEquals("Two", ledger.view().alarms.single().title)
    }

    @Test
    fun aCursorTheLogHasMovedPastStartsOverFromASnapshot() = runTest {
        signedInWithCursor(10)
        server.enqueue(error(410, "FULL_SYNC_REQUIRED"))
        server.enqueue(json(snapshotJson(snapshot(30, alarms = listOf(snapshotAlarm(definition(5, title = "Fresh")))))))
        server.enqueue(json(page(30)))

        assertEquals(SyncResult.Done(1, 0, 0, 0), sync().sync())

        assertEquals("10", take().url.queryParameter("cursor"))
        assertEquals("/api/v1/sync/snapshot", take().url.encodedPath)
        assertEquals("30", take().url.queryParameter("cursor"))
        assertEquals("Fresh", ledger.view().alarms.single().title)
    }

    @Test
    fun aHintIsAckedAndAnsweredWithASnapshot() = runTest {
        signedInWithCursor(10)
        val hint = SyncFetchHintBody(MessageType.SYNC_FETCH_HINT, DEVICE, 3, 11, "RESYNC")
        server.enqueue(json(page(12, element(envelope(hint, 11, aggregate = DEVICE)), upsert(1, "After the hint", 12))))
        server.enqueue(acked(1))
        server.enqueue(json(snapshotJson(snapshot(12))))
        server.enqueue(json(page(12)))

        assertEquals(SyncResult.Done(1, 1, 1, 0), sync().sync())

        take()
        assertEquals(listOf("eeeeeeee-0000-4000-8000-000000000011"), take().acks().map { it.text("eventId") })
        assertEquals("/api/v1/sync/snapshot", take().url.encodedPath)
        assertEquals("12", take().url.queryParameter("cursor"))
        assertTrue("the snapshot is the state: the event after the hint was left to it", ledger.view().alarms.isEmpty())
    }

    @Test
    fun aGroupMessageOfAMembershipNotKnownYetIsLeftToASnapshot() = runTest {
        signedInWithCursor(10)
        server.enqueue(json(page(12, upsert(1, "Mine", 11), upsert(1, "Ours", 12, id = ALARM2, groupId = GROUP, epoch = 1))))
        server.enqueue(acked(1))
        val ours = snapshotAlarm(definition(1, title = "Ours", id = ALARM2, groupId = GROUP), participation = participation(id = ALARM2))
        server.enqueue(json(snapshotJson(snapshot(12, alarms = listOf(snapshotAlarm(definition(1, title = "Mine")), ours), groups = listOf(group(epoch = 1))))))
        server.enqueue(json(page(13, upsert(2, "Ours again", 13, id = ALARM2, groupId = GROUP, epoch = 1))))
        server.enqueue(acked(1))

        assertEquals(SyncResult.Done(1, 2, 2, 0), sync().sync())

        take()
        assertEquals("only the event before it", listOf("eeeeeeee-0000-4000-8000-000000000011"), take().acks().map { it.text("eventId") })
        assertEquals("/api/v1/sync/snapshot", take().url.encodedPath)
        take()
        assertEquals(listOf("eeeeeeee-0000-4000-8000-000000000013"), take().acks().map { it.text("eventId") })
        assertEquals(listOf("Mine", "Ours again"), ledger.view().alarms.map { it.title })
    }

    @Test
    fun aRefusedEventIsAckedWithItsReasonAndNotApplied() = runTest {
        signedInWithCursor(10)
        val elsewhere = element(envelope(AlarmUpsertBody(MessageType.ALARM_UPSERT, definition(1), null, null, emptyList(), emptyList()), 11, target = OTHER_DEVICE))
        val broken = Json.parseToJsonElement("""{"schemaVersion":1,"eventId":"eeeeeeee-0000-4000-8000-000000000012","channel":"STATE"}""")
        val notAnObject = Json.parseToJsonElement("[1]")
        server.enqueue(json(page(13, elsewhere, broken, notAnObject)))
        server.enqueue(acked(2))

        assertEquals(SyncResult.Done(0, 2, 2, 0), sync().sync())

        take()
        val acks = take().acks()
        assertEquals(setOf("STALE" to "TARGET_MISMATCH", "FAILED" to "MALFORMED"), acks.map { it.text("status") to it.text("reason") }.toSet())
        assertTrue(ledger.view().alarms.isEmpty())
        assertEquals(13L, ledger.state()!!.cursor)
    }

    @Test
    fun aFailedAckSendIsKeptAndTheRunReadsOn() = runTest {
        signedInWithCursor(10)
        server.enqueue(json(page(11, upsert(1, "One", 11), more = true)))
        server.enqueue(error(503, "UNAVAILABLE"))
        server.enqueue(json(page(12, upsert(2, "Two", 12))))

        assertEquals(SyncResult.Done(0, 2, 0, 2), sync().sync())
        assertEquals("Two", ledger.view().alarms.single().title)

        repeat(3) { take() }
        server.enqueue(json(page(12)))
        server.enqueue(acked(2))
        assertEquals(SyncResult.Done(0, 0, 2, 0), sync().sync())
        take()
        assertEquals(2, take().acks().size)
    }

    @Test
    fun aSnapshotOfAnotherAccountIsNotTaken() = runTest {
        server.enqueue(json(snapshotJson(snapshot(10, alarms = listOf(snapshotAlarm()), user = "44444444-4444-4444-8444-444444444444"))))

        val r = sync().sync() as SyncResult.Failed
        assertEquals(AccountSync.CODE_SESSION_CHANGED, r.failure.code)
        assertTrue(ledger.view().alarms.isEmpty())
        assertEquals(null, ledger.state()!!.cursor)
    }

    @Test
    fun withoutASessionNothingIsAsked() = runTest {
        store.clear()
        assertEquals(SyncResult.NotSignedIn, sync().sync())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun theContractTestsReadingStopsAtAMemberThisAppDoesNotModel() = runTest {
        signedInWithCursor(10)
        val body = AlarmUpsertBody(MessageType.ALARM_UPSERT, definition(1), participation(), null, emptyList(), emptyList())
        val env = envelope(body, 11)
        val extra = element(env.copy(payload = env.payload.dropLast(1) + ""","addedLater":1}"""))
        server.enqueue(json(page(11, extra)))

        val r = sync(strict = true).sync() as SyncResult.Failed
        assertEquals(AccountSync.CODE_UNREADABLE_EVENT, r.failure.code)
        assertEquals("nothing taken", 10L, ledger.state()!!.cursor)

        take()
        server.enqueue(json(page(11, extra)))
        server.enqueue(acked(1))
        assertEquals("the app reads past it", SyncResult.Done(0, 1, 1, 0), sync().sync())
    }

    @Test
    fun anAckBatchTheServerRefusesForGoodIsDropped() = runTest {
        signedInWithCursor(10)
        server.enqueue(json(page(11, upsert(1, "One", 11))))
        server.enqueue(error(400, "INVALID_REQUEST"))

        assertEquals(SyncResult.Done(0, 1, 0, 0), sync().sync())
        assertTrue(ledger.pendingAcks(10).isEmpty())
    }
    // ------------------------------------------------------------------------- the session changing under a run (R3-2a review)

    private val alice = Session("t1", USER, DEVICE, "1", "2027-03-30T00:00:00Z", IdTokenSource.DEV, "alice", "Alice", null, true, "g1")

    /** Answers each request with [answer], which may change the session first (as another sign-in or a renewal would). */
    private fun answering(answer: (RecordedRequest) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = answer(request)
        }
    }

    @Test
    fun aPageAnsweredAfterTheSessionEpochMovedIsDroppedAndTheCursorStays() = runTest {
        signedInWithCursor(10)
        answering { r ->
            if (r.url.encodedPath.endsWith("/sync")) store.save(alice.copy(token = "t2", epoch = "2", generation = "g2"))
            if (r.url.encodedPath.endsWith("/sync")) json(page(11, upsert(1, "One", 11))) else acked(1)
        }

        val r = sync().sync() as SyncResult.Failed
        assertEquals(AccountSync.CODE_SESSION_CHANGED, r.failure.code)
        assertEquals("the page is the next run's", 10L, ledger.state()!!.cursor)
        assertTrue(ledger.view().alarms.isEmpty())
        assertTrue("no ACK for it either", ledger.pendingAcks(10).isEmpty())
        assertEquals(3, server.requestCount)
    }

    @Test
    fun aPageAskedAgainWithTheTokenARenewalLeftIsTaken() = runTest {
        signedInWithCursor(10)
        // Another call renewed the session while this one was out (same generation, the new token and epoch): the 401 asks
        // again with the renewed token, and that answer is the renewed session's.
        answering { r ->
            when {
                r.url.encodedPath.endsWith("/sync") && r.headers["Authorization"] == "Bearer t1" -> {
                    store.save(alice.copy(token = "t2", epoch = "2"))
                    error(401, "UNAUTHENTICATED")
                }
                // The server puts the asking session's epoch on every envelope of the page.
                r.url.encodedPath.endsWith("/sync") -> json(page(11, element(envelope(upsertBody(1, "One"), 11).copy(sessionEpoch = 2))))
                else -> acked(1)
            }
        }

        assertEquals(SyncResult.Done(0, 1, 1, 0), sync().sync())
        assertEquals("One", ledger.view().alarms.single().title)
    }

    @Test
    fun aPageDroppedForARenewalElsewhereIsAskedAgainInTheSameSync() = runTest {
        // Another call renewed this sign-in's session while the page was out: that answer is dropped, and the sync asks again
        // once with the renewed session (a renewal starts no sync of its own, R3-2 step 1 second review).
        signedInWithCursor(10)
        answering { r ->
            when {
                r.url.encodedPath.endsWith("/sync") && r.headers["Authorization"] == "Bearer t1" -> {
                    store.save(alice.copy(token = "t2", epoch = "2"))
                    json(page(11, upsert(1, "One", 11)))
                }
                r.url.encodedPath.endsWith("/sync") -> json(page(11, element(envelope(upsertBody(1, "One"), 11).copy(sessionEpoch = 2))))
                else -> acked(1)
            }
        }

        assertEquals(SyncResult.Done(0, 1, 1, 0), sync().sync())
        assertEquals("One", ledger.view().alarms.single().title)
    }

    private var renewals = 0

    /** A server that refuses every session token, renewed or not, and renews every time it is asked to. */
    private fun refusingEveryToken() = answering { r ->
        if (r.url.encodedPath.endsWith("/devices")) {
            renewals++
            json(
                """{"device":{"deviceId":"$DEVICE","platform":"ANDROID","alarmEnabled":true,"capabilities":[],"planAlgorithmVersion":1,
                |"schemaVersion":1,"hasPushToken":false,"createdAt":"2026-12-30T00:00:00Z","current":true},"session":{"userId":"$USER",
                |"deviceId":"$DEVICE","sessionToken":"t${renewals + 1}","sessionEpoch":"${renewals + 1}","expiresAt":"2027-03-30T00:00:00Z"}}""".trimMargin(),
            )
        } else {
            error(401, "UNAUTHENTICATED")
        }
    }

    @Test
    fun aSessionRefusedEvenRenewedEndsAndTheNextSyncAsksNothing() = runTest {
        // R3-2 step 1 second review: renewed, the session is refused again. The session ends (sign in again), so the next sync —
        // whatever starts it — renews nothing.
        signedInWithCursor(10)
        refusingEveryToken()

        val r = sync().sync() as SyncResult.Failed
        assertEquals(401, r.failure.status)
        assertEquals(null, store.session.value)
        assertEquals(1, renewals)
        val asked = server.requestCount
        assertEquals(SyncResult.NotSignedIn, sync().sync())
        assertEquals(asked, server.requestCount)
        assertEquals(1, renewals)
    }

    @Test
    fun aSyncStartsForTheSessionThereIsAndEachNewSignInButNotForARenewal() = runTest {
        val renewed = alice.copy(token = "t2", epoch = "2")
        val bob = alice.copy(token = "t3", epoch = "1", generation = "g2")
        val sessions = flowOf(alice, renewed, renewed.copy(token = "t4", epoch = "3"), null, bob, bob.copy(token = "t5", epoch = "2"))
        assertEquals(listOf("g1", "g2"), AccountSync.starts(sessions).toList())
    }

    @Test
    fun theSyncsTheSessionStartsDoNotFollowItsRenewals() = runTest {
        // As MainActivity starts them: even against a server refusing every token, one sync runs and renews once (before, every
        // renewal's new epoch started another sync, which renewed again).
        signedInWithCursor(10)
        refusingEveryToken()
        val starts = mutableListOf<String>()
        val collecting = launch { AccountSync.starts(store.session).collect { starts += it } }
        runCurrent()

        var runs = 0
        while (runs < starts.size && runs < 5) {
            sync().sync()
            runs++
            runCurrent()
        }
        collecting.cancel()

        assertEquals(1, runs)
        assertEquals(1, renewals)
    }

    @Test
    fun aSnapshotAnsweredToAnotherSessionIsNotTaken() = runTest {
        answering {
            store.save(alice.copy(token = "t2", epoch = "2", generation = "g2"))
            json(snapshotJson(snapshot(10, alarms = listOf(snapshotAlarm()))))
        }

        val r = sync().sync() as SyncResult.Failed
        assertEquals(AccountSync.CODE_SESSION_CHANGED, r.failure.code)
        assertTrue(ledger.view().alarms.isEmpty())
        assertEquals(null, ledger.state()!!.cursor)
    }

    @Test
    fun aGoneAnsweredToAnotherSessionKeepsTheCursor() = runTest {
        signedInWithCursor(10)
        answering {
            store.save(alice.copy(token = "t2", epoch = "2", generation = "g2"))
            error(410, AccountSync.FULL_SYNC_REQUIRED)
        }

        assertEquals(AccountSync.CODE_SESSION_CHANGED, (sync().sync() as SyncResult.Failed).failure.code)
        assertEquals(10L, ledger.state()!!.cursor)
    }

    @Test
    fun theAcksOfAnAccountStayWhenAnotherSignsInWhileTheyAreSent() = runTest {
        signedInWithCursor(10)
        answering { r ->
            if (r.url.encodedPath.endsWith("/sync")) {
                json(page(11, upsert(1, "One", 11)))
            } else {
                // Another account signed in on this device meanwhile: the server counts the ACK as not its (ignored).
                store.save(Session("t9", "44444444-4444-4444-8444-444444444444", DEVICE, "1", "2027-03-30T00:00:00Z", IdTokenSource.DEV, "bob", "Bob", null, true, "g9"))
                json("""{"acks":0,"executions":0,"ignored":1,"alarms":0}""")
            }
        }

        assertEquals(SyncResult.Done(0, 1, 0, 1), sync().sync())
        assertEquals("kept for this account's next run", 1, ledger.pendingAcks(10).size)
    }

    @Test
    fun theAcksOfAnAccountAreNeverSentWithAnothersSession() = runTest {
        signedInWithCursor(10)
        server.enqueue(json(page(11, upsert(1, "One", 11))))
        server.enqueue(error(503, "UNAVAILABLE"))
        sync().sync()
        repeat(2) { take() }
        assertEquals(1, ledger.pendingAcks(10).size)

        // The account's ACK is pending; another account's session asks: the ledger is its (wiped), the ACK never goes out.
        store.save(Session("t9", "44444444-4444-4444-8444-444444444444", DEVICE, "1", "2027-03-30T00:00:00Z", IdTokenSource.DEV, "bob", "Bob", null, true, "g9"))
        server.enqueue(json(snapshotJson(snapshot(5, user = "44444444-4444-4444-8444-444444444444"))))
        server.enqueue(json(page(5)))
        assertEquals(SyncResult.Done(1, 0, 0, 0), sync().sync())
        assertEquals("/api/v1/sync/snapshot", take().url.encodedPath)
        assertEquals("/api/v1/sync", take().url.encodedPath)
        assertEquals("no ACK was sent", 6, server.requestCount)
    }

    @Test
    fun theContractTestsReadingChecksTheWholePageBeforeASnapshot() = runTest {
        signedInWithCursor(10)
        val hint = element(envelope(SyncFetchHintBody(MessageType.SYNC_FETCH_HINT, DEVICE, 3, 11, "RESYNC"), 11))
        val env = envelope(AlarmUpsertBody(MessageType.ALARM_UPSERT, definition(1), participation(), null, emptyList(), emptyList()), 12)
        val extra = element(env.copy(payload = env.payload.dropLast(1) + ""","addedLater":1}"""))
        server.enqueue(json(page(12, hint, extra)))

        val r = sync(strict = true).sync() as SyncResult.Failed
        assertEquals("the event after the hint is read too", AccountSync.CODE_UNREADABLE_EVENT, r.failure.code)
        assertEquals(10L, ledger.state()!!.cursor)
        assertTrue(ledger.pendingAcks(10).isEmpty())
    }

    @Test
    fun theContractTestsReadingChecksTheWholePageBeforeAGroupNotKnown() = runTest {
        signedInWithCursor(10)
        val env = envelope(AlarmUpsertBody(MessageType.ALARM_UPSERT, definition(1), participation(), null, emptyList(), emptyList()), 12)
        val extra = element(env.copy(payload = env.payload.dropLast(1) + ""","addedLater":1}"""))
        server.enqueue(json(page(12, upsert(1, "Ours", 11, id = ALARM2, groupId = GROUP, epoch = 1), extra)))

        assertEquals(AccountSync.CODE_UNREADABLE_EVENT, (sync(strict = true).sync() as SyncResult.Failed).failure.code)
        assertEquals(10L, ledger.state()!!.cursor)
    }
}
