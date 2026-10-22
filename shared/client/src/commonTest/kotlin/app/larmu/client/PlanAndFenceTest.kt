package app.larmu.client

import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.DeviceUpdate
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** s1-verification 12.2/12.6 truncated paging and 10.6 M4 착수 조건 1 (stale device reads). */
class PlanAndFenceTest {
    private fun ringItem(id: Int, at: String) = """{"occurrenceId":"o$id","alarmId":"$ALARM","scheduleVersion":"1","plannedAt":"$at","expiresAt":"$at","lateRingUntil":"$at",""" +
        """"title":"t","scope":"PERSONAL","localLabel":"07:00","ownState":"NONE","snoozeCount":0,"remoteSnoozeCount":0,"memberRevision":"0","snoozeMinutes":5,""" +
        """"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES"}"""

    private fun ringPage(user: String, cursor: Long, from: String, to: String, truncated: Boolean, vararg items: String) =
        """{"userId":"$user","serverNow":"2026-10-20T06:50:0${cursor}Z","generatedAt":"2026-10-20T06:50:0${cursor}Z","cursor":"$cursor","from":"$from","to":"$to",""" +
            """"truncated":$truncated,"items":[${items.joinToString(",")}]}"""

    /** 12.6 M1: past occurrences fill the cap; the next page is fetched at once with from = to and the original to. */
    @Test fun aTruncatedRingPlanIsFollowedAtOnceAndMerged() = runTest {
        val server = MockServer { s ->
            when (s.query["from"]) {
                null -> json(ringPage(USER, 1, "2026-10-20T05:50:00Z", "2026-10-20T07:00:00Z", true, ringItem(1, "2026-10-20T06:00:00Z")))
                "2026-10-20T07:00:00Z" -> json(ringPage(USER, 2, "2026-10-20T07:00:00Z", "2026-10-20T08:00:00Z", true, ringItem(2, "2026-10-20T07:00:00Z")))
                else -> json(ringPage(USER, 3, "2026-10-20T08:00:00Z", "2026-10-22T06:50:00Z", false, ringItem(3, "2026-10-21T07:00:00Z")))
            }
        }
        val plan = assertIs<ApiResult.Ok<app.larmu.shared.protocol.RingPlanResponse>>(server.api().ringPlan()).value
        assertEquals(listOf("o1", "o2", "o3"), plan.items.map { it.occurrenceId })
        assertEquals(1L, plan.cursor, "SSE resumes after the FIRST page's cursor")
        assertEquals("2026-10-20T05:50:00Z" to "2026-10-22T06:50:00Z", plan.from.toString() to plan.to.toString())
        assertFalse(plan.truncated)
        // The caller's window end (none here) is kept on every follow-up; only from moves.
        assertEquals(listOf(emptyMap(), mapOf("from" to "2026-10-20T07:00:00Z"), mapOf("from" to "2026-10-20T08:00:00Z")), server.seen.map { it.query })
        val bounded = MockServer { s ->
            if (s.query["from"] == "2026-10-20T07:00:00Z") json(ringPage(USER, 2, "2026-10-20T07:00:00Z", "2026-10-21T00:00:00Z", false))
            else json(ringPage(USER, 1, "2026-10-20T06:00:00Z", "2026-10-20T07:00:00Z", true, ringItem(1, "2026-10-20T06:00:00Z")))
        }
        bounded.api().ringPlan(kotlinx.datetime.Instant.parse("2026-10-20T06:00:00Z"), kotlinx.datetime.Instant.parse("2026-10-21T00:00:00Z"))
        assertEquals(listOf("2026-10-21T00:00:00Z", "2026-10-21T00:00:00Z"), bounded.seen.map { it.query["to"] })
    }

    /** S1-c: a plan about another account is dropped entirely (the session changed); a page that never moves stops. */
    @Test fun aRingPlanForAnotherAccountOrThatStallsIsDropped() = runTest {
        val other = "99999999-9999-4999-8999-999999999999"
        val first = MockServer { json(ringPage(other, 1, "2026-10-20T06:00:00Z", "2026-10-20T08:00:00Z", false, ringItem(1, "2026-10-20T07:00:00Z"))) }
        assertEquals(ApiResult.USER_MISMATCH to ApiStatus.Kind.REAUTH, assertIs<ApiResult.Failure>(first.api().ringPlan()).let { it.code to it.kind })
        var n = 0
        val second = MockServer { n++; json(ringPage(if (n == 1) USER else other, 1, "2026-10-20T06:00:00Z", "2026-10-20T07:00:00Z", n == 1, ringItem(n, "2026-10-20T06:00:00Z"))) }
        assertEquals(ApiResult.USER_MISMATCH, assertIs<ApiResult.Failure>(second.api().ringPlan()).code)
        val stuck = MockServer { json(ringPage(USER, 1, "2026-10-20T06:00:00Z", "2026-10-20T06:00:00Z", true, ringItem(1, "2026-10-20T06:00:00Z"))) }
        assertEquals(ApiResult.PAGING_STALLED, assertIs<ApiResult.Failure>(stuck.api().ringPlan()).code)
        assertEquals(1, stuck.seen.size)
    }

    @Test fun aTruncatedPlanIsFollowedTheSameWay() = runTest {
        fun page(from: String, to: String, truncated: Boolean, id: String) = """{"displayZoneId":"Asia/Seoul","formatLocale":"ko-KR","hourCycle":"H23","from":"$from","to":"$to",""" +
            """"items":[{"occurrenceId":"$id","alarmId":"$ALARM","scheduleVersion":"1","plannedAt":"$from","alarmLocalDate":"2026-10-20","displayLocalDate":"2026-10-20","localLabel":"07:00"}],""" +
            """"generatedAt":"2026-10-20T00:00:00Z","truncated":$truncated}"""
        val server = MockServer { s ->
            if (s.query["from"] == "2026-10-23T00:00:00Z") json(page("2026-10-23T00:00:00Z", "2026-11-19T00:00:00Z", false, "b"))
            else json(page("2026-10-20T00:00:00Z", "2026-10-23T00:00:00Z", true, "a"))
        }
        val plan = assertIs<ApiResult.Ok<app.larmu.shared.protocol.SchedulePlanResponse>>(
            server.api().plan(kotlinx.datetime.Instant.parse("2026-10-20T00:00:00Z"), kotlinx.datetime.Instant.parse("2026-11-19T00:00:00Z"))).value
        assertEquals(listOf("a", "b"), plan.items.map { it.occurrenceId })
        assertEquals("2026-11-19T00:00:00Z", plan.to.toString())
        assertEquals(listOf("2026-11-19T00:00:00Z", "2026-11-19T00:00:00Z"), server.seen.map { it.query["to"] })
    }

    /** M4 착수 조건 1: a GET /devices that started before the receive-off PATCH finished is never stored; it is read again. */
    @Test fun aDeviceReadThatRacedAReceiveWriteIsReadAgain() = runTest {
        val firstReadArrived = CompletableDeferred<Unit>()
        val releaseFirstRead = CompletableDeferred<Unit>()
        var reads = 0
        val server = MockServer { s ->
            when {
                s.method == "GET" && reads++ == 0 -> { firstReadArrived.complete(Unit); releaseFirstRead.await(); json(deviceList(enabled = true)) }
                s.method == "GET" -> json(deviceList(enabled = false))
                else -> json(device(enabled = false))
            }
        }
        val api = server.api()
        var ledger: Boolean? = null
        val stored = mutableListOf<Pair<String, Boolean>>()
        val read = async { api.devices { list -> assertTrue(api.receiveFence.locked); ledger = list.devices.single().alarmEnabled; stored += "read" to ledger!! } }
        firstReadArrived.await()
        assertIs<ApiResult.Ok<*>>(api.updateDevice(DEVICE, DeviceUpdate(alarmEnabled = false), "receive-off-1") { d ->
            assertTrue(api.receiveFence.locked, "the write's answer is stored under the fence"); ledger = d.alarmEnabled; stored += "write" to d.alarmEnabled
        })
        releaseFirstRead.complete(Unit)
        assertIs<ApiResult.Ok<app.larmu.shared.protocol.DeviceList>>(read.await())
        assertEquals(listOf("write" to false, "read" to false), stored, "the stale ON is never stored")
        assertEquals(false, ledger)
        assertEquals(listOf("GET", "PATCH", "GET"), server.seen.map { it.method })
        // A queued receive-off (the outbox goes through exchange) fences reads as well; a read started after it is current.
        val fence = ReceiveReadFence()
        val outboxApi = MockServer { json(device()) }.api(fence = fence)
        val before = fence.beginRead()
        var answered = false
        outboxApi.exchange(HttpMethod.Patch, OutboxRoutes.of("DEVICE_RECEIVE_OFF", DEVICE)!!.path, """{"alarmEnabled":false}""", "receive-off-2") {
            answered = true; assertTrue(fence.locked)
        }
        assertTrue(answered)
        assertFalse(fence.applyIfCurrent(before) { error("a stale read is never stored") })
        assertTrue(fence.applyIfCurrent(fence.beginRead()) {})
        // Other writes do not fence; an answerless receive write still does (it may have been applied).
        val other = fence.beginRead()
        outboxApi.exchange(HttpMethod.Post, "/devices/$DEVICE/resync", "", "resync-key-1")
        assertEquals(true, fence.isCurrent(other))
        val offline = io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine { throw RuntimeException("offline") })
        LarmuApi(offline, BASE, StaticAuth(), receiveFence = fence).exchange(HttpMethod.Patch, "/devices/$DEVICE", "{}", "receive-off-3")
        assertFalse(fence.isCurrent(other))
    }

    /** Review alt2 2: a read that passed while a receive write was in flight is stored before that write's answer, never after. */
    @Test fun aReadIsNeverStoredAfterAReceiveWrite() = runTest {
        var ledger = true
        val patchGate = CompletableDeferred<Unit>()
        val server = MockServer { s -> if (s.method == "GET") json(deviceList(enabled = true)) else { patchGate.await(); json(device(enabled = false)) } }
        val api = server.api()
        val write = async { api.updateDevice(DEVICE, DeviceUpdate(alarmEnabled = false), "receive-key-5") { ledger = it.alarmEnabled } }
        yield()
        api.devices { ledger = it.devices.single().alarmEnabled }  // arrives while the PATCH is in flight: stored now
        patchGate.complete(Unit); write.await()                   // then the write's answer
        assertEquals(false, ledger)
    }

    @Test fun readsThatKeepRacingGiveUpAsStale() = runTest {
        lateinit var api: LarmuApi
        val snapshot = """{"cursor":"9","generatedAt":"2026-10-20T00:00:00Z","profile":{"userId":"$USER","displayName":"A","uiLanguage":"ko","formatLocale":"ko-KR",""" +
            """"displayZoneId":"Asia/Seoul","hourCycle":"H23","age16ConfirmedAt":"2026-10-01T00:00:00Z","agePolicyVersion":"2026-10","termsVersion":"1","privacyVersion":"1",""" +
            """"profileRevision":"1"},"device":${device(enabled = true)},"sessionEpoch":"1","groups":[],"alarms":[]}"""
        val server = MockServer { s ->
            if (s.method == "GET") { api.receiveFence.finishWrite {}; yield(); json(if (s.path == "/devices") deviceList(true) else snapshot) } else json(device())
        }
        api = server.api()
        val f = assertIs<ApiResult.Failure>(api.devices { error("never stored") })
        assertEquals(Triple(ApiResult.STALE_READ, ApiStatus.Kind.BACKOFF, null), Triple(f.code, f.kind, f.status))
        assertEquals(LarmuApi.FENCED_ATTEMPTS, server.seen.size)
        // The snapshot carries this device's receiving too, so it is fenced the same way.
        server.seen.clear()
        assertEquals(ApiResult.STALE_READ, assertIs<ApiResult.Failure>(api.snapshot { error("never stored") }).code)
        assertEquals(List(LarmuApi.FENCED_ATTEMPTS) { "/sync/snapshot" }, server.seen.map { it.path })
    }
}
