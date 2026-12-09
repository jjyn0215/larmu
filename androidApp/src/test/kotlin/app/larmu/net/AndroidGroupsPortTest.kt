package app.larmu.net

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.platform.GroupResult
import app.larmu.ui.platform.InviteRefusal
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
import kotlinx.datetime.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * I1 groups over `:shared:client` (MockEngine as the server): the list and a group as the screens see them (me marked), the
 * account's one name changed before a group or an invite shows it (D3), the invite link built from the one-time token, the
 * server's refusals as the screens tell them, sharing written on the viewer's share revision, signed out and offline.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidGroupsPortTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @After fun reset() { AndroidNetwork.resetForTest(); AndroidSessionStore.resetForTest(); app.larmu.engine.EngineHost.resetForTest() }

    private class Seen(val method: String, val path: String, val query: String, val body: String, val auth: String? = null)

    /** Every route here is authenticated: without the session's token the server answers 401 (I1 review 2). */
    private class Server(var online: Boolean = true, val answer: suspend MockRequestHandleScope.(Seen) -> HttpResponseData) {
        val seen = mutableListOf<Seen>()
        val http = HttpClient(MockEngine { req ->
            if (!online) throw java.io.IOException("offline")
            val s = req.seen()
            synchronized(seen) { seen += s }
            if (s.auth != "Bearer s-1") respond("""{"code":"UNAUTHENTICATED","messageKey":"x","requestId":"r"}""", HttpStatusCode.Unauthorized,
                headersOf(HttpHeaders.ContentType, "application/json")) else answer(s)
        })
        private fun HttpRequestData.seen() = Seen(method.value, url.encodedPath.removePrefix("/api/v1"), url.encodedQuery, (body as? TextContent)?.text.orEmpty(),
            headers[HttpHeaders.Authorization])
    }

    private fun MockRequestHandleScope.json(body: String, status: Int = 200) =
        respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))

    private fun error(code: String) = """{"code":"$code","messageKey":"x","requestId":"r"}"""

    private val me = "00000000-0000-4000-8000-0000000000aa"
    private val gid = "00000000-0000-4000-8000-00000000f00d"
    private fun group(role: String = "OWNER", share: Boolean = false, shareRev: Int = 4) =
        """{"groupId":"$gid","name":"우리 가족","revision":"2","role":"$role","memberCount":2,"archived":false,"membershipEpoch":"1","shareResponse":$share,""" +
            """"shareRevision":"$shareRev","color":3,"ownerChange":{"at":"2026-10-20T00:00:00Z","reason":"TRANSFER","fromDisplayName":"민준"}}"""
    private val members = """[{"userId":"$me","displayName":"지윤","role":"OWNER","joinedAt":"2026-10-01T00:00:00Z"},""" +
        """{"userId":"u-2","displayName":"민준","role":"ADMIN","joinedAt":"2026-10-02T00:00:00Z"}]"""
    private val profile = """{"userId":"$me","displayName":"지윤","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul","hourCycle":"H23",""" +
        """"age16ConfirmedAt":"2026-10-01T00:00:00Z","agePolicyVersion":"2026-10","termsVersion":"draft-2026-10","privacyVersion":"draft-2026-10","profileRevision":"7"}"""

    private object NoTokens : IdTokenSource {
        override suspend fun token(host: SignInHost?, interactive: Boolean) = IdToken.NeedsUser
    }

    private var signedInNet: AndroidNetwork.Graph? = null

    private fun signedIn(server: Server): AndroidNetwork.Graph {
        val net = AndroidNetwork.installForTest(context, server.http, NoTokens).also { signedInNet = it }
        net.store.save(SessionStore.Session("s-1", me, "d-1", 1, Instant.parse("2027-01-01T00:00:00Z"), "지윤"))
        return net
    }

    @Test fun theListAndAGroupAreTheServersWithMeMarked() = runBlocking {
        val server = Server { s ->
            when (s.path) {
                "/groups" -> json("""{"groups":[${group()}],"groupLimit":10}""")
                "/groups/$gid" -> json("""{"group":${group()},"members":$members}""")
                else -> json(error("NOT_FOUND"), 404)
            }
        }
        val port = signedIn(server).groups
        port.refresh()
        val list = waitFor { port.groups.value?.takeIf { it.isNotEmpty() } }
        val g = list.single()
        assertEquals(listOf(gid, "우리 가족", 3, GroupRole.OWNER, 2), listOf(g.id, g.name, g.color, g.role, g.memberCount))
        assertEquals("민준", g.ownerChange?.fromName)
        assertEquals(mapOf(gid to 1L), signedInNet!!.memberships.epochs(me), "I2: what a message for the group is checked against")
        val view = assertIs<GroupResult.Ok<app.larmu.ui.platform.GroupView>>(port.group(gid)).value
        assertEquals(listOf(true, false), view.members.map { it.me })
        assertEquals(GroupResult.Failed("NOT_FOUND"), port.group("00000000-0000-4000-8000-000000000999"), "not a member any more: the screen goes back")
    }

    @Test fun theAccountsNameIsChangedFirstThenTheGroupMadeAndItsLinkBuilt() = runBlocking {
        val server = Server { s ->
            when (s.path) {
                "/account/profile" -> if (s.method == "GET") json(profile) else json(profile.replace("\"지윤\"", "\"윤\""))
                "/groups" -> json(group())
                "/groups/$gid/invites" -> json("""{"inviteId":"i-1","token":"tok_abcdefghijklmnop","expiresAt":"2026-10-30T00:00:00Z","maxUses":2}""")
                else -> json(error("NOT_FOUND"), 404)
            }
        }
        val net = signedIn(server)
        val made = net.groups.create("우리 가족", 3, "윤")
        assertIs<GroupResult.Ok<*>>(made)
        val patch = server.seen.first { it.method == "PATCH" }
        assertEquals("/account/profile", patch.path)
        assertEquals("7", Json.parseToJsonElement(patch.body).jsonObject["baseRevision"]!!.jsonPrimitive.content, "on the profile's revision")
        assertEquals("윤", net.store.session.value?.displayName, "D3: one name everywhere")
        assertEquals("""{"name":"우리 가족","color":3}""", server.seen.first { it.path == "/groups" && it.method == "POST" }.body)
        val link = assertIs<GroupResult.Ok<app.larmu.ui.platform.InviteLink>>(net.groups.createInvite(gid, 2)).value
        assertEquals("https://larmu.app/invite#tok_abcdefghijklmnop", link.url)
        assertEquals("""{"ttlHours":168,"maxUses":2}""", server.seen.last().body, "7 days, the uses picked (the web's rule)")
    }

    /** S1-d8: the server's count and orb reach the screen; an older server sends neither. */
    @Test fun anInvitesPreviewCarriesItsCountAndOrb() = runBlocking {
        var extra = ""","alarmCount":3,"orb":2"""
        val server = Server { json("""{"groupName":"합창단","inviterDisplayName":"민아","memberCount":4,"expiresAt":"2026-11-09T00:00:00Z","alreadyMember":false$extra}""") }
        val port = signedIn(server).groups
        val preview = assertIs<GroupResult.Ok<app.larmu.ui.platform.InvitePreview>>(port.previewInvite("tok")).value
        assertEquals(3 to 2, preview.alarmCount to preview.orb)
        extra = ""
        val older = assertIs<GroupResult.Ok<app.larmu.ui.platform.InvitePreview>>(port.previewInvite("tok")).value
        assertEquals(null to null, older.alarmCount to older.orb)
    }

    @Test fun theServersRefusalsAreTheScreensWords() = runBlocking {
        var code = "INVITE_NOT_FOUND"
        val server = Server { s -> json(error(code), when (code) { "INVITE_NOT_FOUND" -> 404; "INVITE_EXPIRED", "INVITE_EXHAUSTED" -> 410; else -> 422 }) }
        val port = signedIn(server).groups
        val expected = mapOf(
            "INVITE_NOT_FOUND" to GroupResult.InviteRefused(InviteRefusal.NOT_FOUND),
            "INVITE_EXPIRED" to GroupResult.InviteRefused(InviteRefusal.GONE),
            "INVITE_EXHAUSTED" to GroupResult.InviteRefused(InviteRefusal.GONE),
            "GROUP_FULL" to GroupResult.InviteRefused(InviteRefusal.FULL),
            "GROUP_LIMIT_EXCEEDED" to GroupResult.GroupLimit,
        )
        for ((c, r) in expected) { code = c; assertEquals(r, port.acceptInvite("tok_abcdefghijklmnop", "지윤"), c) }
        code = "SUCCESSOR_NOT_AVAILABLE"
        assertEquals(GroupResult.SuccessorGone, port.leave(gid, "u-2", archive = false))
        assertTrue(server.seen.last().query.contains("successorUserId=u-2"), "the successor shown is named (D1)")
        // PRD rev 13: closing while someone can take over, deleting while someone is in it — the codes reach the screen.
        code = "ARCHIVE_NOT_ALLOWED"
        assertEquals(GroupResult.Failed("ARCHIVE_NOT_ALLOWED"), port.leave(gid, null, archive = true))
        code = "GROUP_NOT_EMPTY"
        assertEquals(GroupResult.Failed("GROUP_NOT_EMPTY"), port.delete(gid))
        assertEquals("DELETE" to "/groups/$gid", server.seen.last().let { it.method to it.path })
        assertTrue(server.seen.none { it.body.contains("tok_") && it.query.contains("tok_") }, "the token only in a body, never in a URL")
    }

    @Test fun sharingIsWrittenOnTheViewersShareRevision() = runBlocking {
        val server = Server { s ->
            when (s.path) {
                "/groups" -> json("""{"groups":[${group(shareRev = 4)}],"groupLimit":10}""")
                "/groups/$gid/members/me/sharing" -> json("""{"groupId":"$gid","shareResponse":true,"shareRevision":"5"}""")
                "/groups/$gid" -> json("""{"group":${group(share = true, shareRev = 5)},"members":$members}""")
                else -> json(error("NOT_FOUND"), 404)
            }
        }
        val port = signedIn(server).groups
        port.refresh()
        waitFor { port.groups.value?.takeIf { it.isNotEmpty() } }
        val r = port.setSharing(gid, true)
        assertTrue(assertIs<GroupResult.Ok<app.larmu.ui.platform.GroupSummary>>(r).value.shareResponse)
        assertEquals("""{"shareResponse":true,"baseShareRevision":"4"}""", server.seen.first { it.path.endsWith("/sharing") }.body)
    }

    /**
     * I1 review 4 (FR-025): turning sharing off is a revocation — off here at once though offline, queued, the group shows it off
     * (a read still saying on does not undo it), sent first when the connection is back; turning it on waits for the off.
     */
    @Test fun sharingOffIsAtOnceHereAndSentWhenOnline() = runBlocking {
        val server = Server { s ->
            when (s.path) {
                "/groups" -> json("""{"groups":[${group(share = true, shareRev = 4)}],"groupLimit":10}""")
                "/groups/$gid/members/me/sharing" -> json("""{"groupId":"$gid","shareResponse":false,"shareRevision":"5"}""")
                "/groups/$gid" -> json("""{"group":${group(share = true, shareRev = 4)},"members":$members}""")
                else -> json(error("NOT_FOUND"), 404)
            }
        }
        val net = signedIn(server)
        val port = net.groups
        port.refresh()
        waitFor { port.groups.value?.takeIf { it.isNotEmpty() && it.single().shareResponse } }
        server.online = false
        val off = assertIs<GroupResult.Ok<app.larmu.ui.platform.GroupSummary>>(port.setSharing(gid, false)).value
        assertEquals(false, off.shareResponse, "off at once, offline")
        assertTrue(net.ledger.offPending(me, app.larmu.storage.RevocationKind.SHARE_OFF, gid), "queued")
        assertEquals(GroupResult.NeedsConnection, port.setSharing(gid, true), "on waits: the off goes first")
        server.online = true
        assertEquals(false, assertIs<GroupResult.Ok<app.larmu.ui.platform.GroupView>>(port.group(gid)).value.group.shareResponse,
            "a read from before the off reaches the server does not turn it back on")
        net.flush(resume = true) // back online
        assertEquals("PUT", server.seen.single { it.path.endsWith("/sharing") }.method)
        assertEquals(false, Json.parseToJsonElement(server.seen.single { it.path.endsWith("/sharing") }.body).jsonObject["shareResponse"]!!.jsonPrimitive.content.toBoolean())
        assertFalse(net.ledger.offPending(me, app.larmu.storage.RevocationKind.SHARE_OFF, gid), "ended with its answer")
        // I1 re-review Low 1: turning it on again is a CAS on the revision the off's answer made (5), not the one read before (4).
        port.setSharing(gid, true)
        assertEquals("5", Json.parseToJsonElement(server.seen.last { it.path.endsWith("/sharing") }.body).jsonObject["baseShareRevision"]!!.jsonPrimitive.content)
    }

    /** I1 review 5: another account signed in has nothing of the last one's groups, until its own are read. */
    @Test fun anotherAccountStartsWithNothingOfTheLastOne() = runBlocking {
        val server = Server { s -> if (s.path == "/groups") json("""{"groups":[${group()}],"groupLimit":10}""") else json(error("NOT_FOUND"), 404) }
        val net = signedIn(server)
        net.groups.refresh()
        waitFor { net.groups.groups.value?.takeIf { it.isNotEmpty() } }
        server.online = false
        net.store.save(SessionStore.Session("s-1", "00000000-0000-4000-8000-0000000000bb", "d-2", 1, Instant.parse("2027-01-01T00:00:00Z"), "민준"))
        waitFor { net.groups.groups.value.let { if (it == null || it.isEmpty()) true else null } }
        assertTrue(net.groups.groups.value.isNullOrEmpty(), "not the other account's groups")
    }

    @Test fun signedOutAndOfflineSaySo() = runBlocking {
        val net = AndroidNetwork.installForTest(context, Server { throw java.io.IOException("offline") }.http, NoTokens)
        assertEquals(GroupResult.SignedOut, net.groups.group(gid))
        assertEquals(emptyList(), net.groups.groups.value)
        net.store.save(SessionStore.Session("s-1", me, "d-1", 1, Instant.parse("2027-01-01T00:00:00Z"), "지윤"))
        assertEquals(GroupResult.NeedsConnection, net.groups.createInvite(gid, 1))
    }

    private fun alarm(id: String, revision: Int) =
        """{"definition":{"alarmId":"$id","scope":"GROUP","groupId":"$gid","title":"기상","revision":"$revision","schedule":{"scheduleVersion":"1",""" +
            """"effectiveAt":"2026-10-25T00:00:00Z","localTime":"07:00","weekdays":31,"zoneId":"Asia/Seoul","startDate":"2026-10-26","enabled":true}},"canEdit":true}"""

    @Test fun aGroupScheduleIsTheServersOnlineAndAMemberIsRefused() = runBlocking {
        var role = "ok"
        val server = Server { s ->
            when {
                role == "member" -> json(error("ROLE_REQUIRED"), 403)
                role == "gone" -> json(error("NOT_FOUND"), 404)
                role == "archived" -> json(error("GROUP_ARCHIVED"), 422)
                role == "deleted" -> json(error("ALARM_DELETED"), 410)
                s.path == "/alarms" -> json(alarm("a-1", 1), 201)
                s.path == "/alarms/a-1" -> json(alarm("a-1", 3))
                else -> json(error("NOT_FOUND"), 404)
            }
        }
        val net = signedIn(server)
        val rule = app.larmu.shared.domain.ScheduleRule(kotlinx.datetime.LocalTime(7, 0), app.larmu.shared.domain.WeekdaySet(31), "Asia/Seoul",
            kotlinx.datetime.LocalDate(2026, 10, 26))
        val content = app.larmu.shared.domain.DraftContent("기상", rule)
        assertEquals(app.larmu.ui.platform.ScheduleSave.Saved("a-1", 1), net.schedules.save(null, gid, content, 0))
        val made = Json.parseToJsonElement(server.seen.single { it.path == "/alarms" }.body).jsonObject
        assertEquals(listOf("GROUP", gid, "07:00"), listOf(made["scope"]!!.jsonPrimitive.content, made["groupId"]!!.jsonPrimitive.content,
            made["schedule"]!!.jsonObject["localTime"]!!.jsonPrimitive.content))
        assertEquals(app.larmu.ui.platform.ScheduleSave.Saved("a-1", 3), net.schedules.save("a-1", gid, content, 2))
        assertEquals("2", Json.parseToJsonElement(server.seen.last().body).jsonObject["baseRevision"]!!.jsonPrimitive.content, "on the confirmed revision")
        role = "member"
        assertEquals(app.larmu.ui.platform.ScheduleSave.Forbidden, net.schedules.save("a-1", gid, content, 3))
        // I1 review 6: left the group (the server hides it: 404) or the group archived (422) — not an admin of it any more.
        role = "gone"
        assertEquals(app.larmu.ui.platform.ScheduleSave.Forbidden, net.schedules.save("a-1", gid, content, 3))
        role = "archived"
        assertEquals(app.larmu.ui.platform.ScheduleSave.Forbidden, net.schedules.save("a-1", gid, content, 3))
        role = "deleted"
        assertEquals(app.larmu.ui.platform.ScheduleSave.Failed, net.schedules.save("a-1", gid, content, 3))
        net.store.clear()
        assertEquals(app.larmu.ui.platform.ScheduleSave.SignedOut, net.schedules.save(null, gid, content, 0))
    }

    private fun <T : Any> waitFor(read: () -> T?): T {
        for (i in 0 until 200) { read()?.let { return it }; Thread.sleep(10) }
        throw AssertionError("timed out")
    }
}
