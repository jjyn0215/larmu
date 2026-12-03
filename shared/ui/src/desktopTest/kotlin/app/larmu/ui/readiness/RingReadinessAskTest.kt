package app.larmu.ui.readiness

import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import app.larmu.ui.readiness.RingReadinessAsk.Step
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * P0 2026-12-02 (S24+: signed in on a fresh install, an alarm from another device rang with no screen because notifications
 * were never asked): when the app asks by itself — Android's prompt once an alarm rings here or right after sign-in, the
 * readiness sheet when the account brings an alarm while a required check is off.
 */
class RingReadinessAskTest {
    private val ok = ReadinessIssue.entries.associateWith { ReadinessState.OK }
    private fun with(vararg states: Pair<ReadinessIssue, ReadinessState>) = ok + states
    private val ask = with(ReadinessIssue.NOTIFICATIONS to ReadinessState.ASK)
    private val off = with(ReadinessIssue.NOTIFICATIONS to ReadinessState.OFF)

    private fun step(
        readiness: Map<ReadinessIssue, ReadinessState>,
        ringsHere: Boolean = false,
        signedIn: Boolean = false,
        pending: Boolean = false,
        idle: Boolean = true,
        atRoot: Boolean = idle,
        prompted: Boolean = false,
        sheetShown: Boolean = false,
    ) = RingReadinessAsk.step(readiness, ringsHere, signedIn, pending, idle, atRoot, prompted, sheetShown)

    private val at = Instant.parse("2026-12-02T07:00:00Z")
    private fun item(id: String, next: NextRing? = NextRing(at)) = AlarmItem(id, id, LocalTime(7, 0), WeekdaySet.EVERY_DAY, "UTC", next != null, next = next)

    @Test fun neverAskedIsPromptedOnceAnAlarmRingsHereOrRightAfterSignIn() {
        assertEquals(Step.PROMPT, step(ask, ringsHere = true))
        assertEquals(Step.PROMPT, step(ask, signedIn = true), "signed in: the account's alarms come here (the S24+ case)")
        assertEquals(Step.PROMPT, step(ask, ringsHere = true, atRoot = false), "any screen, as long as nothing is open over it")
        assertEquals(Step.NONE, step(ask, signedIn = true, idle = false), "not over a sheet or dialog (the move-alarms sheet after sign-in)")
        assertEquals(Step.NONE, step(ask), "no alarm here and not signed in: PRD 5.2 asks in an alarm's context")
        assertEquals(Step.NONE, step(ask, ringsHere = true, prompted = true), "once per session; a denial reads as off on resume")
    }

    @Test fun anArrivalOpensTheSheetOnceAtARootWithNothingOpen() {
        assertEquals(Step.SHEET, step(off, ringsHere = true, pending = true))
        assertEquals(Step.NONE, step(off, ringsHere = true), "nothing new: the strip and the hero say it")
        assertEquals(Step.NONE, step(off, ringsHere = true, pending = true, atRoot = false), "on another screen it waits")
        assertEquals(Step.NONE, step(off, ringsHere = true, pending = true, idle = false), "not over another sheet or dialog")
        assertEquals(Step.NONE, step(off, ringsHere = true, pending = true, sheetShown = true), "once per session")
        assertEquals(Step.NONE, step(off, signedIn = true), "the prompt cannot show any more: no settings jump by itself")
        assertEquals(Step.SHEET, step(with(ReadinessIssue.FULL_SCREEN_INTENT to ReadinessState.OFF), ringsHere = true, pending = true),
            "full-screen alerts follow the same way")
    }

    /** Review 2026-12-02 1(a): prompted at sign-in and denied — the sync's alarms do not bring the sheet right after it. */
    @Test fun aSessionThatShowedThePromptDoesNotOpenTheSheetToo() {
        assertEquals(Step.NONE, step(off, ringsHere = true, pending = true, prompted = true))
    }

    /** Review 2026-12-02 1(b): an alarm that came while all was fine is not kept as an arrival for a later change. */
    @Test fun anArrivalCountsOnlyWhileARequiredCheckIsOff() {
        val before = setOf("a")
        val now = listOf(item("a"), item("b"))
        assertTrue(RingReadinessAsk.arrived(before, now, off, saving = false))
        assertFalse(RingReadinessAsk.arrived(before, now, ok, saving = false), "all fine when it came")
        assertFalse(RingReadinessAsk.arrived(before, now, emptyMap(), saving = false), "readiness not read yet")
        assertEquals(Step.NONE, step(off, ringsHere = true, pending = false), "turned off later: nothing pending")
        assertTrue(RingReadinessAsk.arrived(before, now, ask, saving = false), "never asked is not fine either (the prompt takes it)")
    }

    /** Review 2026-12-02 1(c): an arrival on another screen is kept (pending) until a tab root, a save made here is not one. */
    @Test fun whatIsAnArrival() {
        val before = setOf("a")
        assertFalse(RingReadinessAsk.arrived(null, listOf(item("a")), off, saving = false), "the first read is where it starts")
        assertFalse(RingReadinessAsk.arrived(before, listOf(item("a"), item("b")), off, saving = true), "saved here: its result offers the sheet")
        assertFalse(RingReadinessAsk.arrived(before, listOf(item("a"), item("b", next = null)), off, saving = false), "it does not ring here")
        assertFalse(RingReadinessAsk.arrived(before, listOf(item("a", next = null)), off, saving = false), "switched off or on: not new")
        assertFalse(RingReadinessAsk.arrived(before, listOf(item("a"), item("b", next = NextRing(at, failed = true))), off, saving = false), "refused by the OS")
        assertTrue(RingReadinessAsk.arrived(before, listOf(item("a"), item("b")), off, saving = false), "settings, an invite or a group on top: kept")
    }

    @Test fun nothingWhileReadyUnreadOrOnlyRecommended() {
        assertEquals(Step.NONE, step(ok, ringsHere = true, signedIn = true, pending = true))
        assertEquals(Step.NONE, step(emptyMap(), ringsHere = true, signedIn = true, pending = true), "not read yet (or no such check)")
        assertEquals(Step.NONE, step(with(ReadinessIssue.BATTERY_OPTIMIZATION to ReadinessState.CHECK, ReadinessIssue.EXACT_ALARM to ReadinessState.OFF),
            ringsHere = true, pending = true), "not a check the ringing screen needs")
    }

    /**
     * DI-04 (S24+ 2026-12-02, the readiness sheet open over 오늘 after a ring timed out): a ring ending changes no alarm id —
     * the one-time alarm only loses its next ring — so it is never an arrival, and with notifications and full-screen alerts
     * fine (that device: battery optimization to check only) nothing opens by itself. The sheet opens from the shield, the
     * 오늘 strip (`ready.stripIssue`, shown then) or 계정·설정 — all taps.
     */
    @Test fun aRingThatTimesOutOpensNothingByItself() {
        val battery = with(ReadinessIssue.BATTERY_OPTIMIZATION to ReadinessState.CHECK)
        val before = setOf("a", "b")
        assertFalse(RingReadinessAsk.arrived(before, listOf(item("a", next = null), item("b")), battery, saving = false))
        assertFalse(RingReadinessAsk.arrived(before, listOf(item("a", next = null), item("b")), off, saving = false), "even with a check off")
        assertEquals(Step.NONE, step(battery, ringsHere = true, pending = false))
    }

    @Test fun ringingHereIsScheduledAndNotRefused() {
        assertEquals(setOf("a"), RingReadinessAsk.ringingHere(listOf(item("a"), item("off", null), item("refused", NextRing(at, failed = true)))))
        assertEquals(null, RingReadinessAsk.ringingHere(null))
    }
}
