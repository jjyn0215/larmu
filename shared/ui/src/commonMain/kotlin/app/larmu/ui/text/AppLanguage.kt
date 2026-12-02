package app.larmu.ui.text

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * A language change without a new window (lang-flicker, 2026-12-02: Android recreated the activity for it and showed black
 * for a few frames before the new one drew — S24+ report; J2 Pro 11 ~0.5–0.8 s, WayDroid 13 ~80 ms). Compose resources
 * read the platform's default locale when a string is composed, so after a change nothing showed it until composed again.
 * [tag] is the language shown (a BCP 47 tag); the caller sets the platform default to it first. A new [tag] composes
 * everything below again — the local is static, so nothing below skips, sub-compositions (lazy items, popups) included —
 * with what it remembers kept: the open screen, its scroll, the navigation.
 */
@Composable
fun ProvideAppLanguage(tag: String, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalAppLanguage provides tag, content = content)

private val LocalAppLanguage = staticCompositionLocalOf { "" }
