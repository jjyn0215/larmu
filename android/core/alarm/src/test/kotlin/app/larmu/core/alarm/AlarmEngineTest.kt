package app.larmu.core.alarm

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.Reservation
import app.larmu.core.data.ReservationApi
import app.larmu.core.data.RoomAlarmRepository
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.TriggerKind
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.logic.plan.OccurrenceIds
import dagger.Lazy
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** PRD 6.3.2·6.3.6·6.3.9 and ADR 0016 on the device side: what the reconcile asks of AlarmManager and writes to the ledger. */
@RunWith(RobolectricTestRunner::class)
class AlarmEngineTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val repository = RoomAlarmRepository(Lazy { db })
    private val ledger = RoomLedgerStore(Lazy { db })
    private val os = FakeOsAlarms()
    private val clock = MutableClock(Instant.parse("2026-12-21T09:00:00Z")) // Mon 18:00 in Seoul
    private val exits = FakeProcessExits()
    private val engine = AlarmEngine(repository, ledger, os, clock, NoLog, exits)
    private val local = LocalAlarms(repository, engine, clock)
    private val seoul = ZoneId.of("Asia/Seoul")
    private val every = DayOfWeek.entries.toSet()
    private val tue0700 = Instant.parse("2026-12-21T22:00:00Z")
    private val wed0700 = Instant.parse("2026-12-22T22:00:00Z")
    private val thu0700 = Instant.parse("2026-12-23T22:00:00Z")

    private fun draft(time: LocalTime = LocalTime.of(7, 0), days: Set<DayOfWeek> = every) = AlarmDraft("Wake", time, days, AlarmSettings())

    private suspend fun create(time: LocalTime = LocalTime.of(7, 0), days: Set<DayOfWeek> = every): String = local.create(draft(time, days), seoul).alarmId

    private fun id(alarmId: String, version: Long, at: Instant) = OccurrenceIds.occurrenceId(alarmId, version, at)

    /** The engine of the next process, started after the previous one ended with [exit]. */
    private fun nextProcess(exit: PreviousExit): AlarmEngine {
        exits.last = exit
        return AlarmEngine(repository, ledger, os, clock, NoLog, exits)
    }

    @After
    fun close() = db.close()

    @Test
    fun theNextTwoOccurrencesAreRegisteredAsAlarmClocks() = runTest {
        // When AlarmManager is asked, the occurrence is already in the ledger (a later rule change finds and cancels it).
        val inLedgerWhenAsked = mutableMapOf<String, Boolean>()
        os.onArm = { id -> inLedgerWhenAsked[id] = runBlocking { ledger.entry(id) != null } }
        val alarm = create()
        assertEquals(
            mapOf(id(alarm, 1, tue0700) to (TriggerKind.PLANNED to tue0700), id(alarm, 1, wed0700) to (TriggerKind.PLANNED to wed0700)),
            os.armed,
        )
        assertEquals(listOf(ReservationApi.ALARM_CLOCK, ReservationApi.ALARM_CLOCK), ledger.reservations().map { it.api })
        assertEquals(mapOf(id(alarm, 1, tue0700) to true, id(alarm, 1, wed0700) to true), inLedgerWhenAsked)
    }

    @Test
    fun aProcessTheSystemEndedReplacesNothing() = runTest {
        val alarm = create()
        // The process was reclaimed (not a force-stop) and starts again two seconds before 07:00: asking again would replace the
        // alarm, and AlarmManager would put the new trigger at least 5 seconds out.
        clock.now = tue0700.minusSeconds(2)
        val calls = os.calls.size
        assertEquals(ReconcileReport(), nextProcess(PreviousExit.Kept).reconcileAll("APP_START"))
        assertEquals(calls, os.calls.size)
        assertEquals(TriggerKind.PLANNED to tue0700, os.armed[id(alarm, 1, tue0700)])
    }

    @Test
    fun aForceStopOnAndroid15IsSeenAndAskedAgainEvenWhenAboutToRing() = runTest {
        val alarm = create()
        // Android 15+: the force-stop cancelled the PendingIntents too, so nothing is there to replace; the records alone would
        // say all is registered.
        os.forceStop(cancelsPendingIntents = true)
        clock.now = tue0700.minusSeconds(30)
        val report = nextProcess(PreviousExit.ForceStopped(1_000)).reconcileAll("APP_START")
        assertEquals(setOf(id(alarm, 1, tue0700), id(alarm, 1, wed0700)), report.armed.toSet())
        assertEquals(setOf(id(alarm, 1, tue0700), id(alarm, 1, wed0700)), os.armed.keys)
    }

    @Test
    fun aForceStopBeforeAndroid15IsAskedAgainOnce() = runTest {
        val alarm = create()
        // Before Android 15 the PendingIntents outlive the alarms a force-stop dropped, so FLAG_NO_CREATE still finds them; the
        // exit reason tells.
        os.forceStop(cancelsPendingIntents = false)
        val engine = nextProcess(PreviousExit.ForceStopped(1_000))
        assertEquals(2, engine.reconcileAll("APP_START").armed.size)
        assertEquals(setOf(id(alarm, 1, tue0700), id(alarm, 1, wed0700)), os.armed.keys)
        assertEquals(listOf(1_000L), exits.handledAt)
        assertEquals("not the next pass", ReconcileReport(), engine.reconcileAll("TEST"))
        // Nor the next process: that force-stop is handled.
        assertEquals("nor the next process", ReconcileReport(), AlarmEngine(repository, ledger, os, clock, NoLog, exits).reconcileAll("APP_START"))
    }

    @Test
    fun onSuspicionATriggerAboutToComeIsNotReplaced() = runTest {
        val alarm = create()
        clock.now = tue0700.minusSeconds(30)
        val calls = os.calls.size
        // Android 10 keeps no exit reasons: the first pass of each process asks again, but not for the trigger due within a minute.
        assertEquals(listOf(id(alarm, 1, wed0700)), nextProcess(PreviousExit.Unknown).reconcileAll("APP_START").armed)
        assertEquals(listOf("arm ${id(alarm, 1, wed0700)}"), os.calls.drop(calls))
        // The same for a force-stop whose PendingIntents are there (a swipe from Recents has the same exit reason).
        assertEquals(listOf(id(alarm, 1, wed0700)), nextProcess(PreviousExit.ForceStopped(2_000)).reconcileAll("APP_START").armed)
    }

    @Test
    fun aLateTriggerAlreadyDeliveredIsNotAskedAgain() = runTest {
        val alarm = create()
        val late = id(alarm, 1, tue0700)
        clock.now = tue0700.plusSeconds(300)
        engine.reconcileAll("BOOT")
        assertEquals(TriggerKind.LATE to clock.now, os.armed[late])
        // The late trigger comes and starts a new process. On Android 10 its first pass asks again for what is a minute or
        // more away, never for the late ring: due already (and delivered, the receiver tells).
        clock.now = clock.now.plusSeconds(3)
        val calls = os.calls.size
        assertFalse(late in nextProcess(PreviousExit.Unknown).reconcileAll("TRIGGER", delivered = late).armed)
        assertFalse(late in nextProcess(PreviousExit.Unknown).reconcileAll("APP_START").armed)
        assertFalse("arm $late" in os.calls.drop(calls))
        assertEquals(TriggerKind.LATE to tue0700.plusSeconds(300), os.armed[late])
    }

    @Test
    fun theTriggerJustDeliveredIsNotAskedAgainForItsDueMoment() = runTest {
        val alarm = create()
        val planned = id(alarm, 1, tue0700)
        // 07:00 is delivered. The plan now calls the occurrence due (a late ring, until it rings: part 2), which would ask for
        // the same occurrence again right away, a second delivery.
        clock.now = tue0700.plusSeconds(1)
        val calls = os.calls.size
        engine.reconcileAll("TRIGGER", delivered = planned)
        assertEquals(listOf("arm ${id(alarm, 1, thu0700)}"), os.calls.drop(calls))
        assertEquals(TriggerKind.PLANNED to tue0700, os.armed[planned])
    }

    @Test
    fun anInexactAnswerIsToldAsLimitedThoughTheCheckSaidExact() = runTest {
        os.answerInexact = true
        val alarm = create()
        assertEquals(SaveNotice.Saved(alarm, tue0700, limited = true), local.notice.value)
        assertEquals(listOf(ReservationApi.INEXACT, ReservationApi.INEXACT), ledger.reservations().map { it.api })
        // Asked again once the permission is back (the record says inexact, the check exact).
        os.answerInexact = false
        val report = engine.reconcileAll("PERMISSION")
        assertEquals(2, report.armed.size)
        assertFalse(report.inexact)
    }

    @Test
    fun runningAgainAsksNothingAndARebootAsksAgain() = runTest {
        create()
        val calls = os.calls.size
        assertEquals(ReconcileReport(), engine.reconcileAll("TEST"))
        assertEquals(calls, os.calls.size)

        os.boot = 8
        assertEquals(2, engine.reconcileAll("BOOT").armed.size)
        assertEquals(listOf(8, 8), ledger.reservations().map { it.bootCount })
    }

    @Test
    fun withoutTheExactPermissionItIsAskedInexactlyAndToldAsLimited() = runTest {
        create()
        os.exact = false
        val report = engine.reconcileAll("PERMISSION")
        assertEquals(2, report.armed.size)
        assertTrue(report.inexact)
        assertEquals(listOf(ReservationApi.INEXACT, ReservationApi.INEXACT), ledger.reservations().map { it.api })
    }

    @Test
    fun aNewTimeCancelsTheOldOccurrencesForGood() = runTest {
        val alarm = create()
        clock.now = clock.now.plusSeconds(60)
        local.update(alarm, 1, draft(LocalTime.of(8, 0)))
        val tue0800 = tue0700.plus(Duration.ofHours(1))
        val wed0800 = wed0700.plus(Duration.ofHours(1))
        assertEquals(setOf(id(alarm, 2, tue0800), id(alarm, 2, wed0800)), os.armed.keys)
        val old = ledger.entries(alarm).filter { it.scheduleVersion == 1L }
        assertEquals(listOf(true, true), old.map { it.cancelled })
        assertEquals(listOf("SUPERSEDED", "SUPERSEDED"), old.map { it.cancelReason })

        // Back to 07:00: a third version, with new IDs; the cancelled ones never come back.
        clock.now = clock.now.plusSeconds(60)
        local.update(alarm, 2, draft(LocalTime.of(7, 0)))
        assertEquals(setOf(id(alarm, 3, tue0700), id(alarm, 3, wed0700)), os.armed.keys)
    }

    @Test
    fun offAndDeletedCancelEverything() = runTest {
        val alarm = create()
        local.setEnabled(alarm, false)
        assertEquals(emptyMap<String, Any>(), os.armed)
        assertEquals(emptyList<Reservation>(), ledger.reservations())

        local.setEnabled(alarm, true)
        assertEquals(2, os.armed.size)
        local.delete(alarm, 3)
        assertEquals(emptyMap<String, Any>(), os.armed)
        assertTrue(ledger.entries(alarm).filter { it.scheduleVersion == 3L }.all { it.cancelled && it.cancelReason == "DELETED" })
    }

    @Test
    fun aDueOccurrenceRingsLateWithinTenMinutesThenIsMissed() = runTest {
        val alarm = create()
        // The trigger never came (the phone was off): 5 minutes late, it is asked to ring now, until 10 minutes from now.
        clock.now = tue0700.plusSeconds(300)
        engine.reconcileAll("BOOT")
        assertEquals(TriggerKind.LATE to clock.now, os.armed[id(alarm, 1, tue0700)])
        assertEquals(clock.now.plusSeconds(600), ledger.reservations().single { it.kind == TriggerKind.LATE }.until)
        assertEquals(setOf(id(alarm, 1, tue0700), id(alarm, 1, wed0700), id(alarm, 1, thu0700)), os.armed.keys)
        val calls = os.calls.size
        clock.now = clock.now.plusSeconds(60)
        engine.reconcileAll("TEST")
        assertEquals("a late ring is asked once, not pushed back", calls, os.calls.size)

        // Twenty minutes late it is missed: recorded, finished, and no longer asked for.
        clock.now = tue0700.plusSeconds(1200)
        engine.reconcileAll("TEST")
        val missed = ledger.entry(id(alarm, 1, tue0700))!!
        assertEquals(listOf(MemberEvent.RecoveryMissed(clock.now)), missed.events)
        assertTrue(missed.finalized)
        assertFalse(id(alarm, 1, tue0700) in os.armed)
    }

    @Test
    fun anOccurrenceLongPastIsNotRungOrMissed() = runTest {
        val alarm = create()
        clock.now = tue0700.plus(Duration.ofHours(2))
        engine.reconcileAll("BOOT")
        val old = ledger.entry(id(alarm, 1, tue0700))!!
        assertEquals(emptyList<MemberEvent>(), old.events)
        assertTrue(old.finalized)
        assertEquals(setOf(id(alarm, 1, wed0700), id(alarm, 1, thu0700)), os.armed.keys)
    }

    @Test
    fun aRefusedReservationIsReportedAndTriedAgain() = runTest {
        os.refuse = true
        val alarm = create()
        assertTrue(local.notice.value is SaveNotice.Failed)
        assertEquals(emptyList<Reservation>(), ledger.reservations())
        os.refuse = false
        assertEquals(2, engine.reconcileAll("TEST").armed.size)
        assertEquals(setOf(id(alarm, 1, tue0700), id(alarm, 1, wed0700)), os.armed.keys)
    }

    @Test
    fun aReservationNothingWantsIsDropped() = runTest {
        val stray = "11111111-2222-5333-8444-555555555555"
        ledger.putReservation(Reservation(stray, "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee", TriggerKind.PLANNED, tue0700, null, ReservationApi.ALARM_CLOCK, 7, clock.now))
        val report = engine.reconcileAll("TEST")
        assertEquals(listOf(stray), report.disarmed)
        assertEquals(listOf("disarm $stray"), os.calls)
    }

    @Test
    fun theNoticeTellsWhenItRingsOrThatItIsOff() = runTest {
        val alarm = create()
        assertEquals(SaveNotice.Saved(alarm, tue0700, limited = false), local.notice.value)
        local.setEnabled(alarm, false)
        assertEquals(SaveNotice.Saved(alarm, null, limited = false, switched = true), local.notice.value)
        val once = create(LocalTime.of(19, 0), emptySet())
        assertEquals(SaveNotice.Saved(once, Instant.parse("2026-12-21T10:00:00Z"), limited = false), local.notice.value)
    }
}

/**
 * AlarmManager with its alarms and the app's PendingIntents kept apart: a force-stop drops the alarms, and from Android 15
 * the PendingIntents too ([forceStop]).
 */
class FakeOsAlarms : OsAlarms {
    var exact = true
    var boot: Int? = 7
    var refuse = false
    /** The exact permission goes between the check and the call: asked exactly, answered inexactly. */
    var answerInexact = false
    var onArm: (String) -> Unit = {}
    val armed = linkedMapOf<String, Pair<TriggerKind, Instant>>()
    private val pendingIntents = mutableSetOf<String>()
    val calls = mutableListOf<String>()

    override fun exactAllowed() = exact

    override fun bootCount() = boot

    override fun arm(occurrenceId: String, alarmId: String, kind: TriggerKind, at: Instant): ReservationApi? {
        if (refuse) return null
        onArm(occurrenceId)
        calls += "arm $occurrenceId"
        armed[occurrenceId] = kind to at
        pendingIntents += occurrenceId
        return if (exact && !answerInexact) ReservationApi.ALARM_CLOCK else ReservationApi.INEXACT
    }

    override fun disarm(occurrenceId: String) {
        calls += "disarm $occurrenceId"
        armed.remove(occurrenceId)
        pendingIntents.remove(occurrenceId)
    }

    override fun isArmed(occurrenceId: String) = occurrenceId in pendingIntents

    fun forceStop(cancelsPendingIntents: Boolean) {
        armed.clear()
        if (cancelsPendingIntents) pendingIntents.clear()
    }
}

/** The exit reasons Android keeps: the latest one, until it is handled. */
class FakeProcessExits : ProcessExits {
    var last: PreviousExit = PreviousExit.Kept
    val handledAt = mutableListOf<Long>()

    override fun previous(): PreviousExit = when (val exit = last) {
        is PreviousExit.ForceStopped -> if (handledAt.any { it >= exit.timestamp }) PreviousExit.Kept else exit
        else -> exit
    }

    override fun handled(exit: PreviousExit.ForceStopped) {
        handledAt += exit.timestamp
    }
}

class MutableClock(var now: Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
    override fun instant(): Instant = now
}

object NoLog : EngineLog {
    override fun event(name: String, vararg fields: Pair<String, Any?>) = Unit
}
