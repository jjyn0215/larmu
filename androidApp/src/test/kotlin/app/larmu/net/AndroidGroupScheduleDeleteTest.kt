package app.larmu.net

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.larmu.engine.EngineHost
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.domain.DraftPolicy
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.sync.AccountChange
import app.larmu.sync.ServerAlarm
import app.larmu.ui.platform.GroupDelete
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 2026-12-02 오늘's 삭제 of a group alarm by its Owner or Admin (`GroupSchedulePort.delete`, MockEngine as the server): on the
 * revision confirmed here; the answer's tombstone applied here at once; a 409 sent again once on the latest; 410 already gone;
 * refused for the role or the archived group; nothing kept offline or signed out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidGroupScheduleDeleteTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val device = "00000000-0000-4000-8000-0000000000d1"
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val group = "99999999-9999-4999-8999-999999999999"
    private val rule = ScheduleRule(LocalTime(8, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 20))

    @After fun reset() { AndroidNetwork.resetForTest(); SessionStore.resetForTest(); EngineHost.resetForTest(); app.larmu.ui.AndroidAlarmsPort.resetForTest() }

    private class Seen(val method: String, val path: String, val query: String, val body: String = "")

    private class Server(var online: Boolean = true, val answer: suspend MockRequestHandleScope.(Seen) -> HttpResponseData) {
        val seen = mutableListOf<Seen>()
        val http = HttpClient(MockEngine { req ->
            if (!online) throw java.io.IOException("offline")
            val s = req.seen()
            synchronized(seen) { seen += s }
            answer(s)
        })
        val deletes: List<Seen> get() = synchronized(seen) { seen.filter { it.method == "DELETE" } }
        private fun HttpRequestData.seen() = Seen(method.value, url.encodedPath.removePrefix("/api/v1"), url.encodedQuery, (body as? io.ktor.http.content.TextContent)?.text.orEmpty())
    }

    private fun MockRequestHandleScope.json(body: String, status: Int = 200) =
        respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))

    private fun error(code: String, extra: String = "") = """{"code":"$code","messageKey":"x","requestId":"r"$extra}"""

    private fun dto(revision: Long, deleted: Boolean) = """{"definition":{"alarmId":"$alarm","scope":"GROUP","groupId":"$group","title":"Study",""" +
        """"revision":"$revision","schedule":{"scheduleVersion":"1","effectiveAt":"2026-10-01T00:00:00Z","localTime":"08:00","weekdays":127,""" +
        """"zoneId":"Asia/Seoul","startDate":"2026-10-20","enabled":true}${if (deleted) ""","deletedAt":"2026-10-20T00:00:00Z"""" else ""}},"canEdit":true}"""

    private object NoTokens : IdTokenSource {
        override suspend fun token(activity: android.app.Activity?, interactive: Boolean) = IdToken.NeedsUser
    }

    private val definition = AlarmDefinition(alarm, AlarmScope.GROUP, null, group, "Study", 2, ScheduleVersion(1, Instant.parse("2026-10-01T00:00:00Z"), rule))

    /** Signed in, with the group alarm confirmed here at revision 2 (joined). */
    private fun signedIn(server: Server): AndroidNetwork.Graph {
        val net = AndroidNetwork.installForTest(context, server.http, NoTokens)
        net.store.save(SessionStore.Session("s-1", user, device, 3, Instant.parse("2027-01-01T00:00:00Z"), "지윤"))
        net.ledger.start(user, net.store.installationId, 3, device)
        EngineHost.get(context).call {
            it.applyAccountChange(user, "11111111-1111-4111-8111-000000000001", AccountChange.AlarmUpserted(ServerAlarm(definition,
                participation = Participation(alarm, user, true, 3, 2, 5, ActionScope.SELF_DEVICES, ActionScope.SELF_DEVICES), membershipEpoch = 2)))
        }
        return net
    }

    private fun here(): Boolean = EngineHost.get(context).call { core -> core.alarmSummaries().orEmpty().any { it.definition.id == alarm } }

    @Test fun deletedOnTheRevisionConfirmedHereAndGoneHereAtOnce() = runBlocking {
        val server = Server { s -> if (s.method == "DELETE") json(dto(3, deleted = true)) else json(error("NOT_FOUND"), 404) }
        val net = signedIn(server)
        assertTrue(here())
        assertEquals(GroupDelete.Deleted, net.schedules.delete(alarm))
        assertEquals(listOf("/alarms/$alarm" to "baseRevision=2"), server.deletes.map { it.path to it.query })
        assertTrue(!here(), "the answer's tombstone applied here: the server does not push it to the device that asked")
    }

    /**
     * s1-verification 3.1 자기가 저장한 변경: the deletion is reported at once with `POST /sync/acks` `alarms` — the tombstone's
     * revision, as its ALARM_DELETE's ACK would say it (the server does not push it to this device) — and only once.
     */
    @Test fun theDeletionIsReportedAtOnce() = runBlocking {
        val server = Server { s ->
            when {
                s.method == "DELETE" -> json(dto(3, deleted = true))
                s.path == "/sync/acks" -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
                else -> json(error("NOT_FOUND"), 404)
            }
        }
        val net = signedIn(server)
        assertEquals(GroupDelete.Deleted, net.schedules.delete(alarm))
        net.flush()
        val reports = synchronized(server.seen) { server.seen.filter { it.path == "/sync/acks" } }
        assertEquals(1, reports.size, "once")
        assertTrue(reports.single().body.contains(""""alarms":[{"alarmId":"$alarm","appliedRevision":"3"}]"""), reports.single().body)
    }

    @Test fun aChangeElsewhereMeanwhileDoesNotStopIt() = runBlocking {
        val server = Server { s ->
            when {
                s.method != "DELETE" -> json(error("NOT_FOUND"), 404)
                s.query == "baseRevision=2" -> json(error("REVISION_CONFLICT", ""","currentRevision":"5","latestAlarm":${dto(5, deleted = false)}"""), 409)
                else -> json(dto(6, deleted = true))
            }
        }
        val net = signedIn(server)
        assertEquals(GroupDelete.Deleted, net.schedules.delete(alarm))
        assertEquals(listOf("baseRevision=2", "baseRevision=5"), server.deletes.map { it.query }, "sent again once, on the latest")
        assertTrue(!here())
    }

    @Test fun twoConflictsInARowStop() = runBlocking {
        val server = Server { s ->
            if (s.method == "DELETE") json(error("REVISION_CONFLICT", ""","latestAlarm":${dto(5, deleted = false)}"""), 409) else json(error("NOT_FOUND"), 404)
        }
        val net = signedIn(server)
        assertEquals(GroupDelete.Failed, net.schedules.delete(alarm))
        assertEquals(2, server.deletes.size, "once again only")
        assertTrue(here())
    }

    @Test fun alreadyGoneIsDeletedAndItsDraftGoesAtOnce() = runBlocking {
        val server = Server { s -> if (s.method == "DELETE") json(error("ALARM_DELETED"), 410) else json(error("NOT_FOUND"), 404) }
        val net = signedIn(server)
        server.online = false
        val draft = DraftPolicy.start(alarm, definition, DraftContent("Study", rule.copy(localTime = LocalTime(9, 0))), "k-draft", Instant.parse("2026-10-20T00:00:00Z"))
        assertTrue(net.ledger.queueGroupDraft(user, draft))
        assertNotNull(net.ledger.draft(user, alarm))
        server.online = true
        assertEquals(GroupDelete.Deleted, net.schedules.delete(alarm))
        assertNull(net.ledger.draft(user, alarm), "the draft kept for it goes with it")
    }

    @Test fun refusedForTheRoleOrTheArchivedGroupChangesNothing() = runBlocking {
        for ((status, code) in listOf(403 to "ROLE_REQUIRED", 404 to "NOT_FOUND", 422 to "GROUP_ARCHIVED")) {
            val server = Server { s -> json(error(code), status) }
            val net = signedIn(server)
            assertEquals(GroupDelete.Forbidden, net.schedules.delete(alarm), "$status $code")
            assertTrue(here(), "$status: still here")
            reset()
        }
    }

    @Test fun offlineOrSignedOutNothingIsSentOrKept() = runBlocking {
        val server = Server(online = false) { json(dto(3, deleted = true)) }
        val net = signedIn(server)
        assertEquals(GroupDelete.NeedsConnection, net.schedules.delete(alarm))
        assertTrue(here())
        assertNull(net.ledger.draft(user, alarm), "no draft: a deletion waits for nobody")
        net.store.clear()
        server.online = true
        assertEquals(GroupDelete.SignedOut, net.schedules.delete(alarm))
        assertTrue(server.deletes.isEmpty())
    }
}
