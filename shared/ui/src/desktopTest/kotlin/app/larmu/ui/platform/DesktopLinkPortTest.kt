package app.larmu.ui.platform

import java.net.URI
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Legal review M1: the desktop opens the policies and the contact with `xdg-open`, else AWT; https and mailto only. */
class DesktopLinkPortTest {
    private val launched = mutableListOf<String>()
    private val viaAwt = mutableListOf<URI>()

    private fun port(exit: Int?, awtOpens: Boolean = true) = DesktopLinkPort(
        launch = { url -> launched += url; exit?.let { ProcessBuilder("sh", "-c", "exit $it").start() } },
        awt = { uri -> viaAwt += uri; awtOpens },
    )

    @Test fun xdgOpenComesFirstAndAwtIsNotAsked() = runBlocking {
        assertTrue(port(exit = 0).open(LarmuLinks.privacy("ko")))
        assertTrue(port(exit = 0).open(LarmuLinks.CONTACT))
        assertEquals(listOf(LarmuLinks.privacy("ko"), LarmuLinks.CONTACT), launched)
        assertEquals(emptyList(), viaAwt)
    }

    @Test fun xdgOpenFailingFallsBackToAwt() = runBlocking {
        assertTrue(port(exit = 3).open(LarmuLinks.terms("en")))
        assertEquals(listOf(URI(LarmuLinks.terms("en"))), viaAwt)
    }

    /** Review (legal-followup): xdg-open failing and then AWT failing is a failure the caller hears (its snackbar). */
    @Test fun xdgOpenAndAwtBothFailingIsAFailure() = runBlocking {
        assertFalse(port(exit = 4, awtOpens = false).open(LarmuLinks.CONTACT))
        assertFalse(port(exit = 4) { error("no AWT") }.open(LarmuLinks.privacy("en")))
        assertEquals(listOf(URI(LarmuLinks.CONTACT)), viaAwt)
    }

    private fun port(exit: Int, awt: (URI) -> Boolean) = DesktopLinkPort(launch = { ProcessBuilder("sh", "-c", "exit $exit").start() }, awt = awt)

    /** xdg-open still running after the settle time counts as opened: AWT does not open a second browser. */
    @Test fun xdgOpenStillRunningIsOpened() = runBlocking {
        val running = mutableListOf<Process>()
        val port = DesktopLinkPort(
            launch = { ProcessBuilder("sh", "-c", "sleep 30").start().also { running += it } },
            awt = { uri -> viaAwt += uri; false },
            settleSeconds = 0,
        )
        try {
            assertTrue(port.open(LarmuLinks.terms("ko")))
            assertEquals(emptyList(), viaAwt)
        } finally {
            running.forEach { it.destroyForcibly() }
        }
    }

    @Test fun noXdgOpenAsksAwtAndReportsItsAnswer() = runBlocking {
        assertTrue(port(exit = null).open(LarmuLinks.CONTACT))
        assertEquals(false, port(exit = null, awtOpens = false).open(LarmuLinks.CONTACT))
        assertEquals(listOf(URI(LarmuLinks.CONTACT), URI(LarmuLinks.CONTACT)), viaAwt)
    }

    @Test fun onlyHttpsAndMailtoAreOpened() = runBlocking {
        for (url in listOf("http://larmu.app/", "file:///etc/passwd", "javascript:alert(1)", "intent://x", "larmu://pair", "https:///nohost", "mailto:", "-x", "not a uri",
            "https://larmu.app/%", "https://larmu.app/%zz")) {
            assertEquals(false, port(exit = 0).open(url), url)
        }
        assertEquals(emptyList(), launched)
        assertEquals(emptyList(), viaAwt)
        assertTrue(port(exit = 0).open("HTTPS://larmu.app/en/privacy/"))
    }
}
