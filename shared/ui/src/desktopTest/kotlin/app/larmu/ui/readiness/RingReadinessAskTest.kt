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

/**
 * P0 2026-12-02 (S24+: signed in on a fresh install, an alarm from another device rang with no screen because notifications
 * were never asked): when the app asks by itself — Android's prompt once an alarm rings here or right after sign-in, the
 * readiness sheet when the account brings an alarm while a required check is off.
 */
class RingReadinessAskTest {
    private val ok = ReadinessIssue.entries.associateWith { ReadinessState.OK }
    private fun with(vararg states: Pair<ReadinessIssue, ReadinessState>) = ok + states

    private fun step(
        readiness: Map<ReadinessIssue, ReadinessState>,
        ringsHere: Boolean = false,
        signedIn: Boolean = false,
        arrived: Boolean = false,
        atRoot: Boolean = true,
        prompted: Boolean = false,
        sheetShown: Boolean = false,
    ) = RingReadinessAsk.step(readiness, ringsHere, signedIn, arrived, atRoot, prompted, sheetShown)

    @Test fun neverAskedIsPromptedOnceAnAlarmRingsHereOrRightAfterSignIn() {
        val ask = with(ReadinessIssue.NOTIFICATIONS to ReadinessState.ASK)
        assertEquals(Step.PROMPT, step(ask, ringsHere = true))
        assertEquals(Step.PROMPT, step(ask, signedIn = true), "signed in: the account's alarms come here (the S24+ case)")
        assertEquals(Step.PROMPT, step(ask, ringsHere = true, atRoot = false), "the system prompt does not wait for a tab root")
        assertEquals(Step.NONE, step(ask), "no alarm here and not signed in: PRD 5.2 asks in an alarm's context")
        assertEquals(Step.NONE, step(ask, ringsHere = true, prompted = true), "once per session; a denial reads as off on resume")
    }

    @Test fun offOpensTheSheetForAnArrivalOnlyOnceAndOnlyAtARoot() {
        val off = with(ReadinessIssue.NOTIFICATIONS to ReadinessState.OFF)
        assertEquals(Step.SHEET, step(off, ringsHere = true, arrived = true))
        assertEquals(Step.NONE, step(off, ringsHere = true), "nothing new: the strip and the hero say it")
        assertEquals(Step.NONE, step(off, ringsHere = true, arrived = true, atRoot = false), "not over the editor or another sheet")
        assertEquals(Step.NONE, step(off, ringsHere = true, arrived = true, sheetShown = true))
        assertEquals(Step.NONE, step(off, signedIn = true), "the prompt cannot show any more: no settings jump by itself")
        assertEquals(Step.SHEET, step(with(ReadinessIssue.FULL_SCREEN_INTENT to ReadinessState.OFF), ringsHere = true, arrived = true),
            "full-screen alerts follow the same way")
    }

    @Test fun nothingWhileReadyUnreadOrOnlyRecommended() {
        assertEquals(Step.NONE, step(ok, ringsHere = true, signedIn = true, arrived = true))
        assertEquals(Step.NONE, step(emptyMap(), ringsHere = true, signedIn = true, arrived = true), "not read yet (or no such check)")
        assertEquals(Step.NONE, step(with(ReadinessIssue.BATTERY_OPTIMIZATION to ReadinessState.CHECK, ReadinessIssue.EXACT_ALARM to ReadinessState.OFF),
            ringsHere = true, arrived = true), "not a check the ringing screen needs")
    }

    @Test fun ringingHereIsScheduledAndNotRefused() {
        val at = Instant.parse("2026-12-02T07:00:00Z")
        fun item(id: String, next: NextRing?) = AlarmItem(id, id, LocalTime(7, 0), WeekdaySet.EVERY_DAY, "UTC", next != null, next = next)
        assertEquals(setOf("a"), RingReadinessAsk.ringingHere(listOf(item("a", NextRing(at)), item("off", null), item("refused", NextRing(at, failed = true)))))
        assertEquals(null, RingReadinessAsk.ringingHere(null))
    }
}
