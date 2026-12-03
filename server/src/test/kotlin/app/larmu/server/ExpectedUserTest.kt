package app.larmu.server

import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode.Companion.Conflict
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.OK
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Codex H1: the web's 실행 취소 names the account it is for (`X-Expected-User`). By the time it is sent the browser's cookie may be
 * another account's (another tab signed in after the page last asked): 409 ACCOUNT_MISMATCH and nothing written — with the page's
 * old CSRF token, and with the token renewed for the cookie there (the web client renews it and sends the request again).
 */
class ExpectedUserTest {
    @Test fun aRequestForAnotherAccountWritesNothingThere() = TestEnv().use { env ->
        env.http {
            user("ann"); user("bob")
            val ann = web("ann")
            val bob = web("bob") // the browser's cookie, after another tab signed in as Bob
            val body = """{"scope":"PERSONAL","title":"Back","schedule":$DAILY_0700}"""
            val forAnn = mapOf(EXPECTED_USER_HEADER to ann.userId)
            val key = newKey()

            // The page still holds Ann's CSRF token: the account is the answer (not CSRF_REQUIRED, which the client would renew).
            call(HttpMethod.Post, "/alarms", body, cookie = bob.cookie, csrf = ann.csrf, idem = key, extra = forAnn, origin = WEB_ORIGIN)
                .expect(Conflict, ACCOUNT_MISMATCH)
            // The token renewed for the cookie now there (Bob's), the same request again: still refused.
            bob.call(HttpMethod.Post, "/alarms", body, idem = key, extra = forAnn).expect(Conflict, ACCOUNT_MISMATCH)
            // The undo's second step (sound, snooze) and a read are refused the same way, before anything is looked at.
            val bobs = bob.personalAlarm("Bob's")
            val before = bob.get("/alarms/$bobs").json["participation"]!!.jsonObject
            val rev = before["revision"]!!.jsonPrimitive.content
            bob.call(HttpMethod.Put, "/alarms/$bobs/participation", """{"optedIn":true,"snoozeMinutes":10,"dismissScope":"SELF_DEVICES",
                "snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,"allowRemoteSnooze":false,"baseRevision":"$rev"}""", extra = forAnn)
                .expect(Conflict, ACCOUNT_MISMATCH)
            bob.call(HttpMethod.Get, "/alarms", extra = forAnn).expect(Conflict, ACCOUNT_MISMATCH)

            val bobList = bob.get("/alarms").expect(OK).json["alarms"]!!.jsonArray
            assertEquals(listOf("Bob's"), bobList.map { it.jsonObject["definition"]!!.jsonObject["title"]!!.jsonPrimitive.content }, "nothing made for Bob")
            assertEquals(before, bob.get("/alarms/$bobs").json["participation"]!!.jsonObject, "Bob's participation untouched")
            // In Ann's own session the same request (same key: no receipt was kept for the refusals) makes the alarm.
            ann.call(HttpMethod.Post, "/alarms", body, idem = key, extra = forAnn).expect(Created)
            assertEquals(1, ann.get("/alarms").json["alarms"]!!.jsonArray.size)
            // A request without the header is unchanged.
            bob.post("/alarms", body).expect(Created)
        }
    }
}
