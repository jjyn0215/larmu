package app.larmu.desktop

import androidx.compose.ui.unit.LayoutDirection
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * i18n S1 on the desktop (m10 merge): the chosen app language is applied as its platform tag ([appLocale]); nothing chosen, or a
 * language this build does not offer, follows the system — never a malformed or empty default locale.
 */
class AppLocaleTest {
    @Test fun aChosenLanguageIsItsPlatformTag() {
        assertEquals("ja", appLocale("ja", Locale.KOREA).toLanguageTag())
        assertEquals("ko", appLocale("ko-KR", Locale.US).toLanguageTag(), "a tag with a region is its app language")
        assertEquals("en", appLocale("en", Locale.JAPAN).toLanguageTag())
    }

    @Test fun noneOrOneNotOfferedFollowsTheSystem() {
        assertEquals(Locale.KOREA, appLocale(null, Locale.KOREA))
        assertEquals(Locale.US, appLocale("", Locale.US))
        assertEquals(Locale.US, appLocale("xx", Locale.US))
        assertEquals(Locale.JAPAN, appLocale(null, Locale.JAPAN))
    }

    /**
     * ubuntu-vm 0.1.1 showed "Dec 9일 Wed": the app's Korean pattern with English names, the package's runtime having no locale
     * data. Dates are the app language's throughout — pattern and names — for ko, ja and en, as the app applies them; the packaged
     * runtime is checked by --self-check ([SelfCheck.localeData]).
     */
    @Test fun datesAreInTheAppLanguageThroughout() {
        val day = kotlinx.datetime.LocalDate(2026, 12, 9) // a Wednesday
        fun dates(language: String) = app.larmu.ui.platform.DesktopLocaleFormat { appLocale(language, Locale.US) }.let { f ->
            listOf(f.formatDate(day, app.larmu.ui.platform.DateStyle.WEEKDAY_LONG), f.formatDate(day, app.larmu.ui.platform.DateStyle.WEEKDAY_SHORT),
                f.weekdayShort(kotlinx.datetime.DayOfWeek.WEDNESDAY))
        }
        assertEquals(listOf("12월 9일 수요일", "12월 9일 (수)", "수"), dates("ko"))
        assertEquals(listOf("12月9日水曜日", "12月9日(水)", "水"), dates("ja"))
        assertEquals(listOf("Wednesday, Dec 9", "Wed, Dec 9", "Wed"), dates("en"))
        kotlin.test.assertTrue(SelfCheck.localeData(), "this runtime has the languages' names")
    }

    @Test fun textDirectionFollowsTheLocale() {
        assertEquals(LayoutDirection.Ltr, layoutDirection(Locale.KOREA))
        assertEquals(LayoutDirection.Rtl, layoutDirection(Locale.forLanguageTag("ar")))
    }
}
