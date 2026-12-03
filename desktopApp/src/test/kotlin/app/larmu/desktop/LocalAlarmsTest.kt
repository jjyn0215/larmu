package app.larmu.desktop

import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.storage.ReservationApi
import app.larmu.ui.platform.AlarmEdit
import app.larmu.ui.platform.DesktopLinkPort
import app.larmu.ui.platform.LarmuLinks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** M10 L5: before sign-in the desktop keeps local alarms in its own ledger and arms them in process, again after a restart. */
class LocalAlarmsTest {
    private val dir: Path = Files.createTempDirectory("larmu-local")
    private val paths = DesktopPaths(env = { name -> if (name.startsWith("XDG_")) dir.resolve(name.lowercase()).toString() else null }, home = dir)

    @AfterTest fun clean() { dir.toFile().deleteRecursively() }

    @Test fun aPersonalAlarmIsSavedListedAndArmedInProcess() = runBlocking {
        val id = DesktopGraph(paths, systemWatchers = false).use { graph ->
            graph.start()
            val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 1, 1))
            val saved = assertNotNull(graph.alarms.savePersonal(AlarmEdit(null, "Wake", rule)))
            assertEquals("Wake", graph.alarms.alarms.value?.single()?.title)
            val armed = graph.host.call { graph.host.alarms.armed() }
            assertTrue(armed.values.any { it.alarmId == saved.id }, "the next occurrence is armed: $armed")
            val reservations = graph.host.withLedger { l -> l.reservations(graph.host.core.session(l).ns) }
            assertTrue(reservations.isNotEmpty() && reservations.all { it.api == ReservationApi.IN_PROCESS.name }, "recorded as IN_PROCESS: $reservations")
            assertTrue(Files.exists(paths.ledger))
            saved.id
        }
        // A new process over the same ledger file arms it again at start.
        DesktopGraph(paths, systemWatchers = false).use { graph ->
            graph.start()
            val armed = graph.host.call { graph.host.alarms.armed() }
            assertTrue(armed.values.any { it.alarmId == id }, "re-armed from the ledger")
        }
    }

    /**
     * DI-05 on the desktop (m10 merge of today-fixes): a one-time alarm whose ring is behind it shows off on 오늘 and opens off in
     * the editor, so saving an edit does not switch it on; the switch does, moving it ahead.
     */
    @Test fun aOneTimeAlarmWhoseRingIsBehindItShowsAndOpensOff() = runBlocking {
        DesktopGraph(paths, systemWatchers = false).use { graph ->
            graph.start()
            val zone = kotlinx.datetime.TimeZone.currentSystemDefault()
            val today = kotlinx.datetime.Clock.System.now().toLocalDateTime(zone).date
            val yesterday = today.minus(1, kotlinx.datetime.DateTimeUnit.DAY)
            val id = assertNotNull(graph.host.call { core ->
                core.createLocalAlarm(app.larmu.engine.EngineCore.NewAlarm("Once", ScheduleRule(LocalTime(7, 0), WeekdaySet.NONE, zone.id, yesterday), app.larmu.engine.RingingMode.SOUND))
                    .also { graph.alarms.publish(core) }
            })
            val item = graph.alarms.alarms.value!!.single { it.id == id }
            kotlin.test.assertFalse(item.enabled, "shown off")
            kotlin.test.assertNull(item.next)
            val edit = assertNotNull(graph.alarms.editable(id))
            kotlin.test.assertFalse(edit.rule.enabled, "opens off, as shown")
            val edited = assertNotNull(graph.alarms.savePersonal(edit.copy(title = "Later", rule = edit.rule.copy(localTime = LocalTime(23, 59), startDate = today))))
            kotlin.test.assertFalse(edited.enabled, "an edit does not switch it on")
            val on = assertNotNull(graph.alarms.setEnabled(id, true))
            assertTrue(on.enabled && on.next != null, "the switch does")
        }
    }

    /** Legal review M1: the desktop's ports open the policies and the contact (they were [app.larmu.ui.platform.LinkPort.None]). */
    @Test fun theDesktopPortsOpenLinks() {
        DesktopGraph(paths, systemWatchers = false).use { graph ->
            kotlin.test.assertIs<app.larmu.ui.platform.DesktopLinkPort>(graph.ports.links)
        }
    }

    /**
     * Review of legal-followup M2: the app ending (Main's `graph.close()`) ends the openings it owns. One whose `xdg-open` says it
     * failed while the app closes goes no further: AWT is not asked.
     */
    @Test fun closingTheAppEndsTheOpeningsItOwns() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        val xdgAnswer = CompletableDeferred<Boolean?>()
        val awtAsked = AtomicInteger()
        val graph = DesktopGraph(paths, systemWatchers = false, linkPort = { scope ->
            // NonCancellable: like the real wait, the answer comes whatever happens meanwhile; only the scope can stop what follows.
            DesktopLinkPort(scope, xdgOpen = { asked.complete(Unit); withContext(NonCancellable) { xdgAnswer.await() } }, awt = { awtAsked.incrementAndGet(); true })
        })
        val opening = graph.ports.links.open(LarmuLinks.check(LarmuLinks.CONTACT)!!)
        withTimeout(5.seconds) { asked.await() }
        graph.close()
        xdgAnswer.complete(false)
        withTimeout(5.seconds) { runCatching { opening.await() } }
        assertTrue(opening.isCancelled, "the opening ended with the app")
        assertEquals(0, awtAsked.get(), "no AWT after the app ended")
    }
}
