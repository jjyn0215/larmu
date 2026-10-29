package app.larmu.sync

import app.larmu.client.LarmuApi
import app.larmu.client.OutboxRoutes
import app.larmu.client.OutboxSender
import app.larmu.client.SessionAuth
import app.larmu.client.SessionCredentials
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.MemberEvent
import app.larmu.shared.domain.MemberOccurrence
import app.larmu.shared.domain.MemberReducer
import app.larmu.shared.domain.Outcome
import app.larmu.shared.domain.RemoteEffect
import app.larmu.shared.protocol.AckStatus
import app.larmu.shared.protocol.Channel
import app.larmu.shared.protocol.EffectDto
import app.larmu.shared.protocol.EffectSource
import app.larmu.shared.protocol.Envelope
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.ReceiverContext
import app.larmu.shared.protocol.StopOccurrence
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.Participation
import app.larmu.shared.protocol.ApiStatus
import app.larmu.storage.AlarmDatabase
import app.larmu.storage.LocalLedger
import app.larmu.storage.OutboxItem
import app.larmu.storage.OutboxKind
import app.larmu.storage.OutboxRouting
import app.larmu.storage.RevocationKind
import app.larmu.storage.RevocationOutboxApi
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Outbox rows → P9 client routes over the ledger (MockEngine) and FCM data → shared codec/validator → engine, without network or Firebase SDK. */
class ServerContractTest {
    private val user = "11111111-1111-4111-8111-111111111111"
    private val device = "22222222-2222-4222-8222-222222222222"
    private val group = "33333333-3333-4333-8333-333333333333"
    private val occurrence = "44444444-4444-4444-8444-444444444444"
    private val now = Instant.parse("2026-10-19T22:00:30Z")
    private val clock = object : Clock { override fun now() = now }

    /** P9: every kind the ledger stores has a client route (ALARM_WRITE waits for the edit flow) and one reading of answers. */
    @Test fun everyStoredKindHasARouteAndAnswersAreReadOnce() {
        val kinds = (OutboxKind.entries.map { it.name } + RevocationKind.entries.map { it.name }).toSet()
        kinds.forEach { kind -> if (kind == OutboxKind.ALARM_WRITE.name) assertNull(OutboxRoutes.of(kind, "a"), kind) else assertNotNull(OutboxRoutes.of(kind, "a"), kind) }
        assertEquals(OutboxRoutes.Route(HttpMethod.Post, "/occurrences/$occurrence/actions"), OutboxRoutes.of("ACTION", occurrence))
        assertEquals(OutboxRoutes.Route(HttpMethod.Patch, "/devices/$device"), OutboxRoutes.of("DEVICE_RECEIVE_OFF", device))
        assertEquals(OutboxRoutes.Route(HttpMethod.Put, "/groups/$group/members/me/sharing"), OutboxRoutes.of("SHARE_OFF", group))
        // The ledger's rule is the shared one (ApiStatus): revocations end only on 403/404/410, ordinary rows also on a refusal.
        listOf(null, 400, 401, 403, 404, 408, 409, 410, 422, 429, 500, 503).forEach { status ->
            kinds.forEach { kind ->
                val revocation = OutboxRouting.isRevocation(kind)
                assertEquals(ApiStatus.endsRow(revocation, status), OutboxRouting.ends(kind, status), "$kind $status")
                assertEquals(ApiStatus.refused(revocation, status), OutboxRouting.refused(kind, status), "$kind $status")
            }
            assertEquals(status in OutboxRouting.TERMINAL, OutboxRouting.ends("CONSENT_REVOKE", status), "revocation $status")
            assertEquals(status != null && !ApiStatus.retried(status), OutboxRouting.ends("ACTION", status), "ordinary $status")
        }
        assertEquals(setOf(RevocationKind.CONSENT_REVOKE.name, RevocationKind.DEVICE_RECEIVE_OFF.name, RevocationKind.SHARE_OFF.name), kinds.filter(OutboxRouting::isRevocation).toSet())
    }

    /**
     * I3 start condition (A4 review M2) end to end: the leave waits for its consent revoke, moves past that answer (the revision
     * it bumped), goes in the same pass on the new base with a new key, and its answer is the confirmed value.
     */
    @Test fun aLeaveGoesAfterItsRevokeOnTheRevisionTheRevokeMade() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AlarmDatabase.Schema.create(it) }
        val ledger = LocalLedger(AlarmDatabase(driver))
        val ns = "account:$user"
        val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        val joined = Participation(alarm, user, true, 12, null, allowRemoteDismiss = true, dismissConsentEpoch = 2)
        ledger.saveSession(app.larmu.storage.Session(ns, null, user, "android-1", 1, null, null)) // signed in
        ledger.saveConsent(ns, LocalConsent(joined))
        ledger.inTransaction {
            ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "revoke-c1", now)
            ledger.queueOptOut(ns, joined, "optout-1", now)
        }
        val seen = mutableListOf<String>()
        fun participation(revision: Int, optedIn: Boolean, epoch: Int) = """{"alarmId":"$alarm","userId":"$user","optedIn":$optedIn,"revision":"$revision",""" +
            """"snoozeMinutes":5,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,"allowRemoteSnooze":false,""" +
            """"dismissConsentEpoch":"$epoch","snoozeConsentEpoch":"0"}"""
        val engine = MockEngine { request ->
            val path = request.url.encodedPath.removePrefix("/api/v1")
            val body = (request.body as? io.ktor.http.content.TextContent)?.text.orEmpty()
            seen += "${request.method.value} $path ${request.headers["Idempotency-Key"]} $body"
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            when {
                path.endsWith("/consents/revoke") -> respond(participation(13, true, 3), HttpStatusCode.OK, json)
                path.endsWith("/participation") -> respond(participation(14, false, 3), HttpStatusCode.OK, json)
                else -> respond("", HttpStatusCode.NoContent)
            }
        }
        val session = object : SessionAuth {
            override fun current() = SessionCredentials("session-token", user)
            override suspend fun reauthenticate(rejected: SessionCredentials) = false
        }
        val sender = OutboxSender(LarmuApi(HttpClient(engine), "https://api.test/api/v1", session), LedgerOutboxStore(ledger, ns, user), clock, Random(3))
        assertEquals(2, sender.flush().sent)
        assertEquals(2, seen.size)
        assertEquals("POST /alarms/$alarm/consents/revoke revoke-c1", seen[0].substringBefore(" {"))
        assertEquals("PUT /alarms/$alarm/participation optout-1:r13", seen[1].substringBefore(" {"))
        assertEquals(true, seen[1].contains("\"optedIn\":false") && seen[1].contains("\"baseRevision\":\"13\""), seen[1])
        assertEquals(false, ledger.optOutPending(ns, alarm))
        assertEquals(Pair(false, 14L), ledger.loadConsent(ns, alarm, user)!!.confirmed.let { it.optedIn to it.revision })
        assertEquals(0, ledger.outboxCount(ns, "PENDING"))
    }

    /**
     * I3 review ①②: both consents on, then a logout before anything went out and the same account back — the BOTH revoke's
     * answer (two changes, +2) moves the leave, which goes in the same pass on that revision; the confirmed copy it is judged
     * against stayed through the logout.
     */
    @Test fun aLeaveWithBothConsentsGoesAfterALogoutAndLoginOnTheRevisionTheRevokeMade() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AlarmDatabase.Schema.create(it) }
        val ledger = LocalLedger(AlarmDatabase(driver))
        val ns = "account:$user"
        val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        val joined = Participation(alarm, user, true, 12, null, allowRemoteDismiss = true, allowRemoteSnooze = true, dismissConsentEpoch = 2, snoozeConsentEpoch = 1)
        ledger.saveConsent(ns, LocalConsent(joined))
        ledger.inTransaction {
            ledger.revokeConsentLocally(ns, alarm, user, ActionType.entries.toSet(), "revoke-both", now)
            ledger.queueOptOut(ns, joined, "optout-2", now)
        }
        ledger.purgeNamespace(ns) // logged out, offline
        ledger.saveSession(app.larmu.storage.Session(ns, null, user, "android-1", 2, null, null)) // the same account back
        val seen = mutableListOf<String>()
        val revoked = app.larmu.shared.domain.ConsentPolicy.revoke(joined, ActionType.entries.toSet())
        val engine = MockEngine { request ->
            val path = request.url.encodedPath.removePrefix("/api/v1")
            val body = (request.body as? io.ktor.http.content.TextContent)?.text.orEmpty()
            seen += "${request.method.value} $path ${request.headers["Idempotency-Key"]} $body"
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            fun dto(p: Participation) = app.larmu.shared.protocol.ProtocolJson.strict.encodeToString(
                app.larmu.shared.protocol.ParticipationDto.serializer(), app.larmu.shared.protocol.ParticipationDto.from(p))
            when {
                path.endsWith("/consents/revoke") -> respond(dto(revoked), HttpStatusCode.OK, json)
                path.endsWith("/participation") -> respond(dto(revoked.copy(optedIn = false, revision = revoked.revision + 1)), HttpStatusCode.OK, json)
                else -> respond("", HttpStatusCode.NoContent)
            }
        }
        val session = object : SessionAuth {
            override fun current() = SessionCredentials("session-token", user)
            override suspend fun reauthenticate(rejected: SessionCredentials) = false
        }
        val sender = OutboxSender(LarmuApi(HttpClient(engine), "https://api.test/api/v1", session), LedgerOutboxStore(ledger, ns, user), clock, Random(3))
        assertEquals(2, sender.resume().sent, "after the login: the revoke, then the leave") // before any snapshot
        assertEquals(14, revoked.revision)
        assertEquals("PUT /alarms/$alarm/participation optout-2:r14", seen[1].substringBefore(" {"))
        assertEquals(true, seen[1].contains("\"baseRevision\":\"14\""), seen[1])
        assertEquals(false, ledger.optOutPending(ns, alarm))
        assertEquals(false, ledger.loadConsent(ns, alarm, user)!!.confirmed.optedIn)
    }

    /** s1-verification 10.6 M4 착수 조건 2·3·5 end to end: the client sender over the real ledger (in-memory SQLite, MockEngine). */
    @OptIn(RevocationOutboxApi::class)
    @Test fun theSenderHandsAnswersAndStatusesToTheLedger() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AlarmDatabase.Schema.create(it) }
        val ledger = LocalLedger(AlarmDatabase(driver))
        val ns = "account:$user"
        val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        ledger.saveConsent(ns, LocalConsent(Participation(alarm, user, true, 12, null, allowRemoteDismiss = true, dismissConsentEpoch = 2)))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "revoke-c1", now)
        ledger.applyServerReceive(ns, device, true)
        ledger.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, device, """{"alarmEnabled":false}""", "receive-d1", now)
        assertEquals(Outcome.APPLIED, ledger.applyServerSharing(ns, group, true, 5))
        ledger.enqueueRevocation(ns, RevocationKind.SHARE_OFF, group, """{"shareResponse":false,"baseShareRevision":"5"}""", "share-s1", now)
        ledger.enqueue(ns, OutboxItem("logout-1", OutboxKind.SESSION_REVOKE, device, "{}"), now)
        var revokeAnswers = 0
        val seen = mutableListOf<String>()
        val engine = MockEngine { request ->
            val path = request.url.encodedPath.removePrefix("/api/v1")
            seen += "${request.method.value} $path ${request.headers["Idempotency-Key"]}"
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            when {
                path.endsWith("/consents/revoke") && revokeAnswers++ == 0 -> respond("""{"code":"INVALID_TYPE","messageKey":"x","requestId":"r"}""", HttpStatusCode.BadRequest, json)
                path.endsWith("/consents/revoke") -> respond("""{"alarmId":"$alarm","userId":"$user","optedIn":true,"revision":"13","snoozeMinutes":5,"dismissScope":"SELF_DEVICES",""" +
                    """"snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,"allowRemoteSnooze":false,"dismissConsentEpoch":"3","snoozeConsentEpoch":"0"}""", HttpStatusCode.OK, json)
                path == "/devices/$device" -> respond("""{"deviceId":"$device","platform":"ANDROID","alarmEnabled":false,"hasPushToken":true,"createdAt":"2026-10-01T00:00:00Z"}""", HttpStatusCode.OK, json)
                path.endsWith("/sharing") -> respond("""{"code":"NOT_A_MEMBER","messageKey":"x","requestId":"r"}""", HttpStatusCode.NotFound, json)
                else -> respond("", HttpStatusCode.NoContent)
            }
        }
        val session = object : SessionAuth {
            override fun current() = SessionCredentials("session-token", user)
            override suspend fun reauthenticate(rejected: SessionCredentials) = false
        }
        val api = LarmuApi(HttpClient(engine), "https://api.test/api/v1", session)
        val sender = OutboxSender(api, LedgerOutboxStore(ledger, ns, user), clock, Random(3))
        // Revoke refused (400): kept and blocking, counted as sent so the session revoke may go; receive-off answer stored;
        // sharing-off gone (404): ended, the server value decides again.
        val first = sender.flush()
        assertEquals(OutboxSender.Report(sent = 2, failed = 2, ended = 1, skipped = 0, stopped = null), first)
        assertEquals(listOf("POST /alarms/$alarm/consents/revoke revoke-c1", "PATCH /devices/$device receive-d1", "PUT /groups/$group/members/me/sharing share-s1",
            "POST /sessions/revoke logout-1"), seen)
        assertEquals(false, ledger.loadConsent(ns, alarm, user)!!.allows(ActionType.DISMISS))
        assertEquals(400, ledger.revocationErrors(ns).single().refusedStatus)
        assertEquals(false, ledger.receiveEnabled(ns, device))
        assertEquals(true, ledger.shareResponse(ns, group))
        assertEquals(1, ledger.outboxCount(ns, "PENDING"))
        // Waiting for its backoff it is not due; re-login/reconnect sends the revoke now and its answer ends it (R13, epoch 3).
        assertEquals(0, sender.flush().sent)
        assertEquals(1, sender.resume().sent)
        val consent = ledger.loadConsent(ns, alarm, user)!!
        assertEquals(Triple(13L, 3L, emptySet<ActionType>()), Triple(consent.confirmed.revision, consent.confirmed.dismissConsentEpoch, consent.pendingRevoke))
        assertEquals("POST /alarms/$alarm/consents/revoke revoke-c1", seen.last(), "same key on every attempt")
        assertEquals(0, ledger.outboxCount(ns, "PENDING"))
        assertEquals(listOf(3L, 1L), listOf(ledger.outboxCount(ns, "DONE"), ledger.outboxCount(ns, "DEAD")))
        driver.close()
    }

    /**
     * I3-5 review A1·Major 1: the switch toggled and the alarm edited again while their writes are on their way (inside the
     * request). The answers are for what was sent: what changed meanwhile goes next on the revision answered; a binding written
     * before v12 (base 0) meets a 409 and goes again, as the switch is now, on the 409's current revision.
     */
    @Test fun whatChangesWhileAWriteIsOnItsWayGoesNextOnItsAnswer() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AlarmDatabase.Schema.create(it) }
        val ledger = LocalLedger(AlarmDatabase(driver))
        val ns = "account:$user"
        val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        val rule = app.larmu.shared.domain.ScheduleRule(kotlinx.datetime.LocalTime(7, 0), app.larmu.shared.domain.WeekdaySet.EVERY_DAY, "Asia/Seoul",
            kotlinx.datetime.LocalDate(2026, 10, 1))
        val confirmed = app.larmu.shared.domain.AlarmDefinition(alarm, app.larmu.shared.domain.AlarmScope.PERSONAL, user, null, "Gym", 3,
            app.larmu.shared.domain.ScheduleVersion(1, Instant.parse("2026-10-01T00:00:00Z"), rule))
        ledger.applySnapshotAlarm(ns, confirmed, emptyList())
        fun at(hour: Int, revision: Long, version: Long) = confirmed.copy(revision = revision,
            schedule = app.larmu.shared.domain.ScheduleVersion(version, now, rule.copy(localTime = kotlinx.datetime.LocalTime(hour, 0))))
        ledger.writePersonal(ns, at(8, 4, 2), "edit-key-1", now)
        ledger.writeBinding(ns, alarm, device, false, "bind-key-1", now)
        val seen = mutableListOf<String>()
        val engine = MockEngine { request ->
            val path = request.url.encodedPath.removePrefix("/api/v1")
            val body = (request.body as? io.ktor.http.content.TextContent)?.text.orEmpty()
            seen += "${request.method.value} $path ${request.headers["Idempotency-Key"]} $body"
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            when {
                request.method == HttpMethod.Patch && seen.count { it.startsWith("PATCH") } == 1 -> {
                    ledger.writePersonal(ns, at(9, 4, 3), "edit-key-2", now) // edited again while the first is on its way
                    respond(alarmDto(at(8, 4, 2)), HttpStatusCode.OK, json)
                }
                request.method == HttpMethod.Patch -> respond(alarmDto(at(9, 5, 3)), HttpStatusCode.OK, json)
                path.contains("/alarm-bindings/") && seen.count { it.contains("/alarm-bindings/") } == 1 -> {
                    ledger.writeBinding(ns, alarm, device, true, "bind-key-2", now) // switched again while the first is on its way
                    respond("""{"code":"REVISION_CONFLICT","messageKey":"x","requestId":"r","currentRevision":"3"}""", HttpStatusCode.Conflict, json)
                }
                path.contains("/alarm-bindings/") -> respond("""{"deviceId":"$device","alarmId":"$alarm","enabled":true,"revision":"4"}""", HttpStatusCode.OK, json)
                else -> respond("", HttpStatusCode.NoContent)
            }
        }
        val session = object : SessionAuth {
            override fun current() = SessionCredentials("session-token", user)
            override suspend fun reauthenticate(rejected: SessionCredentials) = false
        }
        OutboxSender(LarmuApi(HttpClient(engine), "https://api.test/api/v1", session), LedgerOutboxStore(ledger, ns, user), clock, Random(3)).flush()
        val patches = seen.filter { it.startsWith("PATCH") }
        assertEquals(listOf("edit-key-1", "edit-key-2"), patches.map { it.split(" ")[2] })
        assertEquals(true, patches[1].contains("\"baseRevision\":\"4\"") && patches[1].contains("09:00"), patches[1])
        assertEquals(5L to kotlinx.datetime.LocalTime(9, 0), ledger.loadRecord(ns, alarm)!!.let { it.revision to it.definition!!.schedule.rule.localTime })
        val bindings = seen.filter { it.contains("/alarm-bindings/") }
        assertEquals(listOf("bind-key-1", "bind-key-1:r3"), bindings.map { it.split(" ")[2] })
        assertEquals(true, bindings[0].contains("\"baseRevision\":\"0\""), bindings[0])
        assertEquals(true, bindings[1].contains("\"enabled\":true") && bindings[1].contains("\"baseRevision\":\"3\""), bindings[1])
        assertEquals(4L, ledger.bindingRevision(ns, alarm))
        assertEquals(false, ledger.writePending(ns, alarm))
        driver.close()
    }

    private fun alarmDto(d: app.larmu.shared.domain.AlarmDefinition) = app.larmu.shared.protocol.ProtocolJson.strict.encodeToString(app.larmu.shared.protocol.AlarmDto.serializer(),
        app.larmu.shared.protocol.AlarmDto(app.larmu.shared.protocol.AlarmDefinitionDto.from(d), canEdit = true))

    private fun stop(eventId: String, sessionEpoch: Long = 3, membershipEpoch: Long = 2, expires: Instant = now + kotlin.time.Duration.parse("90s")): Map<String, String> {
        val effect = EffectDto("55555555-5555-4555-8555-555555555555", "66666666-6666-4666-8666-666666666666", occurrence, ActionType.DISMISS, 4, expires)
        val payload = ProtocolCodec.encodePayload(StopOccurrence("77777777-7777-4777-8777-777777777777", occurrence, 0, effect = effect))
        return ProtocolCodec.toFcmData(Envelope(1, eventId, Channel.COMMAND, MessageType.STOP_OCCURRENCE, 1, emptyList(), user, device, sessionEpoch,
            group, membershipEpoch, occurrence, 0, 9, effect.effectId, effect.originActionId, EffectSource.GROUP_REMOTE, 4, now, null, expires, payload))
    }

    @Test fun pushMessagesGoThroughSharedValidationIntoTheEngine() {
        val applied = mutableListOf<RemoteEffect>()
        val applier = object : RemoteApplier {
            override fun applyRemoteEffect(eventId: String, effect: RemoteEffect): MemberReducer.Reduced {
                applied += effect
                return MemberReducer.Reduced(MemberOccurrence(occurrence, user, now, 2), Outcome.APPLIED)
            }
            override fun applyServerEvent(occurrenceId: String, event: MemberEvent): MemberReducer.Reduced? = null
            override fun applyAccountChange(userId: String, eventId: String, change: AccountChange): Outcome? = null
        }
        var ctx: ReceiverContext? = ReceiverContext(user, device, 3, mapOf(group to 2))
        val adapter = PushMessageAdapter(applier, { ctx }, clock)
        val ok = adapter.onMessage(stop("88888888-8888-4888-8888-888888888881"))!!
        assertEquals(AckStatus.APPLIED, ok.status)
        assertEquals(user, applied.single().targetUserId)
        assertEquals(2L, applied.single().membershipEpoch)
        // Previous session epoch, left group, expired command: STALE, never applied.
        assertEquals("SESSION_EPOCH", adapter.onMessage(stop("88888888-8888-4888-8888-888888888882", sessionEpoch = 2))!!.reason)
        assertEquals("MEMBERSHIP_EPOCH", adapter.onMessage(stop("88888888-8888-4888-8888-888888888883", membershipEpoch = 1))!!.reason)
        assertEquals("EXPIRED", adapter.onMessage(stop("88888888-8888-4888-8888-888888888884", expires = now))!!.reason)
        assertEquals(1, applied.size)
        // Newer schema: UNSUPPORTED, reservations untouched; unknown session identity: hold (no ACK, no guess).
        val newer = stop("88888888-8888-4888-8888-888888888885") + ("schemaVersion" to "2")
        assertEquals(AckStatus.UNSUPPORTED, adapter.onMessage(newer)!!.status)
        ctx = null
        assertNull(adapter.onMessage(stop("88888888-8888-4888-8888-888888888886")))
    }

    /** I3-4: the account's state goes to the engine for the session's account; its ACK says the revision held, or STALE; locked: it waits. */
    @Test fun accountStateGoesToTheEngineWithItsAck() {
        val changes = mutableListOf<Pair<String, AccountChange>>()
        var outcome: Outcome? = Outcome.APPLIED
        val applier = object : RemoteApplier {
            override fun applyRemoteEffect(eventId: String, effect: RemoteEffect): MemberReducer.Reduced? = null
            override fun applyServerEvent(occurrenceId: String, event: MemberEvent): MemberReducer.Reduced? = null
            override fun applyAccountChange(userId: String, eventId: String, change: AccountChange): Outcome? { changes += userId to change; return outcome }
        }
        val adapter = PushMessageAdapter(applier, { ReceiverContext(user, device, 3, mapOf(group to 2)) }, clock)
        val alarm = "55555555-5555-4555-8555-555555555551"
        val definition = app.larmu.shared.protocol.AlarmDefinitionDto(alarm, app.larmu.shared.domain.AlarmScope.GROUP, null, group, "Study", 4,
            app.larmu.shared.protocol.ScheduleDto(1, now, kotlinx.datetime.LocalTime(8, 0), 127, "Asia/Seoul", kotlinx.datetime.LocalDate(2026, 10, 20), enabled = true))
        fun upsert(eventId: String, bindingDevice: String) = ProtocolCodec.toFcmData(Envelope(1, eventId, Channel.STATE, MessageType.ALARM_UPSERT, 1, emptyList(), user, device, 3,
            group, 2, alarm, 4, 10, issuedAt = now, payload = ProtocolCodec.encodePayload(app.larmu.shared.protocol.AlarmUpsert(definition,
                binding = app.larmu.shared.protocol.BindingDto(bindingDevice, alarm, false, 1)))))
        val ack = adapter.onMessage(upsert("88888888-8888-4888-8888-888888888891", device))!!
        assertEquals(AckStatus.APPLIED to 4L, ack.status to ack.appliedRevision)
        val (to, change) = changes.single()
        assertEquals(user, to)
        assertEquals(false, (change as AccountChange.AlarmUpserted).alarm.ringsHere, "this device's binding")
        assertEquals(2L, change.alarm.membershipEpoch)
        adapter.onMessage(upsert("88888888-8888-4888-8888-888888888892", "22222222-2222-4222-8222-000000000009"))
        assertNull((changes.last().second as AccountChange.AlarmUpserted).alarm.ringsHere, "another device's binding is not this one's")
        outcome = Outcome.STALE
        assertEquals(AckStatus.STALE to "STALE", adapter.onMessage(upsert("88888888-8888-4888-8888-888888888893", device))!!.let { it.status to it.reason })
        outcome = null
        assertNull(adapter.onMessage(upsert("88888888-8888-4888-8888-888888888894", device)), "CE locked: no ACK, it waits")
    }
}
