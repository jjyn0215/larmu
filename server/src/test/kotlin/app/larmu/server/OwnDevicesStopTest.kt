package app.larmu.server

import app.larmu.server.db.sqlQuery
import io.ktor.http.HttpStatusCode.Companion.OK
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/**
 * 2026-12-02 on a phone (two Android installs of one account): a dismiss on one of my devices (SELF_DEVICES) reaches my other
 * Android device as soon as the server has the action — its push is queued in the action's own transaction (the NOTIFY wakes the
 * delivery worker at commit, PRD 6.2). HIGH STOP_OCCURRENCE to a device whose fresh execution report says it rings this
 * occurrence; NORMAL MEMBER_STATE_CHANGED to the others; nothing to the device that acted (it has the answer).
 */
class OwnDevicesStopTest {
    /** Pushes queued for [deviceId] about [occurrence]: (event type, priority). */
    private fun TestEnv.outbox(deviceId: String, occurrence: String): List<Pair<String, String>> = db.blockingTx {
        sqlQuery("""SELECT e.type, o.priority FROM delivery_outbox o JOIN sync_events e ON e.event_id = o.event_id
                    WHERE o.device_id = ? AND e.occurrence_id = ? ORDER BY o.id""", UUID.fromString(deviceId), UUID.fromString(occurrence)) {
            it.getString(1) to it.getString(2)
        }
    }

    @Test fun aDismissOnOneOfMyPhonesIsPushedToTheOtherAtOnce() = TestEnv().use { env ->
        env.http {
            val phone = user("ann")
            val other = login("ann", installation = "install-ann-2")
            val alarm = phone.personalAlarm()
            val occurrence = occurrenceId(alarm)
            env.clock.current = FIRST_PLANNED + 6.seconds
            phone.act(alarm, "DISMISS", at = env.clock.now()).expect(OK)
            // Without an execution report the server cannot tell that the other phone rings: the state change, NORMAL.
            assertEquals(listOf("MEMBER_STATE_CHANGED" to "NORMAL"), env.outbox(other.deviceId, occurrence))
            assertEquals(emptyList(), env.outbox(phone.deviceId, occurrence), "not to the phone that acted")
        }
    }

    @Test fun aPhoneThatReportedItRingsGetsTheHighStop() = TestEnv().use { env ->
        env.http {
            val phone = user("ann")
            val other = login("ann", installation = "install-ann-2")
            val alarm = phone.personalAlarm()
            val occurrence = occurrenceId(alarm)
            env.clock.current = FIRST_PLANNED + 2.seconds
            other.ringing(alarm).expect(OK)
            env.clock.current = FIRST_PLANNED + 6.seconds
            phone.act(alarm, "DISMISS", at = env.clock.now()).expect(OK)
            assertEquals(listOf("STOP_OCCURRENCE" to "HIGH"), env.outbox(other.deviceId, occurrence))
            assertEquals(emptyList(), env.outbox(phone.deviceId, occurrence))
        }
    }
}
