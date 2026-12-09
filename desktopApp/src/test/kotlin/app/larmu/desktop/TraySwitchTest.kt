package app.larmu.desktop

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/**
 * Gemini review M3: the tray follows the session's StatusNotifierItem host instead of the one answer at start (an autostarted
 * app came up before GNOME's AppIndicator extension and kept AWT's cut icon all session).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TraySwitchTest {
    private class Trays(private val sniRefused: Boolean = false, private val awtRefused: Boolean = false) {
        val events = mutableListOf<String>()
        val shown = mutableListOf<TrayKind>()
        private fun tray(name: String) = object : TrayMenu {
            override fun relabel(open: String, quit: String) = Unit
            override fun close() { events += "-$name" }
        }
        suspend fun sni(): TrayMenu? = if (sniRefused) null.also { events += "sni refused" } else tray("sni").also { events += "+sni" }
        suspend fun awt(): TrayMenu? = if (awtRefused) null.also { events += "awt refused" } else tray("awt").also { events += "+awt" }
    }

    @Test fun aHostThatComesLaterTakesOverAndAHostGoneGivesWay() = runTest {
        val hosts = MutableStateFlow(false)
        val t = Trays()
        val job = launch { keepTray(hosts, t::sni, t::awt, { _, kind -> t.shown += kind }, grace = 5.seconds) }
        runCurrent()
        assertEquals(listOf("+awt"), t.events, "no host at start: AWT's tray at once")

        hosts.value = true
        runCurrent()
        assertEquals(listOf("+awt", "+sni", "-awt"), t.events, "the item first, then AWT's icon down")

        // GNOME Shell restarting: the watcher away for less than the grace changes nothing.
        hosts.value = false
        runCurrent()
        advanceTimeBy(4.seconds)
        hosts.value = true
        runCurrent()
        advanceTimeBy(10.seconds)
        runCurrent()
        assertEquals(3, t.events.size, t.events.toString())

        // The extension switched off for good: AWT's tray back after the grace.
        hosts.value = false
        runCurrent()
        advanceTimeBy(4.seconds)
        assertEquals(3, t.events.size, t.events.toString())
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(listOf("+awt", "+sni", "-awt", "-sni", "+awt"), t.events)

        job.cancelAndJoin()
        assertEquals("-awt", t.events.last(), "the tray shown is closed at the end")
        assertEquals(listOf(TrayKind.XEMBED, TrayKind.SNI, TrayKind.XEMBED), t.shown)
    }

    @Test fun aHostAtStartIsUsedAtOnce() = runTest {
        val t = Trays()
        val job = launch { keepTray(MutableStateFlow(true), t::sni, t::awt, { _, kind -> t.shown += kind }) }
        runCurrent()
        job.cancelAndJoin()
        assertEquals(listOf("+sni", "-sni"), t.events)
        assertEquals(listOf(TrayKind.SNI), t.shown)
    }

    @Test fun aRefusedItemLeavesAwtsTray() = runTest {
        val hosts = MutableStateFlow(true)
        val t = Trays(sniRefused = true)
        val job = launch { keepTray(hosts, t::sni, t::awt, { _, kind -> t.shown += kind }) }
        runCurrent()
        assertEquals(listOf("sni refused", "+awt"), t.events, "nothing shown yet: AWT's tray")
        hosts.value = false
        runCurrent()
        advanceTimeBy(10.seconds)
        hosts.value = true
        runCurrent()
        assertEquals(listOf("sni refused", "+awt", "sni refused"), t.events, "AWT's tray stays while the item is refused")
        job.cancelAndJoin()
        assertEquals(listOf(TrayKind.XEMBED), t.shown)
    }

    @Test fun noTrayAtAllUntilAHostComes() = runTest {
        val hosts = MutableStateFlow(false)
        val t = Trays(awtRefused = true)
        val job = launch { keepTray(hosts, t::sni, t::awt, { _, kind -> t.shown += kind }) }
        runCurrent()
        hosts.value = true
        runCurrent()
        job.cancelAndJoin()
        assertEquals(listOf("awt refused", "+sni", "-sni"), t.events)
        assertEquals(listOf(TrayKind.NONE, TrayKind.SNI), t.shown)
    }
}
