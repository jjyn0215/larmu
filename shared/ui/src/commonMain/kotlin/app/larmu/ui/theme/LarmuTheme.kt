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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import app.larmu.ui.components.larmuIndication
import app.larmu.ui.glass.GlassState
import app.larmu.ui.glass.LocalGlass
import app.larmu.ui.platform.LocalPlatformPorts

/** The sky being drawn: its stage after [SkyTokens.skyOf], the theme and the animated colours. */
@Immutable
data class SkyState(val stage: SkyStage, val theme: SkyTheme, val colors: SkyColors)

val LocalSky = compositionLocalOf { SkyState(SkyStage.NIGHT, SkyTheme.DARK, SkyColors.of(SkyStage.NIGHT, appColors(SkyTheme.DARK, blur = false))) }

/**
 * Larmu theme (design/final 시안 A): sky stage → sky and ink, glass blur from the platform port ([LocalPlatformPorts]
 * `glass`; solid tokens when it says no), Pretendard type, ripple and reduced motion. A stage change moves the sky and ink
 * along the clockwise path ([direction] for the dial), a theme change in 420 ms, reduced motion in 200 ms.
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
    val colors = appColors(theme, blur).copy(ink = skyColors.ink, ink2 = skyColors.ink2, ink3 = skyColors.ink3, glass = skyColors.glass, line = skyColors.line)
    val glass = remember(blur, capability) { GlassState(blur, capability) }
    val typography = remember(fontFamily) { AppTypography(fontFamily) }
    val selection = remember(colors.accent) { TextSelectionColors(handleColor = colors.accent, backgroundColor = colors.accent.copy(alpha = 0.4f)) }
    CompositionLocalProvider(
        LocalAppColors provides colors,
        LocalSky provides SkyState(sky, theme, skyColors),
        LocalAppTypography provides typography,
        LocalReduceMotion provides reduceMotion,
        LocalGlass provides glass,
        LocalIndication provides larmuIndication(colors.ripple, reduceMotion),
        LocalTextSelectionColors provides selection,
        content = content,
    )
}

@Composable
private fun animateSky(sky: SkyStage, theme: SkyTheme, mode: ThemeMode, blur: Boolean, reduceMotion: Boolean, direction: Int): SkyColors {
    val target = SkyColors.of(sky, appColors(theme, blur))
    var shown by remember { mutableStateOf(target) }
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
    return shown
}

/** Text in the theme ink (foundation has no content colour); user input goes through here as plain text too. */
@Composable
fun AppText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalAppTypography.current.body,
    color: Color = LocalAppColors.current.ink,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
) {
    BasicText(text, modifier, style.copy(color = color, textAlign = textAlign ?: style.textAlign), maxLines = maxLines)
}
