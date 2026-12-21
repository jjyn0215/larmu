package app.larmu

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * R0: the app starts through Hilt (Activity and ViewModel injection) and Navigation Compose on the today destination, whose
 * title is a contract string from the generated resources (ui-contract/scripts/android-res.mjs) in each shipped language.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class MainActivityTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun startsOnToday() {
        compose.onNodeWithText("Today").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ko")
    fun koreanFromValuesKo() {
        compose.onNodeWithText("오늘").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ja")
    fun japaneseFromValuesJa() {
        compose.onNodeWithText("今日").assertIsDisplayed()
    }
}
