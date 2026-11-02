package app.larmu.client

import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.SharingDto
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.Instant
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** P9 outbox sender over a fake store that applies the shared rule like `LocalLedger.fail` (MockEngine). */
class OutboxSenderTest {
    private val t0 = Instant.parse("2026-10-20T06:00:00Z")
    private val revocations = setOf("CONSENT_REVOKE", "DEVICE_RECEIVE_OFF", "SHARE_OFF")

    class Row(val entry: OutboxEntry, var status: String = "PENDING", var next: Instant, var lastStatus: Int? = null, var refused: Boolean = false)

    inner class FakeStore(override val ownerUserId: String = USER) : OutboxStore {
        val rows = mutableListOf<Row>()
        var receiveOffUnderFence: Boolean? = null
        var fence: ReceiveReadFence? = null
        val answers = mutableListOf<Pair<String, Any>>()
        var expedited = 0
        fun add(kind: String, aggregate: String, payload: String = "{}", key: String = "key-${rows.size + 1}-$kind") =
            Row(OutboxEntry(rows.size + 1L, key, kind, aggregate, payload, 0, kind in revocations), next = t0).also { rows += it }
        fun row(kind: String) = rows.single { it.entry.kind == kind }
        override fun due(now: Instant, limit: Int) = rows.filter { it.status == "PENDING" && it.next <= now }
            .sortedBy { when { it.entry.revocation -> 0; it.entry.kind == "SESSION_REVOKE" -> 2; else -> 1 } }.take(limit).map { it.entry }
        private fun end(entry: OutboxEntry, answer: Any) { rows.single { it.entry.id == entry.id }.status = "DONE"; answers += entry.kind to answer }
        override fun complete(entry: OutboxEntry, answer: String) = end(entry, answer)
        override fun completeConsentRevoke(entry: OutboxEntry, answer: ParticipationDto) = end(entry, answer)
        override fun completeReceiveOff(entry: OutboxEntry, answer: DeviceDto) { receiveOffUnderFence = fence?.locked; end(entry, answer) }
        override fun completeShareOff(entry: OutboxEntry, answer: SharingDto) = end(entry, answer)
        override fun completeOptOut(entry: OutboxEntry, answer: ParticipationDto) = end(entry, answer)
        /** I3-5: what a write's answer was (status, body); a 2xx ends it DONE, a final refusal DEAD. */
        val writeAnswers = mutableListOf<Pair<Int, String>>()
        override fun answerAlarmWrite(entry: OutboxEntry, status: Int, body: String): Boolean {
            writeAnswers += status to body
            rows.single { it.entry.id == entry.id }.status = if (status in 200..299) "DONE" else "DEAD"
            return true
        }
        override fun fail(entry: OutboxEntry, status: Int?, error: String, nextAttemptAt: Instant): Boolean {
            val row = rows.single { it.entry.id == entry.id }
            val ends = ApiStatus.endsRow(entry.revocation, status)
            row.lastStatus = status
            if (ends) row.status = "DEAD" else { row.next = nextAttemptAt; row.refused = row.refused || ApiStatus.refused(entry.revocation, status) }
            rows[rows.indexOf(row)] = Row(entry.copy(attempt = entry.attempt + 1), row.status, row.next, row.lastStatus, row.refused)
            return ends
        }
        override fun expediteRevocations(now: Instant) { expedited++; rows.filter { it.entry.revocation && it.status == "PENDING" && it.next > now }.forEach { it.next = now } }
        override fun drop(entry: OutboxEntry, reason: String) {
            check(!entry.revocation) { "a revocation is never dropped" }
            rows.single { it.entry.id == entry.id }.status = "DEAD"; answers += entry.kind to reason
        }
    }

    private fun sharing() = """{"groupId":"$GROUP","shareResponse":false,"shareRevision":"6"}"""

    /** M4 착수 조건 3: each revocation's 2xx body reaches the ledger with the row's end; every kind goes to its route, revocations first. */
    @Test fun answersReachTheLedgerTogetherWithTheRowsEnd() = runTest {
        val store = FakeStore()
        store.add("ACTION", OCCURRENCE, """{"actionId":"a"}""")
        store.add("SESSION_REVOKE", DEVICE, """{"scope":"CURRENT"}""")
        store.add("CONSENT_REVOKE", ALARM, """{"type":"DISMISS"}""")
        store.add("DEVICE_RECEIVE_OFF", DEVICE, """{"alarmEnabled":false}""")
        store.add("SHARE_OFF", GROUP, """{"shareResponse":false,"baseShareRevision":"5"}""")
        store.add("ACK", DEVICE, """{"acks":[]}""")
        store.add("IMPORT", USER, """{"importId":"i","alarms":[]}""")
        val server = MockServer { s ->
            when {
                s.path.endsWith("/consents/revoke") -> json(participation())
                s.path == "/devices/$DEVICE" -> json(device(enabled = false))
                s.path.endsWith("/sharing") -> json(sharing())
                s.path == "/sessions/revoke" -> respondNoContent()
                s.path == "/imports" -> json("""{"importId":"i","items":[]}""")
                else -> json("""{"ok":true}""")
            }
        }
        val api = server.api()
        store.fence = api.receiveFence
        val report = OutboxSender(api, store, FixedClock(t0)).flush()
        assertEquals(OutboxSender.Report(7, 0, 0, 0, null), report)
        assertEquals(true, store.receiveOffUnderFence, "a receive-off's answer is stored under the fence (M4 착수 조건 1)")
        assertEquals(listOf("POST /alarms/$ALARM/consents/revoke", "PATCH /devices/$DEVICE", "PUT /groups/$GROUP/members/me/sharing",
            "POST /occurrences/$OCCURRENCE/actions", "POST /sync/acks", "POST /imports", "POST /sessions/revoke"), server.seen.map { "${it.method} ${it.path}" })
        assertEquals(store.rows.sortedBy { when { it.entry.revocation -> 0; it.entry.kind == "SESSION_REVOKE" -> 2; else -> 1 } }.map { it.entry.idempotencyKey },
            server.seen.map { it.headers["Idempotency-Key"] }, "each row's own key")
        assertEquals("""{"type":"DISMISS"}""", server.seen.first().body)
        val answers = store.answers.toMap()
        assertEquals(13L, (answers.getValue("CONSENT_REVOKE") as ParticipationDto).revision)
        assertEquals(false, (answers.getValue("DEVICE_RECEIVE_OFF") as DeviceDto).alarmEnabled)
        assertEquals(6L, (answers.getValue("SHARE_OFF") as SharingDto).shareRevision)
        assertEquals("", answers.getValue("SESSION_REVOKE"))
        assertTrue(store.rows.all { it.status == "DONE" })
    }

    /** FR-025 / PRD 6.4: a revocation ends only on 403/404/410; a refusal keeps it (6-hour cap); an ordinary row ends on a refusal. */
    @Test fun failuresGoToTheStoreWithTheirStatus() = runTest {
        val store = FakeStore()
        val refused = store.add("CONSENT_REVOKE", ALARM)
        val gone = store.add("SHARE_OFF", GROUP)
        val rejected = store.add("ACTION", OCCURRENCE)
        val server = MockServer { s ->
            when {
                s.path.endsWith("/consents/revoke") -> json("""{"code":"INVALID_TYPE","messageKey":"x","requestId":"r"}""", 400)
                s.path.endsWith("/sharing") -> json("""{"code":"NOT_A_MEMBER","messageKey":"x","requestId":"r"}""", 404)
                else -> json("""{"code":"NOT_STARTED","messageKey":"x","requestId":"r"}""", 422)
            }
        }
        val report = OutboxSender(server.api(), store, FixedClock(t0), Random(7)).flush()
        assertEquals(OutboxSender.Report(0, 3, 2, 0, null), report)
        assertEquals(listOf("PENDING", "DEAD", "DEAD"), listOf(refused, gone, rejected).map { r -> store.rows.single { it.entry.id == r.entry.id }.status })
        val kept = store.rows.single { it.entry.id == refused.entry.id }
        assertTrue(kept.refused && kept.lastStatus == 400)
        assertTrue(kept.next > t0 && kept.next <= t0 + 6.hours, "${kept.next}")
    }

    /**
     * The same key's first request still running (409 IDEMPOTENCY_IN_PROGRESS) says nothing about the row: it stays and asks again,
     * revocations not counted as refused; the other rows go on. A 408 is a retry for a write too (ApiStatus).
     */
    @Test fun aRequestStillRunningIsAskedAgain() = runTest {
        val store = FakeStore()
        val revoke = store.add("CONSENT_REVOKE", ALARM)
        val leave = store.add("OPT_OUT", ALARM)
        val write = store.add("ALARM_WRITE", "p:$ALARM", """{"op":"PARTICIPATION","alarmId":"$ALARM","baseRevision":"1","participation":{"optedIn":true,"snoozeMinutes":5,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,"allowRemoteSnooze":false,"baseRevision":"1"}}""")
        var answer = 409 to """{"code":"IDEMPOTENCY_IN_PROGRESS","messageKey":"x","requestId":"r"}"""
        val server = MockServer { _ -> json(answer.second, answer.first) }
        val sender = OutboxSender(server.api(), store, FixedClock(t0), Random(3))
        sender.flush()
        assertEquals(3, server.seen.size, "none stops the others")
        for (r in listOf(revoke, leave, write)) store.rows.single { it.entry.id == r.entry.id }.let { row ->
            assertEquals("PENDING", row.status, row.entry.kind)
            assertEquals(null, row.lastStatus, row.entry.kind)
            assertTrue(!row.refused && row.next > t0 && row.next <= t0 + 10.minutes, row.entry.kind)
        }
        assertEquals(emptyList(), store.writeAnswers)

        val later = OutboxSender(server.api(), store, FixedClock(t0 + 11.minutes), Random(3))
        answer = 408 to """{"code":"TIMEOUT","messageKey":"x","requestId":"r"}"""
        later.flush()
        assertEquals("PENDING", store.rows.single { it.entry.id == write.entry.id }.status)
        assertEquals(emptyList(), store.writeAnswers, "a 408 is no answer to settle")
    }

    /** A pass stops at an answer every other row would get too; untried rows stay due. Retries reuse the row's key. */
    @Test fun aPassStopsWhenTheServerOrNetworkIsDownAndRetriesWithTheSameKey() = runTest {
        val store = FakeStore()
        store.add("CONSENT_REVOKE", ALARM, key = "revoke-key-7")
        store.add("ACTION", OCCURRENCE)
        val clock = FixedClock(t0)
        var up = false
        val server = MockServer { s -> if (!up) json("""{"code":"UNAVAILABLE","messageKey":"x","requestId":"r"}""", 503, "Retry-After" to "120") else if (s.path.endsWith("revoke")) json(participation()) else json("{}") }
        val sender = OutboxSender(server.api(), store, clock, Random(1))
        assertEquals(OutboxSender.Report(0, 1, 0, 0, ApiStatus.Kind.BACKOFF), sender.flush())
        assertEquals(1, server.seen.size, "the ACTION row was not tried")
        val retryAt = store.row("CONSENT_REVOKE").next
        assertTrue(retryAt >= t0 + 120.seconds && retryAt <= t0 + 10.minutes, "Retry-After honoured within the transient cap: $retryAt")
        // Still down for the revoke: only the ACTION row is due now and gets the 503 too.
        assertEquals(OutboxSender.Report(0, 1, 0, 0, ApiStatus.Kind.BACKOFF), sender.flush())
        up = true
        clock.now = t0 + 11.minutes
        assertEquals(OutboxSender.Report(2, 0, 0, 0, null), sender.flush())
        assertEquals(listOf("revoke-key-7", "revoke-key-7"), server.seen.filter { it.path.endsWith("revoke") }.map { it.headers["Idempotency-Key"] })
        // No answer at all: the same.
        store.add("SHARE_OFF", GROUP)
        val offline = LarmuApi(io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine { throw RuntimeException("offline") }), BASE, StaticAuth())
        assertEquals(OutboxSender.Report(0, 1, 0, 0, ApiStatus.Kind.BACKOFF), OutboxSender(offline, store, clock).flush())
        assertEquals(null, store.row("SHARE_OFF").lastStatus)
    }

    /** 10.2: an answer the sender cannot read (or about another target) is no answer — the revocation stays, same key next time. */
    @Test fun anUnreadableRevocationAnswerKeepsTheRow() = runTest {
        val store = FakeStore()
        store.add("CONSENT_REVOKE", ALARM)
        val server = MockServer { json(participation(alarmId = "3f2504e0-4f89-41d3-9a0c-0305e82c3301")) }
        assertEquals(OutboxSender.Report(0, 1, 0, 0, ApiStatus.Kind.BACKOFF), OutboxSender(server.api(), store, FixedClock(t0)).flush())
        assertEquals("PENDING" to null, store.row("CONSENT_REVOKE").let { it.status to it.lastStatus })
        assertTrue(store.answers.isEmpty())
    }

    /**
     * I3 review 3: a leave (OPT_OUT) ends only with its answer read — the participation of that alarm and account, handed to the
     * store's own completion; an unreadable answer, or one about another alarm, keeps it (same key next time), like a revocation's.
     */
    @Test fun aLeaveEndsOnlyWithItsAnswer() = runTest {
        val store = FakeStore()
        store.add("OPT_OUT", ALARM, """{"optedIn":false}""")
        var body = "not json"
        val server = MockServer { s -> assertEquals("/alarms/$ALARM/participation", s.path); json(body) }
        val sender = OutboxSender(server.api(), store, FixedClock(t0))
        assertEquals(OutboxSender.Report(0, 1, 0, 0, ApiStatus.Kind.BACKOFF), sender.flush())
        assertEquals("PENDING" to null, store.row("OPT_OUT").let { it.status to it.lastStatus })
        body = participation(alarmId = "3f2504e0-4f89-41d3-9a0c-0305e82c3301")
        store.row("OPT_OUT").next = t0
        sender.flush()
        assertEquals("PENDING", store.row("OPT_OUT").status, "about another alarm: no answer")
        assertTrue(store.answers.isEmpty())
        body = participation()
        store.row("OPT_OUT").next = t0
        assertEquals(1, sender.flush().sent)
        assertEquals("OPT_OUT", store.answers.single().first)
        assertTrue(store.answers.single().second is ParticipationDto, "the store took the answer, not a bare 2xx")
    }

    /** 401: the client renews the session once and repeats with the same key; when it cannot, the pass stops as REAUTH. */
    @Test fun a401RenewsTheSessionOrStopsThePass() = runTest {
        val store = FakeStore()
        store.add("CONSENT_REVOKE", ALARM, key = "revoke-key-9")
        store.add("ACTION", OCCURRENCE)
        val server = MockServer { s -> if (s.headers["Authorization"] == "Bearer fresh") json(participation()) else json("""{"code":"SESSION_EXPIRED","messageKey":"x","requestId":"r"}""", 401) }
        assertEquals(OutboxSender.Report(0, 1, 0, 0, ApiStatus.Kind.REAUTH), OutboxSender(server.api(StaticAuth(token = "stale")), store, FixedClock(t0)).flush())
        assertEquals(401, store.row("CONSENT_REVOKE").lastStatus)
        val renewed = MockServer { s -> if (s.headers["Authorization"] == "Bearer fresh") json(if (s.path.endsWith("revoke")) participation() else "{}") else json("{}", 401) }
        val clock = FixedClock(t0 + 11.minutes)
        assertEquals(OutboxSender.Report(2, 0, 0, 0, null), OutboxSender(renewed.api(StaticAuth(token = "stale", renewed = "fresh")), store, clock).flush())
        assertEquals(listOf("revoke-key-9", "revoke-key-9"), renewed.seen.filter { it.path.endsWith("revoke") }.map { it.headers["Idempotency-Key"] })
    }

    /** An unknown revocation is kept and does not hide the rows behind it; an unknown ordinary kind and an unreadable write end. */
    @Test fun unroutableRowsAreKeptOrEnded() = runTest {
        val store = FakeStore()
        (0 until 3).forEach { store.rows += Row(OutboxEntry(90L + it, "new-off-key-$it", "NEW_OFF", ALARM, "{}", 0, revocation = true), next = t0) }
        store.add("SOMETHING_NEW", ALARM)
        store.add("ALARM_WRITE", ALARM, "{}", key = "write-key-1")
        store.add("ACTION", OCCURRENCE)
        val server = MockServer { json("{}") }
        assertEquals(OutboxSender.Report(1, 0, 2, 3, null), OutboxSender(server.api(), store, FixedClock(t0), batch = 2).flush())
        assertEquals(listOf("/occurrences/$OCCURRENCE/actions"), server.seen.map { it.path })
        assertEquals("UNKNOWN_KIND SOMETHING_NEW", store.answers.toMap()["SOMETHING_NEW"])
        assertEquals("UNREADABLE_ALARM_WRITE", store.answers.toMap()["ALARM_WRITE"])
        assertEquals(3, store.rows.count { it.status == "PENDING" && it.lastStatus == null })
    }

    /**
     * I3-5: an account alarm write goes by its payload — a change (PATCH on its base), a deletion (DELETE ?baseRevision=), the
     * participation (PUT), a new group alarm (POST) — and its answer, 2xx or a final refusal (409 REVISION_CONFLICT, 4xx), is the
     * store's to settle; a transient one is tried again.
     */
    @Test fun alarmWritesGoByTheirPayloadAndTheStoreSettlesTheirAnswers() = runTest {
        val store = FakeStore()
        val rule = """{"localTime":"08:00","weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-10-01","enabled":true}"""
        store.add("ALARM_WRITE", ALARM, """{"op":"UPDATE","alarmId":"$ALARM","baseRevision":"3","content":{"title":"Gym","schedule":$rule}}""", key = "write-key-1")
        store.add("ALARM_WRITE", ALARM, """{"op":"DELETE","alarmId":"$ALARM","baseRevision":"4"}""", key = "write-key-2")
        store.add("ALARM_WRITE", "p:$ALARM", """{"op":"PARTICIPATION","alarmId":"$ALARM","baseRevision":"2","participation":{"optedIn":true,""" +
            """"snoozeMinutes":10,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,"allowRemoteSnooze":false,"baseRevision":"2"}}""", key = "write-key-3")
        store.add("ALARM_WRITE", "draft", """{"op":"CREATE","alarmId":"draft","baseRevision":"0","groupId":"$GROUP","content":{"title":"Study","schedule":$rule}}""", key = "write-key-4")
        store.add("ALARM_WRITE", ALARM, """{"op":"UPDATE","alarmId":"$ALARM","baseRevision":"5","content":{"title":"Gym","schedule":$rule}}""", key = "write-key-5")
        var calls = 0
        val server = MockServer { s ->
            calls++
            when (calls) {
                2 -> json("""{"code":"REVISION_CONFLICT","messageKey":"x","requestId":"r","currentRevision":"6"}""", 409)
                5 -> json("""{"code":"UNAVAILABLE","messageKey":"x","requestId":"r"}""", 503)
                else -> json("""{"ok":true}""")
            }
        }
        val report = OutboxSender(server.api(), store, FixedClock(t0)).flush()
        assertEquals(listOf("PATCH /alarms/$ALARM", "DELETE /alarms/$ALARM", "PUT /alarms/$ALARM/participation", "POST /alarms", "PATCH /alarms/$ALARM"),
            server.seen.map { "${it.method} ${it.path}" })
        assertEquals("""{"title":"Gym","schedule":$rule,"baseRevision":"3"}""", server.seen[0].body)
        assertEquals(mapOf("baseRevision" to "4"), server.seen[1].query)
        assertEquals(null, server.seen[1].body)
        assertTrue(server.seen[3].body!!.contains(""""scope":"GROUP","groupId":"$GROUP""""))
        assertEquals(listOf(200, 409, 200, 200), store.writeAnswers.map { it.first }, "2xx and the conflict are the store's; the 503 is not")
        assertEquals(listOf("DONE", "DEAD", "DONE", "DONE", "PENDING"), store.rows.map { it.status })
        assertEquals(503, store.rows.last().lastStatus, "tried again")
        assertEquals(ApiStatus.Kind.BACKOFF, report.stopped)
    }

    /** Review alt2 1: rows go out only with their account's session; another account's answer never settles them. */
    @Test fun rowsGoOutOnlyWithTheirAccountsSession() = runTest {
        val other = "99999999-9999-4999-8999-999999999999"
        // Switched to B while A's pass runs: the next row is not sent with B's session and nothing is recorded on it.
        val store = FakeStore()
        store.add("CONSENT_REVOKE", ALARM, key = "revoke-key-a")
        store.add("ACTION", OCCURRENCE, key = "action-key-a")
        val auth = StaticAuth(token = "a-token")
        val server = MockServer { s -> if (s.path.endsWith("/consents/revoke")) { auth.token = "b-token"; auth.user = other; json(participation()) } else json("{}") }
        assertEquals(OutboxSender.Report(1, 0, 0, 0, ApiStatus.Kind.REAUTH), OutboxSender(server.api(auth), store, FixedClock(t0)).flush())
        assertEquals(listOf("Bearer a-token"), server.seen.map { it.headers["Authorization"] })
        assertEquals(Triple("PENDING", null, 0L), store.row("ACTION").let { Triple(it.status, it.lastStatus, it.entry.attempt) })
        // A 401 re-auth that lands in B: A's revoke is recorded as a 401 and not repeated with B's token.
        val revoke = FakeStore().also { it.add("CONSENT_REVOKE", ALARM, key = "revoke-key-b") }
        val expired = MockServer { s -> if (s.headers["Authorization"] == "Bearer b-token") json(participation()) else json("{}", 401) }
        val report = OutboxSender(expired.api(StaticAuth(token = "a-token", renewed = "b-token", renewedUser = other)), revoke, FixedClock(t0)).flush()
        assertEquals(OutboxSender.Report(0, 1, 0, 0, ApiStatus.Kind.REAUTH), report)
        assertEquals(listOf("Bearer a-token"), expired.seen.map { it.headers["Authorization"] })
        assertEquals("PENDING" to 401, revoke.row("CONSENT_REVOKE").let { it.status to it.lastStatus })
        // An answer about another user (a confused session) is no answer: the revoke stays.
        val confused = FakeStore().also { it.add("CONSENT_REVOKE", ALARM) }
        OutboxSender(MockServer { json(participation().replace(USER, other)) }.api(), confused, FixedClock(t0)).flush()
        assertEquals("PENDING" to null, confused.row("CONSENT_REVOKE").let { it.status to it.lastStatus })
        assertTrue(confused.answers.isEmpty())
    }

    /** Review alt2 3: passes never overlap (a periodic flush and a resume), so no row goes out twice. */
    @Test fun passesNeverOverlap() = runTest {
        val store = FakeStore()
        store.add("ACTION", OCCURRENCE)
        store.add("SHARE_OFF", GROUP)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val server = MockServer { s -> gate.await(); json(if (s.path.endsWith("/sharing")) sharing() else "{}") }
        val sender = OutboxSender(server.api(), store, FixedClock(t0))
        val a = async { sender.flush() }
        val b = async { sender.resume() }
        kotlinx.coroutines.yield()
        gate.complete(Unit)
        assertEquals(2, a.await().sent + b.await().sent)
        assertEquals(listOf("/groups/$GROUP/members/me/sharing", "/occurrences/$OCCURRENCE/actions"), server.seen.map { it.path })
    }

    /** M4 착수 조건 5: re-login/reconnect brings refused revocations (6-hour backoff) forward before the pass. */
    @Test fun resumeSendsOpenRevocationsNow() = runTest {
        val store = FakeStore()
        store.add("CONSENT_REVOKE", ALARM).next = t0 + 5.hours
        store.add("ACTION", OCCURRENCE).next = t0 + 5.hours
        val server = MockServer { json(participation()) }
        val sender = OutboxSender(server.api(), store, FixedClock(t0))
        assertEquals(OutboxSender.Report(0, 0, 0, 0, null), sender.flush())
        assertEquals(OutboxSender.Report(1, 0, 0, 0, null), sender.resume())
        assertEquals(1, store.expedited)
        assertEquals(listOf("/alarms/$ALARM/consents/revoke"), server.seen.map { it.path })
    }

    @Test fun backoffGrowsAndStaysUnderItsCap() {
        val random = Random(42)
        (1L..30L).forEach { attempt ->
            val step = minOf(2_000L shl (attempt - 1).coerceAtMost(24).toInt(), 10.minutes.inWholeMilliseconds)
            val d = Backoff.delay(attempt, Backoff.TRANSIENT_CAP, random).inWholeMilliseconds
            assertTrue(d in step / 2..step, "attempt $attempt: $d not in ${step / 2}..$step")
            assertTrue(Backoff.delay(attempt, Backoff.REFUSED_CAP, random) <= 6.hours)
        }
        val entry = OutboxEntry(1, "k", "CONSENT_REVOKE", ALARM, "{}", 20, revocation = true)
        assertTrue(Backoff.next(entry, 422, null, t0, random) > t0 + 10.minutes, "a refused revocation waits beyond the transient cap")
        assertTrue(Backoff.next(entry, 503, null, t0, random) <= t0 + 10.minutes)
        assertTrue(Backoff.next(entry.copy(kind = "ACTION", revocation = false), 422, null, t0, random) <= t0 + 10.minutes)
        assertEquals(t0 + 10.minutes, Backoff.next(entry.copy(attempt = 0), 429, 1.hours, t0, random), "Retry-After is capped")
    }

    /** I3-5: this device's binding goes as PUT /devices/{id}/alarm-bindings/{alarmId} on the revision known. */
    @Test fun aBindingWriteGoesToTheDevicesBinding() = runTest {
        val store = FakeStore()
        store.add("ALARM_WRITE", "b:$ALARM", """{"op":"BINDING","alarmId":"$ALARM","baseRevision":"3","deviceId":"$DEVICE","enabled":false}""", key = "binding-key-1")
        val server = MockServer { json("""{"deviceId":"$DEVICE","alarmId":"$ALARM","enabled":false,"revision":"4"}""") }
        OutboxSender(server.api(), store, FixedClock(t0)).flush()
        assertEquals("PUT /devices/$DEVICE/alarm-bindings/$ALARM", server.seen.single().let { "${it.method} ${it.path}" })
        assertEquals("""{"enabled":false,"baseRevision":"3"}""", server.seen.single().body)
        assertEquals(listOf(200), store.writeAnswers.map { it.first })
    }
}

private fun MockRequestHandleScope.respondNoContent() = respond("", HttpStatusCode.NoContent)
