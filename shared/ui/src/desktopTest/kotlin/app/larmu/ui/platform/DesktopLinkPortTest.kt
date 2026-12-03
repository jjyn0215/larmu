package app.larmu.ui.platform

import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield

/**
 * Legal review M1 and the reviews of legal-followup: the desktop opens the policies and the contact with `xdg-open`, else AWT;
 * the answer is the last one's; an opening goes on to its end in the app's scope whatever the screen that asked does.
 */
class DesktopLinkPortTest {
    private val app = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val xdgAsked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val awtAsked: MutableList<CheckedLink> = Collections.synchronizedList(mutableListOf())
    private val started = mutableListOf<Path>()

    @AfterTest fun end() {
        app.cancel()
        for (pidFile in started) {
            pidIn(pidFile)?.let { pid -> ProcessHandle.of(pid).ifPresent { it.destroyForcibly() } }
            Files.deleteIfExists(pidFile)
        }
    }

    private fun link(url: String) = LarmuLinks.check(url)!!

    private fun port(xdg: Boolean?, awtOpens: Boolean = true) =
        DesktopLinkPort(xdgOpen = { url -> xdgAsked += url; xdg }, awt = { link -> awtAsked += link; awtOpens }, scope = app)

    @Test fun xdgOpenComesFirstAndAwtIsNotAsked() = runBlocking {
        assertTrue(port(xdg = true).open(link(LarmuLinks.privacy("ko"))).await())
        assertTrue(port(xdg = true).open(link(LarmuLinks.CONTACT)).await())
        assertEquals(listOf(LarmuLinks.privacy("ko"), LarmuLinks.CONTACT), xdgAsked)
        assertEquals(emptyList(), awtAsked)
    }

    @Test fun xdgOpenFailingFallsBackToAwt() = runBlocking {
        assertTrue(port(xdg = false).open(link(LarmuLinks.terms("en"))).await())
        assertEquals(listOf(link(LarmuLinks.terms("en"))), awtAsked)
    }

    /** xdg-open failing and then AWT failing is a failure the caller hears (its snackbar, SettingsUiTest). */
    @Test fun xdgOpenAndAwtBothFailingIsAFailure() = runBlocking {
        assertFalse(port(xdg = false, awtOpens = false).open(link(LarmuLinks.CONTACT)).await())
        assertFalse(DesktopLinkPort(xdgOpen = { false }, awt = { error("no AWT") }, scope = app).open(link(LarmuLinks.privacy("en"))).await())
        assertEquals(listOf(link(LarmuLinks.CONTACT)), awtAsked)
    }

    @Test fun noXdgOpenAsksAwtAndReportsItsAnswer() = runBlocking {
        assertTrue(port(xdg = null).open(link(LarmuLinks.CONTACT)).await())
        assertFalse(port(xdg = null, awtOpens = false).open(link(LarmuLinks.CONTACT)).await())
        assertEquals(listOf(link(LarmuLinks.CONTACT), link(LarmuLinks.CONTACT)), awtAsked)
    }

    /** Review (legal-followup) L: `MAILTO:` and `HTTPS:` reach xdg-open and AWT in lower case, AWT's mail branch for the mail. */
    @Test fun anUpperCaseSchemeIsTheSameMailOrPage() = runBlocking {
        assertTrue(port(xdg = false).open(link("MAILTO:${LarmuLinks.CONTACT_EMAIL}")).await())
        assertTrue(port(xdg = false).open(link("HTTPS://larmu.app/en/privacy/")).await())
        assertEquals(listOf(LarmuLinks.CONTACT, "https://larmu.app/en/privacy/"), xdgAsked)
        assertEquals(listOf(LarmuLinks.CONTACT, "https://larmu.app/en/privacy/"), awtAsked.map { it.url })
        assertEquals(listOf(true, false), awtAsked.map { it.isMail })
    }

    /**
     * Review (legal-followup) M, decided: the opening is the person's and not the screen's. The screen that asked goes (its wait
     * is cancelled) while xdg-open is still answering; xdg-open then fails and AWT still opens the link. The answer reaches no one.
     */
    @Test fun aScreenLeftWhileXdgOpenAnswersDoesNotStopTheOpening() = runBlocking {
        val xdgAnswer = CompletableDeferred<Boolean?>()
        val awtOpened = CompletableDeferred<CheckedLink>()
        val opening = DesktopLinkPort(xdgOpen = { xdgAnswer.await() }, awt = { awtOpened.complete(it); true }, scope = app)
            .open(link(LarmuLinks.privacy("ko")))
        var heard: Boolean? = null
        val screen = launch { heard = opening.await() }
        yield() // the screen waits
        screen.cancelAndJoin()
        assertTrue(opening.isActive, "the screen's going does not end the opening")
        xdgAnswer.complete(false)
        assertEquals(link(LarmuLinks.privacy("ko")), withTimeout(5.seconds) { awtOpened.await() })
        assertTrue(opening.await())
        assertNull(heard, "a screen that is gone hears nothing")
    }

    /** What ends an opening is the app's scope only: quitting while xdg-open answers asks AWT nothing. */
    @Test fun quittingTheAppEndsAnOpening() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        val opening = DesktopLinkPort(xdgOpen = { asked.complete(Unit); CompletableDeferred<Boolean?>().await() }, awt = { awtAsked += it; true }, scope = app)
            .open(link(LarmuLinks.CONTACT))
        withTimeout(5.seconds) { asked.await() }
        app.cancel()
        opening.join()
        assertTrue(opening.isCancelled)
        assertEquals(emptyList(), awtAsked)
    }

    /** The real xdg-open step with `sh` in its place: the URL as its one argument, its exit code within the settle time. */
    @Test fun xdgOpensExitIsTheAnswer() = runBlocking {
        val url = "https://larmu.app/a?b=c#d"
        assertEquals(true, DesktopOpen.xdgOpen(url, command = sh("[ \"\$#\" = 1 ] && [ \"\$1\" = '$url' ]")))
        assertEquals(false, DesktopOpen.xdgOpen(url, command = sh("exit 4")))
        assertNull(DesktopOpen.xdgOpen(url, command = listOf("/nonexistent/xdg-open")), "none: AWT is next")
    }

    /** It reads /dev/null, not a pipe the app holds open: a step that reads its input ends at once (here failing, so false). */
    @Test fun xdgOpenHoldsNoPipeOfTheApp() = runBlocking {
        assertEquals(false, DesktopOpen.xdgOpen("https://larmu.app/", settle = 30.seconds, command = sh("cat > /dev/null; exit 3")))
    }

    /** xdg-open still running after the settle time counts as opened (AWT is not asked) and goes on (it may be the browser starting). */
    @Test fun xdgOpenStillRunningIsOpenedAndLeftRunning() = runBlocking {
        val first = pidFile()
        assertEquals(true, DesktopOpen.xdgOpen("https://larmu.app/", settle = 300.milliseconds, command = sh(sleeper(first))))
        assertTrue(alive(pidOf(first)))
        val second = pidFile()
        val port = DesktopLinkPort(xdgOpen = { DesktopOpen.xdgOpen(it, settle = 300.milliseconds, command = sh(sleeper(second))) },
            awt = { awtAsked += it; false }, scope = app)
        assertTrue(port.open(link(LarmuLinks.terms("ko"))).await(), "opened, though AWT would have said no")
        assertEquals(emptyList(), awtAsked)
    }

    /** Review (legal-followup) c: the wait is interrupted at once when cancelled (not held for the settle time); xdg-open goes on. */
    @Test fun aCancelledWaitEndsAtOnceAndLeavesXdgOpenRunning() = runBlocking {
        val pidFile = pidFile()
        val wait = async(Dispatchers.IO) { DesktopOpen.xdgOpen("https://larmu.app/", settle = 60.seconds, command = sh(sleeper(pidFile))) }
        val pid = pidOf(pidFile)
        val took = measureTime { wait.cancelAndJoin() }
        assertTrue(took < 5.seconds, "$took")
        assertTrue(wait.isCancelled)
        assertTrue(alive(pid))
    }

    private fun sh(script: String) = listOf("sh", "-c", script, "xdg-open")
    /** Writes its pid (the `sleep` it becomes) where the test finds it, to check it is alive and to end it afterwards. */
    private fun sleeper(pidFile: Path) = "echo \$\$ > '$pidFile'; exec sleep 60"
    private fun pidFile(): Path = Files.createTempFile("larmu-xdg", ".pid").also { started.add(it) }
    private fun pidIn(file: Path): Long? = runCatching { Files.readString(file).trim().toLong() }.getOrNull()
    private suspend fun pidOf(file: Path): Long = withTimeout(10.seconds) {
        var pid = pidIn(file)
        while (pid == null) { delay(20); pid = pidIn(file) }
        pid
    }
    private fun alive(pid: Long) = ProcessHandle.of(pid).map { it.isAlive }.orElse(false)
}
