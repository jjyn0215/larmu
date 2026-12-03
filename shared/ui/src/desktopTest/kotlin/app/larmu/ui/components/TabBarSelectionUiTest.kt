package app.larmu.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.ui.TestScreen
import app.larmu.ui.glassCapability
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The selected tab shows in every theme (2026-12-03 실기기: in the light theme the indicator was the segmented control's white
 * `seg-on` on the white bar, so nothing marked the selected tab). The fill under the selected tab, sampled beside its icon and
 * label, against the same place on an unselected tab: light with and without blur, the dark stages and always-dark.
 * With `LARMU_SHOTS` set it also writes each bar there (`tabbar-<case>.png`).
 */
@OptIn(ExperimentalTestApi::class)
class TabBarSelectionUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private val dir = System.getenv("LARMU_SHOTS")

    private fun selectionShows(name: String, stage: SkyStage, mode: ThemeMode = ThemeMode.FOLLOW_SKY, blur: Boolean = true) =
        runSkikoComposeUiTest(size = Size(720f, 360f), density = Density(2f)) {
            setContent {
                TestScreen(stage = stage, mode = mode, reduceMotion = true, ports = remember { PreviewPorts(glass = glassCapability(blur)) }) {
                    Box(Modifier.fillMaxSize()) {
                        FloatingTabBar(true, listOf(TabItem(LarmuIcons.sunrise, "오늘"), TabItem(LarmuIcons.users, "함께"), TabItem(LarmuIcons.history, "기록")), 1, {},
                            fab = { Fab("알람 추가", {}, LarmuIcons.plus, modifier = Modifier.align(Alignment.CenterEnd)) })
                    }
                }
            }
            waitForIdle()
            val image = onRoot().captureToImage().toAwtImage()
            if (dir != null) ImageIO.write(image, "png", File(dir, "tabbar-$name.png").also { it.parentFile.mkdirs() })
            val tabs = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes().map { it.boundsInRoot }
            // Inside the pill at mid-height, clear of the centred icon and label.
            fun at(i: Int) = image.getRGB((tabs[i].left + 12).toInt(), tabs[i].center.y.toInt())
            val ratio = contrast(at(1), at(0))
            assertTrue(ratio >= 1.2, "$name: the selected tab's fill against the bar is ${"%.2f".format(ratio)}:1")
        }

    @Test fun light() = selectionShows("light", SkyStage.DAY)
    @Test fun lightNoBlur() = selectionShows("light-noblur", SkyStage.DAY, blur = false)
    @Test fun dark() = selectionShows("dark-dawn", SkyStage.DAWN)
    @Test fun darkNoBlur() = selectionShows("dark-dawn-noblur", SkyStage.DAWN, blur = false)
    @Test fun alwaysDark() = selectionShows("always-dark", SkyStage.DAY, ThemeMode.ALWAYS_DARK)

    private fun contrast(a: Int, b: Int): Double {
        fun lum(rgb: Int): Double {
            fun ch(v: Int) = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
            return 0.2126 * ch(rgb shr 16 and 0xFF) + 0.7152 * ch(rgb shr 8 and 0xFF) + 0.0722 * ch(rgb and 0xFF)
        }
        val (hi, lo) = listOf(lum(a), lum(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }
}
