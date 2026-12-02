package app.larmu.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.intl.Locale
import app.larmu.ui.text.LanguageTags
import androidx.compose.ui.text.style.TextAlign
import app.larmu.ui.components.larmuIndication
import app.larmu.ui.glass.GlassState
import app.larmu.ui.glass.LocalGlass
import app.larmu.ui.platform.LocalPlatformPorts

/**
 * The sky being drawn: its stage after [SkyTokens.skyOf], the theme and the animated colours. [colors] is state that
 * changes every frame of a transition: read it while drawing (SkyBackground, [LiveColors]), not in composition.
 */
@Stable
class SkyState(val stage: SkyStage, val theme: SkyTheme, val colors: State<SkyColors>)

val LocalSky = compositionLocalOf { SkyState(SkyStage.NIGHT, SkyTheme.DARK, mutableStateOf(SkyColors.of(SkyStage.NIGHT, appColors(SkyTheme.DARK, blur = false)))) }

/**
 * The ink and glass colours that move with the sky, as [ColorProducer]s read at draw time (BasicText, glass, canvases):
 * a 1.1–2 s sky transition then redraws without recomposing every text and component (P5 review M4). The instance is
 * the same for the whole theme, so passing it never invalidates anything.
 */
@Stable
class LiveColors internal constructor(private val state: State<SkyColors>) {
    /** Current animated values; call from a draw block. */
    val sky: SkyColors get() = state.value
    val ink = ColorProducer { state.value.ink }
    val ink2 = ColorProducer { state.value.ink2 }
    val ink3 = ColorProducer { state.value.ink3 }
    val glass = ColorProducer { state.value.glass }
    val line = ColorProducer { state.value.line }
}

val LocalLiveColors = staticCompositionLocalOf { LiveColors(mutableStateOf(SkyColors.of(SkyStage.NIGHT, appColors(SkyTheme.DARK, blur = false)))) }

/**
 * Larmu theme (design/final 시안 A): sky stage → sky and ink, glass blur from the platform port ([LocalPlatformPorts]
 * `glass`; solid tokens when it says no), Pretendard type, ripple and reduced motion. A stage change moves the sky and ink
 * along the clockwise path ([direction] for the dial), a theme change in 420 ms, reduced motion in 200 ms.
 * [LocalAppColors] holds the target theme (it changes once, when the theme flips); the moving ink/glass/line values are
 * [LocalLiveColors] and [LocalSky] state, read while drawing.
 */
@Composable
fun LarmuTheme(
    stage: SkyStage,
    mode: ThemeMode = ThemeMode.FOLLOW_SKY,
    reduceMotion: Boolean = false,
    direction: Int = 0,
    fontFamily: FontFamily = pretendardFamily(),
    content: @Composable () -> Unit,
) {
    val capability = LocalPlatformPorts.current.glass
    val blur = capability.blurAvailable()
    val sky = SkyTokens.skyOf(stage, mode)
    val theme = SkyTokens.themeOf(stage, mode)
    val skyColors = animateSky(sky, theme, mode, blur, reduceMotion, direction)
    val live = remember(skyColors) { LiveColors(skyColors) }
    val colors = remember(theme, blur) { appColors(theme, blur) }
    val glass = remember(blur, capability) { GlassState(blur, capability) }
    val tag = Locale.current.toLanguageTag()
    val typography = remember(fontFamily, tag) { typographyFor(fontFamily, tag) }
    val selection = remember(colors.accent) { TextSelectionColors(handleColor = colors.accent, backgroundColor = colors.accent.copy(alpha = 0.4f)) }
    CompositionLocalProvider(
        LocalAppColors provides colors,
        LocalSky provides remember(sky, theme, skyColors) { SkyState(sky, theme, skyColors) },
        LocalLiveColors provides live,
        LocalAppTypography provides typography,
        LocalReduceMotion provides reduceMotion,
        LocalGlass provides glass,
        LocalIndication provides larmuIndication(colors.ripple, reduceMotion),
        LocalTextSelectionColors provides selection,
        content = content,
    )
}

/**
 * The type for the UI language [tag]: CJK languages (languages.json font "system") set text in the system font, which has
 * their characters and glyph forms; numerals, dial labels and the wordmark stay [fontFamily] (Pretendard).
 */
fun typographyFor(fontFamily: FontFamily, tag: String?, available: Collection<String> = app.larmu.ui.contract.LarmuLanguages.ids): AppTypography =
    AppTypography(if (LanguageTags.systemFont(tag, available)) FontFamily.Default else fontFamily, numeralFamily = fontFamily)

/** The animated sky as state (not read here, so the theme itself does not recompose per frame). */
@Composable
private fun animateSky(sky: SkyStage, theme: SkyTheme, mode: ThemeMode, blur: Boolean, reduceMotion: Boolean, direction: Int): State<SkyColors> {
    val target = SkyColors.of(sky, appColors(theme, blur))
    val state = remember { mutableStateOf(target) }
    var shown by state
    val last = remember { arrayOf<Any>(sky, mode, blur) }
    LaunchedEffect(sky, mode, blur) {
        val (lastSky, lastMode, lastBlur) = Triple(last[0] as SkyStage, last[1] as ThemeMode, last[2] as Boolean)
        last[0] = sky; last[1] = mode; last[2] = blur
        val start = shown
        val plan: Triple<List<SkyColors>, Int, Easing>? = when {
            lastSky == sky && lastMode == mode && lastBlur == blur -> null // first composition
            reduceMotion -> Triple(listOf(start, target), SkyTokens.REDUCED_MILLIS, LinearEasing)
            lastBlur != blur && lastSky == sky && lastMode == mode -> null // glass tokens swap at once (css data-noblur)
            lastMode != mode || lastSky == sky -> Triple(listOf(start, target), SkyTokens.THEME_CHANGE_MILLIS, SkyTokens.easing)
            else -> {
                val path = SkyTokens.path(lastSky, sky, direction)
                val frames = listOf(start) + path.drop(1).map { SkyColors.of(it, appColors(SkyTokens.themeOf(it, mode), blur)) }
                Triple(frames, SkyTokens.stageChangeMillis(path.size), SkyTokens.easing)
            }
        }
        if (plan == null) { shown = target; return@LaunchedEffect }
        val (frames, millis, easing) = plan
        Animatable(0f).animateTo(1f, tween(millis, easing = easing)) { shown = SkyTokens.along(frames, value) }
        shown = target
    }
    return state
}

/**
 * Text in the theme ink (foundation has no content colour); user input goes through here as plain text too. [color] is
 * read at draw time: pass a [LiveColors] role to follow the sky, or `{ colors.accentInk }` for a fixed token.
 */
@Composable
fun AppText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalAppTypography.current.body,
    color: ColorProducer = LocalLiveColors.current.ink,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
    BasicText(text, modifier, if (textAlign == null) style else style.copy(textAlign = textAlign), maxLines = maxLines, color = color)
}
