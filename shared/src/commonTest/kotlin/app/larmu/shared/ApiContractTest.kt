package app.larmu.shared

import app.larmu.shared.protocol.AckBatch
import app.larmu.shared.protocol.ApiError
import app.larmu.shared.protocol.EnrollRequest
import app.larmu.shared.protocol.ExecutionReport
import app.larmu.shared.protocol.ExecutionStatus
import app.larmu.shared.protocol.ParticipationUpdate
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SyncPage
import kotlinx.datetime.Instant
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    @Test fun serverDecodingRejectsSmuggledFields() {
        val enroll = """{"idToken":"t","age16Confirmed":true,"agePolicyVersion":"1","termsVersion":"1","privacyVersion":"1","displayName":"A",
            "uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}"""
        assertEquals(true, ProtocolJson.strict.decodeFromString(EnrollRequest.serializer(), enroll).age16Confirmed)
        // Missing confirmation decodes as null so the server answers 403 AGE_REQUIRED rather than 400.
        assertEquals(null, ProtocolJson.strict.decodeFromString(EnrollRequest.serializer(), enroll.replace("\"age16Confirmed\":true,", "")).age16Confirmed)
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
}
