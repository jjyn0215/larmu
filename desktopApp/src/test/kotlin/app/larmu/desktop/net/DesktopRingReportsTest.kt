package app.larmu.desktop.net

import app.larmu.desktop.DesktopGraph
import app.larmu.desktop.DesktopPaths
import app.larmu.desktop.auth.FileSecretStore
import app.larmu.desktop.ring.ActiveRing
import app.larmu.desktop.ring.AlarmSound
import app.larmu.desktop.ring.DesktopRings
import app.larmu.desktop.ring.item
import app.larmu.engine.EngineCore
import app.larmu.engine.RingRequest
import app.larmu.engine.RingingMode
import app.larmu.engine.StopReason
import app.larmu.net.SessionStore
import app.larmu.net.SignIn
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.GroupReach
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.AckBatch
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.DeviceLoginResponse
import app.larmu.shared.protocol.ExecutionStatus
import app.larmu.shared.protocol.HourCycle
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.ProfileDto
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SessionGrant
import app.larmu.sync.AccountChange
import app.larmu.sync.ServerAlarm
import app.larmu.ui.ring.reaching
import app.larmu.ui.ring.scope
import app.larmu.ui.ring.selfOnly
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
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
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Review M2/L2 of the m10 merge (35e8326), against a scripted server through the desktop's own engine, session store, ledger and
 * client — what Android's RingReportsTest and AccountSyncTest (DI-10) check on the phone:
 * - [DesktopRingReports] (PRD 7.3, ringing-report): the engine's execution target, RINGING to `POST /sync/acks` at once, the
 *   server's group reach in [DesktopRingReports.reaches], the end queued in the account's outbox and sent, nothing for a ring that
 *   is not the signed-in account's, and [DesktopRingReports.dropAll].
 * - [DesktopRings.take] with selfOnly (개정 10 보류 정확도): nothing held, the action recorded for my devices only and sent at once.
 * - DI-10: an account that ends here, or another that begins, leaves 오늘 in the same engine step ([DesktopNetwork.shown]).
 */
class DesktopRingReportsTest {
    private val dir = Files.createTempDirectory("larmu-reports")
    private val graphs = mutableListOf<DesktopGraph>()

    @AfterTest fun clean() {
        graphs.forEach { runCatching { it.close() } }
        dir.toFile().deleteRecursively()
    }

    private val user = "11111111-1111-4111-8111-111111111111"
    private val other = "11111111-1111-4111-8111-1111111111bb"
    private val device = "22222222-2222-4222-8222-222222222222"
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val zone = TimeZone.currentSystemDefault()

    private class Seen(val path: String, val body: String)

    /** [acks] answers `POST /sync/acks`; the rest as the server would for these tests. */
    private inner class Server(val acks: (String) -> String = { """{"acks":0,"executions":1,"ignored":0}""" }) {
        val seen = mutableListOf<Seen>()
        private val profile = ProtocolJson.strict.encodeToString(ProfileDto.serializer(),
            ProfileDto(user, "지윤", "jiyun@example.com", "ko", "ko-KR", "Asia/Seoul", HourCycle.H23, termsVersion = "1", privacyVersion = "1", profileRevision = 1))
        val http = HttpClient(MockEngine { req ->
            val path = req.url.encodedPath.removePrefix("/api/v1")
            val body = (req.body as? TextContent)?.text.orEmpty()
            synchronized(seen) { seen += Seen(path, body) }
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            when {
                path == "/account/profile" -> respond(profile, HttpStatusCode.OK, json)
                path == "/sync/acks" -> respond(acks(body), HttpStatusCode.OK, json)
                path == "/sessions/revoke" -> respond("", HttpStatusCode.NoContent)
                path.endsWith("/actions") -> respond("{}", HttpStatusCode.OK, json)
                else -> respond("""{"code":"NOT_FOUND","messageKey":"x","requestId":"r"}""", HttpStatusCode.NotFound, json)
            }
        })
        fun reports(): List<AckBatch> = synchronized(seen) { seen.filter { it.path == "/sync/acks" } }
            .map { ProtocolJson.tolerant.decodeFromString(AckBatch.serializer(), it.body) }.filter { it.executions.isNotEmpty() }
        fun actions(): List<Seen> = synchronized(seen) { seen.filter { it.path.endsWith("/actions") } }
    }

    private val login = DeviceLoginResponse(
        DeviceDto(device, Platform.DESKTOP, alarmEnabled = true, hasPushToken = false, createdAt = Instant.parse("2026-12-01T00:00:00Z")),
        SessionGrant(user, device, "session-1", 3, Clock.System.now() + 90.days),
    )

    /** The app over [server], the account signed in here (its alarms ring here). */
    private fun signedIn(server: Server): DesktopGraph = runBlocking {
        val paths = DesktopPaths(env = { n -> if (n.startsWith("XDG_")) dir.resolve(n.lowercase()).toString() else null }, home = dir)
        val graph = DesktopGraph(paths, ledger = null, systemWatchers = false, http = server.http, baseUrl = "https://api.test/api/v1",
            secrets = FileSecretStore(dir.resolve("credentials"))).also { graphs += it }
        graph.start()
        waitFor("the stored session read") { graph.network.store.loaded }
        assertIs<SignIn.Done>(graph.network.account.signInWithPairing(login))
        assertEquals(EngineCore.accountNs(user), graph.host.call { it.accountNamespace() })
        graph
    }

    private fun tomorrowAtSeven() = ScheduleRule(LocalTime(7, 0), WeekdaySet.NONE, zone.id, Clock.System.now().toLocalDateTime(zone).date.plus(1, DateTimeUnit.DAY))

    /** The account's alarm as the sync brings it ([group]: its dismiss goes to the group, consent on). */
    private fun accountAlarm(graph: DesktopGraph, group: Boolean = false, rule: ScheduleRule = tomorrowAtSeven()): EngineCore.OccurrenceStatus {
        val version = ScheduleVersion(1, Clock.System.now() - 1.days, rule)
        val definition = if (group) AlarmDefinition(alarm, AlarmScope.GROUP, null, "99999999-9999-4999-8999-999999999999", "Study", 1, version)
        else AlarmDefinition(alarm, AlarmScope.PERSONAL, user, null, "Wake", 1, version)
        val mine = if (group) Participation(alarm, user, optedIn = true, revision = 1, membershipEpoch = 3, dismissScope = ActionScope.CONSENTED_GROUP,
            allowRemoteDismiss = true, dismissConsentEpoch = 1) else Participation(alarm, user, true, 1, null, 5)
        graph.host.call { it.applyAccountChange(user, "33333333-3333-4333-8333-000000000001", AccountChange.AlarmUpserted(ServerAlarm(definition, participation = mine))) }
        return graph.host.call { core -> core.status().open.first { it.alarmId == alarm } }
    }

    private fun ringOf(o: EngineCore.OccurrenceStatus, cycle: String = "cycle-1", group: Boolean = false): RingRequest {
        val now = Clock.System.now()
        return RingRequest(o.occurrenceId, o.alarmId, cycle, o.plannedAt, now, now + 10.minutes, RingingMode.SOUND, 5, true, group, false, null, false)
    }

    /** The reports as the graph builds them, with this test's say on whether the PC still shows the ring, and its sends counted. */
    private inner class Rig(val graph: DesktopGraph) {
        @Volatile var showing = true
        val sends = AtomicInteger()
        val reports = DesktopRingReports(graph.network.scope, graph.host, graph.network.store, graph.network.ledger, { graph.network.api.acks(it) },
            send = { sends.incrementAndGet(); graph.account.send() }, stillRinging = { showing }, log = graph.host.log)
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < until) { "timed out waiting for $what" }
            Thread.sleep(20)
        }
    }

    @Test fun anAccountRingIsReportedAtOnceAndItsEndGoesThroughTheOutbox() {
        val server = Server()
        val rig = Rig(signedIn(server))
        val o = accountAlarm(rig.graph)
        val request = ringOf(o)
        rig.reports.started(request)
        waitFor("the RINGING report") { server.reports().isNotEmpty() }
        // What the engine's execution target says of the occurrence, as the server verifies it.
        val start = server.reports().single().executions.single()
        assertEquals(ExecutionStatus.RINGING, start.status)
        assertEquals(o.occurrenceId, start.occurrenceId)
        assertEquals(alarm, start.alarmId)
        assertEquals(1, start.scheduleVersion)
        assertEquals(o.plannedAt, start.plannedAt)
        assertEquals("cycle-1", start.ringingCycleId)
        assertEquals(0, rig.sends.get(), "RINGING goes straight to the server, never through the outbox")

        rig.showing = false
        rig.reports.stopped(request, StopReason.SNOOZE)
        waitFor("the end") { server.reports().size == 2 }
        val end = server.reports().last().executions.single()
        assertEquals(ExecutionStatus.SNOOZED, end.status)
        assertEquals("SNOOZE", end.reason)
        assertTrue(end.executionSeq > start.executionSeq)
        assertEquals(1, rig.sends.get(), "queued in the account's outbox, then sent at once")
    }

    /** mine(t): a ring of an account that is not the one signed in here now is neither sent nor queued; a local alarm's has no target. */
    @Test fun aRingThatIsNotTheSignedInAccountsIsNotReported() {
        val server = Server()
        val rig = Rig(signedIn(server))
        val o = accountAlarm(rig.graph)
        val local = rig.graph.host.call { core -> core.createLocalAlarm(EngineCore.NewAlarm("Local", tomorrowAtSeven())) }!!
        val localRing = ringOf(rig.graph.host.call { core -> core.status().open.first { it.alarmId == local } }, cycle = "cycle-local")
        assertNull(rig.graph.host.call { it.executionTarget(localRing.occurrenceId) }, "a local alarm is this PC's alone")
        // The store now holds another account (the engine still has the first one's ring).
        rig.graph.network.store.save(SessionStore.Session("s-2", other, device, 1, Clock.System.now() + 90.days, "민준"))
        assertNotNull(rig.graph.host.call { it.executionTarget(o.occurrenceId) }, "the engine still names its account: only mine(t) stops it")
        val request = ringOf(o)
        rig.reports.started(request)
        rig.reports.started(localRing)
        Thread.sleep(500)
        rig.showing = false
        rig.reports.stopped(request, StopReason.DISMISS)
        rig.reports.stopped(localRing, StopReason.DISMISS)
        Thread.sleep(500)
        assertTrue(server.reports().isEmpty(), "nothing sent: ${server.reports()}")
        assertEquals(0, rig.sends.get(), "nothing queued")
    }

    /**
     * The server's reach for a group ring reaches [DesktopRingReports.reaches] (the ring window's judgment) and goes with the
     * ring; [DesktopRingReports.dropAll] (the app quits with a ring on) drops it and the ring, so no end is reported after it.
     */
    @Test fun theServersReachIsKeptWhileTheRingLastsAndDropAllEndsEverything() {
        lateinit var occurrence: String
        val server = Server { """{"acks":0,"executions":1,"ignored":0,"reach":[{"occurrenceId":"$occurrence","dismiss":false,"snooze":true}]}""" }
        val rig = Rig(signedIn(server))
        val o = accountAlarm(rig.graph, group = true)
        occurrence = o.occurrenceId
        val first = ringOf(o, group = true)
        rig.reports.started(first)
        waitFor("the server's reach") { rig.reports.reaches.value[occurrence] != null }
        val reach = rig.reports.reaches.value.getValue(occurrence)
        assertEquals(false, reach.dismiss)
        assertEquals(true, reach.snooze)
        rig.reports.stopped(first, StopReason.DISMISS)
        assertNull(rig.reports.reaches.value[occurrence], "gone with the ring")
        waitFor("the end") { server.reports().size == 2 }

        val second = ringOf(o, cycle = "cycle-2", group = true)
        rig.reports.started(second)
        waitFor("the second ring's reach") { rig.reports.reaches.value[occurrence] != null }
        val sent = server.reports().size
        rig.reports.dropAll()
        assertTrue(rig.reports.reaches.value.isEmpty(), "dropped with the rings")
        rig.reports.stopped(second, StopReason.CLOSED)
        Thread.sleep(500)
        assertEquals(sent, server.reports().size, "no end after dropAll: the server's evidence ages out by itself")
        assertEquals(1, rig.sends.get(), "only the first ring's end was queued")
    }

    private object Silent : AlarmSound {
        override val playing = false
        override fun start(sound: String) = true
        override fun stop() = Unit
    }

    /**
     * The ring window's tap on a group ring the server said would reach no one ([reaching], [selfOnly]): nothing held (no seconds,
     * no 나만), recorded for my devices only and sent at once — not after the group hold.
     */
    @Test fun aSelfOnlyTakeHoldsNothingAndGoesToMyDevicesAtOnce() {
        val server = Server()
        val graph = signedIn(server)
        val rings = DesktopRings(graph.host, { graph.ringing }, graph.tests, Silent, lock = null, useNotifications = false, onActed = { graph.account.send() })
        try {
            val o = accountAlarm(graph, group = true)
            val set = ActiveRing(ringOf(o, group = true), details = null, test = false).item(locked = false)
            assertEquals(ActionScope.CONSENTED_GROUP, set.scope(ActionType.DISMISS), "as set it goes to the group (and would be held)")
            val now = Clock.System.now()
            val shown = set.reaching(GroupReach(dismiss = false, snooze = false, at = now), now)
            assertTrue(selfOnly(set, shown, ActionType.DISMISS))
            val tapped = TimeSource.Monotonic.markNow()
            rings.take(shown, ActionType.DISMISS, null, online = true, selfOnly = true)
            assertNull(rings.held.value, "nothing held")
            waitFor("the dismiss sent") { server.actions().isNotEmpty() }
            assertTrue(tapped.elapsedNow() < EngineCore.GROUP_HOLD, "at once (${tapped.elapsedNow()})")
            val body = Json.parseToJsonElement(server.actions().first().body).jsonObject
            assertEquals("SELF_DEVICES", body["requestedScope"]!!.jsonPrimitive.content)
            assertEquals("DISMISS", body["type"]!!.jsonPrimitive.content)
            assertNull(rings.held.value)
        } finally {
            rings.close()
        }
    }

    // ---------------- DI-10 on the desktop: an account that ends here leaves 오늘 at once ----------------

    /** The time of day [h] hours from now (both alarms ring every day: the account's is the nearer one). */
    private fun everyDayIn(h: Int): ScheduleRule {
        val at = (Clock.System.now() + h.hours).toLocalDateTime(zone)
        return ScheduleRule(LocalTime(at.hour, at.minute), WeekdaySet.EVERY_DAY, zone.id, Clock.System.now().toLocalDateTime(zone).date)
    }

    private fun today(graph: DesktopGraph) = assertNotNull(graph.alarms.alarms.value).map { it.id }.toSet()

    /** 오늘 with the account's alarm and one made on this PC only; the local one's ID. */
    private fun bothOnToday(graph: DesktopGraph): String {
        val local = graph.host.call { core -> core.createLocalAlarm(EngineCore.NewAlarm("Local", everyDayIn(4))) }!!
        accountAlarm(graph, rule = everyDayIn(2))
        graph.host.call { graph.alarms.publish(it) }
        assertEquals(setOf(alarm, local), today(graph))
        return local
    }

    @Test fun aSignOutTakesTheAccountsAlarmsOffTodayAtOnce() = runBlocking {
        val graph = signedIn(Server())
        val local = bothOnToday(graph)
        graph.network.account.signOut()
        assertNull(graph.network.store.session.value)
        assertEquals(setOf(local), today(graph), "signed out: off 오늘 with nothing asked of the screen")
    }

    /** Another account begins here (A→B): A's alarms leave 오늘 with its namespace, in that engine step — before B's sync. */
    @Test fun anotherAccountTakesTheFirstAccountsAlarmsOffTodayAtOnce() {
        val graph = signedIn(Server())
        val local = bothOnToday(graph)
        graph.network.store.save(SessionStore.Session("s-2", other, device, 1, Clock.System.now() + 90.days, "민준"))
        graph.network.ledger.start(other, graph.network.store.installationId, 1, device)
        assertEquals(setOf(local), today(graph), "another account")
    }

    /** At start, a session that ended while the engine did not hear of it is ended there, and 오늘 says so. */
    @Test fun anAccountEndedAtStartLeavesToday() = runBlocking {
        val graph = signedIn(Server())
        val local = bothOnToday(graph)
        graph.network.store.clear(false)
        graph.network.account.align()
        assertEquals(setOf(local), today(graph), "aligned at start")
    }
}
