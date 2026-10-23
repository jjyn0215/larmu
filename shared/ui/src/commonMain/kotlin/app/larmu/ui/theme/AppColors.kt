package app.larmu.ui.theme

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import app.larmu.ui.contract.LarmuTokens

/**
 * Theme colours (design/final 테마 색): the generated token set for dark or light, with the glass tokens already swapped for
 * their solid fallbacks when blur is off (API 29–30, low-RAM, battery saver; [LarmuTokens.ThemeColors.withoutBlur]).
 * Names follow the CSS custom properties (`--ink-2` → `ink2`).
 */
typealias AppColors = LarmuTokens.ThemeColors

fun appColors(theme: SkyTheme, blur: Boolean): AppColors {
    val base = if (theme == SkyTheme.LIGHT) LarmuTokens.Theme.light else LarmuTokens.Theme.dark
    return if (blur) base else base.withoutBlur()
}

val AppColors.isLight: Boolean get() = name == "light"

/**
 * Switch knob when off. Dark uses `--knob-off`; light draws it in this fixed slate instead of the white token
 * (design/final css/app.css `.skyhost[data-theme='light'] .sw::after`), so it keeps 3:1 against the light track.
 */
val AppColors.switchKnobOff: Color get() = if (isLight) Color(0xFF5A6185) else knobOff

/** Not static: ink and glass move with the sky, and only the readers should recompose while they do. */
val LocalAppColors = compositionLocalOf<AppColors> { appColors(SkyTheme.DARK, blur = false) }
