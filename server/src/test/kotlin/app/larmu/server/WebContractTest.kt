package app.larmu.server

import app.larmu.server.service.PlanTable
import app.larmu.server.worker.Housekeeping
import app.larmu.shared.protocol.ApiStatus
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode.Companion.Accepted
import io.ktor.http.HttpStatusCode.Companion.Conflict
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.Gone
import io.ktor.http.HttpStatusCode.Companion.NoContent
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.Unauthorized
import io.ktor.http.HttpStatusCode.Companion.UnprocessableEntity
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Web contract goldens (docs/m4-m5-plan.md 2.3, P9): real route answers as a browser session gets them, written to
 * `server/build/web-contract/<Schema>[.<case>].json` for `pnpm -C web test:contract`, which parses each with the zod schema of
 * that name (missing field or wrong type fails). Generated, never checked in. `ApiStatus.json` is the shared answer reading
 * (`ApiStatus.of`) the web client mirrors; `manifest.json` (wall-clock time and file list) lets the web check reject stale goldens.
 */
class WebContractTest {
    private val dir = File(requireNotNull(System.getProperty("larmu.webContractDir")) { "larmu.webContractDir not set" })

    private fun write(name: String, body: String) {
        dir.mkdirs()
        File(dir, "$name.json").writeText(body)
    }

    private fun Res.golden(name: String): Res = also { write(name, body) }

    /**
     * Two web sessions and one ringing browser: FREE has one of each, so a refused second ringer (RINGER_LIMIT_EXCEEDED) needs a
     * plan where they differ. The third sign-in then replaces the first browser (SESSION_REVOKED + reason).
     */
    @Test fun routeAnswersForTheWeb() = TestEnv(plans = PlanTable(free = PlanTable.FREE.copy(webSessions = 2, webRingers = 1))).use { env ->
        dir.deleteRecursively()
        env.http {
            val ann = user("ann"); val bob = user("bob")
            // S1-d3: the browser names itself at sign-in; that name shows in the device list and in `replaced`/`activeRingers`.
            val first = webActor("ann", call(HttpMethod.Post, "/sessions/web", """{"idToken":"dev:ann","deviceName":"Firefox · 회사"}""", origin = WEB_ORIGIN)
                .expect(Created).golden("WebSessionResponse"))
            env.clock.advance(1.seconds)
            val web = web("ann", deviceName = "Chrome · Windows")
            web.get("/sessions/csrf").expect(OK).golden("CsrfResponse")
            val profile = web.get("/account/profile").expect(OK).golden("ProfileDto")
            web.patch("/account/preferences", """{"hourCycle":"H12","baseRevision":"${profile.str("profileRevision")}"}""").expect(OK).golden("ProfileDto.preferences")
            web.get("/devices").expect(OK).golden("DeviceList")
            // web-qr: a browser signs in by QR (bob's phone approves); the completion answers as `POST /sessions/web` (cookie).
            val pairing = call(HttpMethod.Post, "/pairings/web", """{"deviceName":"Edge (Windows)"}""", idem = null, origin = WEB_ORIGIN)
                .expect(Created).golden("PairingCreated")
            val pairingAuth = mapOf("Authorization" to "Pairing ${pairing.str("pollSecret")}")
            val pairingPath = "/pairings/${pairing.str("pairingId")}"
            call(HttpMethod.Get, "$pairingPath?wait=0", extra = pairingAuth).expect(OK).golden("PairingStatus")
            bob.call(HttpMethod.Post, "/pairings/preview", """{"qrToken":"${pairing.str("qrToken")}"}""", idem = null).expect(OK)
            bob.post("/pairings/approve", """{"qrToken":"${pairing.str("qrToken")}","code":"${pairing.str("code")}","alarmEnabled":false}""").expect(OK)
            call(HttpMethod.Get, "$pairingPath?wait=0&seen=SCANNED", extra = pairingAuth).expect(OK).golden("PairingStatus.approved")
            call(HttpMethod.Post, "$pairingPath/complete", "", idem = null, origin = WEB_ORIGIN, extra = pairingAuth).expect(Created)
                .golden("WebSessionResponse.pairing")
            call(HttpMethod.Post, "$pairingPath/complete", "", idem = null, origin = WEB_ORIGIN, extra = pairingAuth).expect(Gone, "PAIRING_EXPIRED")
                .golden("ApiError.pairingExpired")

            // Groups and invites, as the web manages them.
            val g = web.post("/groups", """{"name":"Family","color":2}""").expect(Created).golden("GroupDto").str("groupId")
            val token = web.post("/groups/$g/invites", """{"ttlHours":24,"maxUses":3}""").expect(Created).golden("InviteCreated").str("token")
            bob.post("/invites/preview", """{"token":"$token"}""", idem = null).expect(OK).golden("InvitePreview")
            bob.join(token).expect(OK)
            // Web sign-up and invite acceptance (user decision 2026-10-23): no account yet → 403, enroll (policy versions; no age check, PRD rev 9,
            // no session, no CSRF), sign in, then the invite: preview with the token in the body, join.
            call(HttpMethod.Post, "/sessions/web", """{"idToken":"dev:cat"}""", origin = WEB_ORIGIN).expect(Forbidden, "ENROLLMENT_REQUIRED").golden("ApiError.enrollmentRequired")
            val enroll = """{"idToken":"dev:cat","termsVersion":"draft-2026-10",""" + // PRD rev 9: no age fields
                """"privacyVersion":"draft-2026-10","displayName":"Cat","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul","hourCycle":"H23"}"""
            call(HttpMethod.Post, "/account/enroll", enroll, origin = WEB_ORIGIN, idem = null).expect(OK).golden("ProfileDto.enroll")
            // An account made with the earlier 16+ self-confirmation keeps its age fields: the web reads them (and shows neither).
            call(HttpMethod.Post, "/account/enroll", enroll.replace("dev:cat", "dev:dot").replace("\"termsVersion\"", "\"age16Confirmed\":true,\"agePolicyVersion\":\"2026-10\",\"termsVersion\""),
                origin = WEB_ORIGIN, idem = null).expect(OK).golden("ProfileDto.olderAccount").also { assertTrue("age16ConfirmedAt" in it.body, it.body) }
            val cat = web("cat")
            cat.post("/invites/preview", """{"token":"$token"}""", idem = null).expect(OK).golden("InvitePreview.web")
            cat.post("/invites/accept", """{"token":"$token"}""").expect(OK).golden("GroupDto.accepted")
            web.get("/groups").expect(OK).golden("GroupList")
            val detail = web.get("/groups/$g").expect(OK).golden("GroupDetail")
            web.get("/groups/$g/invites").expect(OK).golden("InviteList")
            web.get("/groups/$g/succession-preview").expect(OK).golden("SuccessionPreview")
            // PRD rev 13: an Owner whose group someone can take over neither closes (archives) nor deletes it; alone, it goes.
            web.delete("/groups/$g/members/me?archive=true").expect(UnprocessableEntity, "ARCHIVE_NOT_ALLOWED").golden("ApiError.archiveNotAllowed")
            web.delete("/groups/$g").expect(UnprocessableEntity, "GROUP_NOT_EMPTY").golden("ApiError.groupNotEmpty")
            val solo = web.post("/groups", """{"name":"Solo","color":1}""").expect(Created).str("groupId")
            web.delete("/groups/$solo").expect(NoContent)

            // Alarms: a group alarm both take part in (consent is granted on the phone, D9) and a personal one.
            val a = web.post("/alarms", """{"scope":"GROUP","groupId":"$g","title":"Wake up","schedule":$DAILY_0700}""").expect(Created).golden("AlarmDto")
                .json["definition"]!!.jsonObject["alarmId"]!!.jsonPrimitive.content
            val mine = web.post("/alarms", """{"scope":"PERSONAL","title":"Mine","schedule":$DAILY_0700}""").expect(Created).golden("AlarmDto.personal")
                .json["definition"]!!.jsonObject["alarmId"]!!.jsonPrimitive.content
            ann.participate(a).expect(OK); bob.participate(a).expect(OK)
            // Codex H1: a write naming another account than the cookie's (실행 취소 after another tab signed in as someone else).
            web.call(HttpMethod.Post, "/alarms", """{"scope":"PERSONAL","title":"Back","schedule":$DAILY_0700}""", extra = mapOf(EXPECTED_USER_HEADER to bob.userId))
                .expect(Conflict, ACCOUNT_MISMATCH).golden("ApiError.accountMismatch")
            // A stale edit: the 409 carries the latest alarm for the comparison (G2).
            web.patch("/alarms/$a", """{"title":"Late","schedule":$DAILY_0700,"baseRevision":"0"}""").expect(Conflict).golden("ApiError")
            web.get("/alarms").expect(OK).golden("AlarmList")
            web.get("/alarms/$a").expect(OK).golden("AlarmDto.participation")
            web.get("/alarms/$a/devices").expect(OK).golden("AlarmDeviceList")
            web.get("/alarms/$a/plan").expect(OK).golden("AlarmPlanProjection")
            web.get("/plan").expect(OK).golden("SchedulePlanResponse")
            web.get("/today").expect(OK).golden("TodayResponse")
            // S1-d9: a phone's sign-in imported a local alarm whose schedule reaches back before the import (ringableFrom).
            val imported = ann.post("/imports", """{"importId":"aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee","alarms":[{"localAlarmId":"11111111-2222-4333-8444-555555555555",""" +
                """"title":"Local","scheduleVersion":"1","effectiveAt":"2026-10-01T00:00:00Z","schedule":$DAILY_0700}]}""").expect(OK).json["items"]!!
                .jsonArray.single().jsonObject["alarmId"]!!.jsonPrimitive.content
            assertTrue("ringableFrom" in web.get("/alarms/$imported").expect(OK).golden("AlarmDto.imported").body)

            // S1-d: the ring plan is for a browser registered to ring (“이 브라우저에서 울리기”) — registered before 07:00 (S1-d9: a
            // browser rings nothing planned before its registration).
            web.get("/ring-plan").expect(Forbidden, "RINGER_NOT_ENABLED").golden("ApiError.ringerNotEnabled")
            web.put("/devices/${web.deviceId}/ringer", """{"enabled":true}""").expect(OK).golden("DeviceDto.ringer")
            // Ringing: Bob's group dismiss on Ann (remoteStopped), Ann's own web snooze on her personal alarm (ownState).
            env.clock.current = FIRST_PLANNED + 30.seconds
            ann.ringing(a).expect(OK)
            bob.act(a, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(OK)
            web.act(mine, "SNOOZE", at = env.clock.now()).expect(OK).golden("ActionResponse")
            val plan = web.get("/ring-plan").expect(OK).golden("RingPlanResponse")
            assertTrue("remoteStopped" in plan.body && "snoozeUntil" in plan.body, plan.body)
            // A third sign-in replaces the oldest browser, which learns why; a second ringer is refused with the one ringing now.
            // The new browser is told what it signed out (S1-d2: name, last access, whether it rang).
            val other = webActor("ann", call(HttpMethod.Post, "/sessions/web", """{"idToken":"dev:ann"}""", origin = WEB_ORIGIN).expect(Created)
                .golden("WebSessionResponse.replaced").also { assertTrue("\"replaced\":[{\"deviceName\":\"Firefox · 회사\"" in it.body, it.body) })
            first.get("/devices").expect(Unauthorized, "SESSION_REVOKED").golden("ApiError.sessionRevoked")
            other.put("/devices/${other.deviceId}/ringer", """{"enabled":true}""").expect(UnprocessableEntity, "RINGER_LIMIT_EXCEEDED")
                .golden("ApiError.ringerLimit")
            other.get("/devices").expect(OK).golden("DeviceList.ringer")
            web.get("/groups/$g/occurrences").expect(OK).golden("GroupOccurrencesPage")
            web.get("/history/me").expect(OK).golden("HistoryPage")
            web.get("/sync?cursor=0&limit=100").expect(OK).golden("SyncPage")
            web.post("/sync/acks", """{"acks":[]}""", idem = null).expect(Forbidden, "WEB_ACTION_NOT_SUPPORTED").golden("ApiError.webAck")

            // What the web may turn off: sharing, a remote consent, a phone's receiving.
            val shareRevision = detail.json["group"]!!.jsonObject["shareRevision"]!!.jsonPrimitive.content
            web.put("/groups/$g/members/me/sharing", """{"shareResponse":false,"baseShareRevision":"$shareRevision"}""").expect(OK).golden("SharingDto")
            val revoked = web.post("/alarms/$a/consents/revoke", """{"type":"SNOOZE"}""").expect(OK).golden("ParticipationDto")
            // W4: leaving a group alarm from the web (both remote consents end with it); granting stays in the app (D9).
            fun participation(optedIn: Boolean, dismiss: Boolean, base: String) =
                """{"optedIn":$optedIn,"snoozeMinutes":${revoked.json["snoozeMinutes"]},"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES",""" +
                    """"allowRemoteDismiss":$dismiss,"allowRemoteSnooze":false,"baseRevision":"$base"}"""
            val left = web.put("/alarms/$a/participation", participation(false, false, revoked.str("revision"))).expect(OK).golden("ParticipationDto.optOut")
            assertTrue("\"optedIn\":false" in left.body && "\"allowRemoteDismiss\":false" in left.body, left.body)
            web.put("/alarms/$a/participation", participation(true, true, left.str("revision"))).expect(Forbidden, "WEB_GRANT_NOT_SUPPORTED").golden("ApiError.webGrant")
            // W5 devices: a name (G3), “다시 보내기” to a phone (G12, 204; never to a browser row), receiving off; on stays in the app.
            web.patch("/devices/${ann.deviceId}", """{"displayName":"Galaxy S24"}""").expect(OK).golden("DeviceDto.renamed")
            web.post("/devices/${ann.deviceId}/resync").expect(NoContent)
            web.post("/devices/${web.deviceId}/resync").expect(UnprocessableEntity, "WEB_CANNOT_RECEIVE_ALARMS").golden("ApiError.resyncWeb")
            web.patch("/devices/${ann.deviceId}", """{"alarmEnabled":false}""").expect(OK).golden("DeviceDto")
            web.post("/devices/${ann.deviceId}/resync").expect(UnprocessableEntity, "DEVICE_NOT_ALARM_ENABLED").golden("ApiError.resyncOff")

            // Rights (D8: recent sign-in first — a 401 the web answers with Google + /sessions/reauth, not a new session).
            web.get("/account/data").expect(Unauthorized, "REAUTH_REQUIRED").golden("ApiError.reauthRequired")
            web.post("/sessions/reauth", """{"idToken":"dev:ann"}""", idem = null).expect(OK).golden("ReauthResponse")
            web.get("/account/data").expect(OK).golden("AccountData")
            val job = web.post("/account/export").expect(Accepted).golden("JobAccepted").str("jobId")
            web.get("/account/export/$job/status").expect(OK).golden("JobStatus")
            web.get("/account/export/$job").expect(Accepted).golden("JobStatus.pending")
            Housekeeping(env.app, env.api.rights, null).runOnce()
            web.get("/account/export/$job/status").expect(OK).golden("JobStatus.ready")
            assertTrue(web.get("/account/export/$job").expect(OK).body.startsWith("{"))
            // W5 deletion, last (it ends the sessions): the shown successor named; the status works with its token only.
            val deletion = web.post("/account/deletion", """{"confirm":true,"successors":[{"groupId":"$g","userId":"${bob.userId}"}]}""")
                .expect(Accepted).golden("JobAccepted.deletion")
            call(HttpMethod.Get, "/account/deletion/${deletion.str("jobId")}", extra = mapOf("X-Deletion-Token" to deletion.str("statusToken")))
                .expect(OK).golden("JobStatus.deletion")
        }
        // The shared answer reading, for the web client's mirror of it.
        val statuses = listOf(null, 200, 201, 204, 304, 400, 401, 403, 404, 408, 409, 410, 422, 429, 500, 502, 503)
        write("ApiStatus", JsonObject(mapOf("cases" to JsonArray(statuses.map {
            JsonObject(mapOf("status" to (it?.let(::JsonPrimitive) ?: JsonNull), "kind" to JsonPrimitive(ApiStatus.of(it).name)))
        }))).toString())
        assertTrue(File(dir, "RingPlanResponse.json").isFile && File(dir, "ApiStatus.json").isFile)
        // Written last: the web check refuses goldens older than the protocol/server sources or not from this run.
        val files = dir.list()!!.filter { it.endsWith(".json") }.sorted()
        write("manifest", JsonObject(mapOf("generatedAtMs" to JsonPrimitive(System.currentTimeMillis()),
            "files" to JsonArray(files.map(::JsonPrimitive)))).toString())
    }
}
