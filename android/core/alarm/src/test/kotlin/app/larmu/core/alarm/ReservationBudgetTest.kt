package app.larmu.core.alarm

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.RingAction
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
import java.util.IdentityHashMap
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

    private val ringsOf = IdentityHashMap<AlarmEngine, ActiveRings>()

    /** An engine, and the rings under way in its process (none yet). */
    private fun engine(budget: ReservationBudget) = ActiveRings().let { rings ->
        AlarmEngine(repository, ledger, os, clock, NoLog, budget, rings).also { ringsOf[it] = rings }
    }

    /**
     * What the receiver and the ring controller do with a trigger in this engine's process: it reaches the alarm core, a ring
     * it starts rings there, and the reconcile follows.
     */
    private suspend fun AlarmEngine.trigger(occurrenceId: String, at: Instant?): ReconcileReport {
        val outcome = onTrigger(DeliveredTrigger(occurrenceId, at))
        if (outcome is TriggerOutcome.Start) ringsOf.getValue(this).put(outcome.ring)
        return reconcileAll("TRIGGER")
    }

    /**
     * The person answers the ring under way of [occurrenceId] in this engine's process, as the ring controller has it: recorded,
     * and the ring ends there.
     */
    private suspend fun AlarmEngine.answer(occurrenceId: String, action: RingAction): ActOutcome {
        val rings = ringsOf.getValue(this)
        val ring = checkNotNull(rings[occurrenceId])
        return act(occurrenceId, ring.cycleId, action).also { rings.remove(occurrenceId, ring.cycleId) }
    }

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

    /**
     * An alarm clock that came with its trigger recorded nowhere (the process that took it ended) stands no more once AlarmManager
     * would have let it go ([AlarmEngine.SLACK] after its moment), whatever its PendingIntent: its late ring is chosen within the
     * budget as a ring under way, not kept beyond it. With the budget full of alarms about to come, it is asked by the pass of
     * their triggers.
     */
    @Test
    fun aLateRingAfterALostTriggerKeepsWithinTheBudget() = runTest {
        val seven = alarmAt(LocalTime.of(7, 0))
        val first = alarmAt(LocalTime.of(7, 1))
        val second = alarmAt(LocalTime.of(7, 1))
        engine(ReservationBudget(total = 3, planned = 3)).reconcileAll("TEST")
        val lost = id(seven, tue(7))
        val soon = listOf(id(first, tue(7, 1)), id(second, tue(7, 1)))
        assertEquals(setOf(lost) + soon, os.alarmClocks.keys)
        // 07:00 came, and the process that took it ended before recording it: its PendingIntent outlives the alarm.
        clock.now = tue(7).plusSeconds(1)
        os.deliver(lost)
        // AlarmManager has room for two alarms more now, both of 07:01 about to come.
        os.cap = 2
        clock.now = tue(7).plusSeconds(6)
        val next = engine(ReservationBudget(total = 2, planned = 2))
        val report = next.reconcileAll("APP_START")
        assertEquals(0, os.refusals)
        assertEquals(emptyList<String>(), report.failed)
        assertEquals(lost, report.deferred.first())
        assertEquals(soon.toSet(), os.alarmClocks.keys)
        // 07:01: their triggers come, and the pass after them has room for the late ring of 07:00.
        clock.now = tue(7, 1).plusSeconds(1)
        soon.forEach { os.deliver(it) }
        soon.forEach { next.trigger(it, tue(7, 1)) }
        assertEquals(TriggerKind.LATE to clock.now, os.alarmClocks[lost])
        assertEquals(0, os.refusals)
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
        val f = alarmAt(LocalTime.of(11, 0))
        engine.reconcileAll("TEST")
        // 07:00 rings twice; the passes of the triggers fill the four planned places again (Wednesday 07:00 takes two: it waits).
        clock.now = tue(7).plusSeconds(1)
        listOf(a, b).forEach { os.deliver(id(it, tue(7))) }
        listOf(a, b).forEach { engine.trigger(id(it, tue(7)), tue(7)) }
        assertEquals(setOf(id(c, tue(8)), id(d, tue(9)), id(e, tue(10)), id(f, tue(11))), os.alarmClocks.keys)
        // Both are snoozed. Kept where they stood, the planned places would leave room for one snooze: AlarmManager would
        // refuse the other. The snoozes come first, and the farthest planned occurrence gives its place.
        clock.now = tue(7).plusSeconds(30)
        listOf(a, b).forEach { assertTrue(engine.answer(id(it, tue(7)), RingAction.SNOOZE) is ActOutcome.Applied) }
        val report = engine.reconcileAll("SNOOZE")
        val snooze = clock.now.plus(Duration.ofMinutes(5))
        assertEquals(TriggerKind.SNOOZE to snooze, os.alarmClocks[id(a, tue(7))])
        assertEquals(TriggerKind.SNOOZE to snooze, os.alarmClocks[id(b, tue(7))])
        assertEquals(setOf(id(a, tue(7)), id(b, tue(7)), id(c, tue(8)), id(d, tue(9)), id(e, tue(10))), os.alarmClocks.keys)
        assertEquals(0, os.refusals)
        assertEquals(emptyList<String>(), report.failed)
        assertTrue(id(f, tue(11)) in report.deferred)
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
        // With room for one alarm only. 07:00's trigger is 30 seconds away: cancelling it now could lose it while it is being
        // delivered. It keeps its alarm and its place, counted first, and the snooze waits.
        clock.now = tue(6, 59).plusSeconds(30)
        val engine = engine(ReservationBudget(total = 1, planned = 1))
        val report = engine.reconcileAll("TEST")
        assertEquals(TriggerKind.PLANNED to tue(7), os.alarmClocks[id(seven, tue(7))])
        assertFalse(id(seven, tue(7)) in report.deferred)
        assertTrue(id(early, tue(6, 50)) in report.deferred)
        assertEquals(1, os.alarmClocks.size)
        // The pass of 07:00's trigger asks the snooze, 19 seconds before it is due.
        clock.now = tue(7).plusSeconds(1)
        os.deliver(id(seven, tue(7)))
        engine.trigger(id(seven, tue(7)), tue(7))
        assertEquals(TriggerKind.SNOOZE to tue(7).plusSeconds(20), os.alarmClocks[id(early, tue(6, 50))])
    }

    @Test
    fun alarmsAboutToComeAreCountedBeforeTheRingsUnderWayAreChosen() = runTest {
        val early = List(2) { alarmAt(LocalTime.of(6, 58)) }
        val seven = List(3) { alarmAt(LocalTime.of(7, 0)) }
        engine(ReservationBudget(total = 10, planned = 10)).reconcileAll("TEST")
        // 06:58 rings twice and both are snoozed for five minutes: due 07:03:10.
        clock.now = tue(6, 58).plusSeconds(10)
        early.forEach {
            os.deliver(id(it, tue(6, 58)))
            rang(id(it, tue(6, 58)), tue(6, 58), clock.now, snoozeMinutes = 5)
        }
        // 30 seconds before 07:00 with room for four (AlarmManager's limit too): the three alarms of 07:00 are about to come
        // and keep their places, counted first. One snooze fits; the other waits instead of being refused.
        clock.now = tue(6, 59).plusSeconds(30)
        os.cap = 4
        val engine = engine(ReservationBudget(total = 4, planned = 3))
        val report = engine.reconcileAll("SNOOZE")
        assertEquals(0, os.refusals)
        assertEquals(emptyList<String>(), report.failed)
        assertEquals(4, os.alarmClocks.size + os.inexacts.size)
        seven.forEach { assertEquals(TriggerKind.PLANNED to tue(7), os.alarmClocks[id(it, tue(7))]) }
        val snoozes = early.map { id(it, tue(6, 58)) }
        assertEquals(1, snoozes.count { it in os.alarmClocks })
        val waiting = snoozes.single { it !in os.alarmClocks }
        assertTrue(waiting in report.deferred)
        // Waiting, it keeps the record of its delivery.
        val record = ledger.reservations().single { it.occurrenceId == waiting }
        assertEquals(tue(6, 58), record.triggerAt)
        assertTrue(record.deliveredAt != null)
        // 07:00 comes and rings: the pass of its trigger asks the snooze.
        clock.now = tue(7).plusSeconds(1)
        seven.forEach {
            os.deliver(id(it, tue(7)))
            engine.trigger(id(it, tue(7)), tue(7))
        }
        assertEquals(TriggerKind.SNOOZE to tue(7, 3).plusSeconds(10), os.alarmClocks[waiting])
        assertEquals(0, os.refusals)
    }

    @Test
    fun anOccurrenceWhoseTriggerCameIsNeverDeferredAndKeepsItsDelivery() = runTest {
        val seven = alarmAt(LocalTime.of(7, 0))
        val five = alarmAt(LocalTime.of(7, 5))
        engine(ReservationBudget(total = 10, planned = 10)).reconcileAll("TEST")
        // 07:00 and 07:05 come at 07:05:01, and the clock goes back to 06:50 before the receiver runs: the state says not
        // yet, nothing rings, and the triggers are recorded.
        clock.now = tue(7, 5).plusSeconds(1)
        val triggers = listOf(id(seven, tue(7)) to tue(7), id(five, tue(7, 5)) to tue(7, 5))
        triggers.forEach { (occurrenceId, _) -> os.deliver(occurrenceId) }
        clock.now = tue(6, 50)
        val process = engine(ReservationBudget(total = 10, planned = 10))
        triggers.forEach { (occurrenceId, at) -> assertEquals(TriggerOutcome.NoRing("REGISTER"), process.onTrigger(DeliveredTrigger(occurrenceId, at))) }
        // Two alarms are saved for 07:01 with room for one.
        val ones = List(2) { alarmAt(LocalTime.of(7, 1)) }
        val report = engine(ReservationBudget(total = 1, planned = 1)).reconcileAll("TIME_SET")
        assertFalse(id(seven, tue(7)) in report.deferred)
        assertFalse(id(five, tue(7, 5)) in report.deferred)
        assertEquals(1, ones.count { id(it, tue(7, 1)) in os.alarmClocks })
        // With room again, 07:00 and 07:05 are not asked again: their records still tell of the deliveries.
        engine(ReservationBudget(total = 10, planned = 10)).reconcileAll("APP_START")
        assertFalse(id(seven, tue(7)) in os.alarmClocks)
        assertFalse(id(five, tue(7, 5)) in os.alarmClocks)
        assertTrue(ledger.reservations().single { it.occurrenceId == id(five, tue(7, 5)) }.deliveredAt != null)
    }

    @Test
    fun aMomentIsAskedWholeOrWaitsWhole() = runTest {
        // Planned room for two: 07:00 takes one, and 08:00 has three. Asking one of them would leave the others to the pass of
        // the first 08:00 trigger, late. All three wait for the pass of 07:00.
        val seven = alarmAt(LocalTime.of(7, 0))
        val eights = List(3) { alarmAt(LocalTime.of(8, 0)) }.map { id(it, tue(8)) }
        val engine = engine(ReservationBudget(total = 3, planned = 2))
        val report = engine.reconcileAll("TEST")
        assertEquals(setOf(id(seven, tue(7))), os.alarmClocks.keys)
        assertEquals(eights.toSet(), report.deferred.take(3).toSet())
        // 07:00 came, so 08:00 is the earliest planned moment still to come: it takes what the total leaves, all three.
        clock.now = tue(7).plusSeconds(1)
        os.deliver(id(seven, tue(7)))
        engine.trigger(id(seven, tue(7)), tue(7))
        assertEquals(eights.toSet(), os.alarmClocks.keys)
    }

    @Test
    fun theEarliestMomentTakesWhatIsLeftOfTheTotalAndWhatDoesNotFitComesLate() = runTest {
        // Four at 07:00, planned room for two: no planned trigger comes before 07:00 to ask the rest, so the moment takes what
        // the total leaves (three). The fourth is asked by the pass of the first 07:00 trigger, as a late ring.
        val sevens = List(4) { alarmAt(LocalTime.of(7, 0)) }.map { id(it, tue(7)) }
        val engine = engine(ReservationBudget(total = 3, planned = 2))
        val report = engine.reconcileAll("TEST")
        assertEquals(3, sevens.count { it in os.alarmClocks })
        val fourth = sevens.single { it !in os.alarmClocks }
        assertTrue(fourth in report.deferred)
        clock.now = tue(7).plusSeconds(1)
        val first = sevens.first { it in os.alarmClocks }
        sevens.filter { it in os.alarmClocks }.forEach { os.deliver(it) }
        engine.trigger(first, tue(7))
        assertEquals(TriggerKind.LATE, os.alarmClocks[fourth]?.first)
    }

    /** API 31–32: a daily 07:00 and 300 one-time alarms at 10:00, beyond the pair (07:00 and two hours): an alarm clock each. */
    private suspend fun threeHundredAtTen(): Pair<String, List<String>> {
        os.revocable = true
        os.cap = 500
        val seven = alarmAt(LocalTime.of(7, 0))
        val tens = List(300) {
            repository.create(AlarmDraft("Once $it", LocalTime.of(10, 0), emptySet(), AlarmSettings()), seoul, clock.instant()).id
        }.map { id(it, tue(10)) }
        engine(ReservationBudget.DEFAULT).reconcileAll("TEST")
        assertTrue(os.alarmClocks.keys.containsAll(tens))
        assertTrue(tens.none { it in os.inexacts })
        return seven to tens
    }

    /**
     * 30 seconds before 10:00, its alarms proved gone: nothing to keep, so they are asked anew within the budget. 10:00 is now
     * within two hours of the earliest occurrence more than a minute away (Wednesday 07:00), a pair each: as the earliest
     * moment still to come, it takes what the total leaves (240 pairs), and the rest is deferred to its first trigger.
     */
    private fun assertAskedAnewWithinTheBudget(seven: String, tens: List<String>, report: ReconcileReport) {
        assertEquals(0, os.refusals)
        assertEquals(emptyList<String>(), report.failed)
        assertEquals(ReservationBudget.DEFAULT.total, os.alarmClocks.size + os.inexacts.size)
        val asked = tens.filter { it in os.alarmClocks }
        assertEquals(240, asked.size)
        assertEquals(asked.toSet(), os.inexacts.keys)
        assertEquals(tens.toSet() - asked.toSet(), report.deferred.filter { it in tens }.toSet())
        assertTrue(id(seven, wed(7)) in report.deferred)
    }

    @Test
    fun afterAForceStopTheAlarmsAboutToComeAreAskedAnewWithinTheBudget() = runTest {
        val (seven, tens) = threeHundredAtTen()
        clock.now = tue(6, 30)
        os.forceStop(cancelsPendingIntents = false)
        // Opened at 09:59:30 in the same boot: AlarmManager holds nothing, the records are there, the sentinel is gone. Another
        // app's alarm clock at 09:59:50 keeps the next alarm clock from telling ours gone, and the PendingIntents stay (API
        // 31–32): only the sentinel proves it.
        os.otherAlarmClock = tue(9, 59).plusSeconds(50)
        clock.now = tue(9, 59).plusSeconds(30)
        val report = engine(ReservationBudget.DEFAULT).reconcileAll("APP_START")
        assertAskedAnewWithinTheBudget(seven, tens, report)
    }

    @Test
    fun withoutTheirPendingIntentsTheAlarmsAboutToComeAreAskedAnewWithinTheBudget() = runTest {
        val (seven, tens) = threeHundredAtTen()
        // The 10:00 alarms went with their PendingIntents; the sentinel stands.
        tens.forEach { os.cancelPendingIntent(it) }
        clock.now = tue(9, 59).plusSeconds(30)
        val report = engine(ReservationBudget.DEFAULT).reconcileAll("APP_START")
        assertAskedAnewWithinTheBudget(seven, tens, report)
    }

    @Test
    fun anAlarmClockGoneBesideAnInexactAlarmAboutToComeIsAskedAnewOnlyWithinTheBudget() = runTest {
        // API 31–32: three alarms at 10:00, the pair each.
        os.revocable = true
        clock.now = tue(9)
        val tens = List(3) { alarmAt(LocalTime.of(10, 0)) }.map { id(it, tue(10)) }
        engine(ReservationBudget(total = 10, planned = 10)).reconcileAll("TEST")
        assertEquals(tens.toSet(), os.inexacts.keys)
        // The permission went and came back: AlarmManager dropped the alarm clocks (their PendingIntents stay), the inexact
        // alarms stand. At 09:59:30 with room for four (AlarmManager's limit too) the three inexact alarms are kept, counted
        // first, and one alarm clock is asked anew: the others keep their inexact alarms instead of being refused.
        os.alarmClocks.clear()
        os.cap = 4
        clock.now = tue(9, 59).plusSeconds(30)
        val report = engine(ReservationBudget(total = 4, planned = 4)).reconcileAll("EXACT_ALLOWED")
        assertEquals(0, os.refusals)
        assertEquals(emptyList<String>(), report.failed)
        assertEquals(tens.toSet(), os.inexacts.keys)
        assertEquals(1, tens.count { it in os.alarmClocks })
        assertTrue(report.inexact)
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
        val report = engine.trigger(id(seven, tue(7)), tue(7))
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
            // Nearest first, a moment at a time: every planned occurrence asked is due before every one deferred.
            val moments = repository.allForReconcile().flatMap { alarm -> alarm.plan().next(clock.instant(), 2) }.associate { it.id to it.plannedAt }
            val lastAsked = os.alarmClocks.filterValues { it.first == TriggerKind.PLANNED }.keys.maxOf { moments.getValue(it) }
            val firstDeferred = report.deferred.minOfOrNull { moments.getValue(it) }
            if (firstDeferred != null) assertTrue("asked $lastAsked, deferred $firstDeferred", lastAsked.isBefore(firstDeferred))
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
