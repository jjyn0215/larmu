package app.larmu.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import app.larmu.ui.contract.LarmuTokens.Type
import app.larmu.ui.resources.PretendardVariable
import app.larmu.ui.resources.Res
import org.jetbrains.compose.resources.Font

/** Every weight the design uses (numerals 180/200, body 400–550, titles 600–650, first start 300, snackbar action 700). */
val PretendardWeights = listOf(180, 200, 300, 400, 500, 550, 600, 650, 700)

/**
 * Pretendard Variable (SIL OFL 1.1, files/licenses/Pretendard-OFL.txt) as one family entry per used weight on the `wght`
 * axis. Android reads it from APK assets; desktop loads it asynchronously (tests pass a preloaded family instead).
 */
@Composable
fun pretendardFamily(): FontFamily = FontFamily(
    PretendardWeights.map { w -> Font(Res.font.PretendardVariable, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w))) },
)

/** Large thin numerals: CSS `min(<rem>, <px>)` caps (tokens.json typography.size maxPx). */
enum class Numeral(val size: TextUnit, val max: Dp, val weight: Int) {
    RING(Type.fsRing, Type.fsRingMax, Type.fwNumRing),
    DIAL(Type.fsDial, Type.fsDialMax, Type.fwNum),
    DIAL_MD(Type.fsDialMd, Type.fsDialMdMax, Type.fwNum),
    CARD(Type.fsCard, Type.fsCardMax, Type.fwNum),
    ROW(Type.fsRow, Type.fsRowMax, Type.fwNum),
}

/**
 * Text styles of design/final 타이포 (rem = sp). Colours are not part of a style: components take ink from the theme.
 * [fontFamily] sets the text; [numeralFamily] the big time digits, dial labels and the wordmark, which stay Pretendard when
 * a CJK language sets its text in the system font (languages.json `font`, docs/i18n-plan.md 2.6).
 */
@Immutable
data class AppTypography(
    val fontFamily: FontFamily,
    val numeralFamily: FontFamily = fontFamily,
    /** 첫 시작 headline (300; the emphasised part is 650). */
    val titleXl: TextStyle = style(fontFamily, Type.fsTitleXl, 300, lineHeight = 1.22, letterSpacing = -0.03),
    /** Tab titles. */
    val titleL: TextStyle = style(fontFamily, Type.fsTitleL, 600, lineHeight = 1.25, letterSpacing = -0.02),
    /** Sheet titles, ringing alarm name. */
    val titleM: TextStyle = style(fontFamily, Type.fsTitleM, Type.fwStrong, lineHeight = 1.3, letterSpacing = -0.02),
    /** Dialog title (css `.dialog h2` 1.25rem / 650). */
    val dialogTitle: TextStyle = style(fontFamily, Type.fsBody * 1.25f, Type.fwStrong, lineHeight = 1.3),
    /** App bar and card names. */
    val titleS: TextStyle = style(fontFamily, Type.fsTitleS, 600, lineHeight = 1.3, letterSpacing = -0.01),
    val body: TextStyle = style(fontFamily, Type.fsBody, Type.fwRegular, lineHeight = 1.45),
    val bodyStrong: TextStyle = style(fontFamily, Type.fsBody, Type.fwMedium, lineHeight = 1.35),
    val bodyS: TextStyle = style(fontFamily, Type.fsBodyS, Type.fwRegular, lineHeight = 1.55),
    val label: TextStyle = style(fontFamily, Type.fsLabel, 600, lineHeight = 1.4),
    val caption: TextStyle = style(fontFamily, Type.fsCaption, 500, lineHeight = 1.25),
    val micro: TextStyle = style(fontFamily, Type.fsMicro, 500, lineHeight = 1.3),
    /** Buttons (css `.btn` 1rem / 600 / 1.25). */
    val button: TextStyle = style(fontFamily, Type.fsBody, 600, lineHeight = 1.25, letterSpacing = -0.005),
) {
    /** A numeral style capped at its dp maximum, so 200% font scale grows it less (non-linear like Android 14). */
    @Composable
    fun numeral(kind: Numeral): TextStyle {
        val density = LocalDensity.current
        val size = with(density) { if (kind.size.toDp() > kind.max) kind.max.toSp() else kind.size }
        return style(numeralFamily, size, kind.weight, lineHeight = 1.1, letterSpacing = -0.02).copy(fontFeatureSettings = "tnum")
    }

    companion object {
        private fun style(family: FontFamily, size: TextUnit, weight: Int, lineHeight: Double, letterSpacing: Double = 0.0) = TextStyle(
            fontFamily = family, fontSize = size, fontWeight = FontWeight(weight), lineHeight = lineHeight.em, letterSpacing = letterSpacing.em,
        )
    }
}

val LocalAppTypography = staticCompositionLocalOf { AppTypography(FontFamily.Default) }
