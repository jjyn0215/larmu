package app.larmu.shared

import app.larmu.shared.domain.AlarmAggregateReducer
import app.larmu.shared.domain.RingingContract
import app.larmu.shared.domain.ScheduleTimeline
import app.larmu.shared.protocol.AckBatch
import app.larmu.shared.protocol.AlarmDefinitionDto
import app.larmu.shared.protocol.AlarmDeviceList
import app.larmu.shared.protocol.ApiError
import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.DeviceList
import app.larmu.shared.protocol.DeviceRegistration
import app.larmu.shared.protocol.InvitePreview
import app.larmu.shared.protocol.MessagePayload
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ProfileDto
import app.larmu.shared.protocol.SessionRevoked
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.ReplacedWebSessionDto
import app.larmu.shared.protocol.RingerUpdate
import app.larmu.shared.protocol.SessionRevokeReason
import app.larmu.shared.protocol.WebSessionRequest
import app.larmu.shared.protocol.WebSessionResponse
import app.larmu.shared.protocol.ApplyState
import app.larmu.shared.protocol.DeletionRequest
import app.larmu.shared.protocol.EnrollRequest
import app.larmu.shared.protocol.GroupCreate
import app.larmu.shared.protocol.GroupDto
import app.larmu.shared.protocol.GroupOccurrenceDto
import app.larmu.shared.protocol.JobStatus
import app.larmu.shared.protocol.SyncFetchReason
import app.larmu.shared.protocol.PayloadBudget
import app.larmu.shared.protocol.ExecutionReport
import app.larmu.shared.protocol.ExecutionStatus
import app.larmu.shared.protocol.ParticipationUpdate
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.RingPlanItem
import app.larmu.shared.protocol.RingPlanRemoteStop
import app.larmu.shared.protocol.RingPlanResponse
import app.larmu.shared.protocol.SchedulePlanResponse
import app.larmu.shared.protocol.SyncCursor
import app.larmu.shared.protocol.SyncPage
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.OwnKind
import kotlinx.datetime.Instant
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** M3 REST contract DTOs (PRD 7.2): decimal-string 64-bit fields, strict server decoding, tolerant client decoding. */
class ApiContractTest {
    @Test fun revisionsAndCursorsAreDecimalStrings() {
        val page = SyncPage(listOf(JsonObject(mapOf("eventSeq" to JsonPrimitive("9007199254740993")))), 9_007_199_254_740_993, false)
        val text = ProtocolJson.strict.encodeToString(SyncPage.serializer(), page)
        assertTrue("\"nextCursor\":\"9007199254740993\"" in text, text)
        assertEquals(page, ProtocolJson.tolerant.decodeFromString(SyncPage.serializer(), text))
        val error = ApiError("REVISION_CONFLICT", "error.revision_conflict", "r", currentRevision = 3)
        assertTrue("\"currentRevision\":\"3\"" in ProtocolJson.strict.encodeToString(ApiError.serializer(), error))
    }

    /** PRD rev 9: a profile made without the age check has no age fields; an older one keeps them. */
    @Test fun profileAgeFieldsAreOptional() {
        val base = """{"userId":"u","displayName":"A","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul","hourCycle":"H23",""" +
            """"termsVersion":"1","privacyVersion":"1","profileRevision":"1"}"""
        val modern = ProtocolJson.strict.decodeFromString(ProfileDto.serializer(), base)
        assertEquals(null, modern.age16ConfirmedAt)
        assertTrue("age" !in ProtocolJson.strict.encodeToString(ProfileDto.serializer(), modern).lowercase().replace("language", ""))
        val older = ProtocolJson.strict.decodeFromString(ProfileDto.serializer(),
            base.replace("\"termsVersion\"", "\"age16ConfirmedAt\":\"2026-10-01T00:00:00Z\",\"agePolicyVersion\":\"2026-10\",\"termsVersion\""))
        assertEquals("2026-10", older.agePolicyVersion)
    }

    @Test fun serverDecodingRejectsSmuggledFields() {
        val enroll = """{"idToken":"t","age16Confirmed":true,"agePolicyVersion":"1","termsVersion":"1","privacyVersion":"1","displayName":"A",
            "uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}"""
        assertEquals(true, ProtocolJson.strict.decodeFromString(EnrollRequest.serializer(), enroll).age16Confirmed)
        // PRD rev 9: no age check — today's clients send neither age field; an older app's pair still decodes (and is kept).
        val modern = ProtocolJson.strict.decodeFromString(EnrollRequest.serializer(), enroll.replace("\"age16Confirmed\":true,\"agePolicyVersion\":\"1\",", ""))
        assertEquals(null, modern.age16Confirmed)
        assertEquals(null, modern.agePolicyVersion)
        assertFailsWith<SerializationException> { ProtocolJson.strict.decodeFromString(EnrollRequest.serializer(), enroll.replace("}", ",\"role\":\"OWNER\"}")) }
        val participation = """{"optedIn":true,"snoozeMinutes":5,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,
            "allowRemoteSnooze":false,"baseRevision":"0","userId":"someone-else"}"""
        assertFailsWith<SerializationException> { ProtocolJson.strict.decodeFromString(ParticipationUpdate.serializer(), participation) }
        assertFailsWith<SerializationException> {
            ProtocolJson.strict.decodeFromString(ParticipationUpdate.serializer(), participation.replace(",\"userId\":\"someone-else\"", "").replace("\"0\"", "-1"))
        }
    }

    @Test fun executionReportsCarryVerifiableOccurrenceIdentity() {
        val report = ExecutionReport("occ", "alarm", 2, Instant.parse("2026-10-19T22:00:00Z"), ExecutionStatus.RINGING, 7, "cycle-1")
        val text = ProtocolJson.strict.encodeToString(AckBatch.serializer(), AckBatch(executions = listOf(report)))
        assertTrue("\"scheduleVersion\":\"2\"" in text && "\"executionSeq\":\"7\"" in text && "\"plannedAt\":\"2026-10-19T22:00:00Z\"" in text, text)
        assertEquals(report, ProtocolJson.strict.decodeFromString(AckBatch.serializer(), text).executions.single())
    }

    /** P8: additions are optional, so an M3-era body still decodes and new bodies decode with unknown extras ignored. */
    @Test fun p8AdditionsAreOptionalAndTolerant() {
        val m3Group = """{"groupId":"g","name":"F","revision":"1","role":"OWNER","memberCount":1,"archived":false,"membershipEpoch":"1","shareResponse":false,"shareRevision":"0"}"""
        val g = ProtocolJson.tolerant.decodeFromString(GroupDto.serializer(), m3Group)
        assertEquals(null, g.color); assertEquals(null, g.ownerChange)
        val m3Occurrence = """{"occurrenceId":"o","alarmId":"a","title":"t","plannedAt":"2026-10-19T22:00:00Z","displayLocalDate":"2026-10-20","localLabel":"x","members":[]}"""
        val o = ProtocolJson.tolerant.decodeFromString(GroupOccurrenceDto.serializer(), m3Occurrence)
        assertEquals(0, o.hiddenCount); assertEquals(null, o.publicUpdatedAt)
        val future = """{"code":"REVISION_CONFLICT","messageKey":"k","requestId":"r","currentRevision":"4","someFutureField":{"x":1}}"""
        assertEquals(4L, ProtocolJson.tolerant.decodeFromString(ApiError.serializer(), future).currentRevision)
        val status = ProtocolJson.tolerant.decodeFromString(JobStatus.serializer(), """{"jobId":"j","status":"READY","requestedAt":"2026-10-19T22:00:00Z","expiresAt":"2026-10-19T22:15:00Z"}""")
        assertEquals(Instant.parse("2026-10-19T22:15:00Z"), status.expiresAt)
        // Absent optional fields never reach the wire (explicitNulls = false): M3 envelope bytes stay the same.
        val definition = """{"alarmId":"a","scope":"GROUP","groupId":"g","title":"t","revision":"2","schedule":{"scheduleVersion":"1","effectiveAt":"2026-10-19T22:00:00Z","localTime":"07:00","weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-10-20","enabled":true}}"""
        val decoded = ProtocolJson.strict.decodeFromString(AlarmDefinitionDto.serializer(), definition)
        assertEquals(definition, ProtocolJson.strict.encodeToString(AlarmDefinitionDto.serializer(), decoded))
        val list = ProtocolJson.tolerant.decodeFromString(AlarmDeviceList.serializer(),
            """{"alarmId":"a","revision":"3","devices":[{"deviceId":"d","platform":"ANDROID","alarmEnabled":true,"applyState":"APPLIED","appliedRevision":"3"}]}""")
        assertEquals(ApplyState.APPLIED, list.devices.single().applyState)
        assertEquals(SyncFetchReason.PAYLOAD_TOO_LARGE, PayloadBudget.HINT_REASON)
        // An M3 ack batch still decodes on the (strict) server; apply reports are optional.
        assertEquals(emptyList(), ProtocolJson.strict.decodeFromString(AckBatch.serializer(), """{"acks":[]}""").alarms)
        val report = ProtocolJson.strict.decodeFromString(AckBatch.serializer(), """{"alarms":[{"alarmId":"a","appliedRevision":"3"}]}""")
        assertEquals(3L, report.alarms.single().appliedRevision)
    }

    @Test fun p8RequestAdditionsStayStrict() {
        assertEquals(emptyList(), ProtocolJson.strict.decodeFromString(DeletionRequest.serializer(), """{"confirm":true}""").successors)
        val chosen = ProtocolJson.strict.decodeFromString(DeletionRequest.serializer(), """{"confirm":true,"successors":[{"groupId":"g","userId":"u"}]}""")
        assertEquals("u", chosen.successors.single().userId)
        assertFailsWith<SerializationException> { ProtocolJson.strict.decodeFromString(DeletionRequest.serializer(), """{"confirm":true,"successors":[{"groupId":"g","userId":"u","role":"OWNER"}]}""") }
        assertEquals(3, ProtocolJson.strict.decodeFromString(GroupCreate.serializer(), """{"name":"F","color":3}""").color)
        assertFailsWith<SerializationException> { ProtocolJson.strict.decodeFromString(GroupCreate.serializer(), """{"name":"F","ownerId":"x"}""") }
    }

    /** S1-c C6: the ring-plan DTOs are new (no existing DTO changed); 64-bit values are decimal strings, absent options stay off the wire. */
    @Test fun ringPlanContractIsDecimalAndTolerant() {
        val at = Instant.parse("2026-10-19T22:00:00Z")
        val item = RingPlanItem("o", "a", 2, at, Instant.parse("2026-10-19T23:00:00Z"), Instant.parse("2026-10-19T22:10:00Z"), "t", AlarmScope.PERSONAL,
            null, "label", OwnKind.SNOOZED, Instant.parse("2026-10-19T22:05:30Z"), 1, 0, 9_007_199_254_740_993, 5, ActionScope.SELF_DEVICES, ActionScope.SELF_DEVICES)
        val plan = RingPlanResponse("u", at, at, 9_007_199_254_740_993, at, at, false, listOf(item))
        val text = ProtocolJson.strict.encodeToString(RingPlanResponse.serializer(), plan)
        assertTrue("\"cursor\":\"9007199254740993\"" in text && "\"memberRevision\":\"9007199254740993\"" in text && "\"scheduleVersion\":\"2\"" in text, text)
        assertTrue("groupId" !in text && "remoteStopped" !in text, text)
        assertEquals(plan, ProtocolJson.tolerant.decodeFromString(RingPlanResponse.serializer(), text.replace("\"truncated\"", "\"later\":1,\"truncated\"")))
        val stopped = item.copy(scope = AlarmScope.GROUP, groupId = "g", remoteStopped = RingPlanRemoteStop(ActionType.SNOOZE, Instant.parse("2026-10-19T22:06:00Z")))
        val json = ProtocolJson.strict.encodeToString(RingPlanItem.serializer(), stopped)
        assertTrue("\"remoteStopped\":{\"type\":\"SNOOZE\",\"until\":\"2026-10-19T22:06:00Z\"}" in json, json)
        assertEquals(stopped, ProtocolJson.strict.decodeFromString(RingPlanItem.serializer(), json))
        assertEquals(RingPlanRemoteStop(ActionType.DISMISS), ProtocolJson.tolerant.decodeFromString(RingPlanRemoteStop.serializer(), """{"type":"DISMISS"}"""))
    }

    /** S1-c L1: `/plan` gained only an optional `truncated` (default false); an S1-b body still decodes. */
    @Test fun planTruncatedIsAnOptionalAddition() {
        val s1b = """{"displayZoneId":"Asia/Seoul","formatLocale":"ko-KR","hourCycle":"H23","from":"2026-10-19T21:50:00Z","to":"2026-10-22T22:00:00Z","items":[],"generatedAt":"2026-10-19T21:50:00Z"}"""
        val old = ProtocolJson.tolerant.decodeFromString(SchedulePlanResponse.serializer(), s1b)
        assertEquals(false, old.truncated)
        val text = ProtocolJson.strict.encodeToString(SchedulePlanResponse.serializer(), old.copy(truncated = true))
        assertTrue(text.endsWith(",\"truncated\":true}"), text)
        assertEquals(true, ProtocolJson.tolerant.decodeFromString(SchedulePlanResponse.serializer(), text).truncated)
    }

    /**
     * S1-d6: a cursor's high bits are the sync generation. Before any restore everything is generation 0; a restore starts a higher
     * one, and a snapshot is a restored server's when its generation is higher or its cursor went back. Wire form unchanged.
     */
    @Test fun syncCursorGenerations() {
        assertEquals(0L, SyncCursor.generation(0)); assertEquals(0L, SyncCursor.generation((1L shl 40) - 1))
        assertEquals(1L shl 40, SyncCursor.base(1)); assertEquals(1L, SyncCursor.generation(SyncCursor.base(1) + 12345))
        assertTrue(SyncCursor.base(SyncCursor.MAX_GENERATION) > 0)
        assertFailsWith<IllegalArgumentException> { SyncCursor.base(SyncCursor.MAX_GENERATION + 1) }
        assertFailsWith<IllegalArgumentException> { SyncCursor.base(-1) }
        assertTrue(SyncCursor.serverRestored(reached = 900, snapshotCursor = SyncCursor.base(1)), "a later generation")
        assertTrue(SyncCursor.serverRestored(reached = 900, snapshotCursor = 400), "went back without a new generation")
        assertTrue(SyncCursor.serverRestored(reached = SyncCursor.base(2) + 5, snapshotCursor = 400), "back to before an earlier restore")
        assertFalse(SyncCursor.serverRestored(reached = 900, snapshotCursor = 900))
        assertFalse(SyncCursor.serverRestored(reached = 900, snapshotCursor = 1200))
        assertFalse(SyncCursor.serverRestored(reached = SyncCursor.base(1) + 3, snapshotCursor = SyncCursor.base(1) + 9))
        // Still one decimal string on the wire, 19 digits at most (the web reads it as a decimal, compares with BigInt).
        val page = ProtocolJson.strict.encodeToString(SyncPage.serializer(), SyncPage(emptyList(), SyncCursor.base(SyncCursor.MAX_GENERATION) + 7, false))
        assertTrue(Regex("\"nextCursor\":\"[1-9][0-9]{0,18}\"").containsMatchIn(page), page)
    }

    /** S1-d5: the SESSION_REVOKED push gained an optional reason; an older body still decodes and an absent reason stays off the wire. */
    @Test fun sessionRevokedPushReasonIsOptional() {
        val old = ProtocolJson.tolerant.decodeFromString(MessagePayload.serializer(), """{"type":"SESSION_REVOKED","revokedSessionEpoch":"3"}""")
        assertEquals(SessionRevoked(3), old)
        assertTrue("reason" !in ProtocolJson.strict.encodeToString(MessagePayload.serializer(), SessionRevoked(3)))
        val text = ProtocolJson.strict.encodeToString(MessagePayload.serializer(), SessionRevoked(3, SessionRevokeReason.DEVICE_REMOVED))
        assertTrue("\"reason\":\"DEVICE_REMOVED\"" in text, text)
        assertEquals(SessionRevoked(3, SessionRevokeReason.DEVICE_REMOVED), ProtocolJson.tolerant.decodeFromString(MessagePayload.serializer(), text))
    }

    /** S1-d4: `alarmEnabled` of POST /devices became optional; bodies with it (older clients) and without it decode strictly. */
    @Test fun deviceRegistrationAlarmEnabledIsOptional() {
        val base = """{"idToken":"t","installationId":"install-1","platform":"ANDROID","planAlgorithmVersion":1,"schemaVersion":1"""
        assertEquals(null, ProtocolJson.strict.decodeFromString(DeviceRegistration.serializer(), "$base}").alarmEnabled)
        assertEquals(true, ProtocolJson.strict.decodeFromString(DeviceRegistration.serializer(), "$base,\"alarmEnabled\":true}").alarmEnabled)
        assertEquals(false, ProtocolJson.strict.decodeFromString(DeviceRegistration.serializer(), "$base,\"alarmEnabled\":false}").alarmEnabled)
        // A client that leaves it null sends no key (explicitNulls = false); one that sets it sends it as before.
        val keep = DeviceRegistration("t", "install-1", Platform.ANDROID, planAlgorithmVersion = 1, schemaVersion = 1)
        assertTrue("alarmEnabled" !in ProtocolJson.strict.encodeToString(DeviceRegistration.serializer(), keep))
        assertTrue("\"alarmEnabled\":true" in ProtocolJson.strict.encodeToString(DeviceRegistration.serializer(), keep.copy(alarmEnabled = true)))
    }

    /**
     * S1-d: plan limits, the browser ringer and the session revoke reason are optional additions only. S1-c bodies still decode
     * and absent values stay off the wire; the new refusals read like every other answer (422 rejected, 401 sign in again).
     */
    /** S1-d9: `ringableFrom` is optional both ways and travels into the domain timeline (the shared rule reads it there). */
    @Test fun ringableFromIsOptionalAndReachesTheTimeline() {
        val old = """{"alarmId":"7c9e6679-7425-40de-944b-e07fc1f90ae7","scope":"PERSONAL","ownerUserId":"u","title":"T","revision":"1",""" +
            """"schedule":{"scheduleVersion":"1","effectiveAt":"2026-10-01T00:00:00Z","localTime":"07:00","weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-10-01","enabled":true}}"""
        val decoded = ProtocolJson.strict.decodeFromString(AlarmDefinitionDto.serializer(), old)
        assertEquals(null, decoded.ringableFrom)
        assertTrue("ringableFrom" !in ProtocolJson.strict.encodeToString(AlarmDefinitionDto.serializer(), decoded))
        val at = Instant.parse("2026-10-19T22:00:49Z")
        val imported = decoded.copy(ringableFrom = at)
        val encoded = ProtocolJson.strict.encodeToString(AlarmDefinitionDto.serializer(), imported)
        assertTrue("\"ringableFrom\":\"2026-10-19T22:00:49Z\"" in encoded, encoded)
        assertEquals(at, ScheduleTimeline.of(imported.toDomain()).ringableFrom)
        assertEquals(imported, AlarmDefinitionDto.from(imported.toDomain()))
        // An older client reads the new body (unknown key ignored).
        assertEquals(decoded.title, ProtocolJson.tolerant.decodeFromString(AlarmDefinitionDto.serializer(), encoded).title)
    }

    /** S1-d9 follow-up: `optedInAt` is optional both ways, and the bounds combine into the one the shared rule reads. */
    @Test fun optedInAtIsOptionalAndBoundsCombine() {
        val old = """{"alarmId":"7c9e6679-7425-40de-944b-e07fc1f90ae7","userId":"00000000-0000-4000-8000-000000000001","optedIn":true,"revision":"2",""" +
            """"membershipEpoch":"1","snoozeMinutes":5,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,""" +
            """"allowRemoteSnooze":false,"dismissConsentEpoch":"0","snoozeConsentEpoch":"0"}"""
        val decoded = ProtocolJson.strict.decodeFromString(ParticipationDto.serializer(), old)
        assertEquals(null, decoded.optedInAt)
        assertTrue("optedInAt" !in ProtocolJson.strict.encodeToString(ParticipationDto.serializer(), decoded))
        val at = Instant.parse("2026-10-19T22:02:00Z")
        val joined = decoded.copy(optedInAt = at)
        assertTrue("\"optedInAt\":\"2026-10-19T22:02:00Z\"" in ProtocolJson.strict.encodeToString(ParticipationDto.serializer(), joined))
        assertEquals(joined, ParticipationDto.from(joined.toDomain()))

        val imported = Instant.parse("2026-10-19T22:00:49Z")
        assertEquals(null, RingingContract.boundOf(null, null))
        assertEquals(imported, RingingContract.boundOf(imported, null))
        assertEquals(at, RingingContract.boundOf(imported, at))
        assertEquals(at, RingingContract.boundOf(at, imported))
        // What a phone keeps: the alarm record's plan takes the later of the alarm's bound and the member's opt-in.
        val definition = ProtocolJson.strict.decodeFromString(AlarmDefinitionDto.serializer(), """{"alarmId":"7c9e6679-7425-40de-944b-e07fc1f90ae7",""" +
            """"scope":"GROUP","groupId":"g","title":"T","revision":"1","schedule":{"scheduleVersion":"1","effectiveAt":"2026-10-01T00:00:00Z",""" +
            """"localTime":"07:00","weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-10-01","enabled":true},"ringableFrom":"$imported"}""").toDomain()
        val record = AlarmAggregateReducer.upsert(null, "e-1", definition).record
        assertEquals(imported, record.timeline()!!.ringableFrom)
        assertEquals(at, record.timeline(optedInAt = at)!!.ringableFrom)
        // A device may not keep the server's opt-in time: state comparisons leave it out, and only it (re-review 2).
        val stored = joined.toDomain().copy(optedInAt = null)
        assertTrue(stored.sameState(joined.toDomain()))
        assertFalse(stored.sameState(joined.toDomain().copy(snoozeMinutes = 10)))
        assertFalse(stored.sameState(joined.toDomain().copy(revision = 3)))
    }

    /** S1-d8: an old server's preview still decodes, and an old client reads the new one without the two fields. */
    @Test fun invitePreviewAdditionsAreOptional() {
        val old = ProtocolJson.tolerant.decodeFromString(InvitePreview.serializer(),
            """{"groupName":"G","inviterDisplayName":null,"memberCount":2,"expiresAt":"2026-10-26T22:00:00Z","alreadyMember":false}""")
        assertEquals(null, old.alarmCount)
        assertEquals(null, old.orb)
        val encoded = ProtocolJson.strict.encodeToString(InvitePreview.serializer(), old.copy(alarmCount = 3, orb = 2))
        assertTrue("\"alarmCount\":3" in encoded && "\"orb\":2" in encoded, encoded)
        assertEquals(old.copy(alarmCount = 3, orb = 2), ProtocolJson.tolerant.decodeFromString(InvitePreview.serializer(), encoded))
    }

    @Test fun s1dAdditionsAreOptional() {
        val list = ProtocolJson.tolerant.decodeFromString(DeviceList.serializer(), """{"devices":[],"activeAlarmDevices":5,"alarmDeviceLimit":5}""")
        assertEquals(null, list.webRingerLimit)
        val now = Instant.parse("2026-10-19T22:00:00Z")
        val device = DeviceDto("d", Platform.ANDROID, true, hasPushToken = true, createdAt = now)
        assertTrue("ringerEnabled" !in ProtocolJson.strict.encodeToString(DeviceDto.serializer(), device))
        val error = ProtocolJson.strict.encodeToString(ApiError.serializer(), ApiError("SESSION_REVOKED", "error.session_revoked", "r",
            reason = SessionRevokeReason.REPLACED_BY_NEW_WEB_SESSION))
        assertTrue("\"reason\":\"REPLACED_BY_NEW_WEB_SESSION\"" in error && "activeRingers" !in error, error)
        val session = ProtocolJson.tolerant.decodeFromString(WebSessionResponse.serializer(),
            """{"userId":"u","deviceId":"d","csrfToken":"c","sessionEpoch":"1","expiresAt":"2026-10-26T22:00:00Z"}""")
        assertEquals(null, session.replacedWebSessions)
        assertEquals(null, session.replaced)
        // S1-d3: the sign-in body may name the browser; the S1-d body (token only) still decodes strictly.
        assertEquals(WebSessionRequest("t"), ProtocolJson.strict.decodeFromString(WebSessionRequest.serializer(), """{"idToken":"t"}"""))
        assertEquals("Chrome · Windows", ProtocolJson.strict.decodeFromString(WebSessionRequest.serializer(),
            """{"idToken":"t","deviceName":"Chrome · Windows"}""").deviceName)
        // S1-d2: what was replaced — absent name/last access stay off the wire.
        val replaced = ProtocolJson.strict.encodeToString(WebSessionResponse.serializer(),
            session.copy(replacedWebSessions = 1, replaced = listOf(ReplacedWebSessionDto(wasRinging = true))))
        assertTrue(replaced.endsWith("\"replacedWebSessions\":1,\"replaced\":[{\"wasRinging\":true}]}"), replaced)
        assertEquals(RingerUpdate(true), ProtocolJson.strict.decodeFromString(RingerUpdate.serializer(), """{"enabled":true}"""))
        assertEquals(ApiStatus.Kind.REJECTED, ApiStatus.of(422))
        assertEquals(ApiStatus.Kind.REAUTH, ApiStatus.of(401))
        assertEquals(ApiStatus.Kind.TERMINAL, ApiStatus.of(403))
    }
}
