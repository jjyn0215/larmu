package app.larmu.feature.today

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.larmu.core.alarm.ready.Readiness
import app.larmu.core.alarm.ready.ReadyItem
import app.larmu.core.alarm.ready.ReadyState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

/**
 * 오늘 and 울림 준비: the strip only while something is to check (how many, which, tap to fix), the head's entry always, telling
 * a screen reader whether something is to check; both open 울림 준비.
 */
@RunWith(RobolectricTestRunner::class)
class TodayReadinessTest {
    @get:Rule
    val compose = createComposeRule()

    private var opened = 0

    private fun readiness(vararg not: Pair<ReadyItem, ReadyState>) = Readiness(ReadyItem.entries.associateWith { ReadyState.OK } + not)

    private fun show(readiness: Readiness?) = compose.setContent {
        TodayScreen(TodayUiState.Loaded(Instant.EPOCH, emptyList()), SnackbarHostState(), readiness, onEdit = {}, onSwitch = { _, _ -> }, onReadiness = { opened++ })
    }

    @Test
    fun somethingToCheckShowsTheStrip() {
        show(readiness(ReadyItem.EXACT to ReadyState.OFF, ReadyItem.BATTERY to ReadyState.CHECK))
        compose.onNodeWithText("Check 2 alarm settings").assertIsDisplayed()
        compose.onNodeWithText("Exact alarms, Battery optimization — tap to fix").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Ring readiness: 2 to check").assertIsDisplayed().performClick()
        assertEquals(2, opened)
    }

    @Test
    fun oneToCheckIsSingular() {
        show(readiness(ReadyItem.NOTIFICATIONS to ReadyState.ASK))
        compose.onNodeWithText("Check 1 alarm setting").assertIsDisplayed()
    }

    @Test
    fun allReadyLeavesTheHeadsEntryOnly() {
        show(readiness())
        compose.onAllNodesWithText("tap to fix", substring = true).assertCountEquals(0)
        compose.onNodeWithContentDescription("Ring readiness: all good").assertIsDisplayed().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun notReadYetShowsNoStrip() {
        show(null)
        compose.onAllNodesWithText("tap to fix", substring = true).assertCountEquals(0)
    }
}
