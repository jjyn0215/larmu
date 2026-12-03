package app.larmu.ui.glass

import app.larmu.ui.contract.LarmuTokens
import app.larmu.ui.theme.SkyTheme
import app.larmu.ui.theme.appColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Blur branch (P5): API 31+ blurs; API 29–30, low-RAM and battery saver use the solid glass tokens. */
class GlassPolicyTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @Test fun blurOnlyFromApi31OnCapableDevices() {
        for (sdk in 29..30) assertFalse(GlassPolicy.blurAvailable(sdk, lowRamDevice = false, powerSaveMode = false), "API $sdk")
        for (sdk in 31..37) assertTrue(GlassPolicy.blurAvailable(sdk, lowRamDevice = false, powerSaveMode = false), "API $sdk")
        assertFalse(GlassPolicy.blurAvailable(35, lowRamDevice = true, powerSaveMode = false))
        assertFalse(GlassPolicy.blurAvailable(35, lowRamDevice = false, powerSaveMode = true))
        assertFalse(GlassPolicy.blurAvailable(30, lowRamDevice = true, powerSaveMode = true))
    }

    @Test fun solidTokensReplaceEveryGlassSurfaceWithoutBlur() {
        for (theme in SkyTheme.entries) {
            val blur = appColors(theme, blur = true)
            val solid = appColors(theme, blur = false)
            assertEquals(blur.glassSolid, solid.glass)
            assertEquals(blur.glassStrongSolid, solid.glassStrong)
            assertEquals(blur.barSolid, solid.bar)
            assertEquals(blur.sheetSolid, solid.sheet)
            // Selected/accent surfaces stay as they are (design: 선택 상태의 강조 배경은 그대로).
            assertEquals(blur.accent, solid.accent)
            assertEquals(blur.segOn, solid.segOn)
            assertEquals(blur.tabOn, solid.tabOn)
        }
    }

    @Test fun cssBlurLengthIsTheGaussianSigma() {
        // hwui/Skiko: sigma = 0.57735·r + 0.5, so r(sigma) inverts it exactly.
        for (sigma in listOf(14f, 22f, 30f, 66f)) assertEquals(sigma, 0.57735f * GlassPolicy.renderEffectRadius(sigma) + 0.5f, 1e-3f)
        assertEquals(0f, GlassPolicy.renderEffectRadius(0.5f))
    }

    @Test fun backdropRolesCarryRadiusAndSaturation() {
        val b = LarmuTokens.Backdrop
        assertEquals(LarmuTokens.Blur.blurGlass, b.glass.blur)
        assertEquals(1.4f, b.glass.saturation)
        assertEquals(1.5f, b.tabbar.saturation)
        assertEquals(1.5f, b.sheet.saturation)
        assertEquals(LarmuTokens.Blur.blurSheet, b.sheet.blur)
        assertEquals(LarmuTokens.Blur.blurSnackbar, b.snackbar.blur)
        assertEquals(1f, b.chip.saturation)
    }

    @Test fun noCapabilityMeansNoEffect() {
        assertNull(GlassState(blur = false, capability = null).effect(10f, 1f))
        assertNull(GlassState(blur = true, capability = null).effect(10f, 1f))
    }
}
