package app.larmu.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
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
import app.larmu.ui.theme.AppColors
import app.larmu.ui.theme.LiveColors
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The selected tab shows in every theme (2026-12-03 실기기: in the light theme the indicator was the segmented control's white
 * `seg-on` on the white bar, so nothing marked the selected tab). The fill under the selected tab, sampled beside its icon and
 * label, against the same place on an unselected tab: light with and without blur, the dark stages and always-dark. The inks
 * are the theme's: `ink` on the selected tab, `tab-ink` on the others. On a theme change the selected label turns with the bar
 * and the pill in the same frame (review M1: it followed the sky's ink, 420–1550 ms behind, and vanished on the new light pill).
 * Tabs are told apart by their selected state, not by their order. With `LARMU_SHOTS` set it also writes each bar there
 * (`tabbar-<case>.png`).
 */
@OptIn(ExperimentalTestApi::class)
class TabBarSelectionUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private val dir = System.getenv("LARMU_SHOTS")

    @Composable
    private fun Bar() = Box(Modifier.fillMaxSize()) {
        FloatingTabBar(true, listOf(TabItem(LarmuIcons.sunrise, "오늘"), TabItem(LarmuIcons.users, "함께"), TabItem(LarmuIcons.history, "기록")), 1, {},
            fab = { Fab("알람 추가", {}, LarmuIcons.plus, modifier = Modifier.align(Alignment.CenterEnd)) })
    }

    private class Shot(val image: BufferedImage, val selected: Rect, val others: List<Rect>, val labels: List<Rect>) {
        /** Inside the pill at mid-height, clear of the centred icon and label. */
        fun fill(tab: Rect) = image.getRGB((tab.left + 12).toInt(), tab.center.y.toInt())

        /**
         * The tab's ink: the pixel of its label farthest from its fill (a stem). The label, not the icon: a translucent ink
         * (dark tab-ink .86) is laid twice where an icon's strokes meet, so the icon's joins read lighter than the ink.
         */
        fun ink(tab: Rect): Int {
            val bg = fill(tab)
            val label = labels.single { tab.contains(it.center) }
            var best = bg; var most = 0.0
            for (x in label.left.toInt() until label.right.toInt()) for (y in label.top.toInt() until label.bottom.toInt()) {
                val px = image.getRGB(x, y)
                val r = contrast(px, bg)
                if (r > most) { most = r; best = px }
            }
            return best
        }
    }

    private fun ComposeUiTest.shot(name: String): Shot {
        val image = onRoot().captureToImage().toAwtImage()
        if (dir != null) ImageIO.write(image, "png", File(dir, "tabbar-$name.png").also { it.parentFile.mkdirs() })
        fun tabs(selected: Boolean) = onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and SemanticsMatcher.expectValue(SemanticsProperties.Selected, selected),
        ).fetchSemanticsNodes().map { it.boundsInRoot }
        val others = tabs(false)
        assertTrue(others.size == 2, "$name: ${others.size} unselected tabs")
        val labels = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        return Shot(image, tabs(true).single(), others, labels)
    }

    private fun selectionShows(name: String, stage: SkyStage, mode: ThemeMode = ThemeMode.FOLLOW_SKY, blur: Boolean = true) =
        runSkikoComposeUiTest(size = Size(720f, 360f), density = Density(2f)) {
            var colors: AppColors? = null
            setContent {
                TestScreen(stage = stage, mode = mode, reduceMotion = true, ports = remember { PreviewPorts(glass = glassCapability(blur)) }) {
                    colors = LocalAppColors.current
                    Bar()
                }
            }
            waitForIdle()
            val s = shot(name)
            val c = colors!!
            for (other in s.others) {
                val ratio = contrast(s.fill(s.selected), s.fill(other))
                assertTrue(ratio >= 1.2, "$name: the selected tab's fill against the bar is ${"%.2f".format(ratio)}:1")
                // The other tabs are in tab-ink, not in the selected tab's ink.
                val bar = s.fill(other)
                val drawn = s.ink(other)
                val off = over(c.tabInk, bar); val on = over(c.ink, bar)
                assertTrue(near(drawn, off) && distance(drawn, off) < distance(drawn, on), "$name: an unselected label is ${hex(drawn)}, tab-ink is ${hex(off)} (ink ${hex(on)})")
            }
            val pill = s.fill(s.selected)
            val drawn = s.ink(s.selected)
            assertTrue(near(drawn, over(c.ink, pill)), "$name: the selected label is ${hex(drawn)}, ink is ${hex(over(c.ink, pill))}")
        }

    @Test fun light() = selectionShows("light", SkyStage.DAY)
    @Test fun lightNoBlur() = selectionShows("light-noblur", SkyStage.DAY, blur = false)
    @Test fun dark() = selectionShows("dark-dawn", SkyStage.DAWN)
    @Test fun darkNoBlur() = selectionShows("dark-dawn-noblur", SkyStage.DAWN, blur = false)
    @Test fun alwaysDark() = selectionShows("always-dark", SkyStage.DAY, ThemeMode.ALWAYS_DARK)

    /** Review M1: DAWN → DAY, the first frame of the change — the sky's ink is still dawn's, the bar and the pill are already light. */
    @Test fun selectedLabelReadsInTheThemeChangesFirstFrame() = themeChange("dawn-to-day", SkyStage.DAWN, SkyStage.DAY)
    @Test fun selectedLabelReadsInTheThemeChangesFirstFrameBack() = themeChange("day-to-dusk", SkyStage.DAY, SkyStage.DUSK)

    private fun themeChange(name: String, from: SkyStage, to: SkyStage) = runSkikoComposeUiTest(size = Size(720f, 360f), density = Density(2f)) {
        var stage by mutableStateOf(from)
        var colors: AppColors? = null
        var live: LiveColors? = null
        setContent {
            TestScreen(stage = stage, ports = remember { PreviewPorts(glass = glassCapability(true)) }) {
                colors = LocalAppColors.current
                live = LocalLiveColors.current
                Bar()
            }
        }
        waitForIdle()
        val before = colors!!.ink
        mainClock.autoAdvance = false
        stage = to
        mainClock.advanceTimeByFrame()
        // The case the bug needs: the theme has turned and the sky's ink has not got there yet.
        assertNotEquals(before, colors!!.ink, "$name: the theme did not change")
        assertTrue(distance(argb(live!!.sky.ink), argb(colors!!.ink)) > 64, "$name: the sky's ink is already the new theme's")
        val s = shot("$name-first-frame")
        val pill = s.fill(s.selected)
        val ratio = contrast(s.ink(s.selected), pill)
        assertTrue(ratio >= 4.5, "$name: the selected label against its pill in the change's first frame is ${"%.2f".format(ratio)}:1")
    }

    private companion object {
        fun argb(c: Color) = (0xFF shl 24) or ((c.red * 255).roundToInt() shl 16) or ((c.green * 255).roundToInt() shl 8) or (c.blue * 255).roundToInt()

        /** [fg] (with its alpha) over the opaque pixel [bg]. */
        fun over(fg: Color, bg: Int): Int {
            fun ch(f: Float, b: Int) = (f * 255 * fg.alpha + b * (1 - fg.alpha)).roundToInt()
            return (0xFF shl 24) or (ch(fg.red, bg shr 16 and 0xFF) shl 16) or (ch(fg.green, bg shr 8 and 0xFF) shl 8) or ch(fg.blue, bg and 0xFF)
        }

        fun distance(a: Int, b: Int) = maxOf(abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)), abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)), abs((a and 0xFF) - (b and 0xFF)))

        fun near(a: Int, b: Int) = distance(a, b) <= 16

        fun hex(rgb: Int) = "#%06X".format(rgb and 0xFFFFFF)

        fun contrast(a: Int, b: Int): Double {
            fun lum(rgb: Int): Double {
                fun ch(v: Int) = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
                return 0.2126 * ch(rgb shr 16 and 0xFF) + 0.7152 * ch(rgb shr 8 and 0xFF) + 0.0722 * ch(rgb and 0xFF)
            }
            val (hi, lo) = listOf(lum(a), lum(b)).sortedDescending()
            return (hi + 0.05) / (lo + 0.05)
        }
    }
}
