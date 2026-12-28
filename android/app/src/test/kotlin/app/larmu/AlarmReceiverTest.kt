package app.larmu

import android.content.Intent
import android.os.Looper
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

    @BindValue
    @JvmField
    val log: EngineLog = object : EngineLog {
        override fun event(name: String, vararg fields: Pair<String, Any?>) {
            events += name to fields.toMap()
        }
    }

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
