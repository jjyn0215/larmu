package app.larmu

import android.content.Intent
import android.os.Looper
import app.larmu.core.alarm.AndroidOsAlarms
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.di.EngineLogModule
import app.larmu.engine.AlarmReceiver
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** A trigger reaches the reconcile with its occurrence, so the trigger just delivered is not asked for again. */
@HiltAndroidTest
@UninstallModules(EngineLogModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class AlarmReceiverTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    private val events = CopyOnWriteArrayList<Pair<String, Map<String, Any?>>>()

    @BindValue
    @JvmField
    val log: EngineLog = object : EngineLog {
        override fun event(name: String, vararg fields: Pair<String, Any?>) {
            events += name to fields.toMap()
        }
    }

    @Test
    fun theDeliveredOccurrenceGoesToTheReconcile() {
        val context = RuntimeEnvironment.getApplication()
        val occurrence = "11111111-2222-5333-8444-555555555555"
        context.sendBroadcast(
            Intent(context, AlarmReceiver::class.java).setAction(AndroidOsAlarms.ACTION_TRIGGER).setData(AndroidOsAlarms.occurrenceUri(occurrence)),
        )
        shadowOf(Looper.getMainLooper()).idle()
        // The reconcile runs in the alarm scope (Dispatchers.Default).
        val deadline = System.currentTimeMillis() + 5_000
        while (events.none { it.first == "RECONCILED" } && System.currentTimeMillis() < deadline) Thread.sleep(20)
        val reconciled = events.single { it.first == "RECONCILED" }.second
        assertEquals("TRIGGER", reconciled["cause"])
        assertEquals(occurrence, reconciled["delivered"])
    }
}
