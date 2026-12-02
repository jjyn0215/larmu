package app.larmu.net

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import android.view.KeyEvent
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.larmu.engine.ActionResult
import app.larmu.engine.AlarmActivity
import app.larmu.engine.AlarmRingingService
import app.larmu.engine.AndroidEngineLog
import app.larmu.ui.AndroidPrefs
import app.larmu.ui.platform.VolumeKeyAction
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowLog
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineHost
import app.larmu.engine.GroupReaches
import app.larmu.engine.RingRequest
import app.larmu.engine.RingingMode
import app.larmu.engine.RingingRegistry
import app.larmu.engine.StopReason
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.AckBatch
import app.larmu.shared.protocol.ExecutionStatus
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.sync.AccountChange
import app.larmu.sync.ServerAlarm
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/**
 * The ringing service's execution reports through this app's own engine, session and client (PRD 7.3, ringing-report): an account
 * ring's RINGING goes to `POST /sync/acks` at once and its end through the outbox; a local alarm's ring is not reported; the
 * server's reach for a group ring reaches the ringing screen, and a group tap the server says would reach no one goes to my
 * devices at once (개정 10 보류 정확도).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RingReportsTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val device = "00000000-0000-4000-8000-0000000000d1"
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val rung = mutableListOf<String>()

    @Before fun testWorkManager() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
    }

    @After fun reset() {
        AndroidPrefs.update(context) { it.copy(volumeKeys = VolumeKeyAction.NONE) }
        android.provider.Settings.Global.putFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        RingReports.resetForTest()
        rung.forEach { RingingRegistry.remove(it); GroupReaches.remove(it) }
        AndroidNetwork.resetForTest(); SessionStore.resetForTest(); EngineHost.resetForTest(); app.larmu.ui.AndroidAlarmsPort.resetForTest()
    }

    private class Seen(val path: String, val body: String)

    private class Server(val answer: (Seen) -> String) {
        val seen = mutableListOf<Seen>()
        val http = HttpClient(MockEngine { req ->
            val s = Seen(req.url.encodedPath.removePrefix("/api/v1"), (req.body as? TextContent)?.text.orEmpty())
            synchronized(seen) { seen += s }
            respond(answer(s), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        fun reports(): List<AckBatch> = synchronized(seen) { seen.filter { it.path == "/sync/acks" } }
            .map { ProtocolJson.tolerant.decodeFromString(AckBatch.serializer(), it.body) }.filter { it.executions.isNotEmpty() }
        fun actions(): List<Seen> = synchronized(seen) { seen.filter { it.path.endsWith("/actions") } }
    }

    private fun signedIn(server: Server) = AndroidNetwork.installForTest(context, server.http, object : IdTokenSource {
        override suspend fun token(activity: android.app.Activity?, interactive: Boolean) = IdToken.NeedsUser
    }).also { net ->
        net.store.save(SessionStore.Session("s-1", user, device, 3, Instant.parse("2027-01-01T00:00:00Z"), "지윤"))
        net.ledger.start(user, net.store.installationId, 3, device)
    }

    private val tomorrow get() = TimeZone.currentSystemDefault().let { zone -> ScheduleRule(LocalTime(7, 0), WeekdaySet.NONE, zone.id,
        Clock.System.now().toLocalDateTime(zone).date.plus(1, DateTimeUnit.DAY)) }

    /** The account's alarm as the sync brings it ([group]: my dismiss goes to the group, consent on). */
    private fun anAccountOccurrence(group: Boolean = false): EngineCore.OccurrenceStatus {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val host = EngineHost.get(context)
        val definition = if (group) AlarmDefinition(alarm, AlarmScope.GROUP, null, "99999999-9999-4999-8999-999999999999", "Study", 1,
            ScheduleVersion(1, Clock.System.now() - 1.days, tomorrow))
        else AlarmDefinition(alarm, AlarmScope.PERSONAL, user, null, "Wake", 1, ScheduleVersion(1, Clock.System.now() - 1.days, tomorrow))
        val mine = if (group) Participation(alarm, user, optedIn = true, revision = 1, membershipEpoch = 3, dismissScope = ActionScope.CONSENTED_GROUP,
            allowRemoteDismiss = true, dismissConsentEpoch = 1) else Participation(alarm, user, true, 1, null, 5)
        host.call { it.applyAccountChange(user, "11111111-1111-4111-8111-000000000001", AccountChange.AlarmUpserted(ServerAlarm(definition, participation = mine))) }
        return host.call { core -> core.status().open.single { it.alarmId == alarm } }
    }

    /** The ringing service has [o] on (as AndroidRingingPort puts it before the service starts). */
    private fun ringing(o: EngineCore.OccurrenceStatus, alarmId: String = o.alarmId, cycle: String = "cycle-1", group: Boolean = false,
                        mode: RingingMode = RingingMode.SOUND): RingRequest {
        val now = Clock.System.now()
        val request = RingRequest(o.occurrenceId, alarmId, cycle, o.plannedAt, now, now + 10.minutes, mode, 5, true, group, false, null, false)
        RingingRegistry.put(RingingRegistry.ActiveRing(request, limited = false))
        rung += o.occurrenceId
        return request
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.currentTimeMillis() < until) { "timed out waiting for $what" }
            Thread.sleep(20)
        }
    }

    @Test fun anAccountRingIsReportedAtOnceAndItsEndGoesThroughTheOutbox() {
        val server = Server { """{"acks":0,"executions":1,"ignored":0}""" }
        signedIn(server)
        val o = anAccountOccurrence()
        val request = ringing(o)
        RingReports.get(context).started(request)
        waitFor("the RINGING report") { server.reports().isNotEmpty() }
        val start = server.reports().single().executions.single()
        assertEquals(ExecutionStatus.RINGING, start.status)
        assertEquals(o.occurrenceId, start.occurrenceId)
        assertEquals(alarm, start.alarmId)
        assertEquals(1, start.scheduleVersion)
        assertEquals(o.plannedAt, start.plannedAt)
        assertEquals("cycle-1", start.ringingCycleId)
        assertTrue(Json.parseToJsonElement(synchronized(server.seen) { server.seen.first { it.path == "/sync/acks" }.body }).jsonObject["executions"]
            .toString().contains("\"executionSeq\":\""), "decimal strings, as the server reads them")

        RingingRegistry.remove(o.occurrenceId)
        RingReports.get(context).stopped(request, StopReason.SNOOZE)
        waitFor("the end") { server.reports().size == 2 }
        val end = server.reports().last().executions.single()
        assertEquals(ExecutionStatus.SNOOZED, end.status)
        assertEquals("SNOOZE", end.reason)
        assertTrue(end.executionSeq > start.executionSeq)
    }

    @Test fun aLocalAlarmsRingIsNotReported() {
        val server = Server { """{"acks":0,"executions":1,"ignored":0}""" }
        signedIn(server)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val host = EngineHost.get(context)
        val local = host.call { it.createLocalAlarm(EngineCore.NewAlarm("Wake", tomorrow))!! }
        val request = ringing(host.call { core -> core.status().open.single { it.alarmId == local } })
        RingReports.get(context).started(request)
        Thread.sleep(400)
        RingReports.get(context).stopped(request, StopReason.DISMISS)
        Thread.sleep(300)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(server.reports().isEmpty())
    }

    @Test fun aGroupTapThatWouldReachNoOneGoesToMyDevicesAtOnce() {
        lateinit var occurrence: String
        val server = Server { s ->
            if (s.path == "/sync/acks") """{"acks":0,"executions":1,"ignored":0,"reach":[{"occurrenceId":"$occurrence","dismiss":false,"snooze":false}]}"""
            else "{}"
        }
        signedIn(server)
        val o = anAccountOccurrence(group = true)
        occurrence = o.occurrenceId
        val request = ringing(o)
        RingReports.get(context).started(request)
        waitFor("the server's reach") { GroupReaches.get(occurrence) != null }
        val reach = GroupReaches.get(occurrence)!!
        assertEquals(false, reach.dismiss)
        // What the ringing screen does with it (AlarmActivity.take): my devices only, nothing held, sent at once.
        assertEquals(ActionScope.SELF_DEVICES, app.larmu.shared.domain.GroupReach.scope(ActionScope.CONSENTED_GROUP, ActionType.DISMISS, reach, Clock.System.now()))
        val applied = assertIs<ActionResult.Applied>(EngineHost.get(context).call { core ->
            ActionSend.act(context, core, occurrence, ActionType.DISMISS, holdGroup = true, selfOnly = true) })
        assertNull(applied.heldUntil)
        waitFor("the action sent") { server.actions().isNotEmpty() }
        assertEquals("SELF_DEVICES", Json.parseToJsonElement(server.actions().single().body).jsonObject["requestedScope"]!!.jsonPrimitive.content)
        RingReports.get(context).stopped(request, StopReason.DISMISS)
        assertNull(GroupReaches.get(occurrence), "gone with the ring")
    }

    /**
     * The service path: the ringing FGS itself reports when it begins a ring, and a ring that times out is reported as such, sent at
     * once and left to a network-constrained work should it not get through (no own action's work would send it).
     */
    @Test fun theRingingServiceReportsItsRingAndItsTimeout() {
        val server = Server { """{"acks":0,"executions":1,"ignored":0}""" }
        signedIn(server)
        val o = anAccountOccurrence()
        val request = ringing(o, mode = RingingMode.VIBRATE_ONLY)
        val controller = Robolectric.buildService(AlarmRingingService::class.java, AlarmRingingService.startIntent(context, request)).create().startCommand(0, 1)
        val service = controller.get()
        waitFor("the service's RINGING report") { server.reports().isNotEmpty() }
        assertEquals(ExecutionStatus.RINGING, server.reports().single().executions.single().status)
        service.stopRing(o.occurrenceId, StopReason.TIMEOUT)
        waitFor("the timeout's report") { server.reports().size == 2 }
        assertEquals(ExecutionStatus.TIMED_OUT, server.reports().last().executions.single().status)
        // And once the network is back, should it be down.
        waitFor("the report's work") {
            WorkManager.getInstance(context).getWorkInfosForUniqueWork(ActionSendWorker.REPORT_UNIQUE).get().singleOrNull()?.state == WorkInfo.State.ENQUEUED
        }
        controller.destroy()
    }

    /**
     * The ringing screen's path: a group ring whose server answer says no one else would get it — a volume key (the screen's own
     * take, like its buttons) sends the dismiss to my devices at once, nothing held, through the same engine and client.
     */
    @Test fun theRingingScreensTapGoesToMyDevicesWhenTheServerSaysNoOneElse() {
        android.provider.Settings.Global.putFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        @Suppress("UNCHECKED_CAST")
        val provider = Class.forName("org.jetbrains.compose.resources.AndroidContextProvider") as Class<android.content.ContentProvider>
        Robolectric.setupContentProvider(provider, "${context.packageName}.resources.AndroidContextProvider")
        val server = Server { "{}" }
        signedIn(server)
        val o = anAccountOccurrence(group = true)
        ringing(o, group = true)
        GroupReaches.put(o.occurrenceId, app.larmu.shared.domain.GroupReach(dismiss = false, snooze = false, at = Clock.System.now()))
        AndroidPrefs.update(context) { it.copy(volumeKeys = VolumeKeyAction.DISMISS) }
        val controller = Robolectric.buildActivity(AlarmActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        controller.get().onKeyDown(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN))
        waitFor("the dismiss sent") { server.actions().isNotEmpty() }
        assertEquals("SELF_DEVICES", Json.parseToJsonElement(server.actions().single().body).jsonObject["requestedScope"]!!.jsonPrimitive.content)
        val logs = ShadowLog.getLogsForTag(AndroidEngineLog.TAG).map { it.msg }
        assertTrue(logs.any { "\"ACTION\"" in it && "\"held\":false" in it && "\"selfOnly\":true" in it }, "nothing held: $logs")
        RingingRegistry.remove(o.occurrenceId)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }
}
