package app.larmu.core.logic.ring

import app.larmu.core.logic.ActionType
import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.ApplyResult
import app.larmu.core.logic.Outcome
import java.time.Instant
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The remote snooze count where the account ledger holds a lower bound of it (ADR 0044 decision 5): a remote snooze read after
 * its command expired leaves its count out until the next own state or snapshot. Whoever reads the count must then only err
 * towards a snooze allowed, and nothing else may follow from it.
 *
 * Two reducers of one random history: the server's view (each confirmed own state with the gate's remote count, each expired
 * remote snooze delivered late and refused — its counts recorded all the same, SPEC.md 4.2) and the ledger's (the counts
 * lower, the late deliveries missing). At every step the ring status, the next ring and the ring start are the same, the
 * ledger's total snooze count is not above the server's, and it allows a snooze whenever the server's does. A snooze only the
 * ledger's allows (the server would refuse it, SNOOZE_LIMIT) is where the two part: the history ends there.
 */
class RemoteSnoozeLowerBoundTest {
    private val consent = ReceiverConsent(allow = true, epoch = 1, pendingRevoke = false, membershipEpoch = 1)

    @Test
    fun aLowerRemoteSnoozeCountChangesNothingButAllowingMoreSnoozes() {
        var parted = 0
        var below = 0
        repeat(RUNS) { seed ->
            val (p, b) = history(seed)
            if (p) parted++
            below += b
        }
        assertTrue("some histories part on a snooze only the lower count allows", parted > 0)
        assertTrue("and the counts are lower in many steps", below > RUNS)
    }

    /** One history; whether it parted, and in how many steps the ledger's count was lower. */
    private fun history(seed: Int): Pair<Boolean, Int> {
        val random = Random(seed)
        val planned = Instant.parse("2027-01-04T22:00:00Z")
        val server = MemberReducer(OCCURRENCE, SELF, planned, 1)
        val ledger = MemberReducer(OCCURRENCE, SELF, planned, 1)
        val both = listOf(server, ledger)
        var now = planned
        var gate = 0
        var ownSnoozes = 0
        var revision = 0L
        var cycle = 0
        var n = 0
        var below = 0
        val trace = mutableListOf<String>()
        repeat(STEPS) {
            when (random.nextInt(10)) {
                0, 1 -> now = now.plusSeconds(random.nextLong(1, 150)).also { trace += "tick" }
                2 -> {
                    cycle++
                    both.forEach { it.ringStarted("c$cycle", now) }
                    trace += "ring c$cycle"
                }
                3 -> both.forEach { it.ringTimedOut("c$cycle", now) }.also { trace += "timed out c$cycle" }
                4 -> if (gate < AlarmRules.REMOTE_SNOOZE_LIMIT) {
                    // A remote snooze read in time: both have it, with its counts.
                    gate++
                    val effect = remoteSnooze(++n, now, expiresAt = now.plusSeconds(120), gate, ownSnoozes + gate, "c$cycle")
                    val outcomes = both.map { it.effect("e$n", effect, consent, now) }
                    assertEquals("seed $seed ${trace.joinToString()}", outcomes[0], outcomes[1])
                    trace += "remote snooze $gate in time"
                }
                5 -> if (gate < AlarmRules.REMOTE_SNOOZE_LIMIT) {
                    // One whose command expired: the server's view gets it late and refuses it (its counts stay); the ledger never does.
                    gate++
                    server.effect("e${++n}", remoteSnooze(n, now, expiresAt = now.minusSeconds(1), gate, ownSnoozes + gate, "c$cycle"), consent, now)
                    trace += "remote snooze $gate expired"
                }
                6 -> {
                    // The person's own action on another device, confirmed by the server with the gate's count; the ledger's lower.
                    revision++
                    val kind = if (random.nextInt(4) == 0) OwnKind.DISMISSED else OwnKind.SNOOZED
                    if (kind == OwnKind.SNOOZED) ownSnoozes++
                    val state = OwnState(kind, now.plusSeconds(300).takeIf { kind == OwnKind.SNOOZED }, ownSnoozes, gate, revision, now, "a$revision")
                    server.serverState("s$revision", 1, state, now)
                    ledger.serverState("s$revision", 1, state.copy(remoteSnoozeCount = random.nextInt(gate + 1)), now)
                    trace += "own $kind r$revision"
                }
                7, 8 -> {
                    val minutes = AlarmRules.SNOOZE_STEPS[random.nextInt(AlarmRules.SNOOZE_STEPS.size)]
                    val outcomes = both.map { it.localAction("l${++n}", ActionType.SNOOZE, now, minutes) }
                    // Both refusing stays one history (no journal entry), whichever check refused first in each.
                    if (outcomes[0] != outcomes[1] && !outcomes.all { it.result == ApplyResult.REJECTED }) {
                        assertEquals("seed $seed ${trace.joinToString()}: only the server's refuses, for its limit", "SNOOZE_LIMIT", outcomes[0].reason)
                        assertEquals("seed $seed ${trace.joinToString()}", Outcome.APPLIED, outcomes[1])
                        return true to below
                    }
                    trace += "snooze $minutes: ${outcomes[0]}"
                }
                else -> both.forEach { it.localAction("l${++n}", ActionType.DISMISS, now) }.also { trace += "dismiss" }
            }
            val why = "seed $seed ${trace.joinToString()}"
            assertEquals(why, server.status(now), ledger.status(now))
            assertEquals(why, server.nextRingAt(now), ledger.nextRingAt(now))
            assertEquals(why, server.ringStartedAt(), ledger.ringStartedAt())
            assertTrue(why, ledger.totalSnoozeCount() <= server.totalSnoozeCount())
            for (m in AlarmRules.SNOOZE_STEPS) if (server.canSnooze(now, m)) assertTrue("$why: $m min", ledger.canSnooze(now, m))
            if (ledger.remoteSnoozeCount() < server.remoteSnoozeCount()) below++
        }
        return false to below
    }

    private fun remoteSnooze(n: Int, now: Instant, expiresAt: Instant, remote: Int, total: Int, cycle: String) = GroupEffect(
        effectId = "effe0000-0000-4000-8000-" + n.toString().padStart(12, '0'), type = ActionType.SNOOZE, occurrenceId = OCCURRENCE,
        targetUserId = SELF, membershipEpoch = 1, targetConsentEpoch = 1, expiresAt = expiresAt, snoozeUntil = now.plusSeconds(300),
        snoozeCount = total, remoteSnoozeCount = remote, ringingCycleId = cycle,
    )

    private companion object {
        const val OCCURRENCE = "0ccccccc-0000-5000-8000-000000000001"
        const val SELF = "11111111-1111-4111-8111-111111111111"
        const val RUNS = 500
        const val STEPS = 40
    }
}
