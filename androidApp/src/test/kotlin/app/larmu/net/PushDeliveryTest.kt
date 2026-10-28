package app.larmu.net

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.larmu.engine.EngineHost
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.protocol.AckStatus
import app.larmu.shared.protocol.SyncFetchHint
import app.larmu.shared.protocol.SyncFetchReason
import app.larmu.shared.protocol.Channel
import app.larmu.shared.protocol.Envelope
import app.larmu.shared.protocol.MemberStateChanged
import app.larmu.shared.protocol.MessagePayload
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.OwnStateDto
import app.larmu.shared.protocol.ProtocolCodec
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * I2 review (conditional approval): what an FCM callback starts is finished inside it or handed to WorkManager (never to an
 * unprotected scope), a message of a group joined elsewhere is checked after the groups are read again, a message for another
 * install is not acknowledged, state the sync owns fetches `GET /sync` page after page, a session that changes during a fetch
 * stops it, and another account uploads its own FID.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushDeliveryTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val device = "00000000-0000-4000-8000-0000000000d1"
    private val group = "00000000-0000-4000-8000-00000000f00d"
    private val alarm = "00000000-0000-4000-8000-0000000a1a41"

    @Before fun testWorkManager() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
    }

    @After fun reset() { AndroidNetwork.resetForTest(); SessionStore.resetForTest(); EngineHost.resetForTest() }

    private class Seen(val method: String, val path: String, val query: String, val body: String)

    private class Server(var online: Boolean = true, val answer: suspend MockRequestHandleScope.(Seen) -> HttpResponseData) {
        val seen = mutableListOf<Seen>()
        val http = HttpClient(MockEngine { req ->
            if (!online) throw java.io.IOException("offline")
            val s = req.seen(); synchronized(seen) { seen += s }; answer(s)
        })
        private fun HttpRequestData.seen() = Seen(method.value, url.encodedPath.removePrefix("/api/v1"), url.encodedQuery, (body as? TextContent)?.text.orEmpty())
    }

    private fun MockRequestHandleScope.json(body: String, status: Int = 200) = respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))

    private fun signedIn(server: Server, userId: String = user, deviceId: String = device): AndroidNetwork.Graph {
        val net = AndroidNetwork.installForTest(context, server.http, object : IdTokenSource {
            override suspend fun token(activity: android.app.Activity?, interactive: Boolean) = IdToken.NeedsUser
        })
        net.store.save(SessionStore.Session("s-1", userId, deviceId, 3, Instant.parse("2027-01-01T00:00:00Z"), "지윤"))
        net.ledger.start(userId, net.store.installationId, 3, deviceId) // the engine rings the account, as after sign-in or the start's align
        return net
    }

    private fun groupJson(epoch: Int) = """{"groupId":"$group","name":"우리 가족","revision":"2","role":"MEMBER","memberCount":2,"archived":false,""" +
        """"membershipEpoch":"$epoch","shareResponse":false,"shareRevision":"1","color":3}"""

    private fun envelope(type: MessageType, payload: MessagePayload, eventId: String, seq: Long = 7, target: String = device, groupEpoch: Long? = null) = Envelope(
        ProtocolCodec.SCHEMA_VERSION, eventId, type.channel, type, OccurrenceId.PLAN_ALGORITHM_VERSION, emptyList(), user, target, 3,
        groupEpoch?.let { group }, groupEpoch, alarm, 2, seq, issuedAt = Clock.System.now(),
        expiresAt = if (type.channel == Channel.COMMAND) Clock.System.now() + 60.seconds else null, payload = ProtocolCodec.encodePayload(payload),
    )

    private val occurrence = OccurrenceId.of(alarm, 1, Instant.parse("2026-10-26T22:00:00Z"))
    private fun memberState(eventId: String, groupEpoch: Long?) =
        envelope(MessageType.MEMBER_STATE_CHANGED, MemberStateChanged(alarm, OwnStateDto(occurrence, OwnKind.DISMISSED, null, 0, 0, 1, Clock.System.now(), "a")),
            eventId, groupEpoch = groupEpoch)

    private fun syncWork() = WorkManager.getInstance(context).getWorkInfosForUniqueWork(AccountSyncWorker.UNIQUE).get()

    /** M2: a message of a group joined (or joined again) elsewhere is checked after the groups are read again; offline it waits. */
    @Test fun aGroupMessageNewerThanWhatIKnowRereadsTheGroups() = runBlocking {
        var groupsRead = 0
        val server = Server { s ->
            when (s.path) {
                "/groups" -> { groupsRead++; json("""{"groups":[${groupJson(5)}],"groupLimit":10}""") }
                else -> json("""{"acks":1,"executions":0,"ignored":0}""")
            }
        }
        val net = signedIn(server)
        net.memberships.replace(user, mapOf(group to 4))
        val older = net.receiver.onMessage(ProtocolCodec.toFcmData(memberState("11111111-1111-4111-8111-000000000101", groupEpoch = 3)))
        assertEquals(AckStatus.STALE to "MEMBERSHIP_EPOCH", older?.status to older?.reason, "older than mine: stale as it is")
        assertEquals(0, groupsRead)
        val newer = net.receiver.onMessage(ProtocolCodec.toFcmData(memberState("11111111-1111-4111-8111-000000000102", groupEpoch = 5)))
        assertEquals(1, groupsRead, "newer than mine: the groups read again first")
        assertNotEquals("MEMBERSHIP_EPOCH", newer?.reason, "then it passes the check")
        assertEquals(5L, net.memberships.epochs(user)[group])
        server.online = false
        net.memberships.clear(user)
        assertNull(net.receiver.onMessage(ProtocolCodec.toFcmData(memberState("11111111-1111-4111-8111-000000000103", groupEpoch = 5))),
            "a group not known and the groups not readable: held, no STALE ACK")
    }

    /** Low 6: a message for another install is not acknowledged with this session. */
    @Test fun aMessageForAnotherInstallIsNotAcknowledged() = runBlocking {
        val server = Server { json("""{"acks":1,"executions":0,"ignored":0}""") }
        val net = signedIn(server)
        val other = envelope(MessageType.MEMBER_STATE_CHANGED, MemberStateChanged(alarm, OwnStateDto(occurrence, OwnKind.DISMISSED, null, 0, 0, 1, Clock.System.now(), "a")),
            "11111111-1111-4111-8111-000000000104", target = "00000000-0000-4000-8000-0000000000d9")
        assertNull(net.receiver.onMessage(ProtocolCodec.toFcmData(other)))
        assertTrue(server.seen.none { it.path == "/sync/acks" })
    }

    /** M1: what the callback starts is finished in it — the ACK sent before it returns; offline it is handed to WorkManager. */
    @Test fun theAckIsSentInTheCallbackOrHandedToWorkManager() = runBlocking {
        val server = Server { json("""{"acks":1,"executions":0,"ignored":0}""") }
        val net = signedIn(server)
        net.receiver.onMessage(ProtocolCodec.toFcmData(memberState("11111111-1111-4111-8111-000000000105", groupEpoch = null)))
        assertEquals(1, server.seen.count { it.path == "/sync/acks" }, "sent before the callback returned")
        assertTrue(syncWork().isEmpty(), "nothing left over")
        server.online = false
        net.receiver.onMessage(ProtocolCodec.toFcmData(memberState("11111111-1111-4111-8111-000000000106", groupEpoch = null)))
        assertEquals(1, syncWork().size, "offline: handed to WorkManager (network constraint), not to an unprotected scope")
        assertEquals(WorkInfo.State.ENQUEUED, syncWork().single().state)
    }

    /** A fetch hint (via FCM) fetches GET /sync — page after page while hasMore. */
    @Test fun stateTheSyncOwnsFetchesEveryPage() = runBlocking {
        val now = Clock.System.now()
        fun event(id: String, seq: Long) = ProtocolCodec.encodeEnvelope(envelope(MessageType.MEMBER_STATE_CHANGED,
            MemberStateChanged(alarm, OwnStateDto(occurrence, OwnKind.DISMISSED, null, 0, 0, seq, now, "a")), id, seq = seq))
        val server = Server { s ->
            when {
                s.path == "/sync" && s.query.startsWith("cursor=40") -> json("""{"events":[${event("11111111-1111-4111-8111-000000000110", 41)}],"nextCursor":"41","hasMore":true}""")
                s.path == "/sync" && s.query.startsWith("cursor=41") -> json("""{"events":[${event("11111111-1111-4111-8111-000000000111", 42)}],"nextCursor":"42","hasMore":false}""")
                else -> json("""{"acks":1,"executions":0,"ignored":0}""")
            }
        }
        val net = signedIn(server)
        app.larmu.engine.EngineHost.get(context).withLedger { it!!.takeSnapshotCursor(AccountLedger.ns(user), 40, kotlinx.datetime.Clock.System.now()) }
        val hint = envelope(MessageType.SYNC_FETCH_HINT, SyncFetchHint(alarm, 3, 42, SyncFetchReason.PAYLOAD_TOO_LARGE), "11111111-1111-4111-8111-000000000112")
        assertEquals(AckStatus.RECEIVED, net.receiver.onMessage(ProtocolCodec.toFcmData(hint))?.status)
        assertEquals(listOf("cursor=40&limit=100", "cursor=41&limit=100"), server.seen.filter { it.path == "/sync" }.map { it.query }, "both pages")
        assertEquals(42L, net.ledger.cursor(user))
    }

    /** A session that changes during a fetch stops it: nothing is applied or moved for the account that left; it is tried again with the new one. */
    @Test fun aSessionChangeDuringAFetchStopsIt() = runBlocking {
        lateinit var net: AndroidNetwork.Graph
        val server = Server { s ->
            if (s.path == "/sync") {
                net.store.save(SessionStore.Session("s-2", "00000000-0000-4000-8000-0000000000bb", "d-2", 1, Instant.parse("2027-01-01T00:00:00Z"), "민준"))
                json("""{"events":[],"nextCursor":"60","hasMore":false}""")
            } else json("{}")
        }
        net = signedIn(server)
        app.larmu.engine.EngineHost.get(context).withLedger { it!!.takeSnapshotCursor(AccountLedger.ns(user), 40, kotlinx.datetime.Clock.System.now()) }
        assertEquals(SyncFetcher.Result.Failed, net.fetcher.fetch())
        assertEquals(40L, net.ledger.cursor(user), "the account that left keeps its cursor")
    }

    /** Another account signed in on this install uploads the FID again for its own device row. */
    @Test fun anotherAccountUploadsTheFidAgain() = runBlocking {
        val server = Server { s -> json("""{"deviceId":"${s.path.substringAfterLast('/')}","platform":"ANDROID","alarmEnabled":true,"hasPushToken":true,"createdAt":"2026-10-01T00:00:00Z"}""") }
        val net = signedIn(server)
        net.push.registered("fid-1")
        assertTrue(net.push.upload())
        net.account.endHere(user)
        net.store.save(SessionStore.Session("s-2", "00000000-0000-4000-8000-0000000000bb", "00000000-0000-4000-8000-0000000000d2", 1,
            Instant.parse("2027-01-01T00:00:00Z"), "민준"))
        net.push.start()
        assertTrue(net.push.upload())
        assertEquals(listOf("/devices/$device", "/devices/00000000-0000-4000-8000-0000000000d2"), server.seen.filter { it.method == "PATCH" }.map { it.path })
    }

    /** Low 5: FCM dropped messages for this install (onDeletedMessages): read them over REST. */
    @Test fun droppedMessagesAreFetched() = runBlocking {
        val server = Server { s -> if (s.path == "/sync") json("""{"events":[],"nextCursor":"40","hasMore":false}""") else json("{}") }
        val net = signedIn(server)
        app.larmu.engine.EngineHost.get(context).withLedger { it!!.takeSnapshotCursor(AccountLedger.ns(user), 40, kotlinx.datetime.Clock.System.now()) }
        net.receiver.onDeleted()
        assertEquals(1, server.seen.count { it.path == "/sync" })
        assertFalse(syncWork().any { it.state == WorkInfo.State.ENQUEUED })
    }
}
