package app.larmu.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import app.larmu.core.designsystem.token.LarmuTokens

/**
 * The app theme over the contract tokens (LarmuTokens, generated). R0 maps only Material's base roles from the night and day
 * stages; the sky, glass and the rest of the design (시안 A, native-migration-plan D4) come with the screens.
 */
@Composable
fun LarmuTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
}

private fun colors(dark: Boolean): ColorScheme {
    val theme = if (dark) LarmuTokens.Theme.dark else LarmuTokens.Theme.light
    val sky = if (dark) LarmuTokens.Sky.night else LarmuTokens.Sky.day
    val roles = if (dark) darkColorScheme() else lightColorScheme()
    return roles.copy(
        primary = theme.accent,
        onPrimary = theme.onAccent,
        background = sky.s1,
        onBackground = theme.ink,
        surface = sky.s2,
        onSurface = theme.ink,
        onSurfaceVariant = theme.ink2,
        outline = theme.line,
        error = theme.dangerSolid,
        onError = theme.onDanger,
    )
}

private val DarkColors = colors(dark = true)
private val LightColors = colors(dark = false)
