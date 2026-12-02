package app.larmu.net

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import app.larmu.engine.ActionResult
import app.larmu.engine.AlarmActionReceiver
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineHost
import app.larmu.engine.ReconcileScheduler
import app.larmu.engine.RecoveryReceiver
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.ApiStatus
import app.larmu.sync.AccountChange
import app.larmu.sync.ServerAlarm
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/**
 * The user's own dismiss/snooze goes to the server at once (2026-12-02 on a phone: a lock-screen dismiss waited 46 s in the
 * outbox until the app came to the front, and the account's other phone kept ringing): sent by this process right after it is
 * recorded, with a network-constrained work left behind that tries again while the action is still open — and nothing when
 * signed out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ActionSendTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val device = "00000000-0000-4000-8000-0000000000d1"
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"

    @Before fun testWorkManager() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
    }

    @After fun reset() { AndroidNetwork.resetForTest(); SessionStore.resetForTest(); EngineHost.resetForTest(); app.larmu.ui.AndroidAlarmsPort.resetForTest() }

    private class Seen(val method: String, val path: String, val body: String, val key: String?)

    private class Server(val answer: suspend MockRequestHandleScope.(Seen) -> HttpResponseData) {
        val seen = mutableListOf<Seen>()
        val http = HttpClient(MockEngine { req -> val s = req.seen(); synchronized(seen) { seen += s }; answer(s) })
        private fun HttpRequestData.seen() =
            Seen(method.value, url.encodedPath.removePrefix("/api/v1"), (body as? TextContent)?.text.orEmpty(), headers["Idempotency-Key"])
        fun actions(): List<Seen> = synchronized(seen) { seen.filter { it.method == "POST" && it.path.endsWith("/actions") } }
    }

    private fun MockRequestHandleScope.json(body: String, status: Int = 200, retryAfter: String? = null) = respond(body, HttpStatusCode.fromValue(status),
        if (retryAfter == null) headersOf(HttpHeaders.ContentType, "application/json")
        else headersOf(HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.RetryAfter to listOf(retryAfter)))

    private fun install(server: Server): AndroidNetwork.Graph = AndroidNetwork.installForTest(context, server.http, object : IdTokenSource {
        override suspend fun token(activity: android.app.Activity?, interactive: Boolean) = IdToken.NeedsUser
    })

    private fun signedIn(server: Server): AndroidNetwork.Graph = install(server).also { net ->
        net.store.save(SessionStore.Session("s-1", user, device, 3, Instant.parse("2027-01-01T00:00:00Z"), "지윤"))
        net.ledger.start(user, net.store.installationId, 3, device)
    }

    private val tomorrow get() = TimeZone.currentSystemDefault().let { zone -> ScheduleRule(LocalTime(7, 0), WeekdaySet.NONE, zone.id,
        Clock.System.now().toLocalDateTime(zone).date.plus(1, DateTimeUnit.DAY)) }

    /**
     * The account's own alarm tomorrow at 07:00 (as the sync brings it); its occurrence — a dismiss ahead of time is an own action
     * like any other. Only the account's actions go to the server: a local alarm's stay on this device.
     */
    private fun anOccurrence(): String {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val host = EngineHost.get(context)
        val definition = AlarmDefinition(alarm, AlarmScope.PERSONAL, user, null, "Wake", 1, ScheduleVersion(1, Clock.System.now() - 1.days, tomorrow))
        host.call { it.applyAccountChange(user, "11111111-1111-4111-8111-000000000001",
            AccountChange.AlarmUpserted(ServerAlarm(definition, participation = Participation(alarm, user, true, 1, null, 5)))) }
        return host.call { core -> core.status().open.single { it.alarmId == alarm }.occurrenceId }
    }

    /** The account's group alarm tomorrow at 07:00, my dismiss going to the group (consent on, scope CONSENTED_GROUP). */
    private fun aGroupOccurrence(): String {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val host = EngineHost.get(context)
        val definition = AlarmDefinition(alarm, AlarmScope.GROUP, null, "99999999-9999-4999-8999-999999999999", "Study", 1,
            ScheduleVersion(1, Clock.System.now() - 1.days, tomorrow))
        val mine = Participation(alarm, user, optedIn = true, revision = 1, membershipEpoch = 3, dismissScope = app.larmu.shared.domain.ActionScope.CONSENTED_GROUP,
            allowRemoteDismiss = true, dismissConsentEpoch = 1)
        host.call { it.applyAccountChange(user, "11111111-1111-4111-8111-000000000002", AccountChange.AlarmUpserted(ServerAlarm(definition, participation = mine))) }
        return host.call { core -> core.status().open.single { it.alarmId == alarm }.occurrenceId }
    }

    private fun scopeOf(sent: Seen) = Json.parseToJsonElement(sent.body).jsonObject["requestedScope"]!!.jsonPrimitive.content

    /** Signed out: an alarm of this device only. */
    private fun aLocalOccurrence(): String {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val host = EngineHost.get(context)
        val local = host.call { it.createLocalAlarm(EngineCore.NewAlarm("Wake", tomorrow))!! }
        return host.call { core -> core.status().open.single { it.alarmId == local }.occurrenceId }
    }

    private fun dismiss(occurrence: String): ActionResult = EngineHost.get(context).call { core -> ActionSend.act(context, core, occurrence, ActionType.DISMISS) }

    private fun nextDue(): Instant? = EngineHost.get(context).call { core -> ActionSend.nextDue(core, user) }

    private fun work(): List<WorkInfo> = WorkManager.getInstance(context).getWorkInfosForUniqueWork(ActionSendWorker.UNIQUE).get()

    private fun waitFor(what: String, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!condition()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.currentTimeMillis() < until) { "timed out waiting for $what" }
            Thread.sleep(20)
        }
    }

    @Test fun aDismissFromTheNotificationGoesToTheServerAtOnce() {
        val server = Server { json("{}") }
        signedIn(server)
        val occurrence = anOccurrence()
        context.sendBroadcast(Intent(context, AlarmActionReceiver::class.java).setAction(AlarmActionReceiver.ACTION)
            .setData(Uri.parse("larmu://action/DISMISS/$occurrence")))
        shadowOf(Looper.getMainLooper()).idle()
        waitFor("the action sent") { server.actions().isNotEmpty() }
        val sent = server.actions().single()
        assertTrue(occurrence in sent.path, sent.path)
        val body = Json.parseToJsonElement(sent.body).jsonObject
        assertEquals("DISMISS", body["type"]!!.jsonPrimitive.content)
        assertEquals("SELF_DEVICES", body["requestedScope"]!!.jsonPrimitive.content)
        assertEquals(body["actionId"]!!.jsonPrimitive.content, sent.key, "the action ID is its key")
        waitFor("the row ended") { nextDue() == null }
        // And a work that sends it once there is a network, should this process not get to it.
        assertEquals(WorkInfo.State.ENQUEUED, work().single().state)
    }

    @Test fun aSendThatFailsIsTriedAgainUntilTheServerHasIt() = runBlocking {
        var calls = 0
        val server = Server { s -> if (s.path.endsWith("/actions") && calls++ == 0) json("""{"code":"UNAVAILABLE","messageKey":"x","requestId":"r"}""", 503) else json("{}") }
        signedIn(server)
        val occurrence = anOccurrence()
        assertIs<ActionResult.Applied>(dismiss(occurrence))
        waitFor("the first attempt") { server.actions().size == 1 && nextDue() != null }
        val result = TestListenableWorkerBuilder<ActionSendWorker>(context).build().doWork()
        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(2, server.actions().size, "tried again when its backoff was over, in the same run")
        assertEquals(1, server.actions().map { it.key }.toSet().size, "with the same key")
        assertNull(nextDue())
    }

    @Test fun anActionDueOnlyMuchLaterIsLeftToWorkManager() = runBlocking {
        val server = Server { s -> if (s.path.endsWith("/actions")) json("""{"code":"UNAVAILABLE","messageKey":"x","requestId":"r"}""", 503, retryAfter = "120")
            else json("{}") }
        signedIn(server)
        val occurrence = anOccurrence()
        assertIs<ActionResult.Applied>(dismiss(occurrence))
        // The answer is recorded on the row after the server saw the request: its next attempt after the server's Retry-After.
        waitFor("the server's Retry-After on the row") { nextDue()?.let { it - Clock.System.now() > 60.seconds } == true }
        assertEquals(1, server.actions().size)
        val result = TestListenableWorkerBuilder<ActionSendWorker>(context).build().doWork()
        assertEquals(ListenableWorker.Result.retry(), result, "WorkManager runs it again after its backoff")
        assertEquals(1, server.actions().size, "nothing sent before it is due")
    }

    /**
     * PRD 4·6.4 개정 10: a group action held for 나만 is not brought forward by the send right after it; the work sends it once
     * after the hold, as set.
     */
    @Test fun aHeldGroupActionGoesOnceAfterItsHoldAsSet() = runBlocking {
        val server = Server { json("{}") }
        signedIn(server)
        val occurrence = aGroupOccurrence()
        val held = assertIs<ActionResult.Applied>(EngineHost.get(context).call { core ->
            ActionSend.act(context, core, occurrence, ActionType.DISMISS, holdGroup = true) }).heldUntil
        kotlin.test.assertNotNull(held)
        Thread.sleep(500)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(server.actions().isEmpty(), "the send right after it leaves the held row alone")
        assertEquals(held.toEpochMilliseconds(), nextDue()?.toEpochMilliseconds(), "due when the hold is over (the row keeps milliseconds)")
        val result = TestListenableWorkerBuilder<ActionSendWorker>(context).build().doWork()
        assertEquals(ListenableWorker.Result.success(), result)
        assertTrue(Clock.System.now() >= held, "not before the hold is over")
        assertEquals("CONSENTED_GROUP", scopeOf(server.actions().single()), "once, as set")
        assertNull(nextDue())
    }

    /** 나만: the same action, narrowed between the sender's passes, goes at once and once, to my devices only. */
    @Test fun justMeSendsTheHeldActionOnceToMyDevicesAtOnce() = runBlocking {
        val server = Server { json("{}") }
        signedIn(server)
        val occurrence = aGroupOccurrence()
        assertIs<ActionResult.Applied>(EngineHost.get(context).call { core -> ActionSend.act(context, core, occurrence, ActionType.DISMISS, holdGroup = true) })
        assertTrue(ActionSend.narrow(context, occurrence))
        waitFor("sent without waiting out the hold") { server.actions().isNotEmpty() && nextDue() == null }
        assertEquals("SELF_DEVICES", scopeOf(server.actions().single()))
        assertFalse(ActionSend.narrow(context, occurrence), "nothing held any more")
        assertEquals(ListenableWorker.Result.success(), TestListenableWorkerBuilder<ActionSendWorker>(context).build().doWork())
        assertEquals(1, server.actions().size, "and only once")
    }

    @Test fun signedOutNothingGoesAnywhere() {
        val server = Server { json("{}") }
        install(server)
        val occurrence = aLocalOccurrence()
        assertIs<ActionResult.Applied>(dismiss(occurrence))
        Thread.sleep(300)
        assertTrue(server.seen.isEmpty())
        assertTrue(work().isEmpty(), "no work either")
    }

    /** A local alarm's dismiss (the 1-minute test's too) stays here while signed in: no work, no request. */
    @Test fun aLocalAlarmsDismissSchedulesNothing() {
        val server = Server { json("{}") }
        signedIn(server)
        val occurrence = aLocalOccurrence()
        assertIs<ActionResult.Applied>(dismiss(occurrence))
        Thread.sleep(300)
        assertTrue(server.actions().isEmpty())
        assertTrue(work().isEmpty(), "no work, no expedited quota")
    }

    /** Before the first unlock the dismiss is kept in DE storage; after USER_UNLOCKED it is merged into the outbox and sent. */
    @Test fun anActionBeforeTheFirstUnlockGoesRightAfterIt() {
        val server = Server { json("{}") }
        signedIn(server)
        val occurrence = anOccurrence()
        // The periodic check exists already (as after any earlier unlock): the test WorkManager would otherwise run it at once on
        // the engine thread inside the receiver, where its own engine call waits for that thread.
        ReconcileScheduler.ensure(context)
        val users = shadowOf(context.getSystemService(UserManager::class.java))
        users.setUserUnlocked(false)
        assertIs<ActionResult.Applied>(dismiss(occurrence), "journaled in DE")
        Thread.sleep(300)
        assertTrue(server.actions().isEmpty() && work().isEmpty(), "nothing can be sent before the unlock")
        users.setUserUnlocked(true)
        context.sendBroadcast(Intent(context, RecoveryReceiver::class.java).setAction(Intent.ACTION_USER_UNLOCKED))
        shadowOf(Looper.getMainLooper()).idle()
        waitFor("the action sent after the unlock") { server.actions().isNotEmpty() }
        assertTrue(occurrence in server.actions().single().path)
        waitFor("the row ended") { nextDue() == null }
        assertEquals(WorkInfo.State.ENQUEUED, work().single().state)
    }

    @Test fun fromAndroidTwelveTheWorkIsExpedited() {
        assertTrue(ActionSendWorker.request().workSpec.expedited)
        ActionSendWorker.enqueue(context)
        assertEquals(NetworkType.CONNECTED, work().single().constraints.requiredNetworkType)
    }

    /** Before Android 12 WorkManager would run an expedited work as a foreground service: an ordinary one instead. */
    @Test @Config(sdk = [30]) fun beforeAndroidTwelveAnOrdinaryWork() {
        assertFalse(ActionSendWorker.request().workSpec.expedited)
        ActionSendWorker.enqueue(context)
        assertEquals(WorkInfo.State.ENQUEUED, work().single().state)
        assertEquals(NetworkType.CONNECTED, work().single().constraints.requiredNetworkType)
    }

    @Test fun policy() {
        val now = Instant.parse("2026-12-02T02:31:07Z")
        assertEquals(ActionSendPolicy.Step.Done, ActionSendPolicy.after(null, now, 0.seconds, null))
        assertEquals(ActionSendPolicy.Step.Wait(2.seconds), ActionSendPolicy.after(now + 2.seconds, now, 0.seconds, ApiStatus.Kind.BACKOFF))
        assertEquals(ActionSendPolicy.Step.Wait(1.seconds), ActionSendPolicy.after(now - 5.seconds, now, 0.seconds, ApiStatus.Kind.BACKOFF), "due now: a gap first")
        assertEquals(ActionSendPolicy.Step.Later, ActionSendPolicy.after(now + 30.seconds, now, 0.seconds, null), "too far for this run")
        assertEquals(ActionSendPolicy.Step.Later, ActionSendPolicy.after(now + 10.seconds, now, 85.seconds, null), "past the run's budget")
        assertEquals(ActionSendPolicy.Step.Later, ActionSendPolicy.after(now, now, 0.seconds, ApiStatus.Kind.REAUTH), "the session first")
    }
}
