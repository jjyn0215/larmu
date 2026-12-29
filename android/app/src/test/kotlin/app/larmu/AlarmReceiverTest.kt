package app.larmu

import android.content.Intent
import android.os.Looper
import app.larmu.core.alarm.AlarmEngine
import app.larmu.core.alarm.AndroidOsAlarms
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.LocalAlarms
import app.larmu.core.alarm.di.EngineLogModule
import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.LedgerStore
import app.larmu.engine.AlarmReceiver
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import kotlin.concurrent.thread

/**
 * A trigger reaches the alarm core with its occurrence and the moment it was asked for, which records it on the reservation of
 * that moment (that ring is not asked for again); the occurrence's state decides whether it rings, and a reconcile follows.
 */
@HiltAndroidTest
@UninstallModules(EngineLogModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class AlarmReceiverTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    private val events = CopyOnWriteArrayList<Pair<String, Map<String, Any?>>>()

    @Volatile private var gate: PassGate? = null

    @BindValue
    @JvmField
    val log: EngineLog = object : EngineLog {
        override fun event(name: String, vararg fields: Pair<String, Any?>) {
            gate?.hold(name, fields.toMap())
            events += name to fields.toMap()
        }
    }

    @Inject lateinit var engine: AlarmEngine

    @Inject lateinit var local: LocalAlarms

    @Inject lateinit var ledger: LedgerStore

    private fun trigger(occurrence: String, at: Instant? = null): Map<String, Any?> {
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(context, AlarmReceiver::class.java).setAction(AndroidOsAlarms.ACTION_TRIGGER).setData(AndroidOsAlarms.occurrenceUri(occurrence))
        at?.let { intent.putExtra(AndroidOsAlarms.EXTRA_AT, it.toEpochMilli()) }
        context.sendBroadcast(intent)
        shadowOf(Looper.getMainLooper()).idle()
        // The reconcile runs in the alarm scope (Dispatchers.Default), a second after the trigger (Reconciles).
        val deadline = System.currentTimeMillis() + 5_000
        while (events.none { it.first == "RECONCILED" } && System.currentTimeMillis() < deadline) Thread.sleep(20)
        return events.single { it.first == "RECONCILED" }.second
    }

    @Test
    fun theTriggerGoesToTheAlarmCoreAndAReconcileFollows() {
        val occurrence = "11111111-2222-5333-8444-555555555555"
        val reconciled = trigger(occurrence)
        assertEquals("TRIGGER", reconciled["cause"])
        val decided = events.single { it.first == "TRIGGER_NO_RING" }.second
        assertEquals(occurrence, decided["occurrenceId"])
        assertEquals("UNKNOWN_OCCURRENCE", decided["why"])
    }

    /**
     * The 2-2b-1 review: a trigger held back behind a pass held its broadcast until then, and the triggers behind it waited in
     * the process's queue (AlarmManager hands one at a time) until the pass ended. One that has to wait ends its broadcast
     * first, and is handled once the pass is done.
     */
    @Test
    fun aTriggerThatMustWaitForAPassEndsItsBroadcastFirst() {
        hilt.inject()
        val held = PassGate("HOLD").also { gate = it }
        val pass = thread { runBlocking { engine.reconcileAll("HOLD") } }
        assertTrue(held.awaitReached())
        val occurrence = "11111111-2222-5333-8444-555555555555"
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(context, AlarmReceiver::class.java).setAction(AndroidOsAlarms.ACTION_TRIGGER).setData(AndroidOsAlarms.occurrenceUri(occurrence))
        val finished = AlarmReceiver().receiveAndAwaitFinish(intent, timeoutMs = 3_000)
        assertTrue("finished while the pass held the alarm core", finished)
        assertEquals(occurrence, events.single { it.first == "TRIGGER_WAITING" }.second["occurrenceId"])
        assertTrue(events.none { it.first == "TRIGGER_NO_RING" })
        held.release()
        gate = null
        pass.join(5_000)
        val deadline = System.currentTimeMillis() + 5_000
        while (events.none { it.first == "TRIGGER_NO_RING" } && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals("UNKNOWN_OCCURRENCE", events.single { it.first == "TRIGGER_NO_RING" }.second["why"])
    }

    /** A trigger the alarm core takes at once keeps its broadcast until it is handled (the process kept for its ring). */
    @Test
    fun aTriggerThatNeedNotWaitKeepsItsBroadcastUntilHandled() {
        val context = RuntimeEnvironment.getApplication()
        val intent = Intent(context, AlarmReceiver::class.java).setAction(AndroidOsAlarms.ACTION_TRIGGER)
            .setData(AndroidOsAlarms.occurrenceUri("11111111-2222-5333-8444-555555555555"))
        assertTrue(AlarmReceiver().receiveAndAwaitFinish(intent))
        assertTrue(events.none { it.first == "TRIGGER_WAITING" })
        // Finished once handled: the outcome was logged before.
        assertTrue(events.any { it.first == "TRIGGER_NO_RING" })
    }

    @Test
    fun theDeliveryIsRecordedOnTheReservation() {
        hilt.inject()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val reserved = runBlocking {
            local.create(AlarmDraft("Wake", LocalTime.of(7, 0), DayOfWeek.entries.toSet(), AlarmSettings()))
            ledger.reservations().first()
        }
        fun deliveredAt() = runBlocking { ledger.reservations().single { it.occurrenceId == reserved.occurrenceId } }.deliveredAt
        // A trigger asked for another moment of this occurrence is not this reservation's.
        events.clear()
        trigger(reserved.occurrenceId, reserved.triggerAt.minusSeconds(300))
        assertNull(deliveredAt())
        events.clear()
        trigger(reserved.occurrenceId, reserved.triggerAt)
        assertNotNull(deliveredAt())
    }
}
