package app.larmu.ui.readiness

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.remember
import app.larmu.ui.TestScreen
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.hangGuard
import app.larmu.ui.platform.EndedTestRing
import app.larmu.ui.platform.EnginePort
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import app.larmu.ui.platform.TestRingStart
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.withLocale
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M10 L7a: the desktop's readiness — only its own checks, autostart and ring-with-window-closed to fix, and the PC-sleep notice
 * shown with its reason but never counted as an issue nor offered a fix.
 */
@OptIn(ExperimentalTestApi::class)
class DesktopReadinessUiTest {
    @get:Rule val timeout = hangGuard()

    private val desktop = mapOf(
        ReadinessIssue.NOTIFICATIONS to ReadinessState.OK,
        ReadinessIssue.ALARM_VOLUME to ReadinessState.OK,
        ReadinessIssue.DO_NOT_DISTURB to ReadinessState.OK,
        ReadinessIssue.AUTOSTART to ReadinessState.OFF,
        ReadinessIssue.BACKGROUND to ReadinessState.OK,
        ReadinessIssue.SLEEP to ReadinessState.LIMITED,
    )

    private fun SkikoComposeUiTest.count(text: String) = onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().size

    @Test fun onlyTheDesktopChecksAndTheSleepNoticeHasNoFix() = withLocale("ko") {
        runSkikoComposeUiTest(size = Size(720f, 2600f), density = Density(2f)) {
            setContent {
                TestScreen(stage = SkyStage.DAWN, reduceMotion = true, ports = remember { PreviewPorts() }) {
                    ReadinessSheet(visible = true, first = false, states = desktop, onFix = {}, onTest = {}, onClose = {})
                }
            }
            waitForIdle()
            assertEquals(1, count("로그인할 때 시작"))
            assertEquals(1, count("창을 닫아도 울리기"))
            assertEquals(1, count("PC 절전"))
            assertEquals(1, count("PC가 잠자거나 꺼지면 울리지 않아요. 휴대폰도 켜 두세요."), "the notice says why")
            assertEquals(0, count("정확한 알람") + count("전체 화면 알림") + count("배터리 최적화"), "Android's checks are not the desktop's")
            val fixes = onAllNodes(hasContentDescription("설정 열기", substring = true)).fetchSemanticsNodes().size
            assertEquals(1, fixes, "only autostart has a fix")
            assertEquals(1, onAllNodes(hasContentDescription("로그인할 때 시작 설정 열기")).fetchSemanticsNodes().size)
        }
    }

    @Test fun theSleepNoticeIsNeverAnIssue() {
        val engine = object : EnginePort {
            override fun requestReschedule() = Unit
            override suspend fun startTestRing(withSound: Boolean): TestRingStart = TestRingStart.Refused
            override fun readiness() = desktop
            override suspend fun endedTestRing(): EndedTestRing? = null
            override fun answerTestRing(id: String, heard: Boolean?) = Unit
        }
        assertEquals(setOf(ReadinessIssue.AUTOSTART), engine.readinessIssues())
        assertTrue(ReadinessIssue.SLEEP.notice)
        assertFalse(ReadinessIssue.PHONE.any { it.notice })
    }
}
