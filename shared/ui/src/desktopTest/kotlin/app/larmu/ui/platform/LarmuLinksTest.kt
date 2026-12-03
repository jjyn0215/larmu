package app.larmu.ui.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
        for (url in listOf(LarmuLinks.privacy("ko"), LarmuLinks.terms("en"), LarmuLinks.CONTACT, "https://larmu.app", "https://larmu.app:443/a?b#c")) {
            assertEquals(url, LarmuLinks.check(url)?.url, url)
        }
        for (url in listOf("http://larmu.app/", "file:///etc/passwd", "javascript:alert(1)", "intent://x#Intent;end", "larmu://pair",
            "https:///x", "https://", "mailto:", "mailto:a", " https://larmu.app/", "https://larmu.app/ x", "content://a/b", "", ":", "https")) {
            assertNull(LarmuLinks.check(url), url)
        }
        assertTrue(LarmuLinks.check(LarmuLinks.CONTACT)!!.isMail)
        assertFalse(LarmuLinks.check(LarmuLinks.privacy("ko"))!!.isMail)
    }

    /**
     * Review (legal-followup) L: the check hands on the scheme in lower case, so Android's `mailto`/`https` intent filters
     * (which compare it as it is) and the desktop's mail branch take `MAILTO:` and `HTTPS:` as the links they are. The rest
     * stays as written. Only ASCII letters make a scheme: `ſ` (long s) and `K` (Kelvin) are no `s` and `k`.
     */
    @Test fun theSchemeComesOutInLowerCase() {
        assertEquals("mailto:${LarmuLinks.CONTACT_EMAIL}", LarmuLinks.check("MAILTO:${LarmuLinks.CONTACT_EMAIL}")?.url)
        assertEquals(true, LarmuLinks.check("MailTo:A.B@Larmu.App?Subject=Hi")?.isMail)
        assertEquals("mailto:A.B@Larmu.App?Subject=Hi", LarmuLinks.check("MailTo:A.B@Larmu.App?Subject=Hi")?.url)
        assertEquals("https://Larmu.App/EN/Privacy/?Q=A#B", LarmuLinks.check("HTTPS://Larmu.App/EN/Privacy/?Q=A#B")?.url)
        assertEquals(false, LarmuLinks.check("hTtPs://larmu.app/")?.isMail)
        for (url in listOf("http\u017f://larmu.app/", "\u017fttps://larmu.app/", "mailto:a@\u212alarmu.app", "https://\u212alarmu.app/", "MA\u0130LTO:a@larmu.app")) {
            assertNull(LarmuLinks.check(url), url)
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
            assertEquals(url, LarmuLinks.check(url)?.url, url)
            java.net.URI(url) // parses, as the desktop port does
        }
        for (url in bad) assertNull(LarmuLinks.check(url), url) // stricter than java.net.URI in places (brackets, userinfo), never looser
    }

    @Test fun aHeadlessDesktopOpensNothing() = kotlinx.coroutines.runBlocking {
        // The desktop tests run headless (build.gradle.kts): without xdg-open, AWT has nothing to open a page or a mail with.
        assertEquals(false, DesktopLinkPort(DesktopLinkPort.newScope(), xdgOpen = { null }).open(LarmuLinks.check("https://larmu.app/privacy/")!!).await())
        assertEquals(false, DesktopLinkPort(DesktopLinkPort.newScope(), xdgOpen = { null }).open(LarmuLinks.check(LarmuLinks.CONTACT)!!).await())
        assertEquals(false, LinkPort.None.open(LarmuLinks.check(LarmuLinks.CONTACT)!!).await())
    }
}
