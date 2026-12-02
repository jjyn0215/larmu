package app.larmu.net

import app.larmu.engine.EngineLog
import app.larmu.engine.ExecutionTarget
import app.larmu.engine.RingRequest
import app.larmu.engine.RingingMode
import app.larmu.engine.StopReason
import app.larmu.shared.domain.ExecutionReporting
import app.larmu.shared.domain.GroupReach
import app.larmu.shared.protocol.AckBatchResult
import app.larmu.shared.protocol.ExecutionReport
import app.larmu.shared.protocol.ExecutionStatus
import app.larmu.shared.protocol.OccurrenceReach
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * PRD 7.3 실행 보고 from the ringing service (ringing-report): RINGING at once and every 20 s while the ring lasts, never kept for
 * later; how it ended queued once with a higher seq; nothing for what is not the account's; the group reach of each answer kept
 * for the screen and dropped when a beat goes unanswered or the ring stops.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RingReporterTest {
    private val occurrence = "0b7d3c5e-1f2a-5b3c-8d4e-5f6a7b8c9d0e"
    private val start = Instant.parse("2026-12-02T22:00:02Z")
    private val target = ExecutionTarget("00000000-0000-4000-8000-0000000000aa", "7c9e6679-7425-40de-944b-e07fc1f90ae7", 3, Instant.parse("2026-12-02T22:00:00Z"))
    private val request = RingRequest(occurrence, target.alarmId, "cycle-1", target.plannedAt, start, start + 10.minutes, RingingMode.SOUND, 5,
        true, true, false, "Study", false)

    private inner class Rig(val test: TestScope) {
        val sent = mutableListOf<ExecutionReport>()
        val queued = mutableListOf<ExecutionReport>()
        val reaches = mutableListOf<Pair<String, GroupReach?>>()
        var ringing = true
        var known: ExecutionTarget? = target
        var answer: suspend (ExecutionReport) -> AckBatchResult? = { AckBatchResult(0, 1, 0) }
        val clock = object : Clock { override fun now() = start + test.testScheduler.currentTime.milliseconds }
        val reporter = RingReporter(test.backgroundScope, clock, target = { known }, stillRinging = { ringing },
            send = { _, report -> sent += report; answer(report) }, queue = { _, report -> queued += report; true },
            reach = { id, reach -> reaches += id to reach }, log = EngineLog { _, _ -> })
    }

    @Test fun ringingAtOnceThenEveryTwentySecondsWhileItRings() = runTest {
        val rig = Rig(this)
        rig.reporter.started(request)
        runCurrent()
        val first = rig.sent.single()
        assertEquals(ExecutionReport(occurrence, target.alarmId, 3, target.plannedAt, ExecutionStatus.RINGING, start.toEpochMilliseconds(), "cycle-1",
            startedAt = start), first)
        advanceTimeBy(19.seconds); runCurrent()
        assertEquals(1, rig.sent.size, "not before the beat")
        advanceTimeBy(1.seconds); runCurrent()
        advanceTimeBy(20.seconds); runCurrent()
        assertEquals(3, rig.sent.size)
        assertTrue(rig.sent.zipWithNext().all { (a, b) -> b.executionSeq > a.executionSeq })
        assertTrue(rig.sent.all { it.status == ExecutionStatus.RINGING && it.ringingCycleId == "cycle-1" })
        assertTrue(rig.queued.isEmpty(), "a RINGING report is never kept for later")
    }

    @Test fun theEndIsQueuedOnceAboveEveryBeatAndTheBeatsStop() = runTest {
        val rig = Rig(this)
        rig.reporter.started(request)
        runCurrent()
        advanceTimeBy(20.seconds); runCurrent()
        advanceTimeBy(3.seconds)
        rig.reporter.stopped(request, StopReason.DISMISS)
        runCurrent()
        val end = rig.queued.single()
        assertEquals(ExecutionStatus.STOPPED, end.status)
        assertEquals("DISMISS", end.reason)
        assertEquals(start + 23.seconds, end.stoppedAt)
        assertEquals(start, end.startedAt)
        assertTrue(end.executionSeq > rig.sent.maxOf { it.executionSeq })
        advanceTimeBy(5.minutes); runCurrent()
        assertEquals(2, rig.sent.size, "no beat after the end")
        rig.reporter.stopped(request, StopReason.DISMISS)
        runCurrent()
        assertEquals(1, rig.queued.size, "once")
    }

    @Test fun eachEndHasItsStatus() {
        assertEquals(ExecutionStatus.SNOOZED, RingReporter.status(StopReason.SNOOZE))
        assertEquals(ExecutionStatus.TIMED_OUT, RingReporter.status(StopReason.TIMEOUT))
        assertEquals(ExecutionStatus.STOPPED, RingReporter.status(StopReason.DISMISS))
        assertEquals(ExecutionStatus.STOPPED, RingReporter.status(StopReason.CLOSED))
    }

    @Test fun aLocalAlarmOrALockedPhoneReportsNothingUntilItIsTheAccountsToSay() = runTest {
        val rig = Rig(this)
        rig.known = null // a local alarm, or before the first unlock
        rig.reporter.started(request)
        runCurrent()
        advanceTimeBy(40.seconds); runCurrent()
        assertTrue(rig.sent.isEmpty())
        // Unlocked while it still rings: from the next beat on.
        rig.known = target
        advanceTimeBy(20.seconds); runCurrent()
        assertEquals(1, rig.sent.size)
        val other = request.copy(occurrenceId = "11111111-1f2a-5b3c-8d4e-5f6a7b8c9d0e", cycleId = "cycle-x")
        rig.known = null
        rig.reporter.started(other)
        runCurrent()
        rig.reporter.stopped(other, StopReason.TIMEOUT)
        runCurrent()
        assertTrue(rig.queued.isEmpty(), "never reported, so no end either")
    }

    @Test fun noBeatOnceTheServiceNoLongerRingsIt() = runTest {
        val rig = Rig(this)
        rig.reporter.started(request)
        runCurrent()
        rig.ringing = false // the service lost it (no stop came through)
        advanceTimeBy(2.minutes); runCurrent()
        assertEquals(1, rig.sent.size)
    }

    @Test fun anotherCyclesStopIsNotThisRingsEnd() = runTest {
        val rig = Rig(this)
        rig.reporter.started(request)
        runCurrent()
        rig.reporter.stopped(request.copy(cycleId = "cycle-0"), StopReason.SNOOZE)
        runCurrent()
        assertTrue(rig.queued.isEmpty())
        advanceTimeBy(20.seconds); runCurrent()
        assertEquals(2, rig.sent.size, "still beating")
    }

    @Test fun theServersReachIsKeptWhileAnsweredAndDroppedOtherwise() = runTest {
        val rig = Rig(this)
        rig.answer = { AckBatchResult(0, 1, 0, reach = listOf(OccurrenceReach(occurrence, dismiss = false, snooze = true))) }
        rig.reporter.started(request)
        runCurrent()
        assertEquals(listOf<Pair<String, GroupReach?>>(occurrence to GroupReach(dismiss = false, snooze = true, at = start)), rig.reaches)
        // Offline: the beat goes unanswered — the screen holds a group action again.
        rig.answer = { null }
        advanceTimeBy(20.seconds); runCurrent()
        assertEquals(occurrence to null, rig.reaches.last())
        // An older server answers without it.
        rig.answer = { AckBatchResult(0, 1, 0) }
        rig.reporter.started(request) // resumed in a new cycle of the same process: at once
        runCurrent()
        assertEquals(occurrence to null, rig.reaches.last())
        rig.answer = { AckBatchResult(0, 1, 0, reach = listOf(OccurrenceReach(occurrence, dismiss = true, snooze = true))) }
        advanceTimeBy(20.seconds); runCurrent()
        assertEquals(true, rig.reaches.last().second?.dismiss)
        rig.reporter.stopped(request, StopReason.DISMISS)
        assertEquals(occurrence to null, rig.reaches.last(), "gone with the ring")
    }

    @Test fun aBeatThatHangsCountsAsUnansweredAndTheNextComesOnTime() = runTest {
        val rig = Rig(this)
        val never = CompletableDeferred<AckBatchResult?>()
        rig.answer = { never.await() }
        rig.reporter.started(request)
        runCurrent()
        advanceTimeBy(ExecutionReporting.ANSWER_TIMEOUT + 1.seconds); runCurrent()
        assertEquals(occurrence to null, rig.reaches.single())
        advanceTimeBy(20.seconds - ExecutionReporting.ANSWER_TIMEOUT - 1.seconds); runCurrent()
        assertEquals(2, rig.sent.size)
    }

    @Test fun anAnswerAfterTheEndIsNotKept() = runTest {
        val rig = Rig(this)
        val later = CompletableDeferred<AckBatchResult?>()
        rig.answer = { later.await() }
        rig.reporter.started(request)
        runCurrent()
        rig.reporter.stopped(request, StopReason.DISMISS)
        later.complete(AckBatchResult(0, 1, 0, reach = listOf(OccurrenceReach(occurrence, dismiss = false, snooze = false))))
        runCurrent()
        assertNull(rig.reaches.last().second)
        assertEquals(1, rig.queued.size)
    }

    /**
     * Review: a beat (IO) and the end (main thread) on real threads never cross — whenever a RINGING report went, its end is queued
     * once with a higher seq; an end taken first leaves the beat unsent.
     */
    @Test fun aBeatAndTheEndNeverCrossOnRealThreads() = runBlocking {
        val sent = ConcurrentLinkedQueue<ExecutionReport>()
        val queued = ConcurrentLinkedQueue<ExecutionReport>()
        val parent = SupervisorJob()
        val reporter = RingReporter(CoroutineScope(parent + Dispatchers.Default), Clock.System, target = { target }, stillRinging = { true },
            send = { _, report -> sent += report; null }, queue = { _, report -> queued += report; true }, reach = { _, _ -> },
            log = EngineLog { _, _ -> })
        repeat(400) { i ->
            val ring = request.copy(cycleId = "cycle-$i")
            reporter.started(ring)
            if (i % 2 == 0) Thread.sleep(0, 50_000)
            withContext(Dispatchers.IO) { reporter.stopped(ring, StopReason.DISMISS) }
        }
        parent.children.toList().joinAll()
        for (i in 0 until 400) {
            val beats = sent.filter { it.ringingCycleId == "cycle-$i" }
            val ends = queued.filter { it.ringingCycleId == "cycle-$i" }
            assertTrue(ends.size <= 1, "cycle $i: $ends")
            if (beats.isNotEmpty()) {
                assertEquals(1, ends.size, "cycle $i rang on the server, so its end goes too")
                assertTrue(ends.single().executionSeq > beats.maxOf { it.executionSeq }, "cycle $i: the end above every beat")
            }
        }
        parent.cancel()
    }
}
