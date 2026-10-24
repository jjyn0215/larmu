package app.larmu.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.larmu.engine.EngineHost
import app.larmu.engine.TestRings
import app.larmu.ui.platform.HistoryKind
import app.larmu.ui.platform.TestRingStart
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A7 기록 on Android: a 1-minute test shows as its answer (when it was given), never as the test alarm's own presses. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidHistoryPortTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @After fun reset() { EngineHost.resetForTest(); AndroidAlarmsPort.resetForTest(); AndroidAppSettings.resetForTest() }

    @Test fun aTestShowsAsItsAnswer() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val engine = AndroidEnginePort(context)
        assertTrue(runBlocking { engine.startTestRing(withSound = true) } is TestRingStart.Scheduled)
        val id = TestRings.ids(context).single()
        val port = AndroidHistoryPort(context)
        assertEquals(emptyList(), EngineHost.get(context).call { port.read(it) }, "not answered: nothing to show")
        engine.answerTestRing(id, heard = false)
        val lines = assertNotNull(EngineHost.get(context).call { port.read(it) })
        assertEquals(listOf(HistoryKind.TEST), lines.map { it.kind })
        assertEquals(false, lines.single().heard)
        assertTrue(lines.single().title.isNotBlank(), "the test's name, though its alarm is gone")
        assertNotNull(TestRings.answers(context)[id]?.at, "when it was answered")
    }
}
