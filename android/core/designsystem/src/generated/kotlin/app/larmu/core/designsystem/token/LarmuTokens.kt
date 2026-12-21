// Generated from ui-contract/tokens.json by ui-contract/scripts/android-res.mjs. Do not edit.
package app.larmu.core.designsystem.token

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI

/** Design tokens (design/final/css/tokens.css). Names are the CSS custom property names in camelCase (`--ink-2` → `ink2`). */
object LarmuTokens {
    /** [fromMinute]: local wall-clock minute of the day the stage starts (core.js phaseOf); it lasts until the next stage's. */
    data class SkyStage(val name: String, val theme: String, val s1: Color, val s2: Color, val s3: Color, val s4: Color, val glow: Color, val stars: Float, val fromMinute: Int)

    object Sky {
        val night = SkyStage("night", "dark", Color(0xFF060A1E), Color(0xFF0C1435), Color(0xFF151E48), Color(0xFF212A5A), Color(0x338478DC), 0.9f, 1260)
        val dawn = SkyStage("dawn", "dark", Color(0xFF0A1130), Color(0xFF1F275A), Color(0xFF463C70), Color(0xFF583A5E), Color(0x2EFFAA82), 0.5f, 240)
        val day = SkyStage("day", "light", Color(0xFFA8C7EC), Color(0xFFCADCF2), Color(0xFFEDE3E8), Color(0xFFF7DCCB), Color(0xB3FFECD6), 0f, 480)
        val dusk = SkyStage("dusk", "dark", Color(0xFF14122F), Color(0xFF2F2455), Color(0xFF563666), Color(0xFF62384E), Color(0x2EFF966E), 0.28f, 1020)
        /** Clockwise path used when the stage changes. */
        val order: List<SkyStage> = listOf(night, dawn, day, dusk)
        /** ‘항상 어둡게’ uses this stage at every hour. */
        val alwaysDark: SkyStage = night
    }

    data class Shadow(val y: Dp, val blur: Dp, val color: Color)

    data class ThemeColors(
        val name: String,
        val ink: Color,
        val ink2: Color,
        val ink3: Color,
        val glass: Color,
        val glassHi: Color,
        val glassStrong: Color,
        val bar: Color,
        val sheet: Color,
        val scrim: Color,
        val dialog: Color,
        val line: Color,
        val lineStrong: Color,
        val chip: Color,
        val segOn: Color,
        val tabOn: Color,
        val tabInk: Color,
        val accent: Color,
        val onAccent: Color,
        val accentInk: Color,
        val dismiss: Color,
        val onDismiss: Color,
        val onDismiss2: Color,
        val group: Color,
        val warn: Color,
        val danger: Color,
        val dangerSolid: Color,
        val onDanger: Color,
        val ok: Color,
        val knobOff: Color,
        val arcA: Color,
        val arcB: Color,
        val dialTrack: Color,
        val dialTick: Color,
        val focus: Color,
        val ripple: Color,
        val glassSolid: Color,
        val glassStrongSolid: Color,
        val barSolid: Color,
        val sheetSolid: Color,
        val shadow: Shadow,
        val shadowFloat: Shadow,
        val shadowSheet: Shadow,
    ) {
        /** Blur unavailable (API 29–30, low-RAM, battery saver): glass becomes a translucent solid. */
        fun withoutBlur(): ThemeColors = copy(glass = glassSolid, glassStrong = glassStrongSolid, bar = barSolid, sheet = sheetSolid)
    }

    object Theme {
        val dark = ThemeColors(
            name = "dark",
            ink = Color(0xFFF6F4FF),
            ink2 = Color(0xDBF6F4FF),
            ink3 = Color(0xC7F6F4FF),
            glass = Color(0x570E102C),
            glassHi = Color(0x1AFFFFFF),
            glassStrong = Color(0x8F0C0E26),
            bar = Color(0xCC10122E),
            sheet = Color(0xE6141636),
            scrim = Color(0x8C030410),
            dialog = Color(0xF5181A3E),
            line = Color(0x29FFFFFF),
            lineStrong = Color(0x85FFFFFF),
            chip = Color(0x1AFFFFFF),
            segOn = Color(0x33FFFFFF),
            tabOn = Color(0x33FFFFFF),
            tabInk = Color(0xDBF6F4FF),
            accent = Color(0xFFFFD3B0),
            onAccent = Color(0xFF1A1C3B),
            accentInk = Color(0xFFFFCDA6),
            dismiss = Color(0xFFFFF1E3),
            onDismiss = Color(0xFF1A1C3B),
            onDismiss2 = Color(0xFF41456F),
            group = Color(0xFFDCD0FF),
            warn = Color(0xFFFFCF7A),
            danger = Color(0xFFFFCBC4),
            dangerSolid = Color(0xFFFFB4AA),
            onDanger = Color(0xFF3A0A06),
            ok = Color(0xFFA6E8C6),
            knobOff = Color(0xE0FFFFFF),
            arcA = Color(0xFFA99BFF),
            arcB = Color(0xFFFFC59A),
            dialTrack = Color(0x42FFFFFF),
            dialTick = Color(0x57FFFFFF),
            focus = Color(0xFFFFD3B0),
            ripple = Color(0x29FFFFFF),
            glassSolid = Color(0xB8101230),
            glassStrongSolid = Color(0xCC0E102A),
            barSolid = Color(0xF010122E),
            sheetSolid = Color(0xFA141636),
            shadow = Shadow(10.dp, 30.dp, Color(0x2E000000)),
            shadowFloat = Shadow(12.dp, 30.dp, Color(0x2E000000)),
            shadowSheet = Shadow(-10.dp, 40.dp, Color(0x40000000)),
        )
        val light = ThemeColors(
            name = "light",
            ink = Color(0xFF151A38),
            ink2 = Color(0xFF394066),
            ink3 = Color(0xFF454D72),
            glass = Color(0x8FFFFFFF),
            glassHi = Color(0xE6FFFFFF),
            glassStrong = Color(0xC7FFFFFF),
            bar = Color(0xD6FFFFFF),
            sheet = Color(0xF0FCFAFF),
            scrim = Color(0x4D1C2046),
            dialog = Color(0xFAFCFAFF),
            line = Color(0xCCFFFFFF),
            lineStrong = Color(0x94151A38),
            chip = Color(0x12151A38),
            segOn = Color(0xF2FFFFFF),
            tabOn = Color(0x2423285A),
            tabInk = Color(0xFF535A7E),
            accent = Color(0xFF23285A),
            onAccent = Color(0xFFFFFFFF),
            accentInk = Color(0xFF7A3710),
            dismiss = Color(0xFF23285A),
            onDismiss = Color(0xFFFFFFFF),
            onDismiss2 = Color(0xFFD9DCF2),
            group = Color(0xFF4A35A6),
            warn = Color(0xFF6E4100),
            danger = Color(0xFF8F1D16),
            dangerSolid = Color(0xFF8F1D16),
            onDanger = Color(0xFFFFFFFF),
            ok = Color(0xFF17583B),
            knobOff = Color(0xFFFFFFFF),
            arcA = Color(0xFF6A5BD0),
            arcB = Color(0xFFE0814A),
            dialTrack = Color(0x38151A38),
            dialTick = Color(0x57151A38),
            focus = Color(0xFF23285A),
            ripple = Color(0x1F151A38),
            glassSolid = Color(0xD6FFFFFF),
            glassStrongSolid = Color(0xE6FFFFFF),
            barSolid = Color(0xF2FFFFFF),
            sheetSolid = Color(0xFCFCFAFF),
            shadow = Shadow(10.dp, 30.dp, Color(0x1A28346E)),
            shadowFloat = Shadow(12.dp, 30.dp, Color(0x2428346E)),
            shadowSheet = Shadow(-10.dp, 40.dp, Color(0x2928346E)),
        )
    }

    object Type {
        val fontFamilies: List<String> = listOf("PretendardV", "Pretendard Variable", "Pretendard", "system-ui", "-apple-system", "Apple SD Gothic Neo", "Noto Sans KR", "Malgun Gothic", "sans-serif")
        val fsRing = 100.sp
        val fsRingMax = 128.dp
        val fsDial = 64.sp
        val fsDialMax = 80.dp
        val fsDialMd = 52.sp
        val fsDialMdMax = 68.dp
        val fsCard = 44.sp
        val fsCardMax = 60.dp
        val fsRow = 28.sp
        val fsRowMax = 40.dp
        val fsTitleXl = 34.sp
        val fsTitleL = 32.sp
        val fsTitleM = 22.sp
        val fsTitleS = 18.sp
        val fsBody = 16.sp
        val fsBodyS = 15.sp
        val fsLabel = 14.sp
        val fsCaption = 13.sp
        val fsMicro = 12.sp
        const val fwNum: Int = 200
        const val fwNumRing: Int = 180
        const val fwRegular: Int = 400
        const val fwMedium: Int = 550
        const val fwStrong: Int = 650
    }

    object Spacing {
        val sp1 = 4.dp
        val sp2 = 8.dp
        val sp3 = 12.dp
        val sp4 = 16.dp
        val sp5 = 20.dp
        val sp6 = 24.dp
        val sp7 = 28.dp
        val sp8 = 32.dp
        val gutter = 20.dp
    }

    object Radius {
        val rField = 18.dp
        val rCard = 26.dp
        val rGroup = 28.dp
        val rSheet = 32.dp
        val rDialog = 28.dp
        val rPill = 999.dp
    }

    object Size {
        val touch = 48.dp
    }

    object Blur {
        val blurGlass = 22.dp
        val blurButton = 18.dp
        val blurChip = 16.dp
        val blurDay = 14.dp
        val blurTabbar = 26.dp
        val blurSheet = 30.dp
        val blurSnackbar = 24.dp
    }

    /** Backdrop of a glass surface: CSS `blur(<blur>px) saturate(<saturation × 100>%)`; blur is a Gaussian standard deviation. */
    data class BackdropStyle(val blur: Dp, val saturation: Float)

    object Backdrop {
        val glass = BackdropStyle(22.dp, 1.4f)
        val snooze = BackdropStyle(22.dp, 1f)
        val button = BackdropStyle(18.dp, 1f)
        val chip = BackdropStyle(16.dp, 1f)
        val day = BackdropStyle(14.dp, 1f)
        val tabbar = BackdropStyle(26.dp, 1.5f)
        val sheet = BackdropStyle(30.dp, 1.5f)
        val snackbar = BackdropStyle(24.dp, 1f)
        val banner = BackdropStyle(24.dp, 1f)
    }

    /** Group orbs: light → mid → deep per stored colour index; [examples] follow tokens.json orb.fallback (tests). */
    object Orb {
        val palette: List<List<Color>> = listOf(
            listOf(Color(0xFFFFE3CF), Color(0xFFF09A8C), Color(0xFF5A3F8C)),
            listOf(Color(0xFFE2E8FF), Color(0xFF8FA2F5), Color(0xFF3A2F86)),
            listOf(Color(0xFFDDF7EA), Color(0xFF7CC9B0), Color(0xFF2C5C7A)),
            listOf(Color(0xFFFFF0C4), Color(0xFFF2A65A), Color(0xFF7A3E58)),
            listOf(Color(0xFFFBE0F0), Color(0xFFD98BC0), Color(0xFF4D2E6B)),
            listOf(Color(0xFFE6F1FF), Color(0xFF7FB0E8), Color(0xFF24456E)),
        )
        data class Example(val groupId: String, val color: Int?, val index: Int)
        val examples: List<Example> = listOf(
            Example("00000000-0000-4000-8000-00000000abcd", 3, 3),
            Example("00000000-0000-4000-8000-00000000abcd", null, 1),
            Example("00000000-0000-4000-8000-00000000ABCD", 9, 1),
            Example("7c9e6679-7425-40de-944b-e07fc1f90ae7", null, 1),
            Example("00000000-0000-4000-8000-000000000005", -1, 5),
            Example("g-camp", null, 4),
            Example("zzz", null, 0),
        )
    }

    data class Spring(val response: Float, val dampingRatio: Float) {
        val stiffness: Float get() = (2 * PI / response).let { (it * it).toFloat() }
    }

    object Motion {
        val ease = CubicBezierEasing(0.2f, 0f, 0f, 1f)
        val easeOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
        val nav = Spring(0.46f, 1f)
        val sheet = Spring(0.52f, 0.82f)
        val morph = Spring(0.42f, 0.9f)
        val shared = Spring(0.42f, 0.9f)
        val tab = Spring(0.4f, 0.78f)
        val seg = Spring(0.34f, 0.86f)
        val knob = Spring(0.3f, 0.68f)
        val rise = Spring(0.5f, 0.86f)
        val pop = Spring(0.36f, 0.64f)
        val press = Spring(0.28f, 0.6f)
        val back = Spring(0.32f, 0.9f)
        val status = Spring(0.38f, 0.62f)
    }
}
