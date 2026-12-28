package app.larmu.core.alarm

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.RoomAlarmRepository
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.TriggerKind
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.plan.OccurrenceIds
import dagger.Lazy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.minutes

/**
 * ADR 0037: the alarm core keeps within a budget below AlarmManager's 500 — the rings under way first, then the planned
 * occurrences nearest first up to the planned budget; the rest waits in the plan and is asked once nearer. PRD 6.3.2's load
 * test is [aDayOf600AlarmsStaysWithinTheBudgetAndAsksEveryOccurrenceBeforeItIsDue].
 */
@RunWith(RobolectricTestRunner::class)
class ReservationBudgetTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val repository = RoomAlarmRepository(Lazy { db })
    private val ledger = RoomLedgerStore(Lazy { db })
    private val os = FakeOsAlarms()
    private val clock = MutableClock(Instant.parse("2026-12-21T09:00:00Z")) // Mon 18:00 in Seoul
    private val seoul = ZoneId.of("Asia/Seoul")
    private val every = DayOfWeek.entries.toSet()

    @After
    fun close() = db.close()

    private fun engine(budget: ReservationBudget) = AlarmEngine(repository, ledger, os, clock, NoLog, budget)

    private suspend fun alarmAt(time: LocalTime, title: String = "Wake"): String =
        repository.create(AlarmDraft(title, time, every, AlarmSettings()), seoul, clock.instant()).id

    private fun tue(hour: Int, minute: Int = 0): Instant = ZonedDateTime.of(2026, 12, 22, hour, minute, 0, 0, seoul).toInstant()

    private fun wed(hour: Int, minute: Int = 0): Instant = tue(hour, minute).plus(Duration.ofDays(1))

    private fun thu(hour: Int, minute: Int = 0): Instant = tue(hour, minute).plus(Duration.ofDays(2))

    private fun id(alarmId: String, at: Instant) = OccurrenceIds.occurrenceId(alarmId, 1, at)

    /** What the trigger does in part 2: recorded as delivered, rung, then snoozed (or dismissed). */
    private suspend fun rang(occurrenceId: String, at: Instant, now: Instant, snoozeMinutes: Int?) {
        ledger.markDelivered(occurrenceId, at, now)
        ledger.append(occurrenceId, MemberEvent.RingStarted("cycle-$occurrenceId-$now", now))
        val type = if (snoozeMinutes == null) ActionType.DISMISS else ActionType.SNOOZE
        ledger.append(occurrenceId, MemberEvent.LocalAction("action-$occurrenceId-$now", type, snoozeMinutes, now))
    }

    @Test
    fun theNearestOccurrencesUpToThePlannedBudgetAreAskedAndTheRestWaits() = runTest {
        val seven = alarmAt(LocalTime.of(7, 0))
        val eight = alarmAt(LocalTime.of(8, 0))
        val nine = alarmAt(LocalTime.of(9, 0))
        val report = engine(ReservationBudget(total = 5, planned = 4)).reconcileAll("TEST")
        assertEquals(setOf(id(seven, tue(7)), id(eight, tue(8)), id(nine, tue(9)), id(seven, wed(7))), os.alarmClocks.keys)
        // Deferred is no failure: nothing was refused, and nothing is recorded for them.
        assertEquals(listOf(id(eight, wed(8)), id(nine, wed(9))), report.deferred)
        assertEquals(emptyList<String>(), report.failed)
        assertEquals(os.alarmClocks.keys, ledger.reservations().map { it.occurrenceId }.toSet())
    }

    @Test
    fun anEarlierOccurrenceTakesTheFarthestPlaceWhichIsCancelledFirst() = runTest {
        val engine = engine(ReservationBudget(total = 5, planned = 4))
        val seven = alarmAt(LocalTime.of(7, 0))
        val eight = alarmAt(LocalTime.of(8, 0))
        val nine = alarmAt(LocalTime.of(9, 0))
        engine.reconcileAll("TEST")
        val six = alarmAt(LocalTime.of(6, 0))
        val calls = os.calls.size
        val report = engine.reconcileAll("ALARM_CREATED")
        assertEquals(setOf(id(six, tue(6)), id(seven, tue(7)), id(eight, tue(8)), id(nine, tue(9))), os.alarmClocks.keys)
        assertEquals(listOf(id(six, wed(6)), id(seven, wed(7)), id(eight, wed(8)), id(nine, wed(9))), report.deferred)
        // The place is made before it is taken, and it is told as deferred, not as dropped.
        val asked = os.calls.drop(calls)
        assertTrue(asked.indexOf("disarm ${id(seven, wed(7))}") < asked.indexOf("alarm clock ${id(six, tue(6))}"))
        assertEquals(emptyList<String>(), report.disarmed)
        assertFalse(ledger.reservations().any { it.occurrenceId == id(seven, wed(7)) })
    }

    @Test
    fun anAlarmSavedBeyondTheBudgetIsToldAsSavedNotFailed() = runTest {
        val local = LocalAlarms(repository, engine(ReservationBudget(total = 3, planned = 2)), clock)
        // Tuesday 07:00 and 08:00 take the two planned places; Tuesday 09:00 is the third nearest.
        local.create(AlarmDraft("Wake", LocalTime.of(7, 0), every, AlarmSettings()), seoul)
        local.create(AlarmDraft("Wake", LocalTime.of(8, 0), every, AlarmSettings()), seoul)
        val nine = local.create(AlarmDraft("Wake", LocalTime.of(9, 0), every, AlarmSettings()), seoul).alarmId
        assertEquals(SaveNotice.Saved(nine, tue(9), limited = false), local.notice.value)
        assertFalse(id(nine, tue(9)) in os.alarmClocks)
    }

    @Test
    fun snoozesTakeTheirRoomFirstAndWidenItAtAlarmManagersLimit() = runTest {
        // AlarmManager's limit is the budget here (500 on a device): no room for an alarm the budget does not count.
        os.cap = 5
        val engine = engine(ReservationBudget(total = 5, planned = 4))
        val a = alarmAt(LocalTime.of(7, 0))
        val b = alarmAt(LocalTime.of(7, 0))
        val c = alarmAt(LocalTime.of(8, 0))
        val d = alarmAt(LocalTime.of(9, 0))
        val e = alarmAt(LocalTime.of(10, 0))
        engine.reconcileAll("TEST")
        // 07:00 rings twice; the pass of the trigger fills the four planned places again.
        clock.now = tue(7).plusSeconds(1)
        listOf(a, b).forEach { os.deliver(id(it, tue(7))) }
        listOf(a, b).forEach { ledger.markDelivered(id(it, tue(7)), tue(7), clock.now) }
        engine.reconcileAll("TRIGGER")
        // Wednesday 07:00 of a and of b are as near: the one with the lower ID comes first.
        val firstWednesday = minOf(id(a, wed(7)), id(b, wed(7)))
        assertEquals(setOf(id(c, tue(8)), id(d, tue(9)), id(e, tue(10)), firstWednesday), os.alarmClocks.keys)
        // Both are snoozed. Kept where they stood, the planned places would leave room for one snooze: AlarmManager would
        // refuse the other. The snoozes come first, and the farthest planned occurrence gives its place.
        clock.now = tue(7).plusSeconds(30)
        listOf(a, b).forEach { rang(id(it, tue(7)), tue(7), clock.now, snoozeMinutes = 5) }
        val report = engine.reconcileAll("SNOOZE")
        val snooze = clock.now.plus(Duration.ofMinutes(5))
        assertEquals(TriggerKind.SNOOZE to snooze, os.alarmClocks[id(a, tue(7))])
        assertEquals(TriggerKind.SNOOZE to snooze, os.alarmClocks[id(b, tue(7))])
        assertEquals(setOf(id(a, tue(7)), id(b, tue(7)), id(c, tue(8)), id(d, tue(9)), id(e, tue(10))), os.alarmClocks.keys)
        assertEquals(0, os.refusals)
        assertEquals(emptyList<String>(), report.failed)
        assertTrue(firstWednesday in report.deferred)
    }

    @Test
    fun aDeferredOccurrenceAboutToComeKeepsItsAlarm() = runTest {
        val early = alarmAt(LocalTime.of(6, 50))
        val seven = alarmAt(LocalTime.of(7, 0))
        engine(ReservationBudget(total = 2, planned = 2)).reconcileAll("TEST")
        // 06:50 rang and was snoozed for ten minutes: due 07:00:20.
        clock.now = tue(6, 50).plusSeconds(20)
        os.deliver(id(early, tue(6, 50)))
        rang(id(early, tue(6, 50)), tue(6, 50), clock.now, snoozeMinutes = 10)
        // With room for one alarm only, the snooze takes it and 07:00 is deferred, but its trigger is 30 seconds away:
        // cancelling it now could lose it while it is being delivered. It keeps its alarm.
        clock.now = tue(6, 59).plusSeconds(30)
        val report = engine(ReservationBudget(total = 1, planned = 1)).reconcileAll("TEST")
        assertEquals(TriggerKind.PLANNED to tue(7), os.alarmClocks[id(seven, tue(7))])
        assertFalse(id(seven, tue(7)) in report.deferred)
        assertTrue(id(early, tue(6, 50)) in os.alarmClocks)
    }

    @Test
    fun whereBothAlarmsMayStandAnOccurrenceCountsTwice() = runTest {
        // API 31–32: the pair up to two hours after the earliest occurrence takes two places.
        os.revocable = true
        val seven = alarmAt(LocalTime.of(7, 0))
        val half = alarmAt(LocalTime.of(7, 30))
        val noon = alarmAt(LocalTime.of(12, 0))
        val budget = ReservationBudget(total = 6, planned = 4)
        val report = engine(budget).reconcileAll("TEST")
        assertEquals(setOf(id(seven, tue(7)), id(half, tue(7, 30))), os.alarmClocks.keys)
        assertEquals(os.alarmClocks.keys, os.inexacts.keys)
        assertEquals(listOf(id(noon, tue(12)), id(seven, wed(7)), id(half, wed(7, 30)), id(noon, wed(12))), report.deferred)
    }

    @Test
    fun aLaterOccurrenceThatWouldFitDoesNotGoBeforeAnEarlierOneThatDoesNot() = runTest {
        // Planned room for three: 07:00 takes two (the pair), 07:30 needs two more, and 12:00 (one, beyond the pair) would fit.
        // It waits all the same: every deferred occurrence stays later than every one asked, so the passes of those triggers
        // come before it is due.
        os.revocable = true
        val seven = alarmAt(LocalTime.of(7, 0))
        val half = alarmAt(LocalTime.of(7, 30))
        val noon = alarmAt(LocalTime.of(12, 0))
        val report = engine(ReservationBudget(total = 6, planned = 3)).reconcileAll("TEST")
        assertEquals(setOf(id(seven, tue(7))), os.alarmClocks.keys)
        assertEquals(listOf(id(half, tue(7, 30)), id(noon, tue(12)), id(seven, wed(7)), id(half, wed(7, 30)), id(noon, wed(12))), report.deferred)
    }

    @Test
    fun withoutTheExactPermissionOnApi31AnAlarmClockMayStayBesideTheInexactAlarm() = runTest {
        // The alarm clock is left as it is when the permission goes (ADR 0035): it may still be held, so each counts two.
        os.revocable = true
        os.exact = false
        val seven = alarmAt(LocalTime.of(7, 0))
        val noon = alarmAt(LocalTime.of(12, 0))
        val report = engine(ReservationBudget(total = 4, planned = 4)).reconcileAll("TEST")
        assertEquals(setOf(id(seven, tue(7)), id(noon, tue(12))), os.inexacts.keys)
        assertEquals(listOf(id(seven, wed(7)), id(noon, wed(12))), report.deferred)
    }

    @Test
    fun anInexactAlarmKeptBesideAnAlarmClockAskedAgainCountsToo() = runTest {
        // API 31–32 without the exact permission: inexact alarms, each counting two (an alarm clock may stay beside it).
        os.revocable = true
        os.exact = false
        val seven = alarmAt(LocalTime.of(7, 0))
        val noon = alarmAt(LocalTime.of(12, 0))
        val engine = engine(ReservationBudget(total = 6, planned = 6))
        engine.reconcileAll("TEST")
        assertEquals(setOf(id(seven, tue(7)), id(noon, tue(12)), id(seven, wed(7))), os.inexacts.keys)
        // The permission comes back: each asks its alarm clock again and keeps its inexact alarm beside it (ADR 0035), Tuesday
        // noon beyond the pair too. Counted by what will stand, the three hold six alarms and Wednesday noon still waits.
        os.exact = true
        val report = engine.reconcileAll("EXACT_ALLOWED")
        assertEquals(setOf(id(seven, tue(7)), id(noon, tue(12)), id(seven, wed(7))), os.alarmClocks.keys)
        assertEquals(os.alarmClocks.keys, os.inexacts.keys)
        assertEquals(listOf(id(noon, wed(12))), report.deferred)
        assertEquals(0, report.failed.size)
    }

    @Test
    fun anAlarmClockTheRecordTellsOfCountsBesideTheInexactAlarmAskedWithoutThePermission() = runTest {
        // The permission is gone (whatever the API, as OsAlarms allows): the alarm clocks on record are left as they are and an
        // inexact alarm is asked beside each, so each occurrence holds two and only Tuesday's two fit.
        val seven = alarmAt(LocalTime.of(7, 0))
        val noon = alarmAt(LocalTime.of(12, 0))
        val engine = engine(ReservationBudget(total = 4, planned = 4))
        engine.reconcileAll("TEST")
        assertEquals(4, os.alarmClocks.size)
        os.exact = false
        val report = engine.reconcileAll("APP_START")
        assertEquals(setOf(id(seven, tue(7)), id(noon, tue(12))), os.alarmClocks.keys)
        assertEquals(os.alarmClocks.keys, os.inexacts.keys)
        assertEquals(listOf(id(seven, wed(7)), id(noon, wed(12))), report.deferred)
    }

    @Test
    fun theOtherAlarmOfADeliveredPairStillCounts() = runTest {
        // API 31–32: Tuesday 07:00 and 08:00 have the pair, Wednesday 07:00 its alarm clock; Wednesday 08:00 waits.
        os.revocable = true
        val seven = alarmAt(LocalTime.of(7, 0))
        val eight = alarmAt(LocalTime.of(8, 0))
        val engine = engine(ReservationBudget(total = 5, planned = 5))
        engine.reconcileAll("TEST")
        assertEquals(setOf(id(seven, tue(7)), id(eight, tue(8))), os.inexacts.keys)
        // 07:00's alarm clock comes; its inexact alarm is still in AlarmManager, on its way within its window.
        clock.now = tue(7).plusSeconds(1)
        os.deliverAlarmClock(id(seven, tue(7)))
        val report = engine.reconcileAll("TRIGGER", delivered = DeliveredTrigger(id(seven, tue(7)), tue(7)))
        assertTrue(id(seven, tue(7)) in os.inexacts)
        assertTrue("${os.alarmClocks.size + os.inexacts.size} alarms", os.alarmClocks.size + os.inexacts.size <= 5)
        assertEquals(setOf(id(eight, tue(8)), id(seven, wed(7)), id(eight, wed(8))), os.alarmClocks.keys)
        assertEquals(listOf(id(seven, thu(7))), report.deferred)
    }

    /**
     * PRD 6.3.2 load test: 600 daily alarms (the free plan's most, 100 personal and 10 groups of 50), 100 of them at 07:00 and
     * the rest every two minutes from 07:02. AlarmManager refuses beyond 500 as on a device. Thirty hours pass an hour at a
     * time, every occurrence of the hour rung and dismissed, except that at 07:00 the hundred are snoozed for fifteen minutes.
     */
    @Test
    fun aDayOf600AlarmsStaysWithinTheBudgetAndAsksEveryOccurrenceBeforeItIsDue() = runTest(timeout = 10.minutes) {
        os.cap = 500
        val budget = ReservationBudget.DEFAULT
        val engine = engine(budget)
        val created = System.nanoTime()
        repeat(100) { alarmAt(LocalTime.of(7, 0), "Group $it") }
        repeat(500) { alarmAt(LocalTime.of(7, 2).plusMinutes(2L * it), "Load $it") }
        println("load: 600 alarms stored in ${(System.nanoTime() - created) / 1_000_000} ms")
        val passes = mutableListOf<Long>()
        suspend fun pass(cause: String): ReconcileReport {
            val started = System.nanoTime()
            return engine.reconcileAll(cause).also { passes += (System.nanoTime() - started) / 1_000_000 }
        }

        suspend fun checkWithinBudget(report: ReconcileReport) {
            val held = os.alarmClocks.size + os.inexacts.size
            assertTrue("$held alarms", held <= budget.total)
            assertTrue(os.alarmClocks.values.count { it.first == TriggerKind.PLANNED } <= budget.planned)
            assertEquals(0, os.refusals)
            assertEquals(emptyList<String>(), report.failed)
            // Nearest first: every planned occurrence asked is due no later than every one deferred.
            val moments = repository.allForReconcile().flatMap { alarm -> alarm.plan().next(clock.instant(), 2) }.associate { it.id to it.plannedAt }
            val lastAsked = os.alarmClocks.filterValues { it.first == TriggerKind.PLANNED }.keys.maxOf { moments.getValue(it) }
            val firstDeferred = report.deferred.minOfOrNull { moments.getValue(it) }
            if (firstDeferred != null) assertFalse("asked $lastAsked, deferred $firstDeferred", lastAsked.isAfter(firstDeferred))
        }

        var report = pass("APP_START")
        assertEquals(400, os.alarmClocks.size)
        assertEquals(800, report.deferred.size)
        checkWithinBudget(report)
        var snoozed = emptyMap<String, Instant>()
        repeat(30) {
            val from = clock.instant()
            val to = from.plus(Duration.ofHours(1))
            // What comes within the hour, each in AlarmManager before its moment: the planned occurrences and the snoozes.
            val due = repository.allForReconcile().flatMap { alarm -> alarm.plan().next(from, 2) }.filter { !it.plannedAt.isAfter(to) }
                .associate { it.id to it.plannedAt } + snoozed.filterValues { !it.isAfter(to) }
            due.forEach { (occurrenceId, at) -> assertTrue("$occurrenceId at $at not asked", os.alarmClocks[occurrenceId]?.second == at) }
            clock.now = to
            val wasSnoozed = snoozed
            snoozed = emptyMap()
            due.forEach { (occurrenceId, at) ->
                os.deliver(occurrenceId)
                if (occurrenceId in wasSnoozed) {
                    // The snooze rings and is dismissed.
                    rang(occurrenceId, at, at, snoozeMinutes = null)
                } else {
                    // The hundred at 07:00 ring at once and are snoozed for fifteen minutes.
                    val snooze = if (at == tue(7)) 15 else null
                    rang(occurrenceId, at, at, snooze)
                    if (snooze != null) snoozed = snoozed + (occurrenceId to at.plus(Duration.ofMinutes(snooze.toLong())))
                }
            }
            report = pass("TRIGGER")
            checkWithinBudget(report)
            if (snoozed.isNotEmpty()) {
                // A hundred snoozes at once: all set, the planned occurrences down to what the budget leaves (380).
                assertEquals(100, os.alarmClocks.values.count { it.first == TriggerKind.SNOOZE })
                assertEquals(budget.total - 100, os.alarmClocks.values.count { it.first == TriggerKind.PLANNED })
            }
        }
        println("load: ${passes.size} passes, first ${passes.first()} ms, max ${passes.max()} ms, mean ${passes.average().toLong()} ms")
    }
}
