package app.larmu.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.ui.TestScreen
import app.larmu.ui.contract.LarmuTokens
import app.larmu.ui.glassCapability
import app.larmu.ui.platform.PreviewPorts
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Dark/light × the four sky stages, always-dark, the stage path and the blur branch, rendered on the desktop JVM. */
@OptIn(ExperimentalTestApi::class)
class ThemeUiTest {
    private fun close(a: Color, b: Color, tolerance: Float = 2.5f / 255f) =
        abs(a.red - b.red) <= tolerance && abs(a.green - b.green) <= tolerance && abs(a.blue - b.blue) <= tolerance && abs(a.alpha - b.alpha) <= tolerance

    @Test fun inkAndSkyFollowEachStageInBothModes() {
        for (mode in ThemeMode.entries) for (stage in SkyStage.entries) {
            runSkikoComposeUiTest(size = Size(200f, 400f), density = Density(1f)) {
                var colors: AppColors? = null
                var sky: SkyState? = null
                setContent {
                    TestScreen(stage = stage, mode = mode) {
                        colors = LocalAppColors.current
                        sky = LocalSky.current
                        Box(Modifier.fillMaxSize())
                    }
                }
                waitForIdle()
                val drawn = if (mode == ThemeMode.ALWAYS_DARK) SkyStage.NIGHT else stage
                val light = mode == ThemeMode.FOLLOW_SKY && stage == SkyStage.DAY
                val tokens = if (light) LarmuTokens.Theme.light else LarmuTokens.Theme.dark
                val label = "$mode $stage"
                assertEquals(drawn, sky!!.stage, label)
                assertEquals(if (light) SkyTheme.LIGHT else SkyTheme.DARK, sky!!.theme, label)
                assertEquals(tokens.ink, colors!!.ink, label)
                assertEquals(tokens.accent, colors!!.accent, label)
                // PreviewPorts has no blur: glass is the solid fallback.
                assertEquals(tokens.glassSolid, colors!!.glass, label)
                assertEquals(drawn.token.s1, sky!!.colors.value.s1, label)
                // The real pixels: the top of the sky is s1, and 34% down it is s2 (no glow or star there).
                val pixels = onRoot().captureToImage().toPixelMap()
                assertTrue(close(drawn.token.s1, pixels[100, 0]), "$label top ${pixels[100, 0]} ≠ ${drawn.token.s1}")
                assertTrue(close(drawn.token.s2, pixels[100, 136]), "$label 34% ${pixels[100, 136]} ≠ ${drawn.token.s2}")
            }
        }
    }

    @Test fun nightToDayPassesThroughDawnOnTheWay() {
        runSkikoComposeUiTest(size = Size(100f, 100f), density = Density(1f)) {
            var stage by mutableStateOf(SkyStage.NIGHT)
            var sky: SkyState? = null
            setContent { TestScreen(stage = stage) { sky = LocalSky.current } }
            waitForIdle()
            mainClock.autoAdvance = false
            stage = SkyStage.DAY
            // Two steps: 1550 ms. The middle keyframe (dawn) sits where the eased progress is one half.
            val total = SkyTokens.stageChangeMillis(3)
            val half = (0..total).first { SkyTokens.easing.transform(it / total.toFloat()) >= 0.5f }
            mainClock.advanceTimeBy(half.toLong() + 16)
            assertTrue(close(LarmuTokens.Sky.dawn.s1, sky!!.colors.value.s1, 6f / 255f), "mid-way ${sky!!.colors.value.s1} ≠ dawn ${LarmuTokens.Sky.dawn.s1}")
            assertEquals(SkyStage.DAY, sky!!.stage)
            mainClock.advanceTimeBy(total.toLong())
            assertEquals(LarmuTokens.Sky.day.s1, sky!!.colors.value.s1)
            assertEquals(LarmuTokens.Theme.light.ink, sky!!.colors.value.ink)
        }
    }

    @Test fun reducedMotionJumpsInTwoHundredMillis() {
        runSkikoComposeUiTest(size = Size(100f, 100f), density = Density(1f)) {
            var stage by mutableStateOf(SkyStage.NIGHT)
            var sky: SkyState? = null
            setContent { TestScreen(stage = stage, reduceMotion = true) { sky = LocalSky.current } }
            waitForIdle()
            mainClock.autoAdvance = false
            stage = SkyStage.DAY
            mainClock.advanceTimeBy(SkyTokens.REDUCED_MILLIS.toLong() + 32)
            assertEquals(LarmuTokens.Sky.day.s1, sky!!.colors.value.s1)
        }
    }

    @Test fun blurBranchPicksTranslucentOrSolidGlass() {
        for (blur in listOf(true, false)) runSkikoComposeUiTest(size = Size(100f, 100f), density = Density(1f)) {
            var colors: AppColors? = null
            setContent { TestScreen(ports = PreviewPorts(glass = glassCapability(blur))) { colors = LocalAppColors.current } }
            waitForIdle()
            val dark = LarmuTokens.Theme.dark
            assertEquals(if (blur) dark.glass else dark.glassSolid, colors!!.glass, "blur=$blur")
            assertEquals(if (blur) dark.sheet else dark.sheetSolid, colors!!.sheet, "blur=$blur")
        }
    }

    /**
     * P5 review M4: a sky transition must redraw, not recompose. A reader of every theme local recomposes at most once
     * (the new stage at the start) and a component drawing AppText only when the target theme flips (night → day), never
     * per frame, while the sky colours keep moving.
     */
    @Test fun skyTransitionRedrawsWithoutRecomposing() {
        for ((to, flips) in listOf(SkyStage.DAWN to 0, SkyStage.DAY to 1)) runSkikoComposeUiTest(size = Size(200f, 200f), density = Density(1f)) {
            var stage by mutableStateOf(SkyStage.NIGHT)
            val counts = IntArray(2)
            var sky: SkyState? = null
            setContent {
                TestScreen(stage = stage) {
                    SkyProbe { sky = it }
                    ThemeReader(counts)
                    Labelled(counts)
                }
            }
            waitForIdle()
            val before = counts.copyOf()
            mainClock.autoAdvance = false
            stage = to
            val seen = mutableSetOf<Color>()
            repeat(130) { // 16 ms frames, past the 1100 ms one-step transition
                mainClock.advanceTimeBy(16)
                seen += sky!!.colors.value.s1
            }
            assertTrue(seen.size > 20, "sky did not move: ${seen.size} colours")
            assertEquals(to.token.s1, sky!!.colors.value.s1)
            // LocalSky names the new stage once at the start; nothing recomposes per frame.
            assertTrue(counts[0] - before[0] <= 1, "theme reader recomposed ${counts[0] - before[0]} times going to $to")
            assertTrue(counts[1] - before[1] <= flips, "AppText user recomposed ${counts[1] - before[1]} times going to $to")
        }
    }
}

/** Hands the sky state out from its own scope, so the screen content itself does not read LocalSky. */
@androidx.compose.runtime.Composable
private fun SkyProbe(onSky: (SkyState) -> Unit) {
    onSky(LocalSky.current)
}

/** Reads every theme local that text and components read in composition. */
@androidx.compose.runtime.Composable
private fun ThemeReader(counts: IntArray) {
    LocalAppColors.current; LocalLiveColors.current; LocalAppTypography.current; LocalSky.current; LocalReduceMotion.current
    androidx.compose.foundation.LocalIndication.current; app.larmu.ui.glass.LocalGlass.current
    androidx.compose.runtime.SideEffect { counts[0]++ }
}

/** Like a component: reads the theme colours, draws text in the moving ink. */
@androidx.compose.runtime.Composable
private fun Labelled(counts: IntArray) {
    val c = LocalAppColors.current
    androidx.compose.runtime.SideEffect { counts[1]++ }
    AppText("label · ${c.name}")
}
