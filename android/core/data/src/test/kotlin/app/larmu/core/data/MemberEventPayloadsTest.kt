package app.larmu.core.data

import app.larmu.core.logic.ActionType
import app.larmu.core.logic.ring.GroupEffect
import app.larmu.core.logic.ring.OwnKind
import app.larmu.core.logic.ring.OwnState
import app.larmu.core.logic.ring.ReceiverConsent
import java.time.Instant
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** The account deliveries an occurrence keeps (R3-2b): each comes back as it was written, moments at full precision. */
class MemberEventPayloadsTest {
    private val at = Instant.parse("2026-12-31T22:00:01.123456789Z")
    private val later = Instant.parse("2026-12-31T22:05:00.000001Z")

    private fun roundTrip(event: MemberEvent): MemberEvent? =
        MemberEventPayloads.decode(MemberEventPayloads.typeOf(event)!!, MemberEventPayloads.encode(event), event.at)

    @Test
    fun aConfirmedStateComesBackWhole() {
        val event = MemberEvent.ServerState("e1", 3, OwnState(OwnKind.SNOOZED, later, 1, 2, 7, at, "a1"), at)
        assertEquals(event, roundTrip(event))
        val bare = MemberEvent.ServerState("e2", null, OwnState(OwnKind.DISMISSED, revision = 1), at)
        assertEquals(bare, roundTrip(bare))
    }

    @Test
    fun anEffectComesBackWithTheConsentItWasJudgedWith() {
        val effect = GroupEffect(
            "f1", ActionType.SNOOZE, "o1", "u1", 3, 2, later, "x1", snoozeUntil = later, snoozeCount = 2, remoteSnoozeCount = 1, ringingCycleId = "c1",
        )
        val event = MemberEvent.Effect("e3", effect, ReceiverConsent(allow = true, epoch = 2, pendingRevoke = false, membershipEpoch = 3), at)
        assertEquals(event, roundTrip(event))
        val dismiss = MemberEvent.Effect("e4", GroupEffect("f2", ActionType.DISMISS, "o1", "u1", null, 0, later), ReceiverConsent(false, 0, true, null), at)
        assertEquals(dismiss, roundTrip(dismiss))
    }

    @Test
    fun aRevocationComesBack() {
        val event = MemberEvent.EffectRevoked("e5:f1", "f1", at)
        assertEquals(event, roundTrip(event))
    }

    @Test
    fun anOwnerChangeComesBack() {
        val event = MemberEvent.OwnerChanged("11111111-1111-4111-8111-111111111111", 5, Instant.parse("2026-12-31T22:00:00.123456Z"))
        assertEquals(event, roundTrip(event))
        val local = MemberEvent.OwnerChanged(null, null, Instant.parse("2026-12-31T22:00:00Z"))
        assertEquals(local, roundTrip(local))
    }

    @Test
    fun thisDevicesOwnEventsCarryNone() {
        val ring = MemberEvent.RingStarted("c1", at)
        assertNull(MemberEventPayloads.encode(ring))
        assertNull(MemberEventPayloads.typeOf(ring))
        assertNull(MemberEventPayloads.decode("RING_STARTED", null, at))
    }

    @Test
    fun aPayloadThisAppCannotReadFailsTheRead() {
        assertThrows(SerializationException::class.java) {
            MemberEventPayloads.decode(MemberEventPayloads.EFFECT_REVOKED, """{"eventId":"e","effectId":"f","more":1}""", at)
        }
        assertThrows(IllegalStateException::class.java) { MemberEventPayloads.decode(MemberEventPayloads.SERVER_STATE, null, at) }
    }
}
