package app.larmu.ui.theme

import androidx.compose.ui.graphics.Color
import app.larmu.ui.contract.LarmuTokens
import app.larmu.ui.theme.SkyStage.DAWN
import app.larmu.ui.theme.SkyStage.DAY
import app.larmu.ui.theme.SkyStage.DUSK
import app.larmu.ui.theme.SkyStage.NIGHT
import kotlin.test.Test
import kotlin.test.assertEquals

/** The design's sky rules (core.js skyOf/themeOf/phaseOf, motion.js pathOf and lengths) as Kotlin. */
class SkyTokensTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @Test fun stagesFollowTheHourAndTheirTheme() {
        assertEquals(listOf(NIGHT, DAWN, DAY, DUSK), SkyStage.order)
        val byHour = (0..23).map { SkyStage.ofHour(it) }
        assertEquals(listOf(NIGHT, NIGHT, NIGHT, NIGHT, DAWN, DAWN, DAWN, DAWN) + List(9) { DAY } + List(4) { DUSK } + listOf(NIGHT, NIGHT, NIGHT), byHour)
        assertEquals(listOf(SkyTheme.DARK, SkyTheme.DARK, SkyTheme.LIGHT, SkyTheme.DARK), SkyStage.order.map { SkyTokens.themeOf(it, ThemeMode.FOLLOW_SKY) })
    }

    @Test fun stageStartsComeFromTheTokens() {
        assertEquals(listOf(21 * 60, 4 * 60, 8 * 60, 17 * 60), SkyStage.order.map { it.token.fromMinute })
        val cases = mapOf(0 to NIGHT, 239 to NIGHT, 240 to DAWN, 479 to DAWN, 480 to DAY, 1019 to DAY, 1020 to DUSK, 1259 to DUSK, 1260 to NIGHT, 1439 to NIGHT, 1440 to NIGHT, -1 to NIGHT)
        for ((minute, stage) in cases) assertEquals(stage, SkyStage.ofMinute(minute), "minute $minute")
    }

    @Test fun alwaysDarkIsTheNightSkyWithDarkInkAtEveryStage() {
        for (stage in SkyStage.entries) {
            assertEquals(NIGHT, SkyTokens.skyOf(stage, ThemeMode.ALWAYS_DARK))
            assertEquals(SkyTheme.DARK, SkyTokens.themeOf(stage, ThemeMode.ALWAYS_DARK))
            assertEquals(stage, SkyTokens.skyOf(stage, ThemeMode.FOLLOW_SKY))
        }
    }

    @Test fun pathGoesTheShortWayOrTheTurnedWay() {
        assertEquals(listOf(NIGHT, DAWN, DAY), SkyTokens.path(NIGHT, DAY))
        assertEquals(listOf(DAY, DUSK, NIGHT), SkyTokens.path(DAY, NIGHT)) // tie → forward, like motion.js
        assertEquals(listOf(DAWN, NIGHT), SkyTokens.path(DAWN, NIGHT))
        assertEquals(listOf(DAWN, DAY, DUSK, NIGHT), SkyTokens.path(DAWN, NIGHT, direction = 1))
        assertEquals(listOf(NIGHT, DUSK, DAY), SkyTokens.path(NIGHT, DAY, direction = -1))
        assertEquals(listOf(DAY, DAY), SkyTokens.path(DAY, DAY))
    }

    @Test fun motionLengthsMatchTheSpec() {
        assertEquals(1100, SkyTokens.stageChangeMillis(2))
        assertEquals(1550, SkyTokens.stageChangeMillis(3))
        assertEquals(2000, SkyTokens.stageChangeMillis(4)) // 2000 cap (would be 2000 exactly)
        assertEquals(2000, SkyTokens.stageChangeMillis(5))
        assertEquals(420, SkyTokens.THEME_CHANGE_MILLIS)
        assertEquals(200, SkyTokens.REDUCED_MILLIS)
    }

    @Test fun keyframesAreEvenlySpacedLikeWaapi() {
        val dark = appColors(SkyTheme.DARK, blur = true)
        val light = appColors(SkyTheme.LIGHT, blur = true)
        val frames = listOf(SkyColors.of(NIGHT, dark), SkyColors.of(DAWN, dark), SkyColors.of(DAY, light))
        assertEquals(frames[0], SkyTokens.along(frames, 0f))
        assertEquals(frames[1], SkyTokens.along(frames, 0.5f))
        assertEquals(frames[2], SkyTokens.along(frames, 1f))
        assertEquals(SkyTokens.mix(frames[1], frames[2], 0.5f), SkyTokens.along(frames, 0.75f))
    }

    @Test fun coloursMixInPremultipliedSrgbLikeCss() {
        // Opaque: plain sRGB average, rounded to 8 bits (Compose's lerp would use Oklab and land elsewhere).
        assertEquals(Color(0xFF808080), SkyTokens.mix(Color.Black, Color.White, 0.5f))
        // Towards transparent keeps the colour (premultiplied): no grey fringe.
        assertEquals(Color(255, 0, 0, 128), SkyTokens.mix(Color.Red, Color(0f, 0f, 0f, 0f), 0.5f))
        val glowNight = LarmuTokens.Sky.night.glow
        assertEquals(glowNight, SkyTokens.mix(glowNight, LarmuTokens.Sky.dawn.glow, 0f))
    }

    @Test fun skyColoursCarryTheThemeInkAndGlass() {
        val solid = appColors(SkyTheme.LIGHT, blur = false)
        val day = SkyColors.of(DAY, solid)
        assertEquals(LarmuTokens.Sky.day.s1, day.s1)
        assertEquals(LarmuTokens.Theme.light.ink, day.ink)
        assertEquals(LarmuTokens.Theme.light.glassSolid, day.glass)
        assertEquals(LarmuTokens.Theme.light.glass, SkyColors.of(DAY, appColors(SkyTheme.LIGHT, blur = true)).glass)
    }
}
