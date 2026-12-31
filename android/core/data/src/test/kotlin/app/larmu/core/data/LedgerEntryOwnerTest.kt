package app.larmu.core.data

import app.larmu.core.logic.ActionType
import app.larmu.core.logic.ApplyResult
import app.larmu.core.logic.ring.GroupEffect
import app.larmu.core.logic.ring.OccurrenceStatus
import app.larmu.core.logic.ring.OwnKind
import app.larmu.core.logic.ring.OwnState
import app.larmu.core.logic.ring.ReceiverConsent
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * An occurrence's owner changes (R3-2b review, ADR 0045 decision 3): the member state is the owner's person's events, those of
 * an earlier epoch of theirs judged as of the owner's epoch, another person's left out.
 */
class LedgerEntryOwnerTest {
    private val occurrence = "0ccccccc-0000-5000-8000-000000000001"
    private val planned = Instant.parse("2026-12-31T22:00:00Z")
    private val at = planned.plusSeconds(30)
    private val bob = "11111111-1111-4111-8111-111111111111"
    private val carol = "44444444-4444-4444-8444-444444444444"

    private fun entry(person: String?, epoch: Long?, vararg events: MemberEvent) =
        LedgerEntry(occurrence, "aaaaaaaa-0000-4000-8000-000000000002", 1, planned, false, null, false, events.toList(), person, epoch)

    private fun state(epoch: Long?, revision: Long, kind: OwnKind = OwnKind.SNOOZED) =
        MemberEvent.ServerState("s$revision", epoch, OwnState(kind, planned.plusSeconds(600).takeIf { kind == OwnKind.SNOOZED }, 1, 0, revision, at, null), at)

    private fun effect(id: String, epoch: Long, consentEpoch: Long = epoch, remote: Int = 1) = MemberEvent.Effect(
        "e-$id", GroupEffect(id, ActionType.DISMISS, occurrence, bob, epoch, 0, at.plusSeconds(120), null, remoteSnoozeCount = remote),
        ReceiverConsent(allow = true, epoch = 0, pendingRevoke = false, membershipEpoch = consentEpoch), at,
    )

    @Test
    fun aPersonsStateGoesOnAtTheirNewEpoch() {
        val held = entry(bob, 3, state(3, 1), effect("f1", 3), MemberEvent.OwnerChanged(bob, 5, at))
        assertEquals(Owner(bob, 5), held.owner)
        val member = held.memberOrNew()
        assertEquals(5L, member.membershipEpoch)
        assertEquals("the state confirmed at 3 stays", OwnKind.SNOOZED, member.ownKind)
        assertEquals("the effect applied at 3 stays", true, member.effectApplied("f1"))
        assertEquals(OccurrenceStatus.DISMISSED, member.status(at))
        assertEquals(ApplyResult.APPLIED, member.serverState("s2", 5, OwnState(OwnKind.DISMISSED, null, 1, 0, 2, at, null), at).result)
        assertEquals("MEMBERSHIP_EPOCH", held.memberOrNew().serverState("s3", 3, OwnState(OwnKind.DISMISSED, null, 1, 0, 3, at, null), at).reason)
    }

    @Test
    fun whatWasRefusedForAnotherEpochStaysRefusedButCounted() {
        // An effect of epoch 2 and one whose consent was of epoch 2 came while the entry was at 3: refused, counted. At 5 still so.
        val held = entry(bob, 3, effect("f0", 2, remote = 2), effect("f1", 3, consentEpoch = 2), MemberEvent.OwnerChanged(bob, 5, at))
        val member = held.memberOrNew()
        assertEquals(false, member.effectApplied("f0"))
        assertEquals(false, member.effectApplied("f1"))
        assertEquals(2, member.remoteSnoozeCount())
        assertEquals(OccurrenceStatus.SCHEDULED, member.status(at.minusSeconds(60)))
    }

    @Test
    fun anotherPersonsEventsAreNotTheirs() {
        val carols = entry(carol, null, MemberEvent.LocalAction("a1", ActionType.DISMISS, null, at), MemberEvent.OwnerChanged(bob, null, at))
        assertEquals(Owner(bob, null), carols.owner)
        assertNull("nothing of Bob's yet", carols.member())
        assertEquals(OccurrenceStatus.SCHEDULED, carols.memberOrNew().status(at.minusSeconds(60)))

        // Bob's ring, then Carol's again, then Bob's again: only what came after the last change to Bob is his.
        val back = entry(
            bob, null, MemberEvent.RingStarted("c1", at), MemberEvent.OwnerChanged(carol, null, at),
            MemberEvent.LocalAction("a1", ActionType.DISMISS, null, at), MemberEvent.OwnerChanged(bob, null, at),
        )
        assertNull(back.member())
        assertEquals(emptyList<MemberEvent>(), back.memberEvents)
    }

    @Test
    fun theOwnerIsTheLastChangesOrTheRows() {
        assertEquals(Owner(bob, 3), entry(bob, 3).owner)
        assertEquals(Owner(null, null), entry(bob, 3, MemberEvent.OwnerChanged(null, null, at)).owner)
        assertEquals(true, Owner(bob, 5).supersedes(Owner(bob, 3)))
        assertEquals("an older epoch does not", false, Owner(bob, 3).supersedes(Owner(bob, 5)))
        assertEquals(false, Owner(bob, null).supersedes(Owner(bob, null)))
        assertEquals(true, Owner.LOCAL.supersedes(Owner(bob, null)))
        assertEquals(true, Owner(bob, null).supersedes(Owner.LOCAL))
    }
}
