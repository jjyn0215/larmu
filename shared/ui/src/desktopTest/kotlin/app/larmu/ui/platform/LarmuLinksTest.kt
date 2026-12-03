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

    /** Review (legal-followup) L: the common check takes only what java.net.URI parses, so Android and the desktop agree. */
    @Test fun whatIsOpenableIsAUriOnEveryPlatform() {
        val good = listOf("https://larmu.app/a%20b", "https://larmu.app/%E2%9C%93?q=%2F#top", "https://sub.larmu.app:8443/a/b;c?d=e&f=g#h/i?",
            "https://larmu.app?x=1", "https://larmu.app#x", "mailto:a.b+c@larmu.app", "mailto:a@larmu.app?subject=Hi%20there")
        val bad = listOf("https://larmu.app/%", "https://larmu.app/%4", "https://larmu.app/%zz", "https://larmu.app/a%g0", "https://larmu.app/a#b#c",
            "https://larmu.app/<x>", "https://larmu.app/a|b", "https://larmu.app/a\"b", "https://larmu.app/{x}", "https://larmu.app/a^b", "https://larmu.app/a`b",
            "https://larmu.app/a\\b", "https://larmu.app/[x]", "https://larmu.app/\u00e9", "https://-larmu.app/", "https://larmu-.app/", "https://larmu..app/",
            "https://.larmu.app/", "https://larmu.app:/", "https://user@larmu.app/", "mailto:a%@larmu.app", "mailto:a@b@c", "mailto:a b@c", "mailto:a@larmu.app#x")
        for (url in good) {
            assertEquals(true, LarmuLinks.openable(url), url)
            java.net.URI(url) // parses, as the desktop port does
        }
        for (url in bad) assertEquals(false, LarmuLinks.openable(url), url) // stricter than java.net.URI in places (brackets, userinfo), never looser
    }

    @Test fun aHeadlessDesktopOpensNothing() = kotlinx.coroutines.runBlocking {
        // The desktop tests run headless (build.gradle.kts): without xdg-open, AWT has nothing to open a page or a mail with.
        assertEquals(false, DesktopLinkPort(launch = { null }).open("https://larmu.app/privacy/"))
        assertEquals(false, DesktopLinkPort(launch = { null }).open(LarmuLinks.CONTACT))
        assertEquals(false, LinkPort.None.open(LarmuLinks.CONTACT))
    }
}
