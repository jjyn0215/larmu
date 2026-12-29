package app.larmu

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.UserManager
import android.provider.Settings
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.larmu.core.alarm.AndroidOsAlarms
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.LocalAlarms
import app.larmu.core.alarm.PeriodicReconciles
import app.larmu.core.alarm.WorkManagerReconciles
import app.larmu.core.alarm.di.EngineLogModule
import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.AlarmSettings
import app.larmu.engine.ReconcileWorker
import app.larmu.engine.RecoveryReceiver
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowBroadcastPendingResult
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.inject.Inject

/**
 * Recovery (PRD 6.3.6·6.3.7·6.3.9): each broadcast that may have taken the app's alarms or moved their moments runs the
 * reconcile every other start runs, and the receiver ends only once it is done (`goAsync`); before the first unlock nothing
 * touches the ledger or WorkManager. The periodic reconcile is one unique work, scheduled by recovery and app start alike.
 */
@HiltAndroidTest
@UninstallModules(EngineLogModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class RecoveryTest {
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

    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var periodic: PeriodicReconciles

    @Inject lateinit var local: LocalAlarms

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        hilt.inject()
        val configuration = Configuration.Builder().setWorkerFactory(workerFactory).setExecutor(SynchronousExecutor()).build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, configuration)
    }

    /** Hands [action] to a receiver as the system would, and waits until it finishes the broadcast (null: it did not). */
    private fun receive(action: String): RecoveryReceiver? {
        val receiver = RecoveryReceiver()
        val pending = ReflectionHelpers.callStaticMethod<BroadcastReceiver.PendingResult>(
            ShadowBroadcastPendingResult::class.java, "create",
            ClassParameter.from(Int::class.javaPrimitiveType, 0),
            ClassParameter.from(String::class.java, null),
            ClassParameter.from(Bundle::class.java, null),
            ClassParameter.from(Boolean::class.javaPrimitiveType, false),
        )
        ReflectionHelpers.callInstanceMethod<Unit>(receiver, "setPendingResult", ClassParameter.from(BroadcastReceiver.PendingResult::class.java, pending))
        receiver.onReceive(context, Intent(action))
        return try {
            Shadow.extract<ShadowBroadcastPendingResult>(pending).future.get(5, TimeUnit.SECONDS)
            receiver
        } catch (_: TimeoutException) {
            null
        }
    }

    private fun reconciled(): List<String> = events.filter { it.first == "RECONCILED" }.map { it.second["cause"] as String }

    private fun uniqueWork(): List<WorkInfo> = WorkManager.getInstance(context).getWorkInfosForUniqueWork(WorkManagerReconciles.UNIQUE_NAME).get()

    @Test
    fun everyRecoveryBroadcastRunsAReconcileBeforeItEnds() {
        val expected = mapOf(
            Intent.ACTION_BOOT_COMPLETED to "BOOT",
            Intent.ACTION_MY_PACKAGE_REPLACED to "PACKAGE_REPLACED",
            Intent.ACTION_TIME_CHANGED to "TIME_SET",
            Intent.ACTION_TIMEZONE_CHANGED to "TIMEZONE_CHANGED",
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED to "EXACT_ALARM_PERMISSION",
        )
        for ((action, cause) in expected) {
            events.clear()
            val receiver = receive(action)
            assertNotNull("$action finished", receiver)
            assertTrue("$action went async", shadowOf(receiver!!).wentAsync())
            // The reconcile was done by the time the broadcast finished.
            assertEquals(action, listOf(cause), reconciled())
        }
    }

    @Test
    fun aBootAsksForTheAlarmsAgain() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        runBlocking { local.create(AlarmDraft("Wake", LocalTime.of(7, 0), DayOfWeek.entries.toSet(), AlarmSettings())) }
        val manager = context.getSystemService(AlarmManager::class.java)
        val alarms = shadowOf(manager)
        val deadline = System.currentTimeMillis() + 5_000
        while (alarms.scheduledAlarms.size < 2 && System.currentTimeMillis() < deadline) Thread.sleep(20)
        // A reboot drops every alarm and PendingIntent, and counts one boot more (the ledger's records tell of the one before).
        alarms.scheduledAlarms.toList().forEach { alarm ->
            alarm.operation?.let { manager.cancel(it); it.cancel() }
        }
        assertEquals(0, alarms.scheduledAlarms.size)
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, boot + 1)
        receive(Intent.ACTION_BOOT_COMPLETED)
        assertEquals(listOf("BOOT"), reconciled().takeLast(1))
        assertEquals(2, alarms.scheduledAlarms.count { it.isAlarmClock() })
    }

    private fun ShadowAlarmManager.ScheduledAlarm.isAlarmClock() = alarmClockInfo != null

    @Test
    fun beforeTheFirstUnlockNothingIsTouched() {
        shadowOf(context.getSystemService(UserManager::class.java)).setUserUnlocked(false)
        for (action in RecoveryReceiver.CAUSES.keys) {
            val receiver = RecoveryReceiver()
            receiver.onReceive(context, Intent(action))
            assertFalse(action, shadowOf(receiver).wentAsync())
        }
        Thread.sleep(200)
        assertEquals(emptyList<String>(), reconciled())
        assertEquals(RecoveryReceiver.CAUSES.size, events.count { it.first == "RECOVERY_LOCKED" })
        assertEquals(emptyList<WorkInfo>(), uniqueWork())
        periodic.ensure()
        assertEquals(emptyList<WorkInfo>(), uniqueWork())
    }

    @Test
    fun aBroadcastItDoesNotTakeIsIgnored() {
        val receiver = RecoveryReceiver()
        receiver.onReceive(context, Intent(Intent.ACTION_SCREEN_ON))
        assertFalse(shadowOf(receiver).wentAsync())
        assertTrue(events.isEmpty())
    }

    @Test
    fun thePeriodicReconcileIsOneUniqueWorkThatReconciles() {
        receive(Intent.ACTION_BOOT_COMPLETED)
        val first = uniqueWork().single().id
        // Asked again (app start, the next broadcast) it is kept as it is, its next run where it was.
        periodic.ensure()
        periodic.ensure()
        val work = uniqueWork().single()
        assertEquals(first, work.id)
        assertEquals(WorkInfo.State.ENQUEUED, work.state)
        assertEquals(WorkManagerReconciles.PERIOD.toMillis(), work.periodicityInfo?.repeatIntervalMillis)
        assertEquals(WorkManagerReconciles.PERIOD.toMillis(), work.initialDelayMillis)

        assertEquals(emptyList<String>(), reconciled().filter { it == ReconcileWorker.CAUSE })
        events.clear()
        val driver = WorkManagerTestInitHelper.getTestDriver(context)!!
        // Not at once: the reconcile that scheduled it has just run.
        driver.setInitialDelayMet(work.id)
        val deadline = System.currentTimeMillis() + 5_000
        while (ReconcileWorker.CAUSE !in reconciled() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(listOf(ReconcileWorker.CAUSE), reconciled())
        // Periodic: it waits for its next period.
        val after = System.currentTimeMillis() + 5_000
        while (uniqueWork().single().state != WorkInfo.State.ENQUEUED && System.currentTimeMillis() < after) Thread.sleep(20)
        assertEquals(work.id, uniqueWork().single().id)
        assertEquals(WorkInfo.State.ENQUEUED, uniqueWork().single().state)
    }

    @Test
    fun theManifestTakesEveryRecoveryBroadcastAndStartsWorkManagerOnlyOnDemand() {
        val pm = context.packageManager
        for (action in RecoveryReceiver.CAUSES.keys) {
            val found = pm.queryBroadcastReceivers(Intent(action).setPackage(context.packageName), PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE)
            val receiver = found.single { it.activityInfo.name == RecoveryReceiver::class.java.name }.activityInfo
            assertEquals("app.larmu.engine.RecoveryReceiver", receiver.name)
            assertTrue(action, receiver.directBootAware)
            assertFalse(action, receiver.exported)
        }
        // WorkManager's startup initializer would open its database (credential-encrypted storage) at process start.
        val startup = pm.getProviderInfo(ComponentName(context, "androidx.startup.InitializationProvider"), PackageManager.GET_META_DATA)
        assertFalse(startup.metaData?.containsKey("androidx.work.WorkManagerInitializer") ?: false)
        assertTrue(LarmuApp.WORK_JOB_IDS.last < AndroidOsAlarms.SENTINEL_JOB_ID)
        assertEquals("app.larmu.engine.ReconcileWorker", ReconcileWorker::class.java.name)
        assertEquals("larmu.reconcile", WorkManagerReconciles.UNIQUE_NAME)
    }
}
