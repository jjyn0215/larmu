package app.larmu.engine

import app.larmu.ui.toItem
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.CompactPhase
import app.larmu.shared.domain.JournalStatus
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.Mark
import app.larmu.shared.domain.MemberEvent
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.Outcome
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.RemoteEffect
import app.larmu.shared.domain.ResponseVisibility
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.OccurrenceActionRequest
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.storage.ReservationApi
import app.larmu.storage.RingingModeSetting
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/**
 * EngineCore over the real shared domain + SQLDelight ledger (JDBC SQLite) with fake OS ports (PRD 6.3, 9.2 Android 계측의
 * JVM 부분). Every ring/arm/close decision asserted here comes from the shared Reconciler/MemberReducer.
 */
class EngineCoreTest {
    private val seoul = TimeZone.of("Asia/Seoul")
    private fun kst(text: String): Instant = LocalDateTime.parse(text).toInstant(seoul)
    private val rig = EngineRig(kst("2026-10-20T06:00"))
    private val daily = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 20))

    @AfterTest fun close() = rig.close()

    private fun create(rule: ScheduleRule = daily, mode: RingingMode = RingingMode.SOUND) =
        assertNotNull(rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", rule, mode)))

    private fun occ(alarmId: String, local: String, version: Long = 1) = OccurrenceId.of(alarmId, version, kst(local))
    /** Real time passing (wall + monotonic advance together); a target in the past is a wall-clock change. */
    private fun at(local: String) = to(kst(local))
    private fun to(target: Instant) { if (target >= rig.clock.now) rig.advance(target - rig.clock.now) else rig.setWall(target) }
    private fun member(occurrenceId: String) = rig.ledger.loadMember(rig.session().ns, occurrenceId, rig.session().userId)

    /** The OS delivers an armed alarm once and forgets it, then the receiver calls the engine. */
    private fun fire(occurrenceId: String, kind: TriggerKind = TriggerKind.PLANNED) {
        rig.os.armed.remove(occurrenceId)
        rig.core.onTrigger(occurrenceId, kind)
    }

    @Test fun createArmsTheNextTwoOccurrencesAsAlarmClocks() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        val tomorrow = occ(alarm, "2026-10-21T07:00")
        assertEquals(setOf(today, tomorrow), rig.os.armed.keys)
        assertEquals(kst("2026-10-20T07:00"), rig.os.at(today))
        assertTrue(rig.os.armed.values.all { it.second == ReservationApi.ALARM_CLOCK && it.first.kind == TriggerKind.PLANNED })
        assertEquals("ALARM_CLOCK", rig.ledger.reservation(rig.session().ns, today)!!.api)
        // DE copy holds exactly the armed minimum.
        assertEquals(listOf(today, tomorrow), rig.de.snapshot.entries.map { it.occurrenceId })
        assertTrue(rig.de.snapshot.entries.all { it.phase == CompactPhase.SCHEDULED && it.mode == RingingMode.SOUND && it.snoozeMinutes == 5 })
        // Idempotent: reconciling again re-registers the same two, never more.
        rig.core.reconcileAll("APP_START")
        assertEquals(setOf(today, tomorrow), rig.os.armed.keys)
    }

    @Test fun triggerRechecksLedgerRingsAndReplenishes() {
        val alarm = create(mode = RingingMode.VIBRATE_ONLY)
        val today = occ(alarm, "2026-10-20T07:00")
        to(kst("2026-10-20T07:00") + 2.seconds)
        fire(today, TriggerKind.PLANNED)
        val ring = rig.ringing.started.single()
        assertEquals(today, ring.occurrenceId)
        assertEquals(RingingMode.VIBRATE_ONLY, ring.mode)
        assertEquals(kst("2026-10-20T07:10") + 2.seconds, ring.ringUntil, "10 minutes from the ring start")
        assertEquals("Wake", ring.title)
        assertTrue(ring.snoozeAllowed)
        assertEquals(MemberStatus.RINGING, member(today)!!.status(rig.clock.now))
        // Replenished: the consumed trigger is gone, the next two future occurrences are armed.
        assertEquals(setOf(occ(alarm, "2026-10-21T07:00"), occ(alarm, "2026-10-22T07:00")), rig.os.armed.keys)
        assertEquals(CompactPhase.RINGING, rig.de.snapshot.entry(today)!!.phase)
        assertTrue(rig.de.snapshot.journal.isEmpty(), "merged journal cleared by the projection")
        // A duplicate delivery of the same trigger does not start a second ring.
        fire(today, TriggerKind.PLANNED)
        assertEquals(1, rig.ringing.started.size)
    }

    @Test fun staleTriggersNeverRing() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T06:59")
        fire(today, TriggerKind.PLANNED)
        assertTrue(rig.ringing.started.isEmpty(), "early trigger")
        assertEquals(kst("2026-10-20T07:00"), rig.os.at(today), "re-armed at the planned time")
        fire("11111111-1111-4111-8111-111111111111", TriggerKind.PLANNED)
        assertTrue(rig.ringing.started.isEmpty(), "unknown occurrence")
        assertEquals(listOf("UNKNOWN"), rig.events("TRIGGER_STALE").map { it["reason"] })
    }

    @Test fun dismissIsRecordedWithOutboxBeforeRingingStopsAndNeverRingsAgainAfterClockBack() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today, TriggerKind.PLANNED)
        val s = rig.session()
        var recordedBeforeStop = false
        rig.ringing.beforeStop = { recordedBeforeStop = member(it)?.journal?.any { j -> j.type == ActionType.DISMISS } == true && rig.ledger.outboxCount(s.ns, "PENDING") == 1L }
        at("2026-10-20T07:01")
        assertEquals(ActionResult.Applied(ActionType.DISMISS, null), rig.core.localAction(today, ActionType.DISMISS))
        assertTrue(recordedBeforeStop, "journal+outbox committed before the stop (PRD 6.4)")
        assertEquals(listOf(today to StopReason.DISMISS), rig.ringing.stopped)
        val outbox = rig.ledger.due(s.ns, rig.clock.now).single()
        val request = ProtocolJson.strict.decodeFromString(OccurrenceActionRequest.serializer(), outbox.payload)
        assertEquals(ActionType.DISMISS, request.type)
        assertEquals(ActionScope.SELF_DEVICES, request.requestedScope)
        assertEquals(kst("2026-10-20T07:01"), request.clientActionAt)
        assertEquals(outbox.idempotency_key, request.actionId)
        assertEquals("FINALIZED", rig.ledger.occurrence(s.ns, today)!!.desired_state)
        assertNull(rig.de.snapshot.entry(today))
        // Clock moved back an hour: the dismissed occurrence is never armed or rung again (PRD 6.3.9).
        at("2026-10-20T06:05")
        rig.core.reconcileAll("TIME_SET")
        assertTrue(today !in rig.os.armed.keys)
        fire(today, TriggerKind.PLANNED)
        assertEquals(1, rig.ringing.started.size)
        // A second dismiss is rejected without a new outbox row.
        assertIs<ActionResult.Rejected>(rig.core.localAction(today, ActionType.DISMISS))
        assertEquals(1, rig.ledger.outboxCount(s.ns, "PENDING"))
    }

    @Test fun snoozeArmsTheSnoozeAndTheTotalLimitIsThree() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today, TriggerKind.PLANNED)
        var t = kst("2026-10-20T07:01")
        repeat(3) { round ->
            to(t)
            val result = assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE), "snooze ${round + 1}")
            assertEquals(t + 5.minutes, result.snoozeUntil)
            assertEquals(TriggerKind.SNOOZE, rig.os.trigger(today).kind)
            assertEquals(t + 5.minutes, rig.os.at(today))
            assertEquals(CompactPhase.SNOOZED, rig.de.snapshot.entry(today)!!.phase)
            to(t + 5.minutes)
            fire(today, TriggerKind.SNOOZE)
            assertEquals(round + 2, rig.ringing.started.size, "rings again after snooze ${round + 1}")
            t += 6.minutes
        }
        to(t)
        assertEquals(ActionResult.Rejected("SNOOZE_LIMIT"), rig.core.localAction(today, ActionType.SNOOZE))
        assertTrue(rig.ringing.active.containsKey(today), "a rejected snooze keeps ringing")
        assertEquals(3, rig.ledger.outboxCount(rig.session().ns, "PENDING"))
        assertTrue(rig.ringing.started.last().snoozeAllowed.not(), "UI is told no snooze is left")
    }

    @Test fun ringDeadlineIsUnansweredAndNeverRingsAgain() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today, TriggerKind.PLANNED)
        val cycle = rig.ringing.started.single().cycleId
        at("2026-10-20T07:10")
        rig.core.onRingDeadline(today, cycle)
        assertEquals(listOf(today to StopReason.TIMEOUT), rig.ringing.stopped)
        assertEquals(MemberStatus.MISSED, member(today)!!.status(rig.clock.now))
        assertTrue(member(today)!!.journal.isEmpty(), "auto stop is not a user dismissal")
        at("2026-10-20T07:11")
        rig.core.reconcileAll("PERIODIC")
        fire(today, TriggerKind.RESUME)
        assertEquals(1, rig.ringing.started.size)
        assertEquals(0, rig.ledger.outboxCount(rig.session().ns, "PENDING"))
    }

    @Test fun bootRecoveryOnlySchedulesLateRingsWithinTenMinutesThenMissedThenExpired() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        rig.os.reboot()
        at("2026-10-20T07:04")
        rig.core.reconcileAll("BOOT_COMPLETED")
        assertTrue(rig.ringing.started.isEmpty(), "recovery never starts the ringing service")
        assertEquals(TriggerKind.LATE to kst("2026-10-20T07:04"), rig.os.trigger(today).let { it.kind to it.at })
        fire(today, TriggerKind.LATE)
        assertEquals(kst("2026-10-20T07:04"), rig.ringing.started.single().startedAt)
        assertEquals(kst("2026-10-20T07:14"), rig.ringing.started.single().ringUntil)

        // Another day: powered off past the late window → MISSED; past +60 min → closed, no ring.
        val tomorrow = occ(alarm, "2026-10-21T07:00")
        rig.os.reboot()
        at("2026-10-21T07:11")
        rig.core.reconcileAll("BOOT_COMPLETED")
        assertTrue(tomorrow !in rig.os.armed.keys)
        assertEquals(MemberStatus.MISSED, member(tomorrow)!!.status(rig.clock.now))
        val third = occ(alarm, "2026-10-22T07:00")
        rig.os.reboot()
        at("2026-10-22T08:00")
        rig.core.reconcileAll("BOOT_COMPLETED")
        assertTrue(third !in rig.os.armed.keys)
        assertEquals("FINALIZED", rig.ledger.occurrence(rig.session().ns, third)!!.desired_state)
        assertEquals(1, rig.ringing.started.size)
    }

    @Test fun interruptedRingResumesTheSameCycleAndDeadline() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today, TriggerKind.PLANNED)
        val first = rig.ringing.started.single()
        rig.ringing.processDeath()
        at("2026-10-20T07:03")
        rig.core.reconcileAll("SERVICE_RESTART")
        assertEquals(TriggerKind.RESUME, rig.os.trigger(today).kind)
        fire(today, TriggerKind.RESUME)
        val resumed = rig.ringing.started.last()
        assertTrue(resumed.resumed)
        assertEquals(first.cycleId, resumed.cycleId)
        assertEquals(first.ringUntil, resumed.ringUntil, "deadline is not reset by recovery")
        // While it rings, reconciles do not arm another resume trigger.
        rig.core.reconcileAll("PERIODIC")
        assertTrue(today !in rig.os.armed.keys)
    }

    @Test fun directBootRingsFromDeCopyAndMergesIdempotentlyAfterUnlock() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        // Reboot before 07:00, CE locked until the user unlocks.
        rig.os.reboot()
        rig.env.unlocked = false
        at("2026-10-20T06:30")
        rig.core.reconcileAll("LOCKED_BOOT_COMPLETED")
        assertEquals(kst("2026-10-20T07:00"), rig.os.at(today), "same UTC instant re-armed from DE")
        assertTrue(rig.ringing.started.isEmpty())
        at("2026-10-20T07:00")
        fire(today, TriggerKind.PLANNED)
        val ring = rig.ringing.started.single()
        assertNull(ring.title, "no title in DE / on the lock screen")
        assertEquals(occ(alarm, "2026-10-21T07:00"), rig.os.armed.keys.single(), "tomorrow stays armed from DE")
        at("2026-10-20T07:02")
        assertEquals(ActionResult.Applied(ActionType.DISMISS, null), rig.core.localAction(today, ActionType.DISMISS))
        assertEquals(listOf(DeEventKind.RING_STARTED, DeEventKind.LOCAL_ACTION), rig.de.snapshot.journal.map { it.kind })
        assertNull(member(today), "CE untouched before unlock")
        // A second reboot before unlock: the dismissed occurrence is not re-armed or rung from DE.
        rig.os.reboot()
        rig.core.reconcileAll("LOCKED_BOOT_COMPLETED")
        assertTrue(today !in rig.os.armed.keys)

        rig.env.unlocked = true
        at("2026-10-20T07:30")
        rig.core.reconcileAll("USER_UNLOCKED")
        val merged = member(today)!!
        assertEquals(MemberStatus.DISMISSED, merged.status(rig.clock.now))
        assertEquals(ActionScope.SELF_DEVICES, merged.journal.single().scope)
        assertEquals(1, rig.ledger.outboxCount(rig.session().ns, "PENDING"))
        assertTrue(rig.de.snapshot.journal.isEmpty())
        // Replaying the same journal (crash before the DE rewrite) changes nothing.
        rig.de.snapshot = rig.de.snapshot.copy(journal = listOf(DeEvent.of(today, MemberEvent.RingStarted(ring.cycleId, kst("2026-10-20T07:00"))),
            DeEvent.of(today, merged.journal.single().let { MemberEvent.LocalAction(it.actionId, it.type, it.scope, it.at) })))
        rig.core.reconcileAll("BOOT_COMPLETED")
        assertEquals(merged, member(today))
        assertEquals(1, rig.ledger.outboxCount(rig.session().ns, "PENDING"))
        assertEquals(setOf(occ(alarm, "2026-10-21T07:00"), occ(alarm, "2026-10-22T07:00")), rig.os.armed.keys)
    }

    /**
     * A5 이 기기만 해제: the ring stops here, nothing is queued for the server, and a snooze from another own device (SELF
     * server state) arriving afterwards does not ring this device again.
     */
    @Test fun dismissingHereEndsItOnThisDeviceAndALaterSnoozeDoesNotRingIt() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today)
        at("2026-10-20T07:01")
        assertEquals(ActionResult.Applied(ActionType.DISMISS, null), rig.core.dismissHere(today))
        assertTrue(rig.ringing.active.isEmpty())
        assertEquals(0, rig.ledger.outboxCount(rig.session().ns, "PENDING"), "sent nowhere")
        assertTrue(member(today)!!.dismissedHere)
        val snoozed = OwnState(OwnKind.SNOOZED, kst("2026-10-20T07:07"), ownSnoozeCount = 1, revision = 1, lastActionId = "other-device")
        rig.core.applyServerEvent(today, MemberEvent.ServerState("e1", null, snoozed, kst("2026-10-20T07:02")))
        rig.core.reconcileAll("SYNC")
        assertTrue(today !in rig.os.armed.keys, "the other device's snooze rings nothing here")
        assertEquals(occ(alarm, "2026-10-21T07:00"), rig.os.armed.keys.first(), "tomorrow is untouched")
        assertIs<ActionResult.Rejected>(rig.core.dismissHere(today), "once")
    }

    /**
     * Dismissed on another of my devices (2026-12-02 on a phone): the server's MEMBER_STATE_CHANGED — NORMAL, as no execution
     * report says this phone rings — is applied at once and the ring here ends, closed: not this device's own dismissal, so
     * nothing is queued to send from here.
     */
    @Test fun aDismissOnAnotherOfMyDevicesStopsTheRingHere() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today)
        assertTrue(today in rig.ringing.active)
        at("2026-10-20T07:00:06")
        val dismissed = OwnState(OwnKind.DISMISSED, null, 0, 0, 1, kst("2026-10-20T07:00:06"), "other-device")
        assertEquals(Outcome.APPLIED, rig.core.applyServerEvent(today, MemberEvent.ServerState("e1", null, dismissed, rig.clock.now))!!.outcome)
        assertTrue(rig.ringing.active.isEmpty(), "it stops here")
        assertEquals(today to StopReason.CLOSED, rig.ringing.stopped.last())
        assertEquals(MemberStatus.DISMISSED, member(today)!!.status(rig.clock.now))
        assertEquals(0, rig.ledger.outboxCount(rig.session().ns, "PENDING"), "nothing to send from here")
        assertTrue(today !in rig.os.armed.keys)
    }

    @Test fun dismissingHereBeforeTheFirstUnlockMergesWithoutAnUpload() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        rig.os.reboot()
        rig.env.unlocked = false
        at("2026-10-20T06:30")
        rig.core.reconcileAll("LOCKED_BOOT_COMPLETED")
        at("2026-10-20T07:00")
        fire(today)
        at("2026-10-20T07:01")
        assertEquals(ActionResult.Applied(ActionType.DISMISS, null), rig.core.dismissHere(today))
        assertEquals(listOf(DeEventKind.RING_STARTED, DeEventKind.DISMISSED_HERE), rig.de.snapshot.journal.map { it.kind })
        rig.os.reboot()
        rig.core.reconcileAll("LOCKED_BOOT_COMPLETED")
        assertTrue(today !in rig.os.armed.keys, "not re-armed from DE")
        rig.env.unlocked = true
        rig.core.reconcileAll("USER_UNLOCKED")
        assertTrue(member(today)!!.dismissedHere)
        assertEquals(0, rig.ledger.outboxCount(rig.session().ns, "PENDING"))
        assertTrue(rig.de.snapshot.journal.isEmpty())
    }

    /** PRD 3.1 개정 10: one snooze may be any step the screen offers (not only the set 5 min), before and after unlock. */
    @Test fun aSnoozeTakesTheLengthChosenOnTheScreen() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today, TriggerKind.PLANNED)
        at("2026-10-20T07:01")
        assertEquals(kst("2026-10-20T07:04"), assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE, 3)).snoozeUntil)
        assertEquals(TriggerKind.SNOOZE to kst("2026-10-20T07:04"), rig.os.trigger(today).let { it.kind to it.at })
        at("2026-10-20T07:04")
        fire(today, TriggerKind.SNOOZE)
        at("2026-10-20T07:05")
        assertIs<ActionResult.Rejected>(rig.core.localAction(today, ActionType.SNOOZE, 7), "7 min is not a step")
        assertEquals(kst("2026-10-20T07:35"), assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE, 30)).snoozeUntil)
        // Before the first unlock the DE copy takes the chosen length too.
        val tomorrow = occ(alarm, "2026-10-21T07:00")
        rig.env.unlocked = false
        at("2026-10-21T07:00")
        fire(tomorrow, TriggerKind.PLANNED)
        at("2026-10-21T07:01")
        assertEquals(kst("2026-10-21T07:21"), assertIs<ActionResult.Applied>(rig.core.localAction(tomorrow, ActionType.SNOOZE, 20)).snoozeUntil)
    }

    /**
     * A snooze with no length chosen on the screen (the notification's button): the set 5 minutes would end after the
     * occurrence closes at 08:00, so the longest step that still fits (3) — not refused while the ring goes on.
     */
    @Test fun aSnoozeWithNoChosenLengthFitsBeforeTheOccurrenceCloses() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today, TriggerKind.PLANNED)
        at("2026-10-20T07:01")
        assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE, 30))
        at("2026-10-20T07:31")
        fire(today, TriggerKind.SNOOZE)
        at("2026-10-20T07:32")
        assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE, 20))
        at("2026-10-20T07:52")
        fire(today, TriggerKind.SNOOZE)
        assertEquals(5, rig.ringing.started.last().snoozeMinutes, "at 07:52 the set 5 still fits")
        at("2026-10-20T07:56")
        assertEquals(kst("2026-10-20T07:59"), assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE)).snoozeUntil)
    }

    @Test fun directBootSnoozeAndTimeoutMergeIntoTheLedger() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        rig.env.unlocked = false
        at("2026-10-20T07:00")
        fire(today, TriggerKind.PLANNED)
        assertTrue(rig.ringing.started.single().snoozeAllowed, "snooze offered while ringing before unlock")
        at("2026-10-20T07:01")
        assertEquals(kst("2026-10-20T07:06"), assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE)).snoozeUntil)
        assertEquals(TriggerKind.SNOOZE to kst("2026-10-20T07:06"), rig.os.trigger(today).let { it.kind to it.at })
        at("2026-10-20T07:06")
        fire(today, TriggerKind.SNOOZE)
        val second = rig.ringing.started.last()
        assertEquals(2, rig.ringing.started.size)
        at("2026-10-20T07:16")
        rig.core.onRingDeadline(today, second.cycleId)
        rig.core.reconcileAll("PERIODIC")
        assertTrue(today !in rig.os.armed.keys)

        rig.env.unlocked = true
        rig.core.reconcileAll("USER_UNLOCKED")
        val merged = member(today)!!
        assertEquals(MemberStatus.MISSED, merged.status(rig.clock.now))
        assertEquals(listOf(ActionType.SNOOZE), merged.journal.map { it.type })
        assertEquals(JournalStatus.PENDING, merged.journal.single().status)
        assertEquals(2, merged.marks.count { it is Mark.Ring })
        assertEquals(1, rig.ledger.outboxCount(rig.session().ns, "PENDING"))
    }

    /**
     * 2026-12-02 오늘's 삭제 (a swipe, a selection) and its 실행 취소: the deletion takes the reservations away (the Direct Boot copy
     * first); undo makes the alarm again from what it was — a new one, armed at the same times and ringing the same way, while the
     * deleted one keeps its tombstone and its cancelled ring never comes back.
     */
    @Test fun aDeletedAlarmMadeAgainByUndoIsANewOneArmedAtTheSameTimes() {
        val alarm = assertNotNull(rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily, RingingMode.VIBRATE_ONLY, snoozeMinutes = 10)))
        val today = occ(alarm, "2026-10-20T07:00")
        val before = assertNotNull(rig.core.localAlarm(alarm))
        assertTrue(rig.core.deleteLocalAlarm(alarm))
        assertTrue(rig.os.armed.isEmpty(), "deleted: nothing armed")
        assertTrue(rig.de.snapshot.isCancelled(today), "the Direct Boot copy knows")
        assertTrue(rig.core.alarmSummaries()!!.isEmpty())
        val again = assertNotNull(rig.core.saveLocalAlarm(null, EngineCore.NewAlarm(before.definition.title, before.definition.schedule.rule, before.mode, before.snoozeMinutes)))
        assertNotEquals(alarm, again, "a new alarm: nothing comes back under a deleted ID")
        assertEquals(setOf(occ(again, "2026-10-20T07:00"), occ(again, "2026-10-21T07:00")), rig.os.armed.keys, "armed at the same times")
        val restored = assertNotNull(rig.core.localAlarm(again))
        assertEquals(RingingMode.VIBRATE_ONLY to 10, restored.mode to restored.snoozeMinutes, "rings the same way")
        assertTrue(rig.ledger.loadRecord(rig.session().ns, alarm)!!.definition!!.isDeleted, "the deleted one stays a tombstone")
        assertFalse(rig.core.setAlarmEnabled(alarm, true), "and cannot be switched back on")
        at("2026-10-20T07:00")
        fire(today)
        assertTrue(rig.ringing.started.none { it.occurrenceId == today }, "its cancelled ring does not ring")
    }

    @Test fun explicitCancelReachesDeBeforeTheLedgerSoACrashCannotResurrectIt() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        // Crash on the projection write right after the CE delete commit.
        rig.de.failSaveAt = rig.de.saves + 2
        runCatching { rig.core.deleteLocalAlarm(alarm) }
        assertTrue(rig.de.snapshot.isCancelled(today))
        assertEquals(2, rig.de.snapshot.entries.size, "stale entries are still in the DE file")
        rig.de.failSaveAt = null
        rig.os.reboot()
        rig.env.unlocked = false
        at("2026-10-20T07:00")
        rig.core.reconcileAll("LOCKED_BOOT_COMPLETED")
        assertTrue(today !in rig.os.armed.keys)
        fire(today, TriggerKind.PLANNED)
        assertTrue(rig.ringing.started.isEmpty())
    }

    @Test fun withoutExactPermissionTheFallbackIsInexactAndTheRingIsLimited() {
        rig.env.exact = false
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        assertEquals(ReservationApi.ALLOW_WHILE_IDLE, rig.os.armed.getValue(today).second)
        assertEquals("ALLOW_WHILE_IDLE", rig.ledger.reservation(rig.session().ns, today)!!.api)
        at("2026-10-20T07:03")
        fire(today, TriggerKind.PLANNED)
        assertEquals(listOf("LIMITED_NOTIFICATION"), rig.events("RING_STARTED").map { it["result"] })
        // Permission granted later: SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED re-registers as alarm clocks.
        rig.env.exact = true
        rig.core.reconcileAll("SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED")
        assertTrue(rig.os.armed.values.all { it.second == ReservationApi.ALARM_CLOCK })
    }

    @Test fun fixedZoneKeepsTheSameUtcWhenTheDeviceZoneChanges() {
        val alarm = create()
        val before = rig.os.armed.mapValues { it.value.first.at }
        val previous = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Los_Angeles"))
            rig.core.reconcileAll("TIMEZONE_CHANGED")
        } finally {
            java.util.TimeZone.setDefault(previous)
        }
        assertEquals(before, rig.os.armed.mapValues { it.value.first.at })
        assertEquals(kst("2026-10-20T07:00"), rig.os.at(occ(alarm, "2026-10-20T07:00")))
    }

    @Test fun editSupersedesUnstartedOccurrencesAndArmsTheNewVersion() {
        val alarm = create()
        at("2026-10-20T06:10")
        assertTrue(rig.core.editLocalAlarm(alarm, "Wake", daily.copy(localTime = LocalTime(7, 30))))
        val old = occ(alarm, "2026-10-20T07:00")
        assertTrue(old !in rig.os.armed.keys)
        assertTrue(rig.de.snapshot.isCancelled(old))
        assertEquals(setOf(occ(alarm, "2026-10-20T07:30", 2), occ(alarm, "2026-10-21T07:30", 2)), rig.os.armed.keys)
    }

    @Test fun twoAlarmsAtTheSameMinuteRingSeparately() {
        val a = create()
        val b = create(mode = RingingMode.VIBRATE_ONLY)
        at("2026-10-20T07:00")
        fire(occ(a, "2026-10-20T07:00"))
        fire(occ(b, "2026-10-20T07:00"))
        assertEquals(2, rig.ringing.active.size)
        rig.core.localAction(occ(a, "2026-10-20T07:00"), ActionType.DISMISS)
        assertEquals(setOf(occ(b, "2026-10-20T07:00")), rig.ringing.active.keys)
    }

    @Test fun groupAlarmRingsOnlyWhenOptedInAndRemoteEffectsPassTheLocalConsentGuard() {
        val s = rig.session()
        val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        val group = AlarmDefinition(alarm, AlarmScope.GROUP, null, "99999999-9999-4999-8999-999999999999", "Study", 1,
            ScheduleVersion(1, kst("2026-10-01T00:00"), daily))
        assertEquals(Outcome.APPLIED, rig.ledger.applyAlarmUpsert(s.ns, "e1", group))
        val participation = Participation(alarm, s.userId, false, 1, 3)
        rig.ledger.saveConsent(s.ns, LocalConsent(participation))
        rig.core.reconcileAll("SYNC")
        assertTrue(rig.os.armed.isEmpty(), "not opted in")
        val optedIn = participation.copy(optedIn = true, revision = 2, allowRemoteDismiss = true, dismissConsentEpoch = 4)
        rig.ledger.saveConsent(s.ns, LocalConsent(optedIn))
        rig.core.reconcileAll("SYNC")
        val today = occ(alarm, "2026-10-20T07:00")
        assertEquals(2, rig.os.armed.size)

        at("2026-10-20T07:00")
        fire(today, TriggerKind.PLANNED)
        fun effect(id: String, epoch: Long) = RemoteEffect(id, "origin-$id", today, s.userId, ActionType.DISMISS, epoch, 3, kst("2026-10-20T07:02"))
        // Stale consent epoch: rejected, still ringing.
        assertEquals(Outcome.REJECTED, rig.core.applyRemoteEffect("ev1", effect("f1", 3))!!.outcome)
        assertTrue(rig.ringing.active.containsKey(today))
        // Local revoke pending: rejected even with the right epoch (PRD 6.4 pending revoke 우선).
        rig.ledger.revokeConsentLocally(s.ns, alarm, s.userId, setOf(ActionType.DISMISS), "rv1", rig.clock.now)
        assertEquals("PENDING_REVOKE", rig.core.applyRemoteEffect("ev2", effect("f2", 4))!!.reason)
        assertTrue(rig.ringing.active.containsKey(today))
        // Current consent: applied, ringing stops, recorded as GROUP_APPLIED (not an own response, no outbox).
        // (The queued revoke is the only record of it; ending it as terminal leaves the confirmed consent deciding again.)
        rig.ledger.fail(rig.ledger.due(s.ns, rig.clock.now).single().id, 404, "TEST", rig.clock.now)
        assertEquals(Outcome.APPLIED, rig.core.applyRemoteEffect("ev3", effect("f3", 4))!!.outcome)
        assertTrue(!rig.ringing.active.containsKey(today))
        assertEquals(ResponseVisibility.Source.GROUP_APPLIED, member(today)!!.dismissSource)
        assertEquals(0, rig.ledger.outboxCount(s.ns, "PENDING"))
        // While CE is locked, group control is deferred.
        rig.env.unlocked = false
        assertNull(rig.core.applyRemoteEffect("ev4", effect("f4", 4)))
    }

    @Test fun receiveSwitchOffReleasesAndOnArmsTheSameOccurrences() {
        val alarm = create()
        val armed = rig.os.armed.keys.toSet()
        rig.core.setReceiving(alarm, false)
        assertTrue(rig.os.armed.isEmpty())
        assertTrue(rig.de.snapshot.entries.isEmpty())
        assertEquals(2, rig.de.snapshot.cancelled.size)
        rig.core.setReceiving(alarm, true)
        assertEquals(armed, rig.os.armed.keys)
        assertTrue(rig.de.snapshot.cancelled.isEmpty(), "re-opened occurrences are no longer cancel-marked in DE")
    }

    // ---------------- review (Gemini) items: written to fail first ----------------

    @Test fun reviewReceiveOffWhileSnoozedCancelsTheCurrentRingAndOnNeverResurrectsIt() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today)
        at("2026-10-20T07:01")
        assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE))
        val outbox = rig.ledger.outboxCount(rig.session().ns, "PENDING")
        rig.core.setReceiving(alarm, false)
        // PRD 6.4 끝 단락: a local opt-out also cancels the current (snoozed) ring, without a fake user dismissal.
        assertTrue(today !in rig.os.armed.keys, "snooze re-ring cancelled by the local receive switch")
        assertEquals(MemberStatus.SNOOZED, member(today)!!.status(rig.clock.now))
        assertEquals(1, member(today)!!.totalSnoozeCount)
        assertTrue(member(today)!!.journal.none { it.type == ActionType.DISMISS })
        rig.core.setReceiving(alarm, true)
        assertTrue(today !in rig.os.armed.keys, "re-enabling never resurrects a started occurrence")
        assertEquals(1, member(today)!!.totalSnoozeCount, "snooze count kept")
        at("2026-10-20T07:06")
        fire(today, TriggerKind.SNOOZE)
        rig.core.reconcileAll("PERIODIC")
        assertEquals(1, rig.ringing.started.size, "no re-ring after OFF→ON")
        assertEquals(setOf(occ(alarm, "2026-10-21T07:00"), occ(alarm, "2026-10-22T07:00")), rig.os.armed.keys)
        assertEquals(outbox, rig.ledger.outboxCount(rig.session().ns, "PENDING"), "toggling records no user action")
    }

    /** A2 오늘: the list shows each live alarm with its next ring here, snooze and OS refusal included; nothing is planned for it. */
    @Test fun summariesShowTheNextRingSnoozeAndFailedReservations() {
        val wake = create()
        val once = create(ScheduleRule(LocalTime(9, 30), WeekdaySet.NONE, "Asia/Seoul", LocalDate(2026, 10, 20)))
        val test = create()
        var list = assertNotNull(rig.core.alarmSummaries(hidden = setOf(test)))
        assertEquals(listOf(wake, once).sorted(), list.map { it.definition.id }.sorted(), "test rings are left out")
        assertEquals(kst("2026-10-20T07:00"), list.single { it.definition.id == wake }.next!!.at)
        assertEquals(kst("2026-10-20T09:30"), list.single { it.definition.id == once }.next!!.at)
        val today = occ(wake, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today)
        at("2026-10-20T07:01")
        assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE))
        list = rig.core.alarmSummaries()!!
        val snoozed = list.single { it.definition.id == wake }.next!!
        assertEquals(EngineCore.NextOccurrence(kst("2026-10-20T07:06"), snoozed = true, snoozeCount = 1, failed = false), snoozed)
        rig.core.deleteLocalAlarm(once)
        assertTrue(rig.core.alarmSummaries()!!.none { it.definition.id == once }, "deleted alarms leave the list")
        rig.os.refuse = true
        rig.core.reconcileAll("TEST")
        assertTrue(rig.core.alarmSummaries()!!.single { it.definition.id == wake }.next!!.failed, "the OS refused: 적용 실패")
    }

    /** FR-001 비활성화 from the 오늘 switch: off releases and closes the current snooze, on re-arms; a passed one-time alarm moves ahead. */
    @Test fun theSwitchTurnsAPersonalAlarmOffAndOnAndMovesAPassedOneTimeAlarm() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today)
        at("2026-10-20T07:01")
        assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE))
        val outbox = rig.ledger.outboxCount(rig.session().ns, "PENDING")
        assertTrue(rig.core.setAlarmEnabled(alarm, false))
        assertTrue(rig.os.armed.isEmpty(), "off: nothing armed, the snooze re-ring is closed too")
        assertNull(rig.core.alarmSummaries()!!.single().next)
        assertTrue(member(today)!!.journal.none { it.type == ActionType.DISMISS }, "no fake dismissal")
        assertEquals(outbox, rig.ledger.outboxCount(rig.session().ns, "PENDING"), "a local alarm's switch sends nothing")
        assertTrue(rig.core.setAlarmEnabled(alarm, true))
        val next = rig.core.alarmSummaries()!!.single()
        assertTrue(next.definition.schedule.rule.enabled)
        assertEquals(kst("2026-10-21T07:00"), next.next!!.at, "on: the next day, the closed snooze does not come back")
        at("2026-10-20T07:06")
        fire(today, TriggerKind.SNOOZE)
        assertEquals(1, rig.ringing.started.size)

        val once = create(ScheduleRule(LocalTime(6, 30), WeekdaySet.NONE, "Asia/Seoul", LocalDate(2026, 10, 20)))
        assertTrue(rig.core.setAlarmEnabled(once, false))
        at("2026-10-20T08:00")
        assertTrue(rig.core.setAlarmEnabled(once, true))
        val moved = rig.core.alarmSummaries()!!.single { it.definition.id == once }
        assertEquals(LocalDate(2026, 10, 21), moved.definition.schedule.rule.startDate, "06:30 has passed today: tomorrow")
        assertEquals(kst("2026-10-21T06:30"), moved.next!!.at)
    }

    /**
     * DI-05: a one-time alarm whose one ring is behind it — dismissed, rung out — shows off on 오늘 (nothing is armed for it), its
     * rule untouched (an account alarm's devices would all send that change); its switch moves it ahead. Ringing or snoozed it is on.
     */
    @Test fun aOneTimeAlarmWhoseRingIsBehindItShowsOffAndItsSwitchMovesIt() {
        val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.NONE, "Asia/Seoul", LocalDate(2026, 10, 20))
        val dismissed = create(rule)
        val timedOut = create(rule.copy(localTime = LocalTime(7, 30)))
        fun summary(id: String) = rig.core.alarmSummaries()!!.single { it.definition.id == id }
        assertFalse(summary(dismissed).spent, "still ahead")
        val ring = occ(dismissed, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(ring)
        at("2026-10-20T07:01")
        assertIs<ActionResult.Applied>(rig.core.localAction(ring, ActionType.SNOOZE))
        assertFalse(summary(dismissed).spent, "snoozed: on, the switch closes it")
        at("2026-10-20T07:06")
        fire(ring, TriggerKind.SNOOZE)
        at("2026-10-20T07:07")
        assertIs<ActionResult.Applied>(rig.core.localAction(ring, ActionType.DISMISS))
        val done = summary(dismissed)
        assertNull(done.next)
        assertTrue(done.spent)
        assertTrue(done.definition.schedule.rule.enabled, "the rule is not rewritten")
        assertFalse(done.toItem().enabled, "오늘 shows it off")
        assertTrue(rig.os.armed.keys.none { it == ring }, "and nothing is armed for it")

        at("2026-10-20T07:30")
        val second = occ(timedOut, "2026-10-20T07:30")
        fire(second)
        assertFalse(summary(timedOut).spent, "ringing: on")
        at("2026-10-20T07:40")
        rig.core.onRingDeadline(second, rig.ringing.started.last().cycleId)
        assertTrue(summary(timedOut).spent, "rung out by itself")

        assertTrue(rig.core.setAlarmEnabled(dismissed, true))
        val moved = summary(dismissed)
        assertFalse(moved.spent)
        assertTrue(moved.toItem().enabled)
        assertEquals(kst("2026-10-21T07:00"), moved.next!!.at, "07:00 has passed today: tomorrow")
        assertEquals(LocalDate(2026, 10, 21), moved.definition.schedule.rule.startDate)
    }

    /**
     * DI-05 review: missed (the device was off past the late window) it is spent too, and the editor knows (it opens off); a group
     * one-time alarm is never (its card switch is taking part); one from yesterday switched on moves to today while its time is ahead.
     */
    @Test fun aMissedOneTimeAlarmIsSpentAGroupOneNeverAndYesterdaysMovesToToday() {
        val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.NONE, "Asia/Seoul", LocalDate(2026, 10, 20))
        val missed = create(rule)
        val yesterday = create(rule.copy(startDate = LocalDate(2026, 10, 19)))
        fun summary(id: String) = rig.core.alarmSummaries()!!.single { it.definition.id == id }
        assertTrue(summary(yesterday).spent, "its day went by before it was made")
        assertTrue(rig.core.localAlarm(yesterday)!!.spent, "the editor opens it off")
        assertTrue(rig.core.setAlarmEnabled(yesterday, true))
        assertEquals(LocalDate(2026, 10, 20), summary(yesterday).definition.schedule.rule.startDate, "07:00 is still ahead today")
        assertEquals(kst("2026-10-20T07:00"), summary(yesterday).next!!.at)

        rig.os.reboot()
        at("2026-10-20T07:11")
        rig.core.reconcileAll("BOOT_COMPLETED")
        assertEquals(MemberStatus.MISSED, member(occ(missed, "2026-10-20T07:00"))!!.status(rig.clock.now))
        assertTrue(summary(missed).spent, "missed")
        assertTrue(rig.core.localAlarm(missed)!!.spent)

        val s = rig.session()
        val group = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        val definition = AlarmDefinition(group, AlarmScope.GROUP, null, "99999999-9999-4999-8999-999999999999", "Study", 1,
            ScheduleVersion(1, kst("2026-10-01T00:00"), rule.copy(localTime = LocalTime(6, 0))))
        assertEquals(Outcome.APPLIED, rig.ledger.applyAlarmUpsert(s.ns, "e1", definition))
        rig.ledger.saveConsent(s.ns, LocalConsent(Participation(group, s.userId, true, 1, 3)))
        rig.core.reconcileAll("SYNC")
        assertFalse(summary(group).spent, "a group alarm's switch is taking part: never shown off for this")
    }

    /** A3 editor: one save updates the definition (a new version only for a rule change), the ringing mode and the snooze. */
    @Test fun theEditorSavesTitleRuleModeAndSnoozeLocally() {
        val alarm = create()
        val s = rig.session()
        val later = daily.copy(localTime = LocalTime(7, 30))
        assertEquals(alarm, rig.core.saveLocalAlarm(alarm, EngineCore.NewAlarm("Gym", later, RingingMode.VIBRATE_ONLY, 10)))
        val saved = rig.core.localAlarm(alarm)!!
        assertEquals("Gym", saved.definition.title)
        assertEquals(later, saved.definition.schedule.rule)
        assertEquals(2, saved.definition.scheduleVersion)
        assertEquals(RingingMode.VIBRATE_ONLY, saved.mode)
        assertEquals(10, saved.snoozeMinutes)
        assertEquals(setOf(occ(alarm, "2026-10-20T07:30", 2), occ(alarm, "2026-10-21T07:30", 2)), rig.os.armed.keys)
        assertTrue(rig.de.snapshot.entries.all { it.mode == RingingMode.VIBRATE_ONLY && it.snoozeMinutes == 10 }, "the DE copy follows")
        assertEquals(0, rig.ledger.outboxCount(s.ns, "PENDING"), "local first: nothing waits for the server")
        // Only the title: same schedule version, same occurrences.
        assertEquals(alarm, rig.core.saveLocalAlarm(alarm, EngineCore.NewAlarm("Gym 2", later, RingingMode.VIBRATE_ONLY, 10)))
        assertEquals(2, rig.core.localAlarm(alarm)!!.definition.scheduleVersion)
        assertEquals(null, rig.core.saveLocalAlarm(alarm, EngineCore.NewAlarm("Gym", later, RingingMode.SOUND, 7)), "snooze is 5, 10 or 15")
        // 소리만 (2026-10-24): stored as its own mode, read back and copied to DE as is; the next ring asks for sound without vibration.
        assertEquals(alarm, rig.core.saveLocalAlarm(alarm, EngineCore.NewAlarm("Gym 2", later, RingingMode.SOUND_ONLY, 10)))
        assertEquals(RingingMode.SOUND_ONLY, rig.core.localAlarm(alarm)!!.mode)
        assertEquals(RingingModeSetting.SOUND_ONLY, rig.ledger.deviceSetting(s.ns, alarm)!!.mode)
        assertTrue(rig.de.snapshot.entries.all { it.mode == RingingMode.SOUND_ONLY }, "the DE copy follows")
        to(kst("2026-10-20T07:30") + 2.seconds)
        fire(occ(alarm, "2026-10-20T07:30", 2), TriggerKind.PLANNED)
        assertEquals(RingingMode.SOUND_ONLY, rig.ringing.started.single().mode)
        val made = assertNotNull(rig.core.saveLocalAlarm(null, EngineCore.NewAlarm("New", daily)))
        assertEquals("New", rig.core.localAlarm(made)!!.definition.title)
    }

    /** A2 review L5: the 오늘 switch is for personal alarms; a group alarm's is participation (A4), the engine refuses it. */
    @Test fun theSwitchRefusesAGroupAlarm() {
        val s = rig.session()
        val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        val group = AlarmDefinition(alarm, AlarmScope.GROUP, null, "99999999-9999-4999-8999-999999999999", "Study", 1, ScheduleVersion(1, kst("2026-10-01T00:00"), daily))
        assertEquals(Outcome.APPLIED, rig.ledger.applyAlarmUpsert(s.ns, "e1", group))
        rig.ledger.saveConsent(s.ns, LocalConsent(Participation(alarm, s.userId, true, 1, 3)))
        rig.core.reconcileAll("SYNC")
        val armed = rig.os.armed.keys.toSet()
        assertEquals(false, rig.core.setAlarmEnabled(alarm, false))
        assertEquals(null, rig.core.saveLocalAlarm(alarm, EngineCore.NewAlarm("Mine", daily)), "the editor's local save refuses it too")
        assertEquals(null, rig.core.localAlarm(alarm), "not a personal alarm to edit here")
        assertEquals(armed, rig.os.armed.keys, "nothing changed")
        assertTrue(rig.ledger.loadRecord(s.ns, alarm)!!.definition!!.schedule.rule.enabled)
    }

    /** A2 review M2: a test ring reports what the engine did — scheduled at, refused by the OS, or no ledger yet. */
    @Test fun aTestRingReportsWhetherItWasScheduled() {
        val once = ScheduleRule(LocalTime(6, 1), WeekdaySet.NONE, "Asia/Seoul", LocalDate(2026, 10, 20))
        val id = "11111111-1111-4111-8111-111111111111"
        assertEquals(EngineCore.TestRingResult.Scheduled(kst("2026-10-20T06:01")), rig.core.createTestAlarm(id, EngineCore.NewAlarm("Test", once)))
        assertTrue(rig.core.alarmSummaries()!!.any { it.definition.id == id }, "made with the ID it was marked with beforehand")
        rig.os.refuse = true
        val refused = "22222222-2222-4222-8222-222222222222"
        assertEquals(EngineCore.TestRingResult.Refused, rig.core.createTestAlarm(refused, EngineCore.NewAlarm("Test", once)))
        // A2 re-check L-a: a refused test is deleted at once, so fixing the permission later cannot make it ring late.
        assertTrue(rig.core.alarmSummaries()!!.none { it.definition.id == refused })
        rig.os.refuse = false
        rig.core.reconcileAll("EXACT_PERMISSION_CHANGED")
        assertTrue(rig.os.armed.keys.none { it.startsWith(refused) || OccurrenceId.of(refused, 1, kst("2026-10-20T06:01")) == it })
        rig.env.unlocked = false
        assertEquals(EngineCore.TestRingResult.Locked, rig.core.createTestAlarm("33333333-3333-4333-8333-333333333333", EngineCore.NewAlarm("Test", once)))
    }

    /** FR-002 들렸나요: how the test ring ended comes from the member state (dismissed, rang out, never rang). */
    @Test fun lastRingEndTellsDismissedTimedOutAndNeverRung() {
        val once = ScheduleRule(LocalTime(7, 0), WeekdaySet.NONE, "Asia/Seoul", LocalDate(2026, 10, 20))
        val dismissed = create(once)
        val timedOut = create(once.copy(localTime = LocalTime(7, 30)))
        val cancelled = create(once.copy(localTime = LocalTime(8, 0)))
        assertNull(rig.core.lastRingEnd(dismissed), "still to come")
        at("2026-10-20T07:00")
        fire(occ(dismissed, "2026-10-20T07:00"))
        assertNull(rig.core.lastRingEnd(dismissed), "ringing")
        at("2026-10-20T07:01")
        assertIs<ActionResult.Applied>(rig.core.localAction(occ(dismissed, "2026-10-20T07:00"), ActionType.DISMISS))
        assertEquals(EngineCore.RingEnd(EngineCore.RingEndKind.DISMISSED, kst("2026-10-20T07:01")), rig.core.lastRingEnd(dismissed))

        at("2026-10-20T07:30")
        val ring = occ(timedOut, "2026-10-20T07:30")
        fire(ring)
        at("2026-10-20T07:40")
        rig.core.onRingDeadline(ring, rig.ringing.started.last().cycleId)
        assertEquals(EngineCore.RingEndKind.TIMED_OUT, rig.core.lastRingEnd(timedOut)?.kind)

        rig.core.setAlarmEnabled(cancelled, false)
        assertEquals(EngineCore.RingEndKind.NOT_RUNG, rig.core.lastRingEnd(cancelled)?.kind, "switched off before it rang")
    }

    /** A8 이 기기 데이터 삭제 (signed out): every reservation cancelled, alarms and history gone, the next alarm starts afresh. */
    @Test fun deletingThisDevicesDataCancelsEverythingAndForgetsIt() {
        val alarm = create()
        at("2026-10-20T07:00")
        fire(occ(alarm, "2026-10-20T07:00"))
        at("2026-10-20T07:01")
        assertIs<ActionResult.Applied>(rig.core.localAction(occ(alarm, "2026-10-20T07:00"), ActionType.DISMISS))
        assertTrue(rig.os.armed.isNotEmpty(), "the next day is armed")
        assertTrue(rig.core.deleteLocalData())
        assertTrue(rig.os.armed.isEmpty(), "no reservation left")
        assertEquals(emptyList(), rig.core.alarmSummaries())
        assertEquals(emptyList(), rig.core.history(kst("2026-10-01T00:00")))
        assertNotNull(rig.core.createLocalAlarm(EngineCore.NewAlarm("New", daily)), "a new local alarm works again")
    }

    /** A7 기록: recent occurrences' member state with the alarm's name; a deleted alarm keeps its past, older ones are not read. */
    @Test fun historyReadsRecentOccurrencesWithTheirAlarmsName() {
        val once = ScheduleRule(LocalTime(7, 0), WeekdaySet.NONE, "Asia/Seoul", LocalDate(2026, 10, 20))
        val alarm = create(once)
        at("2026-10-20T07:00")
        fire(occ(alarm, "2026-10-20T07:00"))
        at("2026-10-20T07:01")
        assertIs<ActionResult.Applied>(rig.core.localAction(occ(alarm, "2026-10-20T07:00"), ActionType.DISMISS))
        assertTrue(rig.core.deleteLocalAlarm(alarm))
        val records = assertNotNull(rig.core.history(kst("2026-10-19T00:00")))
        assertEquals(listOf(alarm to "Wake"), records.map { it.alarmId to it.title })
        assertEquals(listOf(ActionType.DISMISS), records.single().member.journal.map { it.type })
        assertTrue(assertNotNull(rig.core.history(kst("2026-10-21T00:00"))).isEmpty(), "planned before the window: not read")
    }

    /** A5 review: ended with 이 기기만 해제, the end is when that was pressed — not when someone asks later. */
    @Test fun lastRingEndOfALocalDismissIsWhenItWasPressed() {
        val once = ScheduleRule(LocalTime(7, 0), WeekdaySet.NONE, "Asia/Seoul", LocalDate(2026, 10, 20))
        val alarm = create(once)
        at("2026-10-20T07:00")
        fire(occ(alarm, "2026-10-20T07:00"))
        at("2026-10-20T07:02")
        assertEquals(ActionResult.Applied(ActionType.DISMISS, null), rig.core.dismissHere(occ(alarm, "2026-10-20T07:00")))
        at("2026-10-20T07:20")
        assertEquals(EngineCore.RingEnd(EngineCore.RingEndKind.DISMISSED, kst("2026-10-20T07:02")), rig.core.lastRingEnd(alarm))
    }

    @Test fun reviewReceiveOffKeepsAnOccurrenceThatHasMemberStateAsATombstone() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        val state = OwnState(OwnKind.NONE, revision = 1)
        assertEquals(Outcome.APPLIED, rig.core.applyServerEvent(today, MemberEvent.ServerState("s1", null, state, rig.clock.now))!!.outcome)
        rig.core.setReceiving(alarm, false)
        assertNotNull(rig.ledger.occurrence(rig.session().ns, today), "a row with member state is never deleted")
        assertEquals("CANCELLED", rig.ledger.occurrence(rig.session().ns, today)!!.desired_state)
        rig.core.setReceiving(alarm, true)
        assertTrue(today !in rig.os.armed.keys)
        assertEquals(occ(alarm, "2026-10-21T07:00"), rig.os.armed.keys.single())
    }

    @Test fun reviewDirectBootJournalForAnOccurrenceNotYetInTheLedgerIsKeptAndMergedLater() {
        val alarm = create()
        val later = occ(alarm, "2026-10-22T07:00")
        assertNull(rig.ledger.occurrence(rig.session().ns, later))
        val action = MemberEvent.LocalAction("00000000-0000-4000-8000-999999999999", ActionType.DISMISS,
            ActionScope.SELF_DEVICES, kst("2026-10-20T06:00"))
        rig.de.snapshot = rig.de.snapshot.copy(journal = listOf(DeEvent.of(later, action)))
        rig.core.reconcileAll("USER_UNLOCKED")
        assertEquals(listOf("action:${action.actionId}"), rig.de.snapshot.journal.map { it.key }, "unmerged entry kept for a retry")
        at("2026-10-21T06:00")
        rig.core.reconcileAll("PERIODIC")
        assertTrue(rig.de.snapshot.journal.isEmpty(), "merged once the occurrence exists in the ledger")
        assertEquals(MemberStatus.DISMISSED, member(later)!!.status(rig.clock.now))
        assertTrue(later !in rig.os.armed.keys)
        assertEquals(1, rig.ledger.outboxCount(rig.session().ns, "PENDING"))
        // Retention: an entry that can never merge is dropped (and logged) after expiry + the 30-day offline window.
        val stale = MemberEvent.LocalAction("00000000-0000-4000-8000-888888888888", ActionType.DISMISS,
            ActionScope.SELF_DEVICES, kst("2026-09-01T07:00"))
        rig.de.snapshot = rig.de.snapshot.copy(journal = listOf(DeEvent.of("11111111-1111-4111-8111-111111111111", stale)))
        rig.core.reconcileAll("PERIODIC")
        assertTrue(rig.de.snapshot.journal.isEmpty())
        assertEquals(listOf("action:${stale.actionId}"), rig.events("DE_JOURNAL_EXPIRED").map { it["key"] })
    }

    @Test fun reviewSnoozeCountsDownMonotonicallyWhenTheClockMovesBack() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today)
        at("2026-10-20T07:01")
        assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE))
        rig.advance(60.seconds)
        rig.setWall(kst("2026-10-20T06:32"))
        rig.core.reconcileAll("TIME_SET")
        assertEquals(kst("2026-10-20T06:36"), rig.os.at(today), "re-armed at now + remaining monotonic countdown (4 min)")
        at("2026-10-20T06:36")
        fire(today, TriggerKind.SNOOZE)
        assertEquals(2, rig.ringing.started.size, "rings 5 real minutes after the snooze")
    }

    @Test fun reviewSnoozeCountsDownMonotonicallyWhenTheClockJumpsForward() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today)
        at("2026-10-20T07:01")
        assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE))
        rig.advance(60.seconds)
        rig.setWall(kst("2026-10-20T07:20"))
        rig.core.reconcileAll("TIME_SET")
        assertEquals(MemberStatus.SNOOZED, member(today)!!.status(rig.clock.now), "not missed: only 1 real minute passed")
        assertEquals(kst("2026-10-20T07:24"), rig.os.at(today))
        at("2026-10-20T07:24")
        fire(today, TriggerKind.SNOOZE)
        assertEquals(2, rig.ringing.started.size)
    }

    @Test fun reviewAfterARebootTheSnoozeFallsBackToUtc() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today)
        at("2026-10-20T07:01")
        assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE))
        rig.reboot()
        rig.setWall(kst("2026-10-20T07:03"))
        rig.core.reconcileAll("BOOT_COMPLETED")
        assertEquals(kst("2026-10-20T07:06"), rig.os.at(today), "UTC snoozeUntil after reboot")
    }

    @Test fun reviewDirectBootSnoozeAlsoCountsDownMonotonically() {
        val alarm = create()
        val today = occ(alarm, "2026-10-20T07:00")
        rig.env.unlocked = false
        at("2026-10-20T07:00")
        fire(today)
        at("2026-10-20T07:01")
        assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.SNOOZE))
        rig.advance(60.seconds)
        rig.setWall(kst("2026-10-20T06:32"))
        rig.core.reconcileAll("TIME_SET")
        assertEquals(kst("2026-10-20T06:36"), rig.os.at(today))
    }


    // ---------------- A4: my part in a group alarm ----------------

    private val groupAlarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"

    /** A group alarm this member joined at revision 2, remote dismiss allowed; armed for today and tomorrow. */
    private fun joinedGroup(allowDismiss: Boolean = true): Participation {
        val s = rig.session()
        val group = AlarmDefinition(groupAlarm, AlarmScope.GROUP, null, "99999999-9999-4999-8999-999999999999", "Study", 1, ScheduleVersion(1, kst("2026-10-01T00:00"), daily))
        assertEquals(Outcome.APPLIED, rig.ledger.applyAlarmUpsert(s.ns, "e1", group))
        val joined = Participation(groupAlarm, s.userId, true, 2, 3, allowRemoteDismiss = allowDismiss, dismissConsentEpoch = if (allowDismiss) 1 else 0)
        rig.ledger.saveConsent(s.ns, LocalConsent(joined))
        rig.core.reconcileAll("SYNC")
        assertEquals(2, rig.os.armed.size)
        return joined
    }

    private fun consent() = rig.ledger.loadConsent(rig.session().ns, groupAlarm, rig.session().userId)!!

    private fun sentScope(occurrenceId: String, at: Instant): ActionScope? = rig.ledger.due(rig.session().ns, at).singleOrNull { it.kind == "ACTION" && it.aggregate_id == occurrenceId }
        ?.let { ProtocolJson.strict.decodeFromString(OccurrenceActionRequest.serializer(), it.payload).requestedScope }

    /**
     * PRD 4·6.4 개정 10: a group dismiss from the ringing screen stops here and is recorded at once, only its send held; 나만
     * narrows the same action to SELF before it is due, and once due it goes as set and can no longer be taken back.
     */
    @Test fun aGroupActionFromTheScreenIsHeldAndJustMeNarrowsItBeforeItIsSent() {
        val s = rig.session()
        rig.ledger.saveConsent(s.ns, LocalConsent(joinedGroup().copy(dismissScope = ActionScope.CONSENTED_GROUP)))
        val today = occ(groupAlarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today, TriggerKind.PLANNED)
        at("2026-10-20T07:01")
        val tapped = rig.clock.now
        assertEquals(tapped + EngineCore.GROUP_HOLD, assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.DISMISS, holdGroup = true)).heldUntil)
        assertFalse(rig.ringing.active.containsKey(today), "quiet here at once")
        assertEquals(MemberStatus.DISMISSED, member(today)!!.status(rig.clock.now))
        assertNull(sentScope(today, rig.clock.now), "the send waits")
        to(tapped + 5.seconds)
        assertTrue(rig.core.narrowHeld(today))
        assertEquals(ActionScope.SELF_DEVICES, sentScope(today, tapped + EngineCore.GROUP_HOLD), "the same action, now to my devices only")
        assertEquals(ActionScope.SELF_DEVICES, member(today)!!.journal.single().scope)

        // Tomorrow nothing is pressed: due after the hold as set, and no longer narrowed.
        val tomorrow = occ(groupAlarm, "2026-10-21T07:00")
        at("2026-10-21T07:00")
        fire(tomorrow, TriggerKind.PLANNED)
        at("2026-10-21T07:01")
        val held = assertIs<ActionResult.Applied>(rig.core.localAction(tomorrow, ActionType.DISMISS, holdGroup = true)).heldUntil!!
        to(held)
        assertFalse(rig.core.narrowHeld(tomorrow), "due: the sender's now")
        assertEquals(ActionScope.CONSENTED_GROUP, sentScope(tomorrow, rig.clock.now))
    }

    /**
     * 개정 10 보류 정확도: the screen knows from the server that no one else would get it (GroupReach) — the same tap goes to my
     * devices only and at once, with nothing held; a ring of this device's own namespace is never reported (PRD 7.3).
     */
    @Test fun aGroupActionThatWouldReachNoOneGoesToMyDevicesAtOnce() {
        val s = rig.session()
        rig.ledger.saveConsent(s.ns, LocalConsent(joinedGroup().copy(dismissScope = ActionScope.CONSENTED_GROUP)))
        val today = occ(groupAlarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today, TriggerKind.PLANNED)
        at("2026-10-20T07:01")
        assertNull(rig.core.executionTarget(today), "not an account's: nothing to report")
        assertNull(assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.DISMISS, holdGroup = true, selfOnly = true)).heldUntil)
        assertFalse(rig.ringing.active.containsKey(today))
        assertEquals(ActionScope.SELF_DEVICES, sentScope(today, rig.clock.now), "due now, to my devices")
        assertEquals(ActionScope.SELF_DEVICES, member(today)!!.journal.single().scope)
        assertFalse(rig.core.narrowHeld(today), "nothing held to take back")
    }

    /** Not held: a notification button (no screen to take it back on), and anything that does not go to the group. */
    @Test fun onlyAGroupActionFromTheScreenIsHeld() {
        val s = rig.session()
        rig.ledger.saveConsent(s.ns, LocalConsent(joinedGroup().copy(dismissScope = ActionScope.CONSENTED_GROUP)))
        val today = occ(groupAlarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today, TriggerKind.PLANNED)
        at("2026-10-20T07:01")
        assertNull(assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.DISMISS)).heldUntil, "a notification button")
        assertEquals(ActionScope.CONSENTED_GROUP, sentScope(today, rig.clock.now), "sent as set at once")
        val alarm = create()
        val mine = occ(alarm, "2026-10-21T07:00")
        at("2026-10-21T07:00")
        fire(mine, TriggerKind.PLANNED)
        assertNull(assertIs<ActionResult.Applied>(rig.core.localAction(mine, ActionType.DISMISS, holdGroup = true)).heldUntil, "a personal alarm")
        assertFalse(rig.core.narrowHeld(mine))
    }

    private fun summary() = rig.core.alarmSummaries()!!.single { it.definition.id == groupAlarm }

    /** FR-008: leaving takes effect here at once, offline too — the ring stops, nothing stays armed, both consents go. */
    @Test fun optingOutStopsItHereAtOnceAndRevokesTheConsents() {
        val joined = joinedGroup()
        val today = occ(groupAlarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today)
        assertTrue(rig.ringing.active.containsKey(today))

        assertEquals(setOf(ActionType.DISMISS), rig.core.optOut(groupAlarm), "only what was on is revoked")
        assertTrue(rig.ringing.active.isEmpty(), "the current ring is closed")
        assertTrue(rig.os.armed.isEmpty() && rig.de.snapshot.entries.isEmpty())
        assertEquals(setOf(ActionType.DISMISS), consent().pendingRevoke, "blocked here, the revoke queued")
        assertEquals(listOf("CONSENT_REVOKE"), rig.ledger.due(rig.session().ns, rig.clock.now()).map { it.kind }, "the leave waits for its revoke")
        assertTrue(rig.ledger.optOutPending(rig.session().ns, groupAlarm), "queued with it, in the ledger (v9)")
        assertEquals(2, rig.ledger.outboxCount(rig.session().ns, "PENDING"))
        assertEquals(false, summary().optedIn)
        assertTrue(joined.optedIn && consent().confirmed.optedIn, "the confirmed value stays the server's")

        // Neither a reconcile nor the server value our own revoke made brings it back (the leave moves past it); a value changed
        // elsewhere would (D6, aLeaveTheServerOvertookGivesWayAndTheAlarmRingsHereAgain).
        rig.core.reconcileAll("SYNC")
        rig.ledger.applyServerConsent(rig.session().ns, app.larmu.shared.domain.ConsentPolicy.revoke(joined, setOf(ActionType.DISMISS)))
        rig.core.reconcileAll("SYNC")
        assertTrue(rig.os.armed.isEmpty())
        assertTrue(rig.ledger.optOutPending(rig.session().ns, groupAlarm), "still waiting to go, on the revision the revoke made")
        assertNull(rig.core.optOut(groupAlarm), "already left")
        assertNull(rig.core.revokeConsent(create(), setOf(ActionType.DISMISS)), "personal alarms have no remote consent")
    }

    /**
     * A4 review M1 / I3 start condition M2: an opt-out an older version kept in app preferences — its process may have died
     * between that mark and the ledger — is moved into the ledger on the next reconcile: finished, queued, the old mark gone.
     */
    @Test fun aMarkAnOlderVersionLeftIsMovedIntoTheLedger() {
        joinedGroup()
        val today = occ(groupAlarm, "2026-10-20T07:00")
        at("2026-10-20T07:00")
        fire(today)
        rig.optOuts.add(rig.session().ns, groupAlarm) // the old mark is on disk, then the process dies (or the app is updated)
        rig.restart()
        rig.core.reconcileAll("PROCESS_START")
        assertEquals(setOf(ActionType.DISMISS), consent().pendingRevoke, "the consent revoke the opt-out promised")
        assertTrue(rig.ledger.optOutPending(rig.session().ns, groupAlarm))
        assertFalse(rig.optOuts.contains(rig.session().ns, groupAlarm), "the old mark is gone")
        assertTrue(rig.ringing.active.isEmpty() && rig.os.armed.isEmpty(), "the ring it interrupted is closed, nothing armed")
        assertEquals(1, rig.events("OPT_OUT_ADOPTED").size)
        rig.core.reconcileAll("FOREGROUND")
        assertEquals(1, rig.events("OPT_OUT_ADOPTED").size, "moved once")
        assertEquals(2, rig.ledger.outboxCount(rig.session().ns, "PENDING"))
        assertTrue(rig.core.cancelOptOut(groupAlarm))
        assertEquals(false, consent().allows(ActionType.DISMISS), "re-joining does not bring the consent back")
    }

    /** The same on reading the group alarm (the editor, the card switch), before showing it. */
    @Test fun readingAGroupAlarmMovesAnOldMarkFirst() {
        joinedGroup()
        rig.optOuts.add(rig.session().ns, groupAlarm)
        rig.restart()
        val read = rig.core.groupAlarm(groupAlarm)!!
        assertFalse(read.optedIn)
        assertTrue(read.optedOutHere)
        assertEquals(setOf(ActionType.DISMISS), read.consent.pendingRevoke)
    }

    /** D6: the server value changed elsewhere before the leave went out (here: another interval) — it stands, and rings here again. */
    @Test fun aLeaveTheServerOvertookGivesWayAndTheAlarmRingsHereAgain() {
        val joined = joinedGroup()
        val armed = rig.os.armed.keys.toSet()
        rig.core.optOut(groupAlarm)
        assertTrue(rig.os.armed.isEmpty())
        rig.ledger.applyServerConsent(rig.session().ns, joined.copy(revision = 3, snoozeMinutes = 10))
        rig.core.reconcileAll("SYNC")
        assertFalse(rig.ledger.optOutPending(rig.session().ns, groupAlarm))
        assertEquals(true, summary().optedIn)
        assertEquals(armed, rig.os.armed.keys, "the same occurrences again")
        assertEquals(false, consent().allows(ActionType.DISMISS), "the consents it revoked stay revoked (fail-safe)")
    }

    /** A4 review L1: after a restart and after a reboot before the first unlock, a left alarm is not armed again. */
    @Test fun aLeftAlarmStaysUnarmedAfterARestartAndInDirectBoot() {
        joinedGroup()
        val mine = create()
        rig.core.optOut(groupAlarm)
        rig.restart()
        rig.core.reconcileAll("PROCESS_START")
        assertTrue(rig.os.armed.values.all { it.first.alarmId == mine }, "only the personal alarm")
        rig.reboot()
        rig.env.unlocked = false
        rig.restart()
        rig.core.reconcileAll("LOCKED_BOOT_COMPLETED")
        assertTrue(rig.os.armed.isNotEmpty() && rig.os.armed.values.all { it.first.alarmId == mine }, "the DE copy has no occurrence of the left alarm")
    }

    /** Re-joining before the opt-out went out: it rings here again; the revoked consents do not come back. */
    @Test fun joiningBeforeTheOptOutWasSentRingsAgainWithoutTheConsents() {
        joinedGroup()
        val armed = rig.os.armed.keys.toSet()
        rig.core.optOut(groupAlarm)
        assertTrue(rig.core.cancelOptOut(groupAlarm))
        assertEquals(armed, rig.os.armed.keys, "the same occurrences again")
        assertEquals(true, summary().optedIn)
        assertEquals(false, consent().allows(ActionType.DISMISS), "re-joining never revives a consent")
        assertEquals(false, rig.core.cancelOptOut(groupAlarm), "nothing left to cancel: joining is the server's write")
        val s = rig.session()
        rig.ledger.applyServerConsent(s.ns, consent().confirmed.copy(optedIn = false, revision = 5, allowRemoteDismiss = false, dismissConsentEpoch = 2))
        assertNull(rig.core.optOut(groupAlarm), "not joined")
        assertEquals(false, rig.core.cancelOptOut(groupAlarm))
    }

    /** A4 review L4: the logout warning counts an unsent opt-out too — a write the server has not had, kept for this account. */
    @Test fun theLogoutWarningCountsAnUnsentOptOut() {
        joinedGroup()
        assertEquals(0L, rig.core.logoutWarning()!!.revocations)
        rig.core.optOut(groupAlarm)
        assertEquals(2L, rig.core.logoutWarning()!!.revocations, "the consent revoke and the opt-out itself")
        assertTrue(rig.core.cancelOptOut(groupAlarm))
        assertEquals(1L, rig.core.logoutWarning()!!.revocations, "cancelled before it went out: only the revoke is left")
    }

    /** A new consent waits as provisional (never lets a command in); a refused one shows 재동의 미반영 until the next save. */
    @Test fun aGrantIsProvisionalUntilTheServerTakesIt() {
        joinedGroup(allowDismiss = false)
        assertTrue(rig.core.saveGroupSettings(groupAlarm, RingingMode.VIBRATE_ONLY, setOf(ActionType.SNOOZE)))
        assertEquals(setOf(ActionType.SNOOZE), consent().pendingGrant?.types)
        assertEquals(false, consent().allows(ActionType.SNOOZE), "provisional: not trusted for incoming commands")
        assertTrue(summary().consentProvisional)
        assertEquals(RingingMode.VIBRATE_ONLY, rig.core.groupAlarm(groupAlarm)!!.mode, "how it rings here applies at once")

        // The CAS refused it (I3): the server value is adopted and the badge stays until an explicit save.
        val s = rig.session()
        rig.ledger.rejectConsentGrant(s.ns, consent().confirmed.copy(revision = 4, snoozeConsentEpoch = 1))
        assertTrue(summary().consentRejected && !summary().consentProvisional)
        assertTrue(rig.core.saveGroupSettings(groupAlarm, RingingMode.VIBRATE_ONLY, emptySet()))
        assertEquals(false, summary().consentRejected)
    }

    /** Turning a provisional consent off revokes it (the grant may be in flight); one that was never on changes nothing. */
    @Test fun revokingAProvisionalGrantQueuesTheRevoke() {
        joinedGroup(allowDismiss = false)
        rig.core.saveGroupSettings(groupAlarm, RingingMode.SOUND, setOf(ActionType.SNOOZE))
        assertEquals(emptySet(), rig.core.revokeConsent(groupAlarm, setOf(ActionType.DISMISS)), "never on")
        assertEquals(0, rig.ledger.outboxCount(rig.session().ns, "PENDING"))
        assertEquals(setOf(ActionType.SNOOZE), rig.core.revokeConsent(groupAlarm, setOf(ActionType.SNOOZE)))
        assertNull(consent().pendingGrant)
        assertEquals(1, rig.ledger.outboxCount(rig.session().ns, "PENDING"))
        rig.core.optOut(groupAlarm)
        assertTrue(rig.core.saveGroupSettings(groupAlarm, RingingMode.SOUND, setOf(ActionType.DISMISS)))
        assertNull(consent().pendingGrant, "no grants once left")
    }
}
