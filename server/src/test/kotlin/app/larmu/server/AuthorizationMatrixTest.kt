package app.larmu.server

import app.larmu.server.db.sqlQuery
import io.ktor.http.HttpMethod
import io.ktor.http.HttpMethod.Companion.Delete
import io.ktor.http.HttpMethod.Companion.Get
import io.ktor.http.HttpMethod.Companion.Patch
import io.ktor.http.HttpMethod.Companion.Post
import io.ktor.http.HttpMethod.Companion.Put
import io.ktor.http.HttpStatusCode
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.NoContent
import io.ktor.http.HttpStatusCode.Companion.NotFound
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.Unauthorized
import io.ktor.http.HttpStatusCode.Companion.UnprocessableEntity
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * PRD 8 인가/IDOR + 9.2 "모든 역할 인가": every PRD 7.2 route × caller class (anonymous, revoked session, outsider, Member,
 * Admin, Owner, Web session). Denials must also leave state unchanged; the allowed rows prove the route itself works.
 */
class AuthorizationMatrixTest {
    private class Case(val who: String, val method: HttpMethod, val path: String, val body: String?, val expected: HttpStatusCode, val code: String? = null)

    @Test fun everyRouteEveryRole() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val admin = user("adm"); val member = user("mem"); val outsider = user("out")
            val revoked = user("rev")
            revoked.post("/sessions/revoke", """{"scope":"CURRENT"}""").expect(NoContent)
            val g = owner.createGroup()
            val t = owner.invite(g)
            admin.join(t); member.join(t)
            owner.patch("/groups/$g/members/${admin.userId}", """{"role":"ADMIN"}""").expect(OK)
            val ga = owner.groupAlarm(g)
            val pa = owner.personalAlarm()
            listOf(owner, admin, member).forEach { it.participate(ga).expect(OK) }
            val inviteId = owner.post("/groups/$g/invites", "{}").expect(Created).str("inviteId")
            val web = web("mem")
            env.clock.current = FIRST_PLANNED + 30.seconds
            val occ = occurrenceId(ga)
            val action = { """{"actionId":"${UUID.randomUUID()}","type":"DISMISS","requestedScope":"SELF_DEVICES","baseMemberRevision":"0","clientActionAt":"${env.clock.now()}"}""" }
            val groupAction = { """{"actionId":"${UUID.randomUUID()}","type":"DISMISS","requestedScope":"CONSENTED_GROUP","baseMemberRevision":"0","clientActionAt":"${env.clock.now()}"}""" }
            val participation = """{"optedIn":true,"snoozeMinutes":5,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,"allowRemoteSnooze":false,"baseRevision":"0"}"""
            val alarmPatch = """{"title":"X","schedule":$DAILY_0700,"baseRevision":"1"}"""
            val groupAlarmCreate = """{"scope":"GROUP","groupId":"$g","title":"X","schedule":$DAILY_0700}"""
            val acks = """{"acks":[]}"""

            val cases = mutableListOf<Case>()
            // Anonymous and revoked sessions: 401 everywhere that needs a session.
            val sessionRoutes = listOf(Get to "/devices", Get to "/groups", Get to "/groups/$g", Get to "/alarms/$ga", Get to "/alarms", Get to "/today",
                Get to "/sync", Get to "/sync/snapshot", Get to "/events", Get to "/history/me", Get to "/account/data", Get to "/account/profile",
                Post to "/groups", Post to "/alarms", Post to "/occurrences/$occ/actions", Post to "/sync/acks", Post to "/invites/accept",
                Patch to "/account/preferences", Post to "/account/deletion", Put to "/alarms/$ga/participation", Post to "/sessions/revoke",
                Get to "/alarms/$ga/devices", Get to "/groups/$g/invites", Get to "/account/export/${UUID.randomUUID()}/status",
                Get to "/groups/$g/succession-preview", Get to "/plan", Get to "/ring-plan", Post to "/devices/${owner.deviceId}/resync",
                Put to "/devices/${owner.deviceId}/ringer", Delete to "/groups/$g")
            for ((m, path) in sessionRoutes) { cases += Case("anon", m, path, "{}", Unauthorized); cases += Case("revoked", m, path, "{}", Unauthorized) }
            // Outsider: existence hidden (404) for group/alarm/device resources of others.
            listOf(Get to "/groups/$g", Patch to "/groups/$g", Post to "/groups/$g/invites", Get to "/alarms/$ga", Patch to "/alarms/$ga", Delete to "/alarms/$ga?baseRevision=1",
                Put to "/alarms/$ga/participation", Post to "/alarms/$ga/consents/revoke", Get to "/alarms/$ga/plan", Get to "/groups/$g/occurrences",
                Put to "/groups/$g/members/me/sharing", Delete to "/groups/$g/members/me", Patch to "/groups/$g/members/${member.userId}", Patch to "/groups/$g/members/me",
                Get to "/alarms/$pa", Patch to "/devices/${owner.deviceId}", Delete to "/devices/${owner.deviceId}", Put to "/devices/${owner.deviceId}/alarm-bindings/$ga",
                Post to "/occurrences/$occ/actions", Delete to "/invites/$inviteId", Get to "/alarms/$ga/devices", Get to "/groups/$g/invites",
                Delete to "/groups/$g/members/me?archive=true", Get to "/groups/$g/succession-preview", Post to "/devices/${owner.deviceId}/resync",
                Put to "/devices/${web.deviceId}/ringer", Delete to "/groups/$g",
            ).forEach { (m, path) ->
                val body = when {
                    path.endsWith("/participation") -> participation
                    path.endsWith("/actions") -> action()
                    path.endsWith("/consents/revoke") -> """{"type":"BOTH"}"""
                    path.endsWith("/sharing") -> """{"shareResponse":true,"baseShareRevision":"0"}"""
                    path.contains("/members/me") && m == Patch -> """{"successorConsent":true}"""
                    path.contains("/members/") -> """{"role":"ADMIN"}"""
                    path.endsWith("/invites") -> "{}"
                    m == Patch && path.startsWith("/groups/") -> """{"name":"Hijack","baseRevision":"1"}"""
                    m == Patch && path.startsWith("/alarms/") -> alarmPatch
                    path.contains("alarm-bindings") -> """{"enabled":true,"baseRevision":"0"}"""
                    m == Patch && path.startsWith("/devices/") -> """{"pushToken":"stolen-token-0123456789"}"""
                    path.endsWith("/ringer") -> """{"enabled":false}"""
                    else -> null
                }
                cases += Case("outsider", m, path, body, NotFound)
            }
            // Member: reads OK, management 403, other people's personal/device resources 404.
            cases += listOf(
                Case("member", Get, "/groups/$g", null, OK), Case("member", Get, "/alarms/$ga", null, OK), Case("member", Get, "/groups/$g/occurrences", null, OK),
                Case("member", Patch, "/groups/$g", """{"name":"Mine","baseRevision":"2"}""", Forbidden, "ROLE_REQUIRED"),
                Case("member", Post, "/groups/$g/invites", "{}", Forbidden, "ROLE_REQUIRED"),
                Case("member", Delete, "/invites/$inviteId", null, Forbidden, "ROLE_REQUIRED"),
                Case("member", Patch, "/groups/$g/members/${admin.userId}", """{"role":"MEMBER"}""", Forbidden, "OWNER_REQUIRED"),
                Case("member", Patch, "/alarms/$ga", alarmPatch, Forbidden, "ROLE_REQUIRED"),
                Case("member", Delete, "/alarms/$ga?baseRevision=1", null, Forbidden, "ROLE_REQUIRED"),
                Case("member", Post, "/alarms", groupAlarmCreate, Forbidden, "ROLE_REQUIRED"),
                Case("member", Get, "/alarms/$pa", null, NotFound),
                Case("member", Put, "/devices/${owner.deviceId}/alarm-bindings/$ga", """{"enabled":true,"baseRevision":"0"}""", NotFound),
                Case("member", Post, "/occurrences/$occ/actions", action(), OK),
                Case("member", Post, "/sync/acks", acks, OK),
                Case("member", Get, "/alarms/$ga/devices", null, OK),
                Case("member", Get, "/alarms/$pa/devices", null, NotFound),
                Case("member", Get, "/groups/$g/invites", null, Forbidden, "ROLE_REQUIRED"),
                Case("member", Get, "/groups/$g/succession-preview", null, Forbidden, "OWNER_REQUIRED"),
                Case("member", Delete, "/groups/$g/members/me?archive=true", null, Forbidden, "OWNER_REQUIRED"),
                Case("member", Delete, "/groups/$g/members/me?successorUserId=${admin.userId}", null, Forbidden, "OWNER_REQUIRED"),
                Case("member", Delete, "/groups/$g", null, Forbidden, "OWNER_REQUIRED"),
                Case("member", Get, "/plan", null, OK),
                Case("member", Get, "/ring-plan", null, OK),
                Case("member", Post, "/devices/${owner.deviceId}/resync", "{}", NotFound),
                Case("member", Post, "/devices/${member.deviceId}/resync", "{}", NoContent),
                // S1-d: the app may release the member's own browser, never arm it; a phone row has no ringer.
                Case("member", Put, "/devices/${web.deviceId}/ringer", """{"enabled":false}""", OK),
                Case("member", Put, "/devices/${web.deviceId}/ringer", """{"enabled":true}""", Forbidden, "RINGER_SELF_ONLY"),
                Case("member", Put, "/devices/${member.deviceId}/ringer", """{"enabled":false}""", UnprocessableEntity, "RINGER_WEB_ONLY"),
            )
            // Admin: manages the group and its alarms but never roles/ownership.
            cases += listOf(
                Case("admin", Post, "/groups/$g/invites", "{}", Created),
                Case("admin", Patch, "/groups/$g/members/${member.userId}", """{"role":"ADMIN"}""", Forbidden, "OWNER_REQUIRED"),
                Case("admin", Patch, "/groups/$g/members/${owner.userId}", """{"role":"MEMBER"}""", Forbidden, "OWNER_REQUIRED"),
                Case("admin", Patch, "/alarms/$ga", alarmPatch, OK),
                Case("admin", Get, "/alarms/$pa", null, NotFound),
                Case("admin", Get, "/groups/$g/invites", null, OK),
                Case("admin", Get, "/groups/$g/succession-preview", null, Forbidden, "OWNER_REQUIRED"),
                Case("admin", Delete, "/groups/$g", null, Forbidden, "OWNER_REQUIRED"),
            )
            // Owner.
            cases += listOf(
                Case("owner", Patch, "/groups/$g/members/${member.userId}", """{"role":"MEMBER"}""", OK),
                Case("owner", Get, "/alarms/$pa", null, OK),
                Case("owner", Get, "/groups/$g/succession-preview", null, OK),
                Case("owner", Patch, "/groups/$g/members/${owner.userId}", """{"role":"MEMBER"}""", UnprocessableEntity, "CANNOT_CHANGE_OWN_ROLE"),
                // PRD rev 13: not alone (deleting) and someone can take over (no archiving).
                Case("owner", Delete, "/groups/$g", null, UnprocessableEntity, "GROUP_NOT_EMPTY"),
                Case("owner", Delete, "/groups/$g/members/me?archive=true", null, UnprocessableEntity, "ARCHIVE_NOT_ALLOWED"),
            )
            // Web session: management with CSRF works, SELF control of its own occurrence too (S1-c), GROUP control and
            // execution ACK never (FR-029 개정 7). Member already dismissed `occ` from the phone, so SELF is an idempotent 200.
            cases += listOf(
                Case("web", Get, "/groups/$g", null, OK),
                Case("web", Post, "/occurrences/$occ/actions", action(), OK),
                Case("web", Post, "/occurrences/$occ/actions", groupAction(), Forbidden, "WEB_ACTION_NOT_SUPPORTED"),
                // S1-d: a browser gets the ring plan only while registered to ring, and registers itself.
                Case("web", Get, "/ring-plan", null, Forbidden, "RINGER_NOT_ENABLED"),
                Case("web", Put, "/devices/${web.deviceId}/ringer", """{"enabled":true}""", OK),
                Case("web", Get, "/ring-plan", null, OK),
                Case("web", Post, "/sync/acks", acks, Forbidden, "WEB_ACTION_NOT_SUPPORTED"),
                Case("web", Patch, "/devices/${web.deviceId}", """{"alarmEnabled":true}""", UnprocessableEntity, "WEB_CANNOT_RECEIVE_ALARMS"),
                Case("web", Put, "/devices/${web.deviceId}/alarm-bindings/$ga", """{"enabled":true,"baseRevision":"0"}""", UnprocessableEntity, "WEB_CANNOT_RECEIVE_ALARMS"),
                Case("web", Put, "/groups/$g/members/me/sharing", """{"shareResponse":true,"baseShareRevision":"0"}""", OK),
                Case("web", Get, "/alarms/$ga/devices", null, OK),
                Case("web", Get, "/plan", null, OK),
                Case("web", Post, "/devices/${web.deviceId}/resync", "{}", UnprocessableEntity, "WEB_CANNOT_RECEIVE_ALARMS"),
                Case("web", Post, "/devices/${member.deviceId}/resync", "{}", NoContent),
            )

            val actors = mapOf("revoked" to revoked, "outsider" to outsider, "member" to member, "admin" to admin, "owner" to owner, "web" to web)
            val snapshotBefore = env.db.blockingTx { sqlQuery("SELECT title, revision FROM alarms WHERE id = ?", UUID.fromString(pa)) { it.getString(1) + it.getLong(2) } }
            val failures = mutableListOf<String>()
            for (c in cases) {
                val r = if (c.who == "anon") call(c.method, c.path, c.body?.takeIf { c.method != Get })
                else actors.getValue(c.who).call(c.method, c.path, c.body?.takeIf { c.method != Get })
                if (r.status != c.expected || (c.code != null && r.code != c.code)) failures += "${c.who} ${c.method.value} ${c.path} → ${r.status} ${r.body} (expected ${c.expected} ${c.code ?: ""})"
            }
            assertTrue(failures.isEmpty(), "authorization matrix failures (${failures.size}/${cases.size}):\n" + failures.joinToString("\n"))
            assertTrue(cases.size >= 90, "matrix size ${cases.size}")
            // Personal alarm of the owner was never modified by anyone else.
            val snapshotAfter = env.db.blockingTx { sqlQuery("SELECT title, revision FROM alarms WHERE id = ?", UUID.fromString(pa)) { it.getString(1) + it.getLong(2) } }
            kotlin.test.assertEquals(snapshotBefore, snapshotAfter)
            println("authorization matrix: ${cases.size} cases")
        }
    }
}
