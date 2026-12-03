package app.larmu.ui.start

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.larmu.ui.TestScreen
import app.larmu.ui.hangGuard
import app.larmu.ui.textLayout
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.SkyTheme
import app.larmu.ui.theme.appColors
import app.larmu.ui.withLocale
import org.junit.Assume
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 첫 시작 as a landing hero (design/welcome): the wordmark is the heading and fits, its entrance settles in time or not at all. */
@OptIn(ExperimentalTestApi::class)
class WelcomeUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = hangGuard()

    private fun welcome(lang: String = "ko", widthDp: Int = 360, heightDp: Int = 800, fontScale: Float = 1f, reduce: Boolean = false,
                        stage: SkyStage = SkyStage.DAWN, rtl: Boolean = false, onStart: () -> Unit = {}, block: SkikoComposeUiTest.() -> Unit) = withLocale(lang) {
        runSkikoComposeUiTest(size = Size(widthDp * 2f, heightDp * 2f), density = Density(2f, fontScale)) {
            mainClock.autoAdvance = false
            setContent {
                TestScreen(stage = stage, reduceMotion = reduce) {
                    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                        WelcomeScreen(onStart, {})
                    }
                }
            }
            mainClock.advanceTimeByFrame()
            block()
        }
    }

    private fun SkikoComposeUiTest.wordmark() = onNode(isHeading() and hasText("Larmu"), useUnmergedTree = true)
    private fun SkikoComposeUiTest.tagline(lang: String) =
        onNodeWithText(if (lang == "ko") "같이 깨우고, 각자 끄는 알람" else "Wake together. Stop on your own.", useUnmergedTree = true)

    private fun ImageBitmap.differs(other: ImageBitmap): Boolean = !toPixelMap().buffer.contentEquals(other.toPixelMap().buffer)

    /** Pixels within [tolerance] (per channel) of [color], in the columns from [from] to [to] (fractions of the width). */
    private fun ImageBitmap.near(color: Color, tolerance: Float = 0.08f, from: Float = 0f, to: Float = 1f): Int {
        val map = toPixelMap()
        var n = 0
        for (y in 0 until map.height) for (x in (map.width * from).toInt() until (map.width * to).toInt()) {
            val c = map[x, y]
            if (abs(c.red - color.red) < tolerance && abs(c.green - color.green) < tolerance && abs(c.blue - color.blue) < tolerance) n++
        }
        return n
    }

    /** Lettering on the dark dawn sky (red channel well above the sky's), faint or full. */
    private fun ImageBitmap.lettering(): Int {
        val map = toPixelMap()
        var n = 0
        for (y in 0 until map.height) for (x in 0 until map.width) if (map[x, y].red > 0.3f) n++
        return n
    }

    private val dark = appColors(SkyTheme.DARK, blur = false)
    private val light = appColors(SkyTheme.LIGHT, blur = false)

    /** Settled: the mark stays inside the screen with room on both sides and is one capped line. */
    private fun SkikoComposeUiTest.assertMarkFits(what: String) {
        mainClock.advanceTimeBy(1000)
        val mark = wordmark().fetchSemanticsNode().boundsInRoot
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val gutter = 16f * 2 // px at density 2; smaller than the real gutter
        assertTrue(mark.left >= gutter && mark.right <= root.right - gutter, "$what: $mark in $root")
        assertTrue(mark.height <= (128 * 1.6f) * 2 && mark.height >= 40 * 2, "$what: one line, capped ($mark)")
    }

    @Test fun theWordmarkIsTheHeadingAndFitsOnOneLineEvenAtTwiceTheText() {
        for (lang in listOf("ko", "en")) for (scale in listOf(1f, 2f)) for (width in listOf(320, 360, 600)) {
            welcome(lang, widthDp = width, fontScale = scale) {
                assertMarkFits("$lang ${scale}x ${width}dp")
                val mark = wordmark().fetchSemanticsNode().boundsInRoot
                val root = onRoot().fetchSemanticsNode().boundsInRoot
                if (width == 360) assertTrue(mark.width >= root.width * 0.7f, "$lang ${scale}x: the mark fills most of the width ($mark)")
                val line = tagline(lang).fetchSemanticsNode().textLayout()
                if (scale == 1f && width >= 360) assertEquals(1, line?.lineCount, "$lang ${width}dp: the line is one line")
            }
        }
    }

    @Test fun landscapeRtlAndTheLightSkyKeepTheMarkWholeAndLeftToRight() {
        welcome("en", widthDp = 800, heightDp = 360) { assertMarkFits("landscape 800x360") }
        welcome("en", widthDp = 800, heightDp = 360, fontScale = 2f) { assertMarkFits("landscape 200%") }
        welcome("en", rtl = true) {
            assertMarkFits("rtl")
            val mark = wordmark().fetchSemanticsNode().boundsInRoot
            val root = onRoot().fetchSemanticsNode().boundsInRoot
            assertTrue(root.right - mark.right <= mark.left, "an RTL layout puts the hero at the start (right): $mark")
            val image = wordmark().captureToImage()
            assertTrue(image.near(dark.accent, from = 0.8f) > 30 && image.near(dark.accent, to = 0.2f) == 0, "the wordmark is not mirrored: the full stop is last, on the right")
        }
        welcome("ko", stage = SkyStage.DAY) {
            assertMarkFits("light sky")
            val mark = wordmark().captureToImage()
            assertTrue(mark.near(light.accentInk) > 30, "on a light sky the full stop is accent-ink, readable on it")
            assertTrue(mark.near(dark.accent) < 5, "not the dark sky's pale peach")
        }
    }

    @Test fun theMarkReadsFromTheFirstFrameAndEverythingSettlesWithinASecond() {
        var started = 0
        welcome(onStart = { started++ }) {
            val first = wordmark().captureToImage()
            val tag0 = tagline("ko").captureToImage()
            onNodeWithText("알람 만들기").performClick()
            assertEquals(1, started, "the actions work while the hero is still coming in")
            mainClock.advanceTimeBy(400)
            val mid = wordmark().captureToImage()
            val tagMid = tagline("ko").captureToImage()
            mainClock.advanceTimeBy(600) // 1 s
            val settled = wordmark().captureToImage()
            val tagSettled = tagline("ko").captureToImage()
            mainClock.advanceTimeBy(1000)
            val later = wordmark().captureToImage()
            // Frame 0: every letter is drawn (faint), so the mark is there at once.
            assertTrue(first.lettering() > settled.lettering() * 0.6f, "the wordmark is recognisable at frame 0 (${first.lettering()} of ${settled.lettering()})")
            assertTrue(first.differs(settled), "and still comes in")
            assertTrue(mid.differs(settled) && mid.differs(first), "400 ms is on the way")
            assertTrue(!settled.differs(later), "still by 1 s")
            assertTrue(tag0.differs(tagSettled), "the line comes in")
            assertTrue(tagMid.differs(tag0), "and is already coming in by 400 ms")
            assertTrue(!tagSettled.differs(tagline("ko").captureToImage()), "and stays")
            assertTrue(settled.near(dark.accent) > 30, "the full stop is peach")
            assertTrue(first.near(dark.accent) < 5, "and not there at frame 0")
        }
    }

    /** User decision 2026-12-03: two ways in; an invite link opens 초대 by itself, and pasting one is 함께's. */
    @Test fun twoWaysInAndNoInviteLink() {
        for (lang in listOf("ko", "en")) welcome(lang) {
            mainClock.advanceTimeBy(1000)
            onNodeWithText(if (lang == "ko") "알람 만들기" else "Create alarm").assertExists()
            onNodeWithText(if (lang == "ko") "계정으로 시작" else "Continue with an account").assertExists()
            onNodeWithText(if (lang == "ko") "초대 링크로 열기" else "Open an invite link").assertDoesNotExist()
        }
    }

    @Test fun reduceMotionShowsTheHeroAtRestFromTheFirstFrame() {
        welcome(reduce = true) {
            val first = wordmark().captureToImage()
            val tag0 = tagline("ko").captureToImage()
            mainClock.advanceTimeBy(2000)
            assertTrue(!first.differs(wordmark().captureToImage()), "no entrance with reduce motion")
            assertTrue(!tag0.differs(tagline("ko").captureToImage()))
            assertTrue(first.near(dark.accent) > 30)
        }
    }

    @Test fun theWordmarkKeepsItsSizeAtTwiceTheText() {
        val widths = listOf(1f, 2f).map { scale ->
            var w = 0f
            welcome("en", fontScale = scale) { mainClock.advanceTimeBy(1000); w = wordmark().fetchSemanticsNode().boundsInRoot.width }
            w
        }
        assertTrue(abs(widths[0] - widths[1]) < 2f, "sized from the screen width, not the text scale: $widths")
    }

    /** design/welcome captures, only when `LARMU_SHOTS` names a directory: the entrance frames and the settled screen. */
    @Test fun shots() {
        val dir = System.getenv("LARMU_SHOTS")
        Assume.assumeTrue(dir != null)
        fun save(name: String, image: ImageBitmap) = ImageIO.write(image.toAwtImage(), "png", File(dir, "$name.png").also { it.parentFile.mkdirs() })
        welcome("ko") {
            var at = 0L
            for (ms in listOf(0L, 150L, 300L, 450L, 600L, 750L, 900L)) {
                mainClock.advanceTimeBy(ms - at); at = ms
                save("frame-%04d".format(ms), onRoot().captureToImage())
            }
            mainClock.advanceTimeBy(1000)
            save("ko", onRoot().captureToImage())
        }
        welcome("en") { mainClock.advanceTimeBy(1000); save("en", onRoot().captureToImage()) }
        welcome("en", fontScale = 2f) { mainClock.advanceTimeBy(1000); save("en-200", onRoot().captureToImage()) }
        welcome("ko", widthDp = 320, heightDp = 640) { mainClock.advanceTimeBy(1000); save("ko-320x640", onRoot().captureToImage()) }
    }
}
