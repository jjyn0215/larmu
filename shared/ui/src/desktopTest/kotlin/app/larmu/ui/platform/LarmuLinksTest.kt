package app.larmu.ui.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The pages and the address the app opens (docs/legal): the same as the site's. */
class LarmuLinksTest {
    @Test fun thePoliciesAreKoreanForKoAndEnglishForEveryOtherLanguage() {
        assertEquals("https://larmu.app/privacy/", LarmuLinks.privacy("ko"))
        assertEquals("https://larmu.app/terms/", LarmuLinks.terms("ko-KR"))
        for (tag in listOf("en", "en-US", "ja", "ja-JP", "zh-Hans", "es", "de", "fr", "")) {
            assertEquals("https://larmu.app/en/privacy/", LarmuLinks.privacy(tag), tag)
            assertEquals("https://larmu.app/en/terms/", LarmuLinks.terms(tag), tag)
        }
    }

    @Test fun theContactIsTheAddressTheSitePublishes() {
        val json = File(System.getProperty("larmu.operatorJson") ?: "../../web/src/operator.json").readText()
        val email = Regex(""""email"\s*:\s*"([^"]+)"""").find(json)!!.groupValues[1]
        assertEquals(email, LarmuLinks.CONTACT_EMAIL)
        assertEquals("mailto:$email", LarmuLinks.CONTACT)
    }

    @Test fun aHeadlessDesktopOpensNothing() {
        // The desktop tests run headless (build.gradle.kts): nothing to open a page or a mail with.
        assertEquals(false, DesktopLinkPort().open("https://larmu.app/privacy/"))
        assertEquals(false, LinkPort.None.open(LarmuLinks.CONTACT))
    }
}
