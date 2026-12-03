package app.larmu.ui.platform

import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Legal review M1: the desktop opens the policies and the contact with `xdg-open`, else AWT; https and mailto only. */
class DesktopLinkPortTest {
    private val launched = mutableListOf<String>()
    private val viaAwt = mutableListOf<URI>()

    private fun port(exit: Int?, awtOpens: Boolean = true) = DesktopLinkPort(
        launch = { url -> launched += url; exit?.let { ProcessBuilder("sh", "-c", "exit $it").start() } },
        awt = { uri -> viaAwt += uri; awtOpens },
        watch = { it.run() },
    )

    @Test fun xdgOpenComesFirstAndAwtIsNotAsked() {
        assertTrue(port(exit = 0).open(LarmuLinks.privacy("ko")))
        assertTrue(port(exit = 0).open(LarmuLinks.CONTACT))
        assertEquals(listOf(LarmuLinks.privacy("ko"), LarmuLinks.CONTACT), launched)
        assertEquals(emptyList(), viaAwt)
    }

    @Test fun xdgOpenFailingFallsBackToAwt() {
        assertTrue(port(exit = 3).open(LarmuLinks.terms("en")))
        assertEquals(listOf(URI(LarmuLinks.terms("en"))), viaAwt)
    }

    @Test fun noXdgOpenAsksAwtAndReportsItsAnswer() {
        assertTrue(port(exit = null).open(LarmuLinks.CONTACT))
        assertEquals(false, port(exit = null, awtOpens = false).open(LarmuLinks.CONTACT))
        assertEquals(listOf(URI(LarmuLinks.CONTACT), URI(LarmuLinks.CONTACT)), viaAwt)
    }

    @Test fun onlyHttpsAndMailtoAreOpened() {
        for (url in listOf("http://larmu.app/", "file:///etc/passwd", "javascript:alert(1)", "intent://x", "larmu://pair", "https:///nohost", "mailto:", "-x", "not a uri")) {
            assertEquals(false, port(exit = 0).open(url), url)
        }
        assertEquals(emptyList(), launched)
        assertEquals(emptyList(), viaAwt)
        assertTrue(port(exit = 0).open("HTTPS://larmu.app/en/privacy/"))
    }
}
