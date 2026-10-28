package app.larmu.net

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import app.larmu.client.ApiResult
import app.larmu.engine.EngineHost
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.Participation
import app.larmu.shared.protocol.Envelope
import app.larmu.shared.protocol.MemberStateChanged
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.OwnStateDto
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.SessionRevoked
import app.larmu.storage.RevocationKind
import app.larmu.storage.RevocationOutboxApi
import app.larmu.ui.platform.AccountEnd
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
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.hours
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * S1-d5 on Android: a session the account ended on purpose is never renewed — a 401 SESSION_REVOKED or the SESSION_REVOKED
 * push ends the account here (once, only for the session still here) and keeps the reason for the person to be told; a deleted
 * account leaves nothing queued. And the WorkManager side of FCM (I2 review Low c/d): what it does, when it retries, a fetch
 * asked for kept across replaced requests; an incremental fetch that has to wait keeps its cursor.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(RevocationOutboxApi::class)
class SessionEndTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val device = "00000000-0000-4000-8000-0000000000d1"
    private val group = "00000000-0000-4000-8000-00000000f00d"
    private val alarm = "00000000-0000-4000-8000-0000000a1a41"

    @Before fun testWorkManager() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
    }

    @After fun reset() { AndroidNetwork.resetForTest(); SessionStore.resetForTest(); EngineHost.resetForTest() }

    private class Seen(val method: String, val path: String, val auth: String?)

    private class Server(var online: Boolean = true, val answer: suspend MockRequestHandleScope.(Seen) -> HttpResponseData) {
        val seen = mutableListOf<Seen>()
        val http = HttpClient(MockEngine { req ->
            if (!online) throw java.io.IOException("offline")
            val s = req.seen(); synchronized(seen) { seen += s }; answer(s)
        })
        private fun HttpRequestData.seen() = Seen(method.value, url.encodedPath.removePrefix("/api/v1"), headers[HttpHeaders.Authorization])
    }

    private fun MockRequestHandleScope.json(body: String, status: Int = 200) = respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))
    private fun revoked(reason: String?) = """{"code":"SESSION_REVOKED","messageKey":"x","requestId":"r"${reason?.let { ",\"reason\":\"$it\"" } ?: ""}}"""

    private val asked = mutableListOf<Boolean>()
    private fun signedIn(server: Server, channel: PushChannel = AndroidNetwork.NoPush): AndroidNetwork.Graph {
        val net = AndroidNetwork.installForTest(context, server.http, object : IdTokenSource {
            override suspend fun token(activity: android.app.Activity?, interactive: Boolean): IdToken { asked += interactive; return IdToken.Fresh("id", "지윤", null, "sub-1") }
        }, channel = channel)
        net.store.save(SessionStore.Session("s-1", user, device, 3, Instant.parse("2027-01-01T00:00:00Z"), "지윤", "sub-1"))
        return net
    }

    /** A 401 SESSION_REVOKED is not renewed: the account ends here, the off stays for its next login, the reason is kept to tell. */
    @Test fun aRevokedSessionEndsTheAccountHereWithItsReason() = runBlocking {
        val server = Server { s -> if (s.path == "/account/profile") json(revoked("DEVICE_REMOVED"), 401) else json("{}", 404) }
        val net = signedIn(server)
        net.ledger.queueOff(user, RevocationKind.SHARE_OFF, group, """{"shareResponse":false,"baseShareRevision":"1"}""", "off-key-1")
        val r = assertIs<ApiResult.Failure>(net.api.profile())
        assertTrue(r.revokedSession)
        assertEquals("DEVICE_REMOVED", r.revokeReason)
        assertTrue(asked.isEmpty() && server.seen.none { it.path == "/devices" }, "never renewed: a renewal would register this device again")
        assertNull(net.store.session.value, "the account ended here")
        assertEquals(AccountEnd(AccountEnd.Reason.DEVICE_REMOVED), net.ended.value, "the reason, to tell the person")
        assertTrue(net.ledger.offPending(user, RevocationKind.SHARE_OFF, group), "the off waits for the same account's next login")
        // Told: gone. Another answer for the ended session changes nothing.
        AndroidAccountPort(org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get(), net).acknowledgeEnd()
        assertNull(net.ended.value)
        net.account.sessionRevoked(app.larmu.client.SessionCredentials("s-1", user), "SIGNED_OUT")
        assertNull(net.ended.value, "once")
    }

    /** A revocation answer for a session that is no longer this device's (another account signed in since) is ignored. */
    @Test fun anOldSessionsRevocationIsIgnored() = runBlocking {
        val net = signedIn(Server { json("{}", 404) })
        net.store.save(SessionStore.Session("s-2", "00000000-0000-4000-8000-0000000000bb", "d-2", 1, Instant.parse("2027-01-01T00:00:00Z"), "민준"))
        net.account.sessionRevoked(app.larmu.client.SessionCredentials("s-1", user), "REMOTE_SIGN_OUT")
        assertEquals("s-2", net.store.session.value?.token)
        assertNull(net.ended.value)
    }

    /** A deleted account sends nothing ever again: its queued rows go too. The push's reason is told the same way. */
    @Test fun aDeletedAccountLeavesNothingQueuedAndThePushSaysWhy() = runBlocking {
        val net = signedIn(Server { json("{}", 404) })
        net.ledger.queueOff(user, RevocationKind.SHARE_OFF, group, """{"shareResponse":false,"baseShareRevision":"1"}""", "off-key-1")
        val push = Envelope(ProtocolCodec.SCHEMA_VERSION, "11111111-1111-4111-8111-000000000201", MessageType.SESSION_REVOKED.channel, MessageType.SESSION_REVOKED,
            OccurrenceId.PLAN_ALGORITHM_VERSION, emptyList(), user, device, 3, null, null, device, 4, 9, issuedAt = Clock.System.now(),
            payload = ProtocolCodec.encodePayload(SessionRevoked(3, "ACCOUNT_DELETED")))
        net.receiver.onMessage(ProtocolCodec.toFcmData(push))
        assertNull(net.store.session.value)
        assertEquals(AccountEnd(AccountEnd.Reason.ACCOUNT_DELETED), net.ended.value)
        assertFalse(net.ledger.offPending(user, RevocationKind.SHARE_OFF, group), "nothing left to send for a deleted account")
    }

    private fun revokedPush(reason: String) = ProtocolCodec.toFcmData(Envelope(ProtocolCodec.SCHEMA_VERSION, "11111111-1111-4111-8111-000000000204",
        MessageType.SESSION_REVOKED.channel, MessageType.SESSION_REVOKED, OccurrenceId.PLAN_ALGORITHM_VERSION, emptyList(), user, device, 3, null, null, device, 4, 9,
        issuedAt = Clock.System.now(), payload = ProtocolCodec.encodePayload(SessionRevoked(3, reason))))

    /** Counts the account's ends here (each one unregisters FCM). */
    private class Ends : PushChannel {
        val stops = AtomicInteger()
        override fun start() = Unit
        override fun stop() { stops.incrementAndGet() }
    }

    /** The engine thread held until [release]: what reaches it waits there, in order. */
    private fun holdEngine(): CountDownLatch = CountDownLatch(1).also { held -> EngineHost.get(context).submit { held.await() } }

    /**
     * I3-3 review L1: the push and a 401 SESSION_REVOKED for the same session, together — each past its own check before the other
     * ended anything — end the account here once.
     */
    @Test fun a401AndThePushTogetherEndTheAccountOnce() = runBlocking {
        val ends = Ends()
        val net = signedIn(Server { json("{}", 404) }, ends)
        net.ledger.start(user, net.store.installationId, 3, device)
        val held = holdEngine()
        val push = thread { net.receiver.onMessage(revokedPush("DEVICE_REMOVED")) } // waits in the engine with its validation
        Thread.sleep(300)
        val answer = thread { runBlocking { net.account.sessionRevoked(app.larmu.client.SessionCredentials("s-1", user), "DEVICE_REMOVED") } }
        Thread.sleep(300)
        held.countDown()
        push.join(10_000); answer.join(10_000)
        assertEquals(1, ends.stops.get(), "ended once")
        assertNull(net.store.session.value)
        assertNull(EngineHost.get(context).call { it.accountNamespace() })
        assertEquals(AccountEnd(AccountEnd.Reason.DEVICE_REMOVED), net.ended.value)
    }

    /** L1: the push validated against the old session, the same account signed in again before it ends anything: the new session stays. */
    @Test fun aLateRevocationOfTheOldSessionLeavesTheNewOne() = runBlocking {
        val ends = Ends()
        val net = signedIn(Server { json("{}", 404) }, ends)
        net.ledger.start(user, net.store.installationId, 3, device)
        val held = holdEngine()
        val push = thread { net.receiver.onMessage(revokedPush("REMOTE_SIGN_OUT")) } // checked against s-1 (epoch 3)
        Thread.sleep(300)
        net.store.save(SessionStore.Session("s-2", user, device, 4, Instant.parse("2027-01-01T00:00:00Z"), "지윤", "sub-1")) // signed in again meanwhile
        held.countDown()
        push.join(10_000)
        assertEquals("s-2", net.store.session.value?.token, "the new session stays")
        assertEquals(0, ends.stops.get())
        assertNull(net.ended.value)
        assertEquals(0L, EngineHost.get(context).withLedger { it!!.outboxCount(AccountLedger.ns(user), "PENDING") }, "and no ACK for the old session's message")
    }

    /**
     * I3-3 review L4: an account signed in before I3-3 has no session row in the engine until the start's align. A leave's answer
     * before it keeps the alarm's copy: whether the account is signed in is the session store's to say.
     */
    @Test fun aLeavesAnswerBeforeTheAlignKeepsItsCopy() = runBlocking {
        val net = signedIn(Server { json("{}", 404) })
        val ns = AccountLedger.ns(user)
        val joined = Participation(alarm, user, true, 3, 1, 10, ActionScope.CONSENTED_GROUP, ActionScope.SELF_DEVICES, allowRemoteDismiss = true, dismissConsentEpoch = 2)
        val engine = EngineHost.get(context)
        engine.withLedger { l -> l!!.saveConsent(ns, LocalConsent(joined)); l.queueOptOut(ns, joined, "optout-key-1", Clock.System.now()) }
        val outbox = net.ledger.outbox(user)
        outbox.completeOptOut(outbox.due(Clock.System.now() + 1.hours, 10).single(), ParticipationDto.from(joined.copy(optedIn = false, revision = 4)))
        assertEquals(false, engine.withLedger { it!!.loadConsent(ns, alarm, user)?.confirmed?.optedIn }, "the answer is the alarm's copy now")
    }

    /**
     * I3-3 review L2: the start's align takes the session as it is when it runs. Installed before I3-3 (a session, no account in
     * the engine), it starts the account with this device's ID. In a process woken by the revocation push, which ends the account
     * before the align launched at start gets to run, the account stays ended.
     */
    @Test fun theAlignTakesTheSessionAsItIsWhenItRuns() = runBlocking {
        val net = signedIn(Server { json("{}", 404) })
        val engine = EngineHost.get(context)
        assertNull(engine.call { it.accountNamespace() }, "upgraded: the engine does not know the account yet")
        net.account.align()
        assertEquals(AccountLedger.ns(user), engine.call { it.accountNamespace() })
        assertEquals(device, engine.withLedger { it!!.session(AccountLedger.ns(user))?.device_id })
        net.receiver.onMessage(revokedPush("REMOTE_SIGN_OUT"))
        net.account.align()
        assertNull(engine.call { it.accountNamespace() }, "not brought back")
        assertNull(net.store.session.value)
    }

    /** L2: the engine still rings an account whose session went because it was deleted (the process died in between): nothing kept. */
    @Test fun theAlignEndsADeletedAccountWithNothingQueued() = runBlocking {
        val net = signedIn(Server { json("{}", 404) })
        net.ledger.start(user, net.store.installationId, 3, device)
        net.ledger.queueOff(user, RevocationKind.SHARE_OFF, group, """{"shareResponse":false,"baseShareRevision":"1"}""", "off-key-1")
        net.store.clear(deleted = true)
        net.account.align()
        assertNull(EngineHost.get(context).call { it.accountNamespace() })
        assertFalse(net.ledger.offPending(user, RevocationKind.SHARE_OFF, group), "nothing left to send for a deleted account")
    }

    /** L1: a renewal whose session was revoked while it waited for the server keeps nothing — the issued session is revoked. */
    @Test fun aRenewalOfASessionRevokedMeanwhileIsNotKept() = runBlocking {
        lateinit var net: AndroidNetwork.Graph
        val server = Server { s ->
            when (s.method to s.path) {
                "POST" to "/devices" -> {
                    net.account.revokedHere("s-1", "REMOTE_SIGN_OUT") // the push, while the renewal waits for its answer
                    json("""{"device":{"deviceId":"$device","platform":"ANDROID","alarmEnabled":true,"hasPushToken":false,"createdAt":"2026-10-01T00:00:00Z"},""" +
                        """"session":{"userId":"$user","deviceId":"$device","sessionToken":"s-2","sessionEpoch":"4","expiresAt":"2027-01-01T00:00:00Z"}}""")
                }
                else -> json("{}")
            }
        }
        net = signedIn(server)
        net.ledger.start(user, net.store.installationId, 3, device)
        assertFalse(net.account.reauthenticate(app.larmu.client.SessionCredentials("s-1", user)))
        assertNull(net.store.session.value, "not signed in again by the renewal")
        assertNull(EngineHost.get(context).call { it.accountNamespace() })
        assertEquals(listOf("POST /sessions/revoke" to "Bearer s-2"), server.seen.filter { it.auth == "Bearer s-2" }.map { "${it.method} ${it.path}" to it.auth },
            "the issued session revoked; the device row stays")
    }

    private fun MockRequestHandleScope.login(token: String, epoch: Long) = json(
        """{"device":{"deviceId":"$device","platform":"ANDROID","alarmEnabled":true,"hasPushToken":false,"createdAt":"2026-10-01T00:00:00Z"},""" +
            """"session":{"userId":"$user","deviceId":"$device","sessionToken":"$token","sessionEpoch":"$epoch","expiresAt":"2027-01-01T00:00:00Z"}}""")

    /** Every request with s-1 is expired (401 UNAUTHENTICATED, not revoked): the client renews to s-2 without a screen. */
    private fun renewingServer(answer: suspend MockRequestHandleScope.(Seen) -> HttpResponseData) = Server { s ->
        when {
            s.method == "POST" && s.path == "/devices" -> login("s-2", 4)
            s.auth != "Bearer s-2" -> json("""{"code":"UNAUTHENTICATED","messageKey":"x","requestId":"r"}""", 401)
            else -> answer(s)
        }
    }

    /**
     * 2c54555 re-review N1: this device's own sign-out ends the account here even when a renewal replaced its session meanwhile
     * (an expired 401 while the queued rows went): the session it revoked on the server is the renewed one, and no "signed out"
     * notice follows (PRD 72: the screen that signed out says it).
     */
    @Test fun aSignOutWhoseSessionWasRenewedMeanwhileStillEndsHere() = runBlocking {
        val server = renewingServer { s ->
            when (s.path) {
                "/sync/acks" -> json("""{"acks":1,"executions":0,"ignored":0}""")
                "/sessions/revoke" -> respond("", HttpStatusCode.NoContent)
                else -> json("{}", 404)
            }
        }
        val net = signedIn(server)
        net.ledger.start(user, net.store.installationId, 3, device)
        net.ledger.queueAcks(user, 3, listOf(app.larmu.shared.protocol.AckRequest("11111111-1111-4111-8111-000000000205", app.larmu.shared.protocol.AckStatus.APPLIED)))
        net.account.signOut()
        assertEquals(listOf("/sync/acks" to "Bearer s-1", "/devices" to null, "/sync/acks" to "Bearer s-2", "/sessions/revoke" to "Bearer s-2"),
            server.seen.map { it.path to it.auth }, "renewed while the queued row went; the renewed session is revoked")
        assertNull(net.store.session.value, "signed out here")
        assertNull(EngineHost.get(context).call { it.accountNamespace() })
        assertNull(net.ended.value, "no notice for this device's own sign-out")
    }

    /** N1: the same for this device's own account deletion — accepted with a renewed session, the account still ends here, nothing kept. */
    @Test fun aDeletionWhoseSessionWasRenewedMeanwhileStillEndsHere() = runBlocking {
        val server = renewingServer { s ->
            if (s.path == "/account/deletion") json("""{"jobId":"del-1","status":"ACCEPTED","statusToken":"st","acceptedAt":"2026-10-25T10:00:00Z"}""", 202)
            else json("{}", 404)
        }
        val net = signedIn(server)
        net.ledger.start(user, net.store.installationId, 3, device)
        net.ledger.queueOff(user, RevocationKind.SHARE_OFF, group, """{"shareResponse":false,"baseShareRevision":"1"}""", "off-key-1")
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val files = object : app.larmu.ui.platform.FileSavePort { override suspend fun save(suggestedName: String, mimeType: String, bytes: ByteArray) = true }
        val port = app.larmu.ui.AndroidRightsPort(activity, files, app.larmu.ui.AndroidHistoryPort(context), net, pollEvery = kotlin.time.Duration.ZERO)
        assertEquals(app.larmu.ui.platform.RightsResult.Done, port.requestDeletion(emptyMap()))
        assertEquals("Bearer s-2", server.seen.last { it.path == "/account/deletion" }.auth)
        assertNull(net.store.session.value, "signed out here")
        assertFalse(net.ledger.offPending(user, RevocationKind.SHARE_OFF, group), "a deleted account keeps nothing queued")
        assertNull(net.ended.value)
    }

    /**
     * b49b659 re-review L-a: while this device signs out, another request's 401 SESSION_REVOKED (its own revocation, just taken)
     * ends the account without the "signed out" notice — the screen that signed out says it (PRD 72). The same during its deletion.
     */
    @Test fun aRevocationReportDuringThisDevicesOwnSignOutTellsNothing() = runBlocking {
        lateinit var net: AndroidNetwork.Graph
        val server = Server { s ->
            if (s.path == "/sessions/revoke") {
                net.account.sessionRevoked(app.larmu.client.SessionCredentials("s-1", user), "SIGNED_OUT") // another request's 401, meanwhile
                respond("", HttpStatusCode.NoContent)
            } else json("{}", 404)
        }
        net = signedIn(server)
        net.ledger.start(user, net.store.installationId, 3, device)
        net.account.signOut()
        assertNull(net.store.session.value)
        assertNull(EngineHost.get(context).call { it.accountNamespace() })
        assertNull(net.ended.value, "no notice for this device's own sign-out")
    }

    @Test fun aRevocationReportDuringThisDevicesOwnDeletionTellsNothing() = runBlocking {
        lateinit var net: AndroidNetwork.Graph
        val server = Server { s ->
            if (s.path == "/account/deletion") {
                net.account.sessionRevoked(app.larmu.client.SessionCredentials("s-1", user), "ACCOUNT_DELETED")
                json("""{"jobId":"del-1","status":"ACCEPTED","statusToken":"st","acceptedAt":"2026-10-25T10:00:00Z"}""", 202)
            } else json("{}", 404)
        }
        net = signedIn(server)
        net.ledger.start(user, net.store.installationId, 3, device)
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val files = object : app.larmu.ui.platform.FileSavePort { override suspend fun save(suggestedName: String, mimeType: String, bytes: ByteArray) = true }
        val port = app.larmu.ui.AndroidRightsPort(activity, files, app.larmu.ui.AndroidHistoryPort(context), net, pollEvery = kotlin.time.Duration.ZERO)
        assertEquals(app.larmu.ui.platform.RightsResult.Done, port.requestDeletion(emptyMap()))
        assertNull(net.store.session.value)
        assertNull(net.ended.value, "the deletion screen says it")
    }

    /** I3-4 re-review Low: an FCM message's ACK goes to the namespace of the session it was checked with only. */
    @Test fun aMessagesAckIsKeptOnlyForTheSessionThatCheckedIt() = runBlocking {
        val net = signedIn(Server(online = false) { json("{}", 404) }) // offline: a queued ACK stays queued
        net.ledger.start(user, net.store.installationId, 3, device)
        val held = holdEngine()
        val push = thread { net.receiver.onMessage(revokedPush("REMOTE_SIGN_OUT").let { data ->
            // Not a revocation of this session (another epoch): an ordinary RECEIVED message of epoch 3.
            ProtocolCodec.toFcmData(Envelope(ProtocolCodec.SCHEMA_VERSION, "11111111-1111-4111-8111-000000000206", MessageType.SYNC_FETCH_HINT.channel,
                MessageType.SYNC_FETCH_HINT, OccurrenceId.PLAN_ALGORITHM_VERSION, emptyList(), user, device, 3, null, null, device, 1, 9,
                issuedAt = Clock.System.now(), payload = ProtocolCodec.encodePayload(app.larmu.shared.protocol.SyncFetchHint(device, 1, 9, "PAYLOAD_TOO_LARGE"))))
        }) }
        Thread.sleep(300)
        // Signed out and in again (the same account, a new session) while the message was being checked.
        net.store.save(SessionStore.Session("s-2", user, device, 4, Instant.parse("2027-01-01T00:00:00Z"), "지윤", "sub-1"))
        val installation = net.store.installationId
        EngineHost.get(context).submit { it.signIn(user, installation, 4, device) } // queued behind the message's check, before its ACK
        held.countDown()
        push.join(10_000)
        assertEquals(0L, EngineHost.get(context).withLedger { it!!.outboxCount(AccountLedger.ns(user), "PENDING") }, "its ACK is not the new session's")
    }

    // ---------------- WorkManager (I2 review Low c/d) ----------------

    private fun worker() = TestListenableWorkerBuilder<AccountSyncWorker>(context).build()

    @Test fun theWorkerSucceedsRetriesAndKeepsAFetchAskedFor() = runBlocking {
        val server = Server { s ->
            when (s.path) {
                "/sync" -> json("""{"events":[],"nextCursor":"40","hasMore":false}""")
                "/sync/acks" -> json("""{"acks":1,"executions":0,"ignored":0}""")
                else -> json("{}", 404)
            }
        }
        val net = signedIn(server)
        net.ledger.start(user, net.store.installationId, 3, device)
        app.larmu.engine.EngineHost.get(context).withLedger { it!!.takeSnapshotCursor(AccountLedger.ns(user), 40, kotlinx.datetime.Clock.System.now()) }
        net.ledger.queueAcks(user, 3, listOf(app.larmu.shared.protocol.AckRequest("11111111-1111-4111-8111-000000000202", app.larmu.shared.protocol.AckStatus.APPLIED)))
        AccountSyncWorker.enqueue(context, fetch = true)
        AccountSyncWorker.enqueue(context, fetch = false) // replaces the request, never the fetch asked for
        server.online = false
        assertEquals(ListenableWorker.Result.retry(), worker().doWork(), "offline: again later")
        assertTrue(AccountSyncWorker.fetchPending(context), "the fetch still asked for")
        server.online = true
        Thread.sleep(2_100) // the ACK row's own first backoff (≤ 2 s) runs out, as WorkManager's retry delay (≥ 30 s) would let it
        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        assertEquals(listOf("/sync/acks", "/sync"), server.seen.map { it.path }, "the queued ACK, then the fetch")
        assertFalse(AccountSyncWorker.fetchPending(context), "done")
        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        assertEquals(1, server.seen.count { it.path == "/sync" }, "a fetch only when asked for")
        net.store.clear()
        assertEquals(ListenableWorker.Result.success(), worker().doWork(), "signed out: nothing to do")
    }

    /** An incremental fetch that has to wait (a group not readable) keeps its cursor before the event and fails, to be tried again. */
    @Test fun aFetchThatHasToWaitKeepsItsCursor() = runBlocking {
        val occurrence = OccurrenceId.of(alarm, 1, Instant.parse("2026-10-26T22:00:00Z"))
        val event = ProtocolCodec.encodeEnvelope(Envelope(ProtocolCodec.SCHEMA_VERSION, "11111111-1111-4111-8111-000000000203", MessageType.MEMBER_STATE_CHANGED.channel,
            MessageType.MEMBER_STATE_CHANGED, OccurrenceId.PLAN_ALGORITHM_VERSION, emptyList(), user, device, 3, group, 5, alarm, 2, 41,
            issuedAt = Clock.System.now(),
            payload = ProtocolCodec.encodePayload(MemberStateChanged(alarm, OwnStateDto(occurrence, app.larmu.shared.domain.OwnKind.DISMISSED, null, 0, 0, 1, Clock.System.now(), "a")))))
        val server = Server { s ->
            when (s.path) {
                "/sync" -> json("""{"events":[$event],"nextCursor":"41","hasMore":false}""")
                "/groups" -> json("""{"code":"UNAVAILABLE","messageKey":"x","requestId":"r"}""", 503)
                else -> json("{}", 404)
            }
        }
        val net = signedIn(server)
        app.larmu.engine.EngineHost.get(context).withLedger { it!!.takeSnapshotCursor(AccountLedger.ns(user), 40, kotlinx.datetime.Clock.System.now()) }
        assertEquals(SyncFetcher.Result.Failed, net.fetcher.fetch())
        assertEquals(40L, net.ledger.cursor(user), "not past the event that waits")
    }
}
