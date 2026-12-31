package app.larmu.core.data.sync

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.sync.SyncFixtures.ALARM
import app.larmu.core.data.sync.SyncFixtures.GROUP
import app.larmu.core.data.sync.SyncFixtures.KEY
import app.larmu.core.data.sync.SyncFixtures.OCCURRENCE
import app.larmu.core.data.sync.SyncFixtures.T0
import app.larmu.core.data.sync.SyncFixtures.definition
import app.larmu.core.data.sync.SyncFixtures.envelope
import app.larmu.core.data.sync.SyncFixtures.group
import app.larmu.core.data.sync.SyncFixtures.participation
import app.larmu.core.data.sync.SyncFixtures.snapshotAlarm
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.protocol.AlarmUpsertBody
import app.larmu.core.logic.protocol.Body
import app.larmu.core.logic.protocol.EffectDto
import app.larmu.core.logic.protocol.MemberStateChangedBody
import app.larmu.core.logic.protocol.MessageType
import app.larmu.core.logic.protocol.OwnStateDto
import app.larmu.core.logic.protocol.SnoozeOccurrenceBody
import app.larmu.core.logic.protocol.StopOccurrenceBody
import app.larmu.core.logic.ring.OwnKind
import dagger.Lazy
import java.time.Duration
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The own state's remote snooze count against a model of the server (ADR 0044 decisions 5 and 9, R3-2 step 1 second review).
 * The server: one occurrence of a group alarm, the person's member row (their own actions move its revision; an action on the
 * occurrence that locks them makes it, NONE at revision 0), the gate's remote count (remote snoozes, at most two), and the
 * events each writes. Own actions: a SELF command and a MEMBER_STATE_CHANGED, both with the own state and the gate's count. A
 * remote snooze: only a command, with the count in its body. An edit: an ALARM_UPSERT with the own state of the open occurrence,
 * its count read maybe before the last remote snoozes committed, or a revision before the last own action. A page leaves out
 * a command once it expired (120 s) and moves the cursor on, as Go does (`deliverable`).
 *
 * Random histories of those, time passing, reads and snapshots. After every read: the ledger's count is the largest any event
 * it took carried, never above the server's; the rest of its own state is the server's; it agrees with a snapshot taken then
 * ([disagreement]), and equals it when that largest count is the server's. Effects are left out of the comparison: a ledger
 * built from events keeps those that expired (accepted, ADR 0044). `LARMU_MODEL_RUNS=<n>` runs more histories.
 */
@RunWith(RobolectricTestRunner::class)
class RemoteSnoozeCountModelTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val mirrorDb = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val ledger = AccountLedger(Lazy { db })
    private val mirror = AccountLedger(Lazy { mirrorDb })

    @After
    fun close() {
        db.close()
        mirrorDb.close()
    }

    private class Logged(val seq: Long, val body: Body, val expiresAt: Instant?, val carries: Int?)

    /** What the server holds for the person and the events it wrote them. */
    private class Server(private val random: Random) {
        var now: Instant = T0
        var definitionRevision = 1L
        var row = false
        var revision = 0L
        var kind = OwnKind.NONE
        var ownSnoozes = 0
        var snoozeUntil: Instant? = null
        var actionAt: Instant? = null
        var lastActionId: String? = null
        var remote = 0
        val log = mutableListOf<Logged>()
        private val states = mutableListOf<OwnStateDto>()
        private var ids = 0

        fun state(count: Int = remote) = OwnStateDto(OCCURRENCE, kind, snoozeUntil, ownSnoozes, count, revision, actionAt, lastActionId)

        private fun id() = "0eeeeeee-0000-4000-8000-" + (++ids).toString().padStart(12, '0')

        private fun emit(body: Body, expiresAt: Instant?, carries: Int?) {
            log += Logged((log.lastOrNull()?.seq ?: 1) + 1, body, expiresAt, carries)
        }

        fun ownAction() {
            val snooze = ownSnoozes + remote < 3 && random.nextInt(10) < 7
            row = true
            revision++
            kind = if (snooze) OwnKind.SNOOZED else OwnKind.DISMISSED
            if (snooze) ownSnoozes++
            snoozeUntil = if (snooze) now.plusSeconds(300) else null
            actionAt = now
            lastActionId = id()
            val s = state()
            states += s
            val command: Body = if (snooze) {
                SnoozeOccurrenceBody(MessageType.SNOOZE_OCCURRENCE, ALARM, OCCURRENCE, revision, revision + remote, snoozeUntil!!, ownSnoozes + remote, remote, state = s)
            } else {
                StopOccurrenceBody(MessageType.STOP_OCCURRENCE, ALARM, OCCURRENCE, revision, state = s)
            }
            emit(command, now.plus(TTL), remote)
            emit(MemberStateChangedBody(MessageType.MEMBER_STATE_CHANGED, ALARM, s), null, remote)
        }

        fun remoteSnooze() {
            row = true
            remote++
            val until = now.plusSeconds(300)
            val effect = EffectDto(id(), id(), OCCURRENCE, ActionType.SNOOZE, 1, now.plus(TTL), until, ownSnoozes + remote, remote, "cycle-$ids")
            emit(SnoozeOccurrenceBody(MessageType.SNOOZE_OCCURRENCE, ALARM, OCCURRENCE, revision, revision + remote, until, ownSnoozes + remote, remote, "cycle-$ids", effect = effect), now.plus(TTL), remote)
        }

        fun edit() {
            definitionRevision++
            val own = when {
                !row -> null
                states.size > 1 && random.nextInt(10) == 0 -> states[random.nextInt(states.size - 1)] // read before the last own action
                else -> state((remote - if (random.nextInt(4) == 0) random.nextInt(remote + 1) else 0).coerceAtLeast(0))
            }
            emit(AlarmUpsertBody(MessageType.ALARM_UPSERT, definition(definitionRevision, groupId = GROUP), participation(), null, listOfNotNull(own), emptyList()), null, own?.remoteSnoozeCount)
        }

        fun snapshotAt(cursor: Long) = SyncFixtures.snapshot(
            cursor, alarms = listOf(snapshotAlarm(definition(definitionRevision, groupId = GROUP), ownStates = if (row) listOf(state()) else emptyList())),
            groups = listOf(group()),
        )
    }

    private class Paths {
        var dropped = 0
        var raisedLate = 0
        var below = 0
        var reads = 0
    }

    @Test
    fun theRemoteCountIsTheLargestGivenNeverAboveTheServersAndAgreesWithASnapshot() = runTest {
        val runs = System.getenv("LARMU_MODEL_RUNS")?.toIntOrNull() ?: 200
        val paths = Paths()
        mirror.open(KEY)
        for (seed in 0 until runs) history(seed, paths)
        println("remote snooze count model: $runs histories, ${paths.reads} reads, ${paths.dropped} remote snoozes left out on expiry, " +
            "${paths.below} reads below the server's count, ${paths.raisedLate} counts raised by an own state not newer than the one held")
        assertTrue("the model leaves remote snoozes out", paths.dropped > 0)
        assertTrue("and own states bring their counts later", paths.raisedLate > 0)
    }

    private suspend fun history(seed: Int, paths: Paths) {
        val random = Random(seed)
        val server = Server(random)
        ledger.clear()
        ledger.open(KEY)
        ledger.replace(KEY, server.snapshotAt(1))
        var cursor = 1L
        var given = 0
        val trace = mutableListOf<String>()

        suspend fun read() {
            val delivered = server.log.filter { it.seq > cursor && (it.expiresAt == null || it.expiresAt > server.now) }
            paths.dropped += server.log.count { it.seq > cursor && it.expiresAt != null && it.expiresAt <= server.now && it.body is SnoozeOccurrenceBody && (it.body as SnoozeOccurrenceBody).effect != null }
            val heldBefore = ledger.view().ownStates.singleOrNull()
            val items = delivered.map { PageItem.Apply(envelope(it.body, it.seq, groupId = GROUP, membershipEpoch = 1, expiresAt = it.expiresAt), it.body) }
            cursor = server.log.lastOrNull()?.seq ?: cursor
            assertTrue(ledger.take(KEY, items, cursor, server.now))
            for (d in delivered) d.carries?.let { given = maxOf(given, it) }
            val raisedByOld = delivered.any { d ->
                val s = (d.body as? AlarmUpsertBody)?.ownStates?.singleOrNull() ?: (d.body as? MemberStateChangedBody)?.state
                s != null && heldBefore != null && s.revision <= heldBefore.revision && s.remoteSnoozeCount > heldBefore.remoteSnoozeCount
            }
            if (raisedByOld) paths.raisedLate++
            paths.reads++
            verify(seed, server, given, trace, paths)
        }

        repeat(STEPS) {
            when (random.nextInt(20)) {
                in 0..4 -> server.now = server.now.plusSeconds(5L + random.nextInt(200)).also { trace += "tick to $it" }
                in 5..8 -> read().also { trace += "read to $cursor" }
                in 9..11 -> if (server.remote < 2 && server.kind != OwnKind.DISMISSED) server.remoteSnooze().also { trace += "remote snooze ${server.remote}" }
                in 12..14 -> if (server.kind != OwnKind.DISMISSED) server.ownAction().also { trace += "own ${server.kind} r${server.revision}" }
                in 15..18 -> server.edit().also { trace += "edit ${server.definitionRevision}" }
                else -> {
                    cursor = server.log.lastOrNull()?.seq ?: cursor
                    ledger.replace(KEY, server.snapshotAt(cursor))
                    given = if (server.row) server.remote else 0
                    trace += "snapshot at $cursor"
                }
            }
        }
        read()
    }

    private suspend fun verify(seed: Int, server: Server, given: Int, trace: List<String>, paths: Paths) {
        val why = "seed $seed after ${trace.joinToString()}"
        val view = ledger.view()
        val own = view.ownStates.singleOrNull()
        assertTrue("$why: never above the server's count", given <= server.remote)
        if (own == null) {
            assertEquals("$why: no row only when nothing carried a count or an own state", 0, given)
            assertEquals(why, 0L, server.revision)
        } else {
            assertEquals("$why: the largest count given", given, own.remoteSnoozeCount)
            val s = server.state()
            assertEquals("$why: the rest is the server's", listOf(s.kind.name, s.revision, s.ownSnoozeCount, s.snoozeUntil?.toEpochMilli(), s.actionAt?.toEpochMilli(), s.lastActionId),
                listOf(own.kind, own.revision, own.ownSnoozeCount, own.snoozeUntil, own.actionAt, own.lastActionId))
        }
        mirror.replace(KEY, server.snapshotAt(1))
        val mine = view.copy(effects = emptyList())
        val theirs = mirror.view().copy(effects = emptyList())
        assertNull(why, disagreement(mine, theirs))
        if (given == server.remote) assertEquals("$why: equal once every count reached it", theirs, mine) else paths.below++
    }

    private companion object {
        val TTL: Duration = Duration.ofSeconds(120)
        const val STEPS = 30
    }
}
