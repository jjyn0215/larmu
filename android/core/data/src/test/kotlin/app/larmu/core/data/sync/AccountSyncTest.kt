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
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.net.ApiClient
import app.larmu.core.data.sync.SyncFixtures.ALARM
import app.larmu.core.data.sync.SyncFixtures.ALARM2
import app.larmu.core.data.sync.SyncFixtures.DEVICE
import app.larmu.core.data.sync.SyncFixtures.GROUP
import app.larmu.core.data.sync.SyncFixtures.OTHER_DEVICE
import app.larmu.core.data.sync.SyncFixtures.T0
import app.larmu.core.data.sync.SyncFixtures.USER
import app.larmu.core.data.sync.SyncFixtures.definition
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
import app.larmu.core.logic.protocol.SyncFetchHintBody
import dagger.Lazy
import java.time.Clock
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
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

    private fun sync(strict: Boolean = false, limit: Int? = null) = AccountSync(accounts, ledger, Clock.fixed(T0, ZoneOffset.UTC), strict = strict, pageLimit = limit)

    private fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun acked(n: Int) = json("""{"acks":$n,"executions":0,"ignored":0,"alarms":0}""")

    private fun error(code: Int, errorCode: String) = json("""{"code":"$errorCode","messageKey":"x","requestId":"r1"}""", code)

    private fun upsert(revision: Long, title: String, seq: Long, id: String = ALARM, groupId: String? = null, epoch: Long? = null) =
        AlarmUpsertBody(MessageType.ALARM_UPSERT, definition(revision, title = title, id = id, groupId = groupId), participation(id = id), null, emptyList(), emptyList())
            .let { element(envelope(it, seq, aggregate = id, revision = revision, groupId = groupId, membershipEpoch = epoch)) }

    private fun take(): RecordedRequest = server.takeRequest()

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
        assertEquals(listOf("RECEIVED", "RECEIVED"), ack.acks().map { it.text("status") })
        assertEquals(listOf("eeeeeeee-0000-4000-8000-000000000011", "eeeeeeee-0000-4000-8000-000000000012"), ack.acks().map { it.text("eventId") })
        val view = ledger.view()
        assertEquals("Two", view.alarms.single().title)
        assertEquals(15, view.participations.single().snoozeMinutes)
        assertEquals(12L, ledger.state()!!.cursor)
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
}
