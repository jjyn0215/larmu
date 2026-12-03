package app.larmu.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toJavaLocalDate
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.ColorMatrix
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * Desktop ports that are UI only (M10 L5): the JVM locale's formats, Skia glass and the window's back keys. The desktop app
 * (`:desktopApp`) wires them with its engine- and server-backed ports.
 */

/**
 * java.time with the JVM default locale (what Compose MP strings follow on desktop). JDK 17 has no CLDR skeletons, so the two
 * date styles use the patterns Android's skeletons give, per app language ([DATE_PATTERNS]). 12/24 and the week's first day
 * come from the locale.
 */
class DesktopLocaleFormat(private val locale: () -> Locale = { Locale.getDefault() }) : LocaleFormat {
    override fun is24Hour(): Boolean {
        val pattern = (DateFormat.getTimeInstance(DateFormat.SHORT, locale()) as? SimpleDateFormat)?.toPattern() ?: return true
        return 'H' in pattern || 'k' in pattern
    }

    override fun firstDayOfWeek(): DayOfWeek = DayOfWeek(WeekFields.of(locale()).firstDayOfWeek.value)

    override fun formatDate(date: LocalDate, style: DateStyle): String {
        val l = locale()
        val (long, short) = DATE_PATTERNS.getValue(app.larmu.ui.text.LanguageTags.resolve(l.toLanguageTag(), DATE_PATTERNS.keys) ?: "en")
        val pattern = when (style) {
            DateStyle.WEEKDAY_LONG -> long
            DateStyle.WEEKDAY_SHORT -> short
        }
        return DateTimeFormatter.ofPattern(pattern, l).format(date.toJavaLocalDate())
    }

    companion object {
        /**
         * Date patterns (weekday long, weekday short) per app language, as Android's CLDR skeletons (`MMMMEEEEd`, `MMMEd`) give
         * them — the JVM has no skeleton API before Java 19 and the desktop has no ICU4J (docs/i18n-plan.md 2.5). Another
         * system language takes en's.
         */
        val DATE_PATTERNS: Map<String, Pair<String, String>> = mapOf(
            "ko" to ("MMM d일 EEEE" to "MMM d일 (E)"),
            "en" to ("EEEE, MMM d" to "EEE, MMM d"),
            "ja" to ("M月d日EEEE" to "M月d日(E)"),
            "zh-Hans" to ("M月d日EEEE" to "M月d日E"),
            "zh-Hant" to ("M月d日 EEEE" to "M月d日 E"),
            "es" to ("EEEE, d 'de' MMMM" to "EEE, d MMM"),
            "de" to ("EEEE, d. MMMM" to "EEE, d. MMM"),
            "fr" to ("EEEE d MMMM" to "EEE d MMM"),
        )
    }

    override fun weekdayShort(day: DayOfWeek): String = java.time.DayOfWeek.of(day.isoDayNumber).getDisplayName(TextStyle.SHORT, locale())

    override fun weekdayLong(day: DayOfWeek): String = java.time.DayOfWeek.of(day.isoDayNumber).getDisplayName(TextStyle.FULL, locale())

    /** The city of the IANA ID (JDK 17 has no exemplar city names): `Asia/Seoul` → Seoul. */
    override fun zoneName(zoneId: String): String = zoneId.substringAfterLast('/').replace('_', ' ')

    override fun countryName(code: String): String =
        runCatching { Locale.Builder().setRegion(code).build().getDisplayCountry(locale()) }.getOrNull()?.ifBlank { null } ?: code
}

/**
 * Skia blurs on every desktop (no battery saver to follow): CSS `blur(r) saturate(s)` as an image filter chain — the blur
 * first, then the saturation matrix Android's `ColorMatrix.setSaturation` uses.
 */
class DesktopGlassCapability : GlassCapability {
    override fun blurAvailable(): Boolean = true

    override fun backdropEffect(blurRadiusPx: Float, saturation: Float): RenderEffect? {
        // Skiko's radius → sigma (GlassPolicy.renderEffectRadius is its inverse).
        val sigma = if (blurRadiusPx <= 0f) 0f else 0.57735f * blurRadiusPx + 0.5f
        val blur = ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP)
        if (saturation == 1f) return blur.asComposeRenderEffect()
        return ImageFilter.makeColorFilter(ColorFilter.makeMatrix(saturationMatrix(saturation)), blur, null).asComposeRenderEffect()
    }

    companion object {
        /** Android's `ColorMatrix.setSaturation` (luma weights 0.213, 0.715, 0.072). */
        fun saturationMatrix(s: Float): ColorMatrix {
            val inv = 1f - s
            val r = 0.213f * inv; val g = 0.715f * inv; val b = 0.072f * inv
            return ColorMatrix(
                r + s, g, b, 0f, 0f,
                r, g + s, b, 0f, 0f,
                r, g, b + s, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
        }
    }
}

/**
 * Back on the desktop (plan §7): Esc, Alt+← and the mouse back button reach the innermost enabled [Handler], as Android's
 * back dispatcher does. The window calls [back]; there is no gesture, so the app draws its own back arrow ([drawsBackArrow]
 * stays false).
 */
class DesktopBackPort : BackPort {
    private class Entry(var enabled: Boolean, var onBack: () -> Unit)
    private val stack = mutableListOf<Entry>()

    /** The window's back key or button: true when a handler took it. */
    fun back(): Boolean {
        val entry = synchronized(stack) { stack.lastOrNull { it.enabled } } ?: return false
        entry.onBack()
        return true
    }

    @Composable
    override fun Handler(enabled: Boolean, onBack: () -> Unit) {
        val current = rememberUpdatedState(onBack)
        val entry = remember { Entry(enabled) { current.value() } }
        entry.enabled = enabled
        DisposableEffect(entry) {
            synchronized(stack) { stack += entry }
            onDispose { synchronized(stack) { stack -= entry } }
        }
    }
}
