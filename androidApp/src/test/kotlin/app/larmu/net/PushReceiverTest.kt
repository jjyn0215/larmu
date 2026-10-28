package app.larmu.net

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineHost
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.AckStatus
import app.larmu.shared.protocol.AlarmDelete
import app.larmu.shared.protocol.Channel
import app.larmu.shared.protocol.Envelope
import app.larmu.shared.protocol.MessagePayload
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.OwnStateDto
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SessionRevoked
import app.larmu.shared.protocol.StopOccurrence
import app.larmu.shared.protocol.SyncFetchHint
import app.larmu.shared.protocol.SyncFetchReason
import app.larmu.shared.protocol.EffectSource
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
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * I2 on Android: an FCM data message through the shared validator and reducer into the engine — applied here at once, its ACK
 * queued and sent with the account's rows; held when signed out; stale for an old session; a remote sign-out of this session
 * ending the account here; a fetch hint reading `GET /sync` from the account's cursor; the FID uploaded to the device row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushReceiverTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val device = "00000000-0000-4000-8000-0000000000d1"

    @After fun reset() { AndroidNetwork.resetForTest(); SessionStore.resetForTest(); EngineHost.resetForTest(); app.larmu.ui.AndroidAlarmsPort.resetForTest() }

    private class Seen(val method: String, val path: String, val query: String, val body: String, val auth: String?)

    private class Server(val answer: suspend MockRequestHandleScope.(Seen) -> HttpResponseData) {
        val seen = mutableListOf<Seen>()
        val http = HttpClient(MockEngine { req -> val s = req.seen(); synchronized(seen) { seen += s }; answer(s) })
        private fun HttpRequestData.seen() =
            Seen(method.value, url.encodedPath.removePrefix("/api/v1"), url.encodedQuery, (body as? TextContent)?.text.orEmpty(), headers[HttpHeaders.Authorization])
    }

    private fun MockRequestHandleScope.json(body: String, status: Int = 200) = respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))

    private class FakeChannel : PushChannel {
        val calls = mutableListOf<String>()
        override fun start() { calls += "start" }
        override fun stop() { calls += "stop" }
    }

    private fun signedIn(server: Server, channel: PushChannel = FakeChannel()): AndroidNetwork.Graph {
        val net = AndroidNetwork.installForTest(context, server.http, object : IdTokenSource {
            override suspend fun token(activity: android.app.Activity?, interactive: Boolean) = IdToken.NeedsUser
        }, channel = channel)
        net.store.save(SessionStore.Session("s-1", user, device, 3, Instant.parse("2027-01-01T00:00:00Z"), "지윤"))
        return net
    }

    /** A personal alarm tomorrow at 07:00 here; its occurrence ID. */
    private fun anOccurrence(): Pair<String, String> {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val zone = TimeZone.currentSystemDefault()
        val tomorrow = Clock.System.now().toLocalDateTime(zone).date.plus(1, DateTimeUnit.DAY)
        val host = EngineHost.get(context)
        val alarm = host.call { it.createLocalAlarm(EngineCore.NewAlarm("Wake", ScheduleRule(LocalTime(7, 0), WeekdaySet.NONE, zone.id, tomorrow)))!! }
        val occurrence = host.call { core -> core.status().open.single { it.alarmId == alarm }.occurrenceId }
        return alarm to occurrence
    }

    private fun envelope(type: MessageType, payload: MessagePayload, aggregate: String, eventId: String, seq: Long = 7, epoch: Long = 3) = Envelope(
        ProtocolCodec.SCHEMA_VERSION, eventId, type.channel, type, OccurrenceId.PLAN_ALGORITHM_VERSION, emptyList(), user, device, epoch, null, null, aggregate, 2, seq,
        source = if (type == MessageType.STOP_OCCURRENCE) EffectSource.SELF else null,
        issuedAt = Clock.System.now(), expiresAt = if (type.channel == Channel.COMMAND) Clock.System.now() + 60.seconds else null,
        payload = ProtocolCodec.encodePayload(payload),
    )

    /** Dismissed on another of my devices (SELF): this one must not ring it. */
    private fun stop(alarm: String, occurrence: String, eventId: String, epoch: Long = 3) = envelope(MessageType.STOP_OCCURRENCE,
        StopOccurrence(alarm, occurrence, 1, state = OwnStateDto(occurrence, OwnKind.DISMISSED, null, 0, 0, 1, Clock.System.now(), "action-1")),
        occurrence, eventId, epoch = epoch)

    private fun ackBodies(server: Server) = server.seen.filter { it.path == "/sync/acks" }.flatMap { s ->
        Json.parseToJsonElement(s.body).jsonObject["acks"]!!.jsonArray.map { it.jsonObject["eventId"]!!.jsonPrimitive.content to it.jsonObject["status"]!!.jsonPrimitive.content }
    }

    @Test fun aStopFromAnotherOfMyDevicesIsAppliedHereAndAcknowledged() = runBlocking {
        val server = Server { s -> if (s.path == "/sync/acks") json("""{"acks":1,"executions":0,"ignored":0}""") else json("{}", 404) }
        val net = signedIn(server)
        val (alarm, occurrence) = anOccurrence()
        val eventId = "11111111-1111-4111-8111-000000000001"
        val ack = net.receiver.onMessage(ProtocolCodec.toFcmData(stop(alarm, occurrence, eventId)))
        assertEquals(AckStatus.APPLIED, ack?.status)
        val open = EngineHost.get(context).call { core -> core.status().open.firstOrNull { it.occurrenceId == occurrence } }
        assertTrue(open == null || open.desired != "ARMED", "it does not ring here any more: ${open?.desired}")
        net.flush()
        assertEquals(listOf(eventId to "APPLIED"), ackBodies(server))
        assertEquals("Bearer s-1", server.seen.single { it.path == "/sync/acks" }.auth)
        // The same message again (FCM may repeat it): one ACK row only.
        net.receiver.onMessage(ProtocolCodec.toFcmData(stop(alarm, occurrence, eventId)))
        net.flush()
        assertEquals(1, server.seen.count { it.path == "/sync/acks" })
    }

    @Test fun signedOutNothingIsAppliedAndAnOldSessionIsStale() = runBlocking {
        val server = Server { s -> json("""{"acks":1,"executions":0,"ignored":0}""") }
        val net = signedIn(server)
        val (alarm, occurrence) = anOccurrence()
        val old = net.receiver.onMessage(ProtocolCodec.toFcmData(stop(alarm, occurrence, "11111111-1111-4111-8111-000000000002", epoch = 2)))
        assertEquals(AckStatus.STALE to "SESSION_EPOCH", old?.status to old?.reason, "a message for the session before is never applied")
        assertTrue(EngineHost.get(context).call { core -> core.status().open.any { it.occurrenceId == occurrence } }, "still planned here")
        net.store.clear()
        assertNull(net.receiver.onMessage(ProtocolCodec.toFcmData(stop(alarm, occurrence, "11111111-1111-4111-8111-000000000003"))), "signed out: held, no ACK")
        assertTrue(EngineHost.get(context).call { core -> core.status().open.any { it.occurrenceId == occurrence } })
    }

    @Test fun aSignOutElsewhereEndsTheAccountHere() = runBlocking {
        val server = Server { s -> json("{}", 404) }
        val channel = FakeChannel()
        val net = signedIn(server, channel)
        net.ledger.serverReceive(user, device, true)
        val revoked = envelope(MessageType.SESSION_REVOKED, SessionRevoked(3), device, "11111111-1111-4111-8111-000000000004")
        assertEquals(AckStatus.RECEIVED, net.receiver.onMessage(ProtocolCodec.toFcmData(revoked))?.status)
        assertNull(net.store.session.value, "this session ended here")
        assertNull(net.ledger.receiving(user, device), "with the account's namespace")
        assertEquals(listOf("stop"), channel.calls, "no more FCM for it")
        assertTrue(server.seen.none { it.path == "/sync/acks" }, "nothing sent with a revoked session")
    }

    /** A fetch hint reads `GET /sync` from the cursor: events applied (a command, the account's state — I3-4), ACKs in one row, the cursor moved. */
    @Test fun aFetchHintReadsTheRestIncrementallyFromTheCursor() = runBlocking {
        val (alarm, occurrence) = anOccurrence()
        val stopEvent = ProtocolCodec.encodeEnvelope(stop(alarm, occurrence, "11111111-1111-4111-8111-000000000010", epoch = 3).copy(eventSeq = 41))
        val now = Clock.System.now()
        val upsert = ProtocolCodec.encodeEnvelope(envelope(MessageType.ALARM_DELETE, AlarmDelete(alarm, 3, now, now), alarm, "11111111-1111-4111-8111-000000000011", seq = 42))
        var gone = false
        val server = Server { s ->
            when (s.path) {
                "/sync" -> if (gone) json("""{"code":"FULL_SYNC_REQUIRED","messageKey":"x","requestId":"r"}""", 410)
                    else json("""{"events":[$stopEvent,$upsert],"nextCursor":"42","hasMore":false}""")
                "/sync/acks" -> json("""{"acks":1,"executions":0,"ignored":0}""")
                else -> json("{}", 404)
            }
        }
        val net = signedIn(server)
        net.ledger.start(user, net.store.installationId, 3, device) // the engine rings the account (its state goes there)
        assertEquals(SyncFetcher.Result.Failed, net.fetcher.fetch(), "never synced: a snapshot first (I3-4), not readable here")
        assertTrue(server.seen.none { it.path == "/sync" } && server.seen.any { it.path == "/sync/snapshot" })
        app.larmu.engine.EngineHost.get(context).withLedger { it!!.takeSnapshotCursor(AccountLedger.ns(user), 40, kotlinx.datetime.Clock.System.now()) }
        val hint = envelope(MessageType.SYNC_FETCH_HINT, SyncFetchHint(alarm, 3, 42, SyncFetchReason.PAYLOAD_TOO_LARGE), alarm, "11111111-1111-4111-8111-000000000012")
        assertEquals(AckStatus.RECEIVED, net.receiver.onMessage(ProtocolCodec.toFcmData(hint))?.status)
        val r = assertIs<SyncFetcher.Result.Done>(net.fetcher.fetch())
        assertEquals(2, r.applied, "the stop and the deletion")
        assertEquals("cursor=40&limit=100", server.seen.first { it.path == "/sync" }.query)
        assertEquals(42L, net.ledger.cursor(user))
        net.flush()
        assertTrue(ackBodies(server).contains("11111111-1111-4111-8111-000000000010" to "APPLIED"))
        assertTrue(ackBodies(server).contains("11111111-1111-4111-8111-000000000011" to "APPLIED"))
        gone = true
        assertEquals(SyncFetcher.Result.Failed, net.fetcher.fetch(), "the log moved past the cursor: a snapshot again")
        assertNull(net.ledger.cursor(user))
        assertEquals(2, server.seen.count { it.path == "/sync/snapshot" })
    }

    /** I2: the FID goes to this device's row once per account and FID; a rotation goes again; signed out it waits. */
    @Test fun theInstallationIdGoesToTheDeviceRowOnce() = runBlocking {
        val server = Server { s ->
            if (s.path == "/devices/$device") json("""{"deviceId":"$device","platform":"ANDROID","alarmEnabled":true,"hasPushToken":true,"createdAt":"2026-10-01T00:00:00Z"}""")
            else json("{}", 404)
        }
        val channel = FakeChannel()
        val net = signedIn(server, channel)
        net.push.start()
        assertEquals(listOf("start"), channel.calls)
        net.push.registered("fid-1")
        assertTrue(net.push.upload())
        assertTrue(net.push.upload())
        val patches = server.seen.filter { it.path == "/devices/$device" }
        assertEquals(1, patches.size, "once")
        assertEquals("PATCH" to "fid-1", patches.single().method to Json.parseToJsonElement(patches.single().body).jsonObject["pushToken"]!!.jsonPrimitive.content)
        net.push.registered("fid-2") // rotated
        assertTrue(net.push.upload())
        assertEquals("fid-2", Json.parseToJsonElement(server.seen.last { it.path == "/devices/$device" }.body).jsonObject["pushToken"]!!.jsonPrimitive.content)
        net.account.endHere(user)
        assertEquals(listOf("start", "stop"), channel.calls, "the account ended: unregistered")
        assertFalse(net.push.upload(), "signed out: nothing sent")
        assertEquals("fid-2", net.push.address)
    }

    /**
     * I3-4: an account alarm from the sync is armed here; this device's receiving turned off through the network's ledger (the
     * devices screen queued an off) disarms it at once, the server's answer turning it back on arms it again.
     */
    @Test fun theAccountsAlarmFollowsThisDevicesReceiving() = runBlocking {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val net = signedIn(Server { json("{}", 404) })
        net.ledger.start(user, net.store.installationId, 3, device)
        val zone = TimeZone.currentSystemDefault()
        val alarm = "00000000-0000-4000-8000-0000000a1a42"
        val definition = app.larmu.shared.protocol.AlarmDefinitionDto(alarm, app.larmu.shared.domain.AlarmScope.PERSONAL, user, null, "Gym", 2,
            app.larmu.shared.protocol.ScheduleDto(1, Clock.System.now(), LocalTime(7, 0), 127, zone.id, Clock.System.now().toLocalDateTime(zone).date, enabled = true))
        val upsert = envelope(MessageType.ALARM_UPSERT, app.larmu.shared.protocol.AlarmUpsert(definition), alarm, "11111111-1111-4111-8111-000000000030")
        assertEquals(AckStatus.APPLIED, net.receiver.onMessage(ProtocolCodec.toFcmData(upsert))?.status)
        val ns = AccountLedger.ns(user)
        val engine = EngineHost.get(context)
        fun reserved() = engine.withLedger { it!!.reservations(ns).size }
        assertTrue(reserved() > 0, "the account's alarm is armed here")
        assertTrue(net.ledger.queueOff(user, app.larmu.storage.RevocationKind.DEVICE_RECEIVE_OFF, device, """{"alarmEnabled":false}""", "off-key-1"))
        assertEquals(0, reserved(), "off: nothing of the account is armed here")
        net.ledger.serverReceive(user, device, true)
        assertEquals(0, reserved(), "the queued off still wins over the server's value")
        val outbox = net.ledger.outbox(user)
        outbox.fail(outbox.due(Clock.System.now() + 60.seconds, 10).single(), 404, "NOT_FOUND", Clock.System.now()) // refused for good
        assertTrue(reserved() > 0, "on again: the server's value stands")
    }
}
