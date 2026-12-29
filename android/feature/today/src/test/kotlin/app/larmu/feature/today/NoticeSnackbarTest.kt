package app.larmu.feature.today

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.larmu.core.alarm.SaveNotice
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

/**
 * The notice of a save stays until its snackbar has gone (the effect is keyed by the notice; consuming it first cancelled the
 * snackbar as it started), for each kind: scheduled, registered inexactly (울림 준비), refused (예약 실패).
 */
@RunWith(RobolectricTestRunner::class)
class NoticeSnackbarTest {
    @get:Rule
    val compose = createComposeRule()

    private val now = Instant.parse("2026-12-21T03:00:00Z")
    private val notices = MutableStateFlow<SaveNotice?>(null)
    private val consumed = mutableListOf<SaveNotice>()
    private var offers: (SaveNotice) -> Boolean = { false }
    private var actions = 0

    private fun show(first: SaveNotice) {
        notices.value = first
        // The snackbar's 4 seconds pass only when the test moves the clock.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val snackbar = remember { SnackbarHostState() }
            val notice by notices.collectAsState()
            val context = LocalContext.current
            NoticeSnackbar(
                notice,
                snackbar,
                text = { noticeText(context, Locale.US, it, now, ZoneOffset.UTC) },
                consume = {
                    consumed += it
                    notices.compareAndSet(it, null)
                },
                action = { if (offers(it)) "Check ring readiness" else null },
                onAction = { actions++ },
            )
            SnackbarHost(snackbar)
        }
        compose.mainClock.advanceTimeBy(1_000)
    }

    /** [words]: the start of the text (the time's spaces differ between ICU versions). */
    private fun shownThenConsumed(notice: SaveNotice, words: String) {
        show(notice)
        compose.onNodeWithText(words, substring = true).assertIsDisplayed()
        assertEquals("not consumed while it shows", emptyList<SaveNotice>(), consumed)
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText(words, substring = true).assertIsDisplayed()

        compose.mainClock.advanceTimeBy(10_000)
        compose.onAllNodesWithText(words, substring = true).assertCountEquals(0)
        assertEquals(listOf(notice), consumed)
    }

    @Test
    fun aScheduledSaveIsShown() = shownThenConsumed(SaveNotice.Saved("a", Instant.parse("2026-12-22T07:00:00Z"), limited = false), "Scheduled for Tomorrow ")

    @Test
    fun anInexactReservationSendsToRingReadiness() =
        shownThenConsumed(SaveNotice.Saved("a", Instant.parse("2026-12-22T07:00:00Z"), limited = true), "Check Ring readiness so it rings on time.")

    @Test
    fun aRefusedReservationIsShown() = shownThenConsumed(SaveNotice.Failed("a"), "Couldn’t schedule it. Check Ring readiness.")

    @Test
    fun aNewerNoticeTakesThePlace() {
        show(SaveNotice.Saved("a", Instant.parse("2026-12-22T07:00:00Z"), limited = true))
        val failed = SaveNotice.Failed("b")
        notices.value = failed
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("Couldn’t schedule it. Check Ring readiness.").assertIsDisplayed()
        compose.onAllNodesWithText("Check Ring readiness so it rings on time.").assertCountEquals(0)
        compose.mainClock.advanceTimeBy(10_000)
        assertEquals(listOf<SaveNotice>(failed), consumed)
    }

    @Test
    fun aSaveThatOffersReadinessOpensItFromTheSnackbar() {
        val limited = SaveNotice.Saved("a", Instant.parse("2026-12-22T07:00:00Z"), limited = true)
        offers = { it == limited }
        show(limited)
        compose.onNodeWithText("Check Ring readiness so it rings on time.").assertIsDisplayed()
        // Longer than a snackbar without a button (4 seconds).
        compose.mainClock.advanceTimeBy(5_000)
        compose.onNodeWithText("Check ring readiness").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf<SaveNotice>(limited), consumed)
        assertEquals(1, actions)
        compose.onAllNodesWithText("Check Ring readiness so it rings on time.").assertCountEquals(0)
    }

    @Test
    fun aSaveThatOffersNothingHasNoButton() {
        show(SaveNotice.Saved("a", Instant.parse("2026-12-22T07:00:00Z"), limited = false))
        compose.onAllNodesWithText("Check ring readiness").assertCountEquals(0)
        compose.mainClock.advanceTimeBy(10_000)
        assertEquals(0, actions)
    }
}
