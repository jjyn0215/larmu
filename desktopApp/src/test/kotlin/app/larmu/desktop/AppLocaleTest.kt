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

    @Test fun textDirectionFollowsTheLocale() {
        assertEquals(LayoutDirection.Ltr, layoutDirection(Locale.KOREA))
        assertEquals(LayoutDirection.Rtl, layoutDirection(Locale.forLanguageTag("ar")))
    }
}
