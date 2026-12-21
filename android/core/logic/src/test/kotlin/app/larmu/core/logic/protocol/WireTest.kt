package app.larmu.core.logic.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

/** What shared/fixtures has no input for (SPEC.md 6.3 `forwardCompat`): a message that is not a JSON object has no event id. */
class WireTest {
    private val notAnObject = Decoded.Rejected(AckStatus.FAILED, AckReason.NOT_JSON_OBJECT, null)

    @Test fun anArrayIsNotAnObject() = assertEquals(notAnObject, Wire.decode("[1]"))

    @Test fun textThatIsNotJsonIsNotAnObject() = assertEquals(notAnObject, Wire.decode("{\"schemaVersion\":"))

    @Test fun aQuotedSchemaVersionIsMalformedButKeepsTheEventId() = assertEquals(
        Decoded.Rejected(AckStatus.FAILED, AckReason.MALFORMED, "e"),
        Wire.decode("{\"schemaVersion\":\"1\",\"eventId\":\"e\"}"),
    )
}
