package app.larmu.ui.start

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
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
import androidx.compose.ui.unit.dp
import app.larmu.ui.TestScreen
import app.larmu.ui.hangGuard
import app.larmu.ui.textLayout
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
                        onStart: () -> Unit = {}, block: SkikoComposeUiTest.() -> Unit) = withLocale(lang) {
        runSkikoComposeUiTest(size = Size(widthDp * 2f, heightDp * 2f), density = Density(2f, fontScale)) {
            mainClock.autoAdvance = false
            setContent { TestScreen(reduceMotion = reduce) { WelcomeScreen(onStart, {}, {}) } }
            mainClock.advanceTimeByFrame()
            block()
        }
    }

    private fun SkikoComposeUiTest.wordmark() = onNode(isHeading() and hasText("Larmu"), useUnmergedTree = true)
    private fun SkikoComposeUiTest.tagline(lang: String) =
        onNodeWithText(if (lang == "ko") "같이 깨우고, 각자 끄는 알람" else "Wake together. Stop on your own.", useUnmergedTree = true)

    private fun ImageBitmap.differs(other: ImageBitmap): Boolean = !toPixelMap().buffer.contentEquals(other.toPixelMap().buffer)

    @Test fun theWordmarkIsTheHeadingAndFitsOnOneLineEvenAtTwiceTheText() {
        for (lang in listOf("ko", "en")) for (scale in listOf(1f, 2f)) for (width in listOf(320, 360, 600)) {
            welcome(lang, widthDp = width, fontScale = scale) {
                mainClock.advanceTimeBy(1500)
                val mark = wordmark().fetchSemanticsNode().boundsInRoot
                val root = onRoot().fetchSemanticsNode().boundsInRoot
                val gutter = 16.dp.value * 2 // smaller than the real gutter: the mark stays inside the screen with room on both sides
                assertTrue(mark.left >= gutter && mark.right <= root.right - gutter, "$lang ${scale}x ${width}dp: $mark in $root")
                assertTrue(mark.height <= (128 * 1.6f) * 2 && mark.height >= 40 * 2, "$lang ${scale}x ${width}dp: one line, capped ($mark)")
                if (width == 360) assertTrue(mark.width >= root.width * 0.7f, "$lang ${scale}x: the mark fills most of the width ($mark)")
                val line = tagline(lang).fetchSemanticsNode().textLayout()
                if (scale == 1f && width >= 360) assertEquals(1, line?.lineCount, "$lang ${width}dp: the line is one line")
            }
        }
    }

    @Test fun theWordmarkKeepsItsSizeAtTwiceTheText() {
        val widths = listOf(1f, 2f).map { scale ->
            var w = 0f
            welcome("en", fontScale = scale) { mainClock.advanceTimeBy(1500); w = wordmark().fetchSemanticsNode().boundsInRoot.width }
            w
        }
        assertTrue(abs(widths[0] - widths[1]) < 2f, "sized from the screen width, not the text scale: $widths")
    }

    @Test fun theEntranceRisesThenSettlesWithinOneAndAHalfSecondsAndTheActionsNeverWait() {
        var started = 0
        welcome(onStart = { started++ }) {
            val first = wordmark().captureToImage()
            val tag0 = tagline("ko").captureToImage()
            onNodeWithText("알람 만들기").performClick()
            assertEquals(1, started, "the actions work while the hero is still coming in")
            mainClock.advanceTimeBy(400)
            val mid = wordmark().captureToImage()
            mainClock.advanceTimeBy(1100) // 1.5 s
            val settled = wordmark().captureToImage()
            val tagSettled = tagline("ko").captureToImage()
            mainClock.advanceTimeBy(1500)
            val later = wordmark().captureToImage()
            assertTrue(first.differs(settled), "frame 0 is not the settled wordmark")
            assertTrue(mid.differs(settled) && mid.differs(first), "400 ms is on the way")
            assertTrue(!settled.differs(later), "still by 1.5 s")
            assertTrue(tag0.differs(tagSettled), "the line comes in after the mark")
            assertTrue(!tagSettled.differs(tagline("ko").captureToImage()), "and stays")
            assertTrue(peach(settled), "the full stop is peach")
            assertTrue(!peach(first), "and not there at frame 0")
        }
    }

    @Test fun reduceMotionShowsTheHeroAtRestFromTheFirstFrame() {
        welcome(reduce = true) {
            val first = wordmark().captureToImage()
            val tag0 = tagline("ko").captureToImage()
            mainClock.advanceTimeBy(2000)
            assertTrue(!first.differs(wordmark().captureToImage()), "no entrance with reduce motion")
            assertTrue(!tag0.differs(tagline("ko").captureToImage()))
            assertTrue(peach(first))
        }
    }

    /** Pixels near the dark theme's accent #FFD3B0 (the sky behind is navy to plum). */
    private fun peach(image: ImageBitmap): Boolean {
        val map = image.toPixelMap()
        var n = 0
        for (y in 0 until map.height) for (x in 0 until map.width) {
            val c = map[x, y]
            if (c.red > 0.9f && c.green in 0.72f..0.9f && c.blue in 0.6f..0.78f) n++
        }
        return n > 30
    }

    /** design/welcome captures, only when `LARMU_SHOTS` names a directory: the entrance frames and the settled screen. */
    @Test fun shots() {
        val dir = System.getenv("LARMU_SHOTS")
        Assume.assumeTrue(dir != null)
        fun save(name: String, image: ImageBitmap) = ImageIO.write(image.toAwtImage(), "png", File(dir, "$name.png").also { it.parentFile.mkdirs() })
        welcome("ko") {
            var at = 0L
            for (ms in listOf(0L, 150L, 300L, 450L, 600L, 750L, 900L, 1050L, 1200L)) {
                mainClock.advanceTimeBy(ms - at); at = ms
                save("frame-%04d".format(ms), onRoot().captureToImage())
            }
            mainClock.advanceTimeBy(1000)
            save("ko", onRoot().captureToImage())
        }
        welcome("en") { mainClock.advanceTimeBy(1500); save("en", onRoot().captureToImage()) }
        welcome("en", fontScale = 2f) { mainClock.advanceTimeBy(1500); save("en-200", onRoot().captureToImage()) }
        welcome("ko", widthDp = 320, heightDp = 640) { mainClock.advanceTimeBy(1500); save("ko-320x640", onRoot().captureToImage()) }
    }
}
