package app.larmu

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.provider.Settings
import androidx.hilt.work.HiltWorkerFactory
import androidx.room.Room
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.larmu.core.alarm.AlarmEngine
import app.larmu.core.alarm.Arrivals
import app.larmu.core.alarm.AndroidOsAlarms
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.LocalAlarms
import app.larmu.core.alarm.di.EngineLogModule
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.RingAction
import app.larmu.core.alarm.ring.RingingNotifications
import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.AlarmRepository
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.LedgerStore
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.RoomAlarmRepository
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.TriggerKind
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.di.DataModule
import app.larmu.core.logic.ActionType
import app.larmu.engine.AlarmActionReceiver
import app.larmu.engine.AlarmReceiver
import app.larmu.engine.AlarmRingingService
import app.larmu.engine.RecoveryReceiver
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A ring from end to end (PRD 6.3.4, ADR 0016): the trigger reaches the receiver, the ring is recorded and the ringing service
 * comes to the foreground with its notification; the notification's button answers it and the service stops. Without the
 * exact permission the ring is a limited notification and no service starts.
 */
@HiltAndroidTest
@UninstallModules(EngineLogModule::class, DataModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class RingingFlowTest {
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

    /**
     * Wall time the test moves: Monday 18:00 in Seoul to start with. [stepAfterNextRead] moves it on right after one read;
     * [onRead] is called as every read is made.
     */
    private class TestClock(@Volatile var now: Instant) : Clock() {
        @Volatile var stepAfterNextRead: Duration? = null
        @Volatile var onRead: (() -> Unit)? = null

        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this

        @Synchronized
        override fun instant(): Instant {
            onRead?.invoke()
            val read = now
            stepAfterNextRead?.let {
                now = read.plus(it)
                stepAfterNextRead = null
            }
            return read
        }
    }

    private val testClock = TestClock(Instant.parse("2026-12-21T09:00:00Z"))

    @BindValue
    @JvmField
    val clock: Clock = testClock

    @Module
    @InstallIn(SingletonComponent::class)
    object TestData {
        @Provides
        @Singleton
        fun database(@ApplicationContext context: Context): LarmuDatabase =
            Room.inMemoryDatabaseBuilder(context, LarmuDatabase::class.java).build()

        @Provides
        fun alarms(impl: RoomAlarmRepository): AlarmRepository = impl

        @Provides
        fun ledger(impl: RoomLedgerStore): LedgerStore = impl
    }

    @Inject lateinit var local: LocalAlarms

    @Inject lateinit var ledger: LedgerStore

    @Inject lateinit var rings: ActiveRings

    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var arrivals: Arrivals

    @Inject lateinit var engine: AlarmEngine

    private val app get() = RuntimeEnvironment.getApplication()
    private val seoul = ZoneId.of("Asia/Seoul")

    /** Waits for the alarm scope (Dispatchers.Default) and runs what it handed the main thread, until [done]. */
    private fun until(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
        error("timed out")
    }

    private fun send(intent: Intent) {
        app.sendBroadcast(intent)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Saves a daily 07:00 alarm and moves the clock just past its first occurrence; returns that occurrence and its moment. */
    private fun dueAlarm(): Pair<String, Instant> {
        hilt.inject()
        val first = runBlocking {
            local.create(AlarmDraft("Wake", LocalTime.of(7, 0), DayOfWeek.entries.toSet(), AlarmSettings()), seoul)
            ledger.reservations().minBy { it.triggerAt }
        }
        testClock.now = first.triggerAt.plusSeconds(1)
        return first.occurrenceId to first.triggerAt
    }

    private fun trigger(occurrenceId: String, at: Instant) = send(
        Intent(app, AlarmReceiver::class.java).setAction(AndroidOsAlarms.ACTION_TRIGGER)
            .setData(AndroidOsAlarms.occurrenceUri(occurrenceId))
            .putExtra(AndroidOsAlarms.EXTRA_AT, at.toEpochMilli()),
    )

    @Test
    fun aDueTriggerRingsThroughTheServiceAndItsButtonAnswersIt() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val (occurrence, at) = dueAlarm()
        trigger(occurrence, at)
        until { events.any { it.first == "RING_STARTED" } }
        assertEquals("FOREGROUND_SERVICE", events.single { it.first == "RING_STARTED" }.second["path"])
        val started = shadowOf(app).nextStartedService
        assertEquals(AlarmRingingService::class.java.name, started.component?.className)

        // The service comes to the foreground at once, with the ring at the front of its notification.
        val service = Robolectric.buildService(AlarmRingingService::class.java, started).create().startCommand(0, 1).get()
        val notification = checkNotNull(shadowOf(service).lastForegroundNotification)
        assertEquals(RingingNotifications.RINGING_ID, shadowOf(service).lastForegroundNotificationId)
        assertEquals(RingingNotifications.CHANNEL_RINGING, notification.channelId)
        // No ringing notification names its alarm (2026-12-30): the name shows on the ringing screen only.
        assertEquals("Alarm", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Alarm", notification.publicVersion.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
        assertNotNull(notification.fullScreenIntent)
        assertEquals(listOf("Again in 5 min", "Stop"), notification.actions.map { it.title.toString() })
        until { events.any { it.first == "VIBRATION" } }

        // Its button, the PendingIntent the notification holds: the old app's action, the ring's cycle in its identity.
        val cycle = rings[occurrence]!!.cycleId
        val stop = notification.actions.last().actionIntent
        assertEquals(RingingNotifications.actionUri(RingAction.DISMISS, occurrence, cycle), shadowOf(stop).savedIntent.data)
        stop.send()
        shadowOf(Looper.getMainLooper()).idle()
        until { rings.rings.value.isEmpty() && shadowOf(service).isStoppedBySelf }
        assertTrue(shadowOf(service).isForegroundStopped)
        val answered = runBlocking { checkNotNull(ledger.entry(occurrence)).events }
        assertTrue(answered.any { it is MemberEvent.LocalAction && it.type == ActionType.DISMISS })
        assertTrue(answered.any { it is MemberEvent.RingStarted && it.cycleId == cycle })
    }

    /**
     * Snoozed from its notification, the occurrence rings again with a new cycle: the earlier notification's buttons were
     * cancelled with its ring, and one of that cycle's identity (a button left over) is refused, so the ring goes on.
     */
    @Test
    fun aButtonOfAnEarlierCycleLeavesTheRingThatFollowed() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val (occurrence, at) = dueAlarm()
        trigger(occurrence, at)
        until { events.count { it.first == "RING_STARTED" } == 1 }
        fun foreground(): Notification {
            val started = checkNotNull(shadowOf(app).nextStartedService)
            val service = Robolectric.buildService(AlarmRingingService::class.java, started).create().startCommand(0, 1).get()
            return checkNotNull(shadowOf(service).lastForegroundNotification)
        }
        val first = foreground()
        val firstCycle = rings[occurrence]!!.cycleId
        val (snooze, stop) = first.actions.map { it.actionIntent }
        snooze.send()
        // The ring leaves the list just before its ringer stops (RingController.stop, on another thread): its buttons go then.
        until { rings.rings.value.isEmpty() && shadowOf(stop).isCanceled }
        assertTrue("the ring's buttons go with it", shadowOf(stop).isCanceled)

        // The snooze ends: the same occurrence rings with a new cycle. Its reservation is the reconcile's, after the ring ended.
        until { runBlocking { ledger.reservations().any { it.occurrenceId == occurrence && it.kind == TriggerKind.SNOOZE } } }
        val snoozed = runBlocking { ledger.reservations().single { it.occurrenceId == occurrence } }
        testClock.now = snoozed.triggerAt.plusSeconds(1)
        trigger(occurrence, snoozed.triggerAt)
        until { events.count { it.first == "RING_STARTED" } == 2 }
        val secondCycle = rings[occurrence]!!.cycleId
        assertTrue(secondCycle != firstCycle)
        val second = foreground()
        assertTrue(second.actions.none { it.actionIntent == stop })

        // A button of the first cycle's identity: refused, and the ring of the second goes on.
        send(
            Intent(app, AlarmActionReceiver::class.java).setAction(RingingNotifications.ACTION_ALARM)
                .setData(RingingNotifications.actionUri(RingAction.DISMISS, occurrence, firstCycle)),
        )
        until { events.any { it.first == "RING_ACTION" && it.second["cycleId"] == firstCycle } }
        assertEquals(secondCycle, rings[occurrence]?.cycleId)
        // Its own button ends it.
        second.actions.last().actionIntent.send()
        shadowOf(Looper.getMainLooper()).idle()
        until { rings.rings.value.isEmpty() }
        val answered = runBlocking { checkNotNull(ledger.entry(occurrence)).events }
        assertEquals(listOf(ActionType.SNOOZE, ActionType.DISMISS), answered.filterIsInstance<MemberEvent.LocalAction>().map { it.type })
    }

    /**
     * The 2-2b-1 review, end to end: a reboot at 07:05 took the alarms. The boot broadcast's reconcile (a WorkManager work)
     * asks the late ring of 07:00 at 07:09:53 and holds the alarm core until 07:10:05, past the window; the broadcast ended at
     * once. The late ring comes 07:09:58, its broadcast ends as it waits, and it rings as of when it came.
     */
    @Test
    fun aLateRingThatComesWhileTheBootReconcileStillRunsRings() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        hilt.inject()
        val configuration = Configuration.Builder().setWorkerFactory(workerFactory).setExecutor(SynchronousExecutor()).build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, configuration)
        val first = runBlocking {
            local.create(AlarmDraft("Wake", LocalTime.of(7, 0), DayOfWeek.entries.toSet(), AlarmSettings()), seoul)
            ledger.reservations().minBy { it.triggerAt }
        }
        val manager = app.getSystemService(AlarmManager::class.java)
        val alarms = shadowOf(manager)
        until { alarms.scheduledAlarms.size >= 2 }
        // 07:05: a reboot drops every alarm and PendingIntent, and counts one boot more.
        alarms.scheduledAlarms.toList().forEach { alarm -> alarm.operation?.let { manager.cancel(it); it.cancel() } }
        val boot = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, boot + 1)
        val asked = first.triggerAt.plusSeconds(593)
        testClock.now = asked
        val held = PassGate("BOOT").also { gate = it }
        assertTrue("the boot broadcast ended at once", RecoveryReceiver().receiveAndAwaitFinish(Intent(Intent.ACTION_BOOT_COMPLETED), 3_000))
        assertTrue(held.awaitReached())
        val late = alarms.scheduledAlarms.single { it.alarmClockInfo != null && it.triggerAtTime == asked.toEpochMilli() }
        val intent = Intent(shadowOf(late.operation).savedIntent)
        assertEquals(first.occurrenceId, intent.data?.lastPathSegment)
        // 07:09:58 it comes, while the pass goes on.
        val came = asked.plus(AlarmEngine.FUTURITY)
        testClock.now = came
        assertTrue("its broadcast ended as it waited", AlarmReceiver().receiveAndAwaitFinish(intent, 3_000))
        assertTrue(events.any { it.first == "TRIGGER_WAITING" })
        testClock.now = first.triggerAt.plusSeconds(605)
        held.release()
        gate = null
        until { events.any { it.first == "RING_STARTED" } }
        val started = runBlocking { checkNotNull(ledger.entry(first.occurrenceId)).events.filterIsInstance<MemberEvent.RingStarted>() }
        assertEquals(listOf(came), started.map { it.at })
        assertEquals(came, rings[first.occurrenceId]?.startedAt)
    }

    /**
     * The second 2-2b-1 review: the receiver takes the trigger in before it reads when it came, so a pass whose clock was read
     * after that finds it in hand and leaves its occurrence to it ([Arrivals]). Let go once handled.
     */
    @Test
    fun theReceiverTakesTheTriggerInBeforeItReadsWhenItCame() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val (occurrence, at) = dueAlarm()
        // Whether it was in hand at each read the receiver made (on the main thread, as the broadcast came).
        val inHandAsRead = CopyOnWriteArrayList<Boolean>()
        testClock.onRead = {
            if (Throwable().stackTrace.any { it.className == AlarmReceiver::class.java.name && it.methodName == "onReceive" }) {
                inHandAsRead += arrivals.inHand(occurrence)
            }
        }
        trigger(occurrence, at)
        testClock.onRead = null
        assertEquals(listOf(true), inHandAsRead)
        until { events.any { it.first == "RING_STARTED" } }
        until { !arrivals.inHand(occurrence) }
        assertTrue(arrivals.none())
    }

    /**
     * The receiver and the alarm core share one hand (one [Arrivals] in the app's graph): while a trigger the receiver took in
     * is in hand, no pass begins, and once it is let go the pass runs.
     */
    @Test
    fun theReceiverAndTheAlarmCoreShareOneHand() {
        hilt.inject()
        val taken = arrivals.arrive("an occurrence", null)
        val done = AtomicBoolean(false)
        val pass = Thread {
            runBlocking { engine.reconcileAll("TEST") }
            done.set(true)
        }.apply { start() }
        Thread.sleep(300)
        val whileInHand = done.get()
        arrivals.leave(taken)
        pass.join(10_000)
        assertFalse(whileInHand)
        assertTrue(done.get())
    }

    /**
     * The receiver reads when the trigger came first thing, and that is what it is judged by: 07:09:58 for the 07:00 ring,
     * though the clock reads 07:10:05, its window closed, by the time the alarm core has it.
     */
    @Test
    fun aTriggerIsJudgedAsOfWhenTheReceiverGotIt() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val (occurrence, at) = dueAlarm()
        val came = at.plusSeconds(598)
        testClock.now = came
        testClock.stepAfterNextRead = Duration.ofSeconds(7)
        val intent = Intent(app, AlarmReceiver::class.java).setAction(AndroidOsAlarms.ACTION_TRIGGER)
            .setData(AndroidOsAlarms.occurrenceUri(occurrence)).putExtra(AndroidOsAlarms.EXTRA_AT, at.toEpochMilli())
        assertTrue(AlarmReceiver().receiveAndAwaitFinish(intent))
        assertEquals(at.plusSeconds(605), testClock.now)
        until { events.any { it.first == "RING_STARTED" } }
        assertEquals(came, rings[occurrence]?.startedAt)
    }

    @Test
    fun withoutTheExactPermissionTheRingIsALimitedNotification() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val (occurrence, at) = dueAlarm()
        trigger(occurrence, at)
        until { events.any { it.first == "RING_STARTED" } }
        assertEquals("LIMITED", events.single { it.first == "RING_STARTED" }.second["path"])
        assertNull("no service without the permission", shadowOf(app).nextStartedService)
        val posted = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
        val limited = posted.single()
        assertEquals(RingingNotifications.CHANNEL_LIMITED, limited.channelId)
        assertEquals("the generic name, not the alarm's", "Alarm", limited.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(limited.timeoutAfter > 0)
        // Its channel keeps the old app's ID and sounds as an alarm.
        val channel = app.getSystemService(NotificationManager::class.java).getNotificationChannel(RingingNotifications.CHANNEL_LIMITED)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertEquals(android.media.AudioAttributes.USAGE_ALARM, channel.audioAttributes.usage)
        // Dismissed from a button of the old app's identity, which told the cycle in an extra: the notification goes.
        send(
            Intent(app, AlarmActionReceiver::class.java).setAction(RingingNotifications.ACTION_ALARM)
                .setData(android.net.Uri.parse("larmu://action/DISMISS/$occurrence"))
                .putExtra(RingingNotifications.EXTRA_CYCLE, rings[occurrence]!!.cycleId),
        )
        // The ring leaves the list just before its ringer cancels the notification (RingController.stop, on another thread).
        until { rings.rings.value.isEmpty() && shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.isEmpty() }
    }
}
