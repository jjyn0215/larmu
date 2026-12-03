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

    @Test fun everyPortOpensHttpsPagesAndMailOnly() {
        for (url in listOf(LarmuLinks.privacy("ko"), LarmuLinks.terms("en"), LarmuLinks.CONTACT, "HTTPS://larmu.app", "https://larmu.app:443/a?b#c")) {
            assertEquals(true, LarmuLinks.openable(url), url)
        }
        for (url in listOf("http://larmu.app/", "file:///etc/passwd", "javascript:alert(1)", "intent://x#Intent;end", "larmu://pair",
            "https:///x", "https://", "mailto:", "mailto:a", " https://larmu.app/", "https://larmu.app/ x", "content://a/b")) {
            assertEquals(false, LarmuLinks.openable(url), url)
        }
    }

    @Test fun aHeadlessDesktopOpensNothing() {
        // The desktop tests run headless (build.gradle.kts): without xdg-open, AWT has nothing to open a page or a mail with.
        assertEquals(false, DesktopLinkPort(launch = { null }).open("https://larmu.app/privacy/"))
        assertEquals(false, DesktopLinkPort(launch = { null }).open(LarmuLinks.CONTACT))
        assertEquals(false, LinkPort.None.open(LarmuLinks.CONTACT))
    }
}
