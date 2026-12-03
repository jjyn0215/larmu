package app.larmu.net

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.larmu.engine.EngineHost
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.protocol.AlarmDefinitionDto
import app.larmu.shared.protocol.Envelope
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.ParticipationUpdate
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.ScheduleDto
import app.larmu.shared.protocol.SnapshotAlarm
import app.larmu.shared.protocol.SyncFetchHint
import app.larmu.shared.protocol.SyncFetchReason
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * I3-4 on Android: the account's sync as the fetcher runs it — the first snapshot makes the cursor and arms what the account
 * sees, the membership epochs and the account's name come with it, the revision held of each alarm is said back (G1); then the
 * pages from its cursor. A RESYNC hint or a 410 takes a snapshot again (what is gone is forgotten); a DEVICE_DISABLED hint reads
 * this device's receiving again and the account's alarms stop here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountSyncTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val device = "00000000-0000-4000-8000-0000000000d1"
    private val group = "00000000-0000-4000-8000-00000000f00d"
    private val alarm = "00000000-0000-4000-8000-0000000a1a43"
    private val ns = AccountLedger.ns(user)

    @Before fun exact() = ShadowAlarmManager.setCanScheduleExactAlarms(true)
    @After fun reset() {
        // Work a test left queued must not run into the next one's (it would bind the network to that test's application).
        runCatching { androidx.work.WorkManager.getInstance(context).cancelAllWork().result.get() }
        AndroidNetwork.resetForTest(); AndroidSessionStore.resetForTest(); EngineHost.resetForTest(); app.larmu.ui.AndroidAlarmsPort.resetForTest()
    }

    private class Seen(val method: String, val path: String, val query: String, val body: String)
    private class Server(val answer: suspend MockRequestHandleScope.(Seen) -> HttpResponseData) {
        val seen = mutableListOf<Seen>()
        val http = HttpClient(MockEngine { req ->
            val s = Seen(req.method.value, req.url.encodedPath.removePrefix("/api/v1"), req.url.encodedQuery, (req.body as? TextContent)?.text.orEmpty())
            synchronized(seen) { seen += s }
            answer(s)
        })
    }

    private fun MockRequestHandleScope.json(body: String, status: Int = 200) = respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))

    private fun signedIn(server: Server): AndroidNetwork.Graph {
        val net = AndroidNetwork.installForTest(context, server.http, object : IdTokenSource {
            override suspend fun token(host: SignInHost?, interactive: Boolean) = IdToken.NeedsUser
        })
        net.store.save(SessionStore.Session("s-1", user, device, 3, Instant.parse("2027-01-01T00:00:00Z"), "지윤"))
        net.ledger.start(user, net.store.installationId, 3, device)
        return net
    }

    private val zone = TimeZone.currentSystemDefault()
    private fun gym(revision: Long) = SnapshotAlarm(AlarmDefinitionDto(alarm, AlarmScope.PERSONAL, user, null, "Gym", revision,
        ScheduleDto(1, Instant.parse("2026-10-01T00:00:00Z"), LocalTime(7, 0), 127, zone.id, Clock.System.now().toLocalDateTime(zone).date, enabled = true)), versions = emptyList())

    private fun snapshot(cursor: Long, alarms: List<SnapshotAlarm>, receiving: Boolean = true, name: String = "지윤", inGroup: Boolean = true) = """{"cursor":"$cursor",""" +
        """"generatedAt":"${Clock.System.now()}","profile":{"userId":"$user","displayName":"$name","uiLanguage":"ko","formatLocale":"ko-KR",""" +
        """"displayZoneId":"Asia/Seoul","hourCycle":"H23","age16ConfirmedAt":"2026-10-01T00:00:00Z","agePolicyVersion":"2026-10","termsVersion":"draft-2026-10",""" +
        """"privacyVersion":"draft-2026-10","profileRevision":"1"},"device":${device(receiving)},"sessionEpoch":"3",""" +
        """"groups":[${if (inGroup) groupJson else ""}],"alarms":[${alarms.joinToString(",") { ProtocolJson.strict.encodeToString(SnapshotAlarm.serializer(), it) }}],"tombstones":[]}"""

    private val groupJson = """{"groupId":"$group","name":"Study","revision":"1","role":"MEMBER","memberCount":2,"archived":false,"membershipEpoch":"5",""" +
        """"shareResponse":true,"shareRevision":"1"}"""

    private fun device(receiving: Boolean) = """{"deviceId":"$device","platform":"ANDROID","alarmEnabled":$receiving,"hasPushToken":true,"createdAt":"2026-10-01T00:00:00Z"}"""

    private fun page(nextCursor: Long, vararg events: String) = """{"events":[${events.joinToString(",")}],"nextCursor":"$nextCursor","hasMore":false}"""

    private fun hint(reason: String, seq: Long, aggregate: String = device) = ProtocolCodec.encodeEnvelope(Envelope(ProtocolCodec.SCHEMA_VERSION,
        "11111111-1111-4111-8111-0000000004%02d".format(seq), MessageType.SYNC_FETCH_HINT.channel, MessageType.SYNC_FETCH_HINT, OccurrenceId.PLAN_ALGORITHM_VERSION,
        emptyList(), user, device, 3, null, null, aggregate, 1, seq, issuedAt = Clock.System.now(), payload = ProtocolCodec.encodePayload(SyncFetchHint(aggregate, 1, seq, reason))))

    private fun reserved() = EngineHost.get(context).withLedger { it!!.reservations(ns).size }

    @Test fun theFirstFetchTakesTheSnapshotThenReadsOnFromItsCursor() = runBlocking {
        val server = Server { s ->
            when (s.path) {
                "/sync/snapshot" -> json(snapshot(40, listOf(gym(2)), name = "지윤 김"))
                "/sync" -> json(page(40))
                "/sync/acks" -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
                else -> json("{}", 404)
            }
        }
        val net = signedIn(server)
        assertEquals(SyncFetcher.Result.Done(0, 40), net.fetcher.fetch())
        assertEquals(listOf("/sync/snapshot", "/sync"), server.seen.map { it.path })
        assertEquals("cursor=40&limit=100", server.seen.last().query, "on from the snapshot's cursor")
        assertEquals(40L, net.ledger.cursor(user))
        assertTrue(reserved() > 0, "the account's alarm is armed here")
        assertEquals(mapOf(group to 5L), net.memberships.epochs(user))
        assertEquals("지윤 김", net.store.session.value?.displayName, "the account's one name")
        net.flush()
        val report = server.seen.single { it.path == "/sync/acks" }.body
        assertTrue(report.contains(""""alarms":[{"alarmId":"$alarm","appliedRevision":"2"}]"""), report)
    }

    @Test fun aResyncHintTakesASnapshotAgainAndForgetsWhatIsGone() = runBlocking {
        var snapshots = 0
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(if (++snapshots == 1) snapshot(40, listOf(gym(2))) else snapshot(41, emptyList()))
                s.path == "/sync" && s.query.startsWith("cursor=40") -> json(page(41, hint(SyncFetchReason.RESYNC, 41)))
                s.path == "/sync" -> json(page(41))
                else -> json("""{"acks":1,"executions":0,"ignored":0}""")
            }
        }
        val net = signedIn(server)
        assertIs<SyncFetcher.Result.Failed>(net.fetcher.fetch(), "one snapshot per fetch: the second one is the next fetch's")
        assertTrue(reserved() > 0)
        assertNull(net.ledger.cursor(user), "the resync asked for a snapshot")
        assertEquals(SyncFetcher.Result.Done(0, 41), net.fetcher.fetch())
        assertEquals(2, snapshots)
        assertEquals(0, reserved(), "the alarm the account no longer sees: forgotten, nothing armed")
        assertNull(EngineHost.get(context).withLedger { it!!.loadRecord(ns, alarm) })
    }

    @Test fun aDeviceDisabledHintReadsThisDevicesReceivingAgain() = runBlocking {
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(gym(2))))
                s.path == "/sync" && s.query.startsWith("cursor=40") -> json(page(42, hint(SyncFetchReason.DEVICE_DISABLED, 42)))
                s.path == "/sync" -> json(page(42))
                s.path == "/devices" -> json("""{"devices":[${device(false)}],"activeAlarmDevices":0,"alarmDeviceLimit":3}""")
                else -> json("""{"acks":1,"executions":0,"ignored":0}""")
            }
        }
        val net = signedIn(server)
        assertIs<SyncFetcher.Result.Done>(net.fetcher.fetch())
        assertTrue(server.seen.any { it.path == "/devices" && it.method == "GET" })
        assertEquals(false, net.ledger.receiving(user, device))
        assertEquals(0, reserved(), "turned off elsewhere: nothing of the account is armed here")
    }

    @Test fun aGoneLogTakesASnapshotInTheSameFetch() = runBlocking {
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(60, listOf(gym(3))))
                s.path == "/sync" && s.query.startsWith("cursor=40") -> json("""{"code":"FULL_SYNC_REQUIRED","messageKey":"x","requestId":"r"}""", 410)
                s.path == "/sync" -> json(page(60))
                else -> json("""{"acks":1,"executions":0,"ignored":0}""")
            }
        }
        val net = signedIn(server)
        app.larmu.engine.EngineHost.get(context).withLedger { it!!.takeSnapshotCursor(AccountLedger.ns(user), 40, kotlinx.datetime.Clock.System.now()) }
        assertEquals(SyncFetcher.Result.Done(0, 60), net.fetcher.fetch())
        assertEquals(listOf("/sync", "/sync/snapshot", "/sync"), server.seen.filter { it.path != "/sync/acks" }.map { it.path })
        assertEquals(3L, EngineHost.get(context).withLedger { it!!.loadRecord(ns, alarm)!!.revision })
    }

    /** Signed in, back in the app, back online: what is queued goes, then the sync, then what it queued; failing, WorkManager takes it. */
    @Test fun syncSendsWhatIsQueuedThenFetchesThenWhatItQueued() = runBlocking {
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context,
            androidx.work.Configuration.Builder().setExecutor(androidx.work.testing.SynchronousExecutor()).build())
        var online = true
        val server = Server { s ->
            if (!online) throw java.io.IOException("offline")
            when (s.path) {
                "/sync/snapshot" -> json(snapshot(40, listOf(gym(2))))
                "/sync" -> json(page(40))
                else -> json("""{"acks":1,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        net.ledger.queueAcks(user, 3, listOf(app.larmu.shared.protocol.AckRequest("11111111-1111-4111-8111-000000000499", app.larmu.shared.protocol.AckStatus.APPLIED)))
        net.sync()
        val until = System.currentTimeMillis() + 10_000
        while (synchronized(server.seen) { server.seen.count { it.path == "/sync/acks" } } < 2 && System.currentTimeMillis() < until) Thread.sleep(20)
        // The phone's own name (DeviceNameSync, GET /devices) follows the sync on its own schedule: not part of this order.
        val synced = synchronized(server.seen) { server.seen.filter { it.path != "/devices" } }
        assertEquals(listOf("/sync/acks", "/sync/snapshot", "/sync", "/sync/acks"), synced.map { it.path })
        assertTrue(synced.last().body.contains(""""appliedRevision":"2""""), "the revisions held, sent at once")
        online = false
        net.ledger.resetCursor(user)
        net.sync()
        val later = System.currentTimeMillis() + 10_000
        while (!AccountSyncWorker.fetchPending(context) && System.currentTimeMillis() < later) Thread.sleep(20)
        assertTrue(AccountSyncWorker.fetchPending(context), "offline: WorkManager fetches once there is a network")
    }

    /**
     * I3-4 review M2: signed out and in again (the same account) while a page was being read — nothing of that page lands in the
     * new namespace (no cursor, no ACK): its first sync is still a snapshot. Sessions are compared by token, not by account.
     */
    @Test fun aPageReadAcrossASignOutAndInLeavesTheNewNamespaceAlone() = runBlocking {
        lateinit var net: AndroidNetwork.Graph
        val server = Server { s ->
            if (s.path == "/sync") {
                net.account.endHere(user) // signed out…
                net.store.save(SessionStore.Session("s-2", user, device, 4, Instant.parse("2027-01-01T00:00:00Z"), "지윤")) // …and in again
                net.ledger.start(user, net.store.installationId, 4, device)
                json(page(41, hint(SyncFetchReason.PAYLOAD_TOO_LARGE, 41)))
            } else json("""{"acks":1,"executions":0,"ignored":0}""")
        }
        net = signedIn(server)
        EngineHost.get(context).withLedger { it!!.takeSnapshotCursor(ns, 40, Clock.System.now()) }
        assertIs<SyncFetcher.Result.Failed>(net.fetcher.fetch(), "another session now: tried again with it")
        assertNull(net.ledger.cursor(user), "the new namespace starts with a snapshot")
        assertEquals(0L, EngineHost.get(context).withLedger { it!!.outboxCount(ns, "PENDING") }, "no ACK of the old session's page")
    }

    // ---------------- I3-5: this device's changes of the account's alarms ----------------

    private fun gymAt(revision: Long, time: LocalTime, version: Long = 1, title: String = "Gym") = AlarmDefinitionDto(alarm, AlarmScope.PERSONAL, user, null, title, revision,
        ScheduleDto(version, Instant.parse("2026-10-01T00:00:00Z").plus(kotlin.time.Duration.parse("${version}d")), time, 127, zone.id, Clock.System.now().toLocalDateTime(zone).date, enabled = true))
    private fun alarmDto(d: AlarmDefinitionDto, participation: app.larmu.shared.protocol.ParticipationDto? = null) =
        ProtocolJson.strict.encodeToString(app.larmu.shared.protocol.AlarmDto.serializer(), app.larmu.shared.protocol.AlarmDto(d, participation, canEdit = true))
    private fun state() = EngineHost.get(context).withLedger { l -> l!!.loadRecord(ns, alarm)!!.let { it.revision to it.definition!!.schedule.rule.localTime } }
    private suspend fun <T> until(what: String = "", read: () -> T?): T {
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) { read()?.let { return it }; kotlinx.coroutines.delay(100) }
        throw AssertionError("timed out waiting for $what")
    }

    /** FR-015: changed in the editor, the account's alarm rings so here at once and goes to the server; its answer confirms it. */
    @Test fun aChangeOfTheAccountsAlarmGoesToTheServerAndIsConfirmed() = runBlocking {
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(gym(2))))
                s.path == "/sync" -> json(page(40))
                s.method == "PATCH" && s.path == "/alarms/$alarm" -> json(alarmDto(gymAt(3, LocalTime(6, 30), version = 2)))
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        net.fetcher.fetch()
        val port = app.larmu.ui.AndroidAlarmsPort.get(context)
        val rule = app.larmu.shared.domain.ScheduleRule(LocalTime(6, 30), app.larmu.shared.domain.WeekdaySet.EVERY_DAY, zone.id, Clock.System.now().toLocalDateTime(zone).date)
        val saved = port.savePersonal(app.larmu.ui.platform.AlarmEdit(alarm, "Gym", rule))!!
        assertEquals(LocalTime(6, 30), saved.time, "applied here at once")
        val patch = until("the PATCH") { synchronized(server.seen) { server.seen.firstOrNull { it.method == "PATCH" } } }
        assertTrue(patch.body.contains(""""baseRevision":"2""""), patch.body)
        assertEquals(3L to LocalTime(6, 30), until("revision 3: ${state()}") { state().takeIf { it.first == 3L } }, "confirmed on the server's revision")
        assertEquals(false, EngineHost.get(context).withLedger { it!!.writePending(ns, alarm) })
    }

    /** A change made elsewhere meanwhile: the 409 leaves this one as a draft to compare, and the latest rings here until then. */
    @Test fun aConflictLeavesADraftToCompare() = runBlocking {
        val latest = gymAt(4, LocalTime(9, 0), version = 2, title = "Gym (web)")
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(gym(2))))
                s.path == "/sync" -> json(page(40))
                s.method == "PATCH" -> json("""{"code":"REVISION_CONFLICT","messageKey":"x","requestId":"r","currentRevision":"4","latestAlarm":${alarmDto(latest)}}""", 409)
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        net.fetcher.fetch()
        val rule = app.larmu.shared.domain.ScheduleRule(LocalTime(6, 30), app.larmu.shared.domain.WeekdaySet.EVERY_DAY, zone.id, Clock.System.now().toLocalDateTime(zone).date)
        app.larmu.ui.AndroidAlarmsPort.get(context).savePersonal(app.larmu.ui.platform.AlarmEdit(alarm, "Gym", rule))
        assertEquals(4L to LocalTime(9, 0), until { state().takeIf { it.first == 4L } }, "the latest rings here meanwhile")
        val draft = EngineHost.get(context).withLedger { it!!.draft(ns, alarm) }!!
        assertEquals("REVISION_CONFLICT" to LocalTime(6, 30), draft.rejectCode to draft.draft.rule.localTime)
        assertEquals(2L, draft.baseRevision)
    }

    /** FR-003: an alarm made before sign-in, moved at the sign-in's question — the server keeps its ID, it moves here as it is. */
    @Test fun anAlarmMadeBeforeSignInMovesToTheAccount() = runBlocking {
        val zone = TimeZone.currentSystemDefault()
        val rule = app.larmu.shared.domain.ScheduleRule(LocalTime(7, 0), app.larmu.shared.domain.WeekdaySet.EVERY_DAY, zone.id, Clock.System.now().toLocalDateTime(zone).date)
        val wake = EngineHost.get(context).call { it.createLocalAlarm(app.larmu.engine.EngineCore.NewAlarm("Wake", rule))!! }
        lateinit var importId: String
        val server = Server { s ->
            if (s.path == "/imports") {
                importId = ProtocolJson.tolerant.decodeFromString(app.larmu.shared.protocol.ImportRequest.serializer(), s.body).importId
                json("""{"importId":"$importId","items":[{"localAlarmId":"$wake","alarmId":"$wake","revision":"1"}]}""")
            } else json("""{"acks":0,"executions":0,"ignored":0}""")
        }
        val net = signedIn(server)
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val port = AndroidAccountPort(activity, net)
        assertEquals(1, port.moveToAccount(setOf(wake)))
        assertTrue(server.seen.any { it.path == "/imports" && it.body.contains(wake) })
        val local = EngineHost.get(context).withLedger { l -> l!!.sessions().first { it.account_id == null }.owner_ns }
        assertNull(EngineHost.get(context).withLedger { it!!.loadRecord(local, wake) }, "not this install's any more")
        assertEquals(user, EngineHost.get(context).withLedger { it!!.loadRecord(ns, wake)!!.definition!!.ownerUserId }, "the account's, the same ID")
    }

    // ---------------- I3-5: group schedule drafts and the comparison ----------------

    private val studyId = "00000000-0000-4000-8000-0000000a1a44"
    /** A later [scheduleVersion] takes effect a day later each (the shared reducer keeps the versions in effectiveAt order). */
    private fun study(revision: Long, time: LocalTime = LocalTime(7, 0), title: String = "Study", scheduleVersion: Long = 1) = AlarmDefinitionDto(studyId, AlarmScope.GROUP, null, group, title, revision,
        ScheduleDto(scheduleVersion, Instant.fromEpochMilliseconds(Instant.parse("2026-10-01T00:00:00Z").toEpochMilliseconds() + (scheduleVersion - 1) * 86_400_000), time, 127, zone.id, Clock.System.now().toLocalDateTime(zone).date, enabled = true))
    private fun content(time: LocalTime, title: String = "Study") = app.larmu.shared.domain.DraftContent(title,
        app.larmu.shared.domain.ScheduleRule(time, app.larmu.shared.domain.WeekdaySet.EVERY_DAY, zone.id, Clock.System.now().toLocalDateTime(zone).date))
    private fun ledgerDraft() = EngineHost.get(context).withLedger { it!!.draft(ns, studyId) }

    /** FR-015: offline, a group's change is kept as a draft only (the confirmed schedule rings) and goes once there is a connection. */
    @Test fun anOfflineGroupChangeIsADraftSentLater() = runBlocking {
        var online = true
        val server = Server { s ->
            if (!online && s.path.startsWith("/alarms")) throw java.io.IOException("offline")
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(SnapshotAlarm(study(4), versions = emptyList()))))
                s.path == "/sync" -> json(page(40))
                s.method == "PATCH" && s.path == "/alarms/$studyId" -> json(alarmDto(study(5, LocalTime(6, 0))))
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        net.fetcher.fetch()
        online = false
        assertEquals(app.larmu.ui.platform.ScheduleSave.Drafted(studyId, isNew = false), net.schedules.save(studyId, group, content(LocalTime(6, 0)), 4))
        assertEquals(4L to LocalTime(6, 0), net.schedules.draft(studyId)!!.let { it.baseRevision to it.content.rule.localTime })
        assertEquals(LocalTime(7, 0), EngineHost.get(context).withLedger { l -> l!!.loadRecord(ns, studyId)!!.definition!!.schedule.rule.localTime },
            "the confirmed schedule keeps ringing")
        online = true
        net.flush()
        assertTrue(server.seen.any { it.method == "PATCH" && it.body.contains(""""baseRevision":"4"""") }, "sent on its base")
        assertNull(ledgerDraft(), "taken: the draft goes")
    }

    /** A 409 keeps the change to compare; resolved, it goes as a draft on the latest revision. */
    @Test fun aGroupChangeThatMetANewerOneIsComparedAndSentOnTheLatest() = runBlocking {
        val latest = study(6, LocalTime(8, 0), title = "Study (Admin)")
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(SnapshotAlarm(study(4), versions = emptyList()))))
                s.path == "/sync" -> json(page(40))
                s.method == "PATCH" && s.body.contains(""""baseRevision":"4"""") ->
                    json("""{"code":"REVISION_CONFLICT","messageKey":"x","requestId":"r","currentRevision":"6","latestAlarm":${alarmDto(latest)}}""", 409)
                s.method == "PATCH" -> json(alarmDto(study(7, LocalTime(6, 0), title = "Study (Admin)")))
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        net.fetcher.fetch()
        assertEquals(app.larmu.ui.platform.ScheduleSave.Conflict(studyId), net.schedules.save(studyId, group, content(LocalTime(6, 0)), 4))
        val engine = EngineHost.get(context)
        val c = engine.call { it.comparison(studyId) }!!
        assertEquals(6L to LocalTime(6, 0), c.latest.revision to c.draft.draft.rule.localTime)
        assertEquals(LocalTime(8, 0), c.latest.schedule.rule.localTime, "the latest is here meanwhile")
        assertTrue(engine.call { it.resolveComparison(studyId, content(LocalTime(6, 0), title = "Study (Admin)")) })
        net.flush()
        assertTrue(server.seen.any { it.method == "PATCH" && it.body.contains(""""baseRevision":"6"""") }, "on the latest revision")
        assertNull(ledgerDraft())
        assertEquals(7L, EngineHost.get(context).withLedger { it!!.loadRecord(ns, studyId)!!.revision })
    }

    /**
     * I3-5 review Medium 3 / Low 5: a group change that met a newer one is compared from the base it was sent on — not from the
     * confirmed one this device took since — and 다시 편집 opens the editor on mine, its original base kept: saved again it goes
     * on that base and the server compares again.
     */
    @Test fun aComparedGroupChangeEditedAgainGoesOnItsOriginalBase() = runBlocking {
        val latest = study(6, LocalTime(8, 0), title = "Study (Admin)")
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(SnapshotAlarm(study(4), versions = emptyList()))))
                s.path == "/sync" -> json(page(40))
                s.method == "PATCH" && s.body.contains(""""baseRevision":"4"""") ->
                    json("""{"code":"REVISION_CONFLICT","messageKey":"x","requestId":"r","currentRevision":"6","latestAlarm":${alarmDto(latest)}}""", 409)
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        net.fetcher.fetch()
        val engine = EngineHost.get(context)
        // The editor opened on rev 4; the newer one reached this device before 저장.
        engine.call { it.applyAccountChange(user, "11111111-1111-4111-8111-000000000601", app.larmu.sync.AccountChange.AlarmUpserted(app.larmu.sync.ServerAlarm(latest.toDomain()))) }
        assertEquals(app.larmu.ui.platform.ScheduleSave.Conflict(studyId), net.schedules.save(studyId, group, content(LocalTime(6, 0)), 4, base = content(LocalTime(7, 0))))
        val compared = engine.call { it.comparison(studyId) }!!
        assertEquals(4L to LocalTime(7, 0), compared.draft.baseRevision to compared.draft.base!!.rule.localTime, "the base it was sent on")
        val kept = net.schedules.draft(studyId)!!
        assertEquals(Triple(4L, LocalTime(6, 0), false), Triple(kept.baseRevision, kept.content.rule.localTime, kept.rejected), "the editor starts from mine")
        assertEquals(app.larmu.ui.platform.ScheduleSave.Conflict(studyId), net.schedules.save(studyId, group, content(LocalTime(6, 15)), kept.baseRevision))
        val again = engine.call { it.comparison(studyId) }!!
        assertEquals(Triple(4L, LocalTime(7, 0), LocalTime(6, 15)), Triple(again.draft.baseRevision, again.draft.base!!.rule.localTime, again.draft.draft.rule.localTime))
        assertEquals(2, server.seen.count { it.method == "PATCH" && it.body.contains(""""baseRevision":"4"""") })
    }

    // ---------------- 2026-12-02: a group alarm saved here is on 오늘 at once ----------------

    /** The group alarm [d] as the server logs it for this account (it is not pushed to the device that made it: the sync reads it). */
    private fun upsert(d: AlarmDefinitionDto, seq: Long) = ProtocolCodec.encodeEnvelope(Envelope(ProtocolCodec.SCHEMA_VERSION,
        "11111111-1111-4111-8111-0000000005%02d".format(seq), MessageType.ALARM_UPSERT.channel, MessageType.ALARM_UPSERT, OccurrenceId.PLAN_ALGORITHM_VERSION,
        emptyList(), user, device, 3, group, 5, d.alarmId, d.revision, seq, issuedAt = Clock.System.now(), payload = ProtocolCodec.encodePayload(app.larmu.shared.protocol.AlarmUpsert(d))))

    /** 오늘 as the screen has it: the list the alarms port published, once what was queued on the engine thread has run. */
    private fun today(): List<app.larmu.ui.platform.AlarmItem> {
        EngineHost.get(context).call { }
        return app.larmu.ui.AndroidAlarmsPort.get(context).alarms.value.orEmpty()
    }

    /** A sync as the app runs it ([AndroidNetwork.Graph.sync]): the fetch, then what it changed published to 오늘. */
    private suspend fun fetched(net: AndroidNetwork.Graph) = net.fetcher.fetch().also { net.shown() }

    /** s1-verification 3.1: what a `POST /sync/acks` says this device applied of [id]. */
    private fun says(id: String, revision: Long) = """"alarms":[{"alarmId":"$id","appliedRevision":"$revision"}]"""
    private fun reports(server: Server) = synchronized(server.seen) { server.seen.filter { it.path == "/sync/acks" }.map { it.body } }

    /** Where this phone is armed for the account (local times of the OS reservations). */
    private fun armedAt() = EngineHost.get(context).withLedger { l -> l!!.reservations(ns).map { Instant.fromEpochMilliseconds(it.trigger_at_ms).toLocalDateTime(zone).time }.toSet() }

    /**
     * 2026-12-02 (S24+): a new group alarm made here reached 오늘 only when the app was opened again — the server does not push a
     * change to the device that made it, and its answer was not taken here. Now the answer is taken at once (no sync asked for);
     * the sync's copy of it and a snapshot later leave one card.
     */
    @Test fun aNewGroupAlarmIsOnTodayAtOnceAndOnceAfterTheSync() = runBlocking {
        var made = false
        var snapshots = 0
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(if (++snapshots == 1) 40 else 42, if (made) listOf(SnapshotAlarm(study(1), versions = emptyList())) else emptyList()))
                s.path == "/sync" && !made -> json(page(40))
                s.path == "/sync" && s.query.startsWith("cursor=40") -> json(page(41, upsert(study(1), 41)))
                s.path == "/sync" && s.query.startsWith("cursor=41") -> json(page(42, hint(SyncFetchReason.RESYNC, 42)))
                s.path == "/sync" -> json(page(42))
                s.method == "POST" && s.path == "/alarms" -> { made = true; json(alarmDto(study(1)), 201) }
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        fetched(net)
        assertTrue(today().none { it.id == studyId })
        val asked = synchronized(server.seen) { server.seen.size }
        assertEquals(app.larmu.ui.platform.ScheduleSave.Saved(studyId, 1), net.schedules.save(null, group, content(LocalTime(7, 0)), 0))
        val card = today().filter { it.id == studyId }
        assertEquals(listOf(Triple("Study", LocalTime(7, 0), group)), card.map { Triple(it.title, it.time, it.group?.id) }, "on 오늘 at once, the app not opened again")
        assertEquals(false, card.single().participating, "its maker has not joined it (edit.groupHint)")
        net.flush()
        val after = synchronized(server.seen) { server.seen.drop(asked) }
        assertEquals(listOf("/alarms", "/sync/acks"), after.map { it.path }, "no sync asked for: the answer is taken here and reported at once (3.1)")
        assertTrue(after.last().body.contains(says(studyId, 1)), after.last().body)
        fetched(net)
        assertEquals(1, today().count { it.id == studyId }, "the sync's copy (the same revision): still one card")
        assertEquals(42L, assertIs<SyncFetcher.Result.Done>(fetched(net), "the resync: a snapshot again").cursor)
        assertEquals(2, snapshots)
        assertEquals(1, today().count { it.id == studyId }, "a snapshot (the app opened again): still one card")
    }

    /** The same for a change of the group's schedule saved here: 오늘 has the new time at once, not after the next sync. */
    @Test fun aGroupScheduleChangeSavedHereIsOnTodayAtOnce() = runBlocking {
        var patched = false
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(SnapshotAlarm(study(4), versions = emptyList()))))
                s.path == "/sync" && s.query.startsWith("cursor=40") && patched -> json(page(41, upsert(study(5, LocalTime(6, 0), scheduleVersion = 2), 41)))
                s.path == "/sync" -> json(page(if (patched) 41 else 40))
                s.method == "PATCH" && s.path == "/alarms/$studyId" -> { patched = true; json(alarmDto(study(5, LocalTime(6, 0), scheduleVersion = 2))) }
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        fetched(net)
        assertEquals(listOf(LocalTime(7, 0)), today().filter { it.id == studyId }.map { it.time })
        assertEquals(app.larmu.ui.platform.ScheduleSave.Saved(studyId, 5), net.schedules.save(studyId, group, content(LocalTime(6, 0)), 4, base = content(LocalTime(7, 0))))
        assertEquals(listOf(LocalTime(6, 0)), today().filter { it.id == studyId }.map { it.time }, "the new time at once")
        assertEquals(5L, EngineHost.get(context).withLedger { it!!.loadRecord(ns, studyId)!!.revision })
        net.flush()
        assertEquals(1, reports(server).count { it.contains(says(studyId, 5)) }, "reported at once (3.1)")
        fetched(net)
        assertEquals(listOf(LocalTime(6, 0)), today().filter { it.id == studyId }.map { it.time }, "the sync's copy: one card, the same")
    }

    /** Joined (it rings here): a change of the schedule saved here is armed at the new time at once, not after the next sync. */
    @Test fun aJoinedGroupAlarmChangedHereIsArmedAtTheNewTimeAtOnce() = runBlocking {
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(studyAlarm(true, 1))))
                s.path == "/sync" -> json(page(40))
                s.method == "PATCH" && s.path == "/alarms/$studyId" -> json(alarmDto(study(5, LocalTime(6, 0), scheduleVersion = 2), participation(true, 1)))
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        fetched(net)
        assertEquals(setOf(LocalTime(7, 0)), armedAt(), "joined: armed here")
        assertEquals(app.larmu.ui.platform.ScheduleSave.Saved(studyId, 5), net.schedules.save(studyId, group, content(LocalTime(6, 0)), 4, base = content(LocalTime(7, 0))))
        assertEquals(setOf(LocalTime(6, 0)), armedAt(), "the new time armed at once")
        assertEquals(true, today().single { it.id == studyId }.participating)
    }

    /** Joined but not ringing on this phone (its binding off): the answer carries no binding — still not armed here. */
    @Test fun aJoinedAlarmOffOnThisPhoneStaysOffWhenChangedHere() = runBlocking {
        val off = SnapshotAlarm(study(4), versions = emptyList(), participation = participation(true, 1), binding = app.larmu.shared.protocol.BindingDto(device, studyId, false, 1))
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(off)))
                s.path == "/sync" -> json(page(40))
                s.method == "PATCH" && s.path == "/alarms/$studyId" -> json(alarmDto(study(5, LocalTime(6, 0), scheduleVersion = 2), participation(true, 1)))
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        fetched(net)
        assertTrue(armedAt().isEmpty(), "off on this phone")
        assertEquals(app.larmu.ui.platform.ScheduleSave.Saved(studyId, 5), net.schedules.save(studyId, group, content(LocalTime(6, 0)), 4, base = content(LocalTime(7, 0))))
        assertTrue(armedAt().isEmpty(), "still off here")
        assertEquals(false, EngineHost.get(context).withLedger { it!!.deviceSetting(ns, studyId)?.enabled }, "the binding kept")
        assertEquals(listOf(LocalTime(6, 0)), today().filter { it.id == studyId }.map { it.time })
    }

    /** [meanwhile] happens here while the PATCH is on its way (a change elsewhere pushed, a sign-out); then its answer, revision 5, comes. */
    private fun taken(change: app.larmu.sync.AccountChange) = { EngineHost.get(context).call { it.applyAccountChange(user, "11111111-1111-4111-8111-000000000699", change) }; Unit }

    private suspend fun savedAfter(meanwhile: () -> Unit): Pair<AndroidNetwork.Graph, Server> {
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(SnapshotAlarm(study(4), versions = emptyList()))))
                s.path == "/sync" -> json(page(40))
                s.method == "PATCH" && s.path == "/alarms/$studyId" -> {
                    meanwhile()
                    json(alarmDto(study(5, LocalTime(6, 0), scheduleVersion = 2)))
                }
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        fetched(net)
        assertEquals(app.larmu.ui.platform.ScheduleSave.Saved(studyId, 5), net.schedules.save(studyId, group, content(LocalTime(6, 0)), 4, base = content(LocalTime(7, 0))))
        net.flush()
        return net to server
    }

    /** A newer revision taken while the save was on its way: the answer (older, STALE) does not undo it, nor is it reported. */
    @Test fun aNewerRevisionTakenMeanwhileStaysAndTheAnswerIsNotReported() = runBlocking {
        val (_, server) = savedAfter(taken(app.larmu.sync.AccountChange.AlarmUpserted(app.larmu.sync.ServerAlarm(study(6, LocalTime(5, 0), scheduleVersion = 3).toDomain()))))
        assertEquals(listOf(LocalTime(5, 0)), today().filter { it.id == studyId }.map { it.time }, "the newer one stays")
        assertEquals(6L, EngineHost.get(context).withLedger { it!!.loadRecord(ns, studyId)!!.revision })
        assertTrue(reports(server).none { it.contains(""""alarmId":"$studyId","appliedRevision":"5"""") }, "revision 5 is not what this phone holds")
    }

    /** Deleted elsewhere while the save was on its way: the answer (REJECTED, gone) does not bring it back, nor is it reported. */
    @Test fun aTombstoneTakenMeanwhileStaysAndTheAnswerIsNotReported() = runBlocking {
        val (_, server) = savedAfter(taken(app.larmu.sync.AccountChange.AlarmDeleted(studyId, 6, Clock.System.now())))
        assertTrue(today().none { it.id == studyId }, "gone stays gone")
        assertTrue(EngineHost.get(context).withLedger { it!!.loadRecord(ns, studyId)!!.isTombstoned })
        assertTrue(reports(server).none { it.contains(""""alarmId":"$studyId","appliedRevision":"5"""") })
    }

    /**
     * Signed out and in again while the save was on its way (the session of epoch 3 that sent it is over, epoch 4 here now): the
     * answer is the server's all the same, but no report goes for it under the new session (3.1: the session that sent it only).
     */
    @Test fun anAnswerComingAfterTheSessionChangedIsNotReported() = runBlocking {
        val (_, server) = savedAfter {
            val ledger = AndroidNetwork.ledger(context)
            ledger.end(user)
            ledger.start(user, AndroidSessionStore.get(context).installationId, 4, device)
        }
        assertEquals(4L, EngineHost.get(context).withLedger { it!!.session(ns)!!.session_epoch }, "the new session")
        assertTrue(reports(server).none { it.contains(""""alarmId":"$studyId","appliedRevision":"5"""") }, "nothing reported for the old session's answer")
    }

    /** An answer this version cannot read as an alarm: saved all the same (the server has it), not shown and not reported. */
    @Test fun anAnswerNotReadAsAnAlarmIsSavedAndNotReported() = runBlocking {
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, emptyList()))
                s.path == "/sync" -> json(page(40))
                s.method == "POST" && s.path == "/alarms" -> json(alarmDto(study(1)).replace(studyId, "a-1"), 201)
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        fetched(net)
        assertEquals(app.larmu.ui.platform.ScheduleSave.Saved("a-1", 1), net.schedules.save(null, group, content(LocalTime(7, 0)), 0))
        assertTrue(today().none { it.title == "Study" }, "not taken here: the next sync brings it")
        net.flush()
        assertTrue(reports(server).isEmpty(), "nothing reported")
    }

    /** Design `acct`: only the masked address is ever kept (no raw address on disk), and it goes with the session. */
    @Test fun onlyTheMaskedAddressIsKept() {
        val store = AndroidSessionStore.get(context)
        store.save(SessionStore.Session("token-value", user, "device-1", 1, Instant.parse("2030-01-01T00:00:00Z"), "지윤"))
        store.setEmail("jiyun@gmail.com")
        assertEquals("ji•••@gmail.com", store.session.value!!.maskedEmail)
        val kept = java.io.File(context.applicationInfo.dataDir, "shared_prefs").listFiles().orEmpty().joinToString { it.readText() }
        assertTrue(!kept.contains("jiyun"), "never as it is")
        store.rename("지윤2")
        assertEquals("ji•••@gmail.com", store.session.value!!.maskedEmail, "a new name keeps it")
        store.clear()
        store.save(SessionStore.Session("token-value", user, "device-1", 1, Instant.parse("2030-01-01T00:00:00Z"), "지윤"))
        assertNull(store.session.value!!.maskedEmail, "gone with the session")
    }

    /** FR-008: the switch of 그룹·가입 직후·편집기 goes to the server (`PUT participation`, consents off) and rings with its answer. */
    @Test fun joiningAGroupAlarmGoesToTheServerAndRingsWithTheAnswer() = runBlocking {
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(SnapshotAlarm(study(4), versions = emptyList()))))
                s.path == "/sync" -> json(page(40))
                s.method == "PUT" && s.path == "/alarms/$studyId/participation" -> json("""{"alarmId":"$studyId","userId":"$user","optedIn":true,"revision":"1","snoozeMinutes":5,""" +
                    """"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,"allowRemoteSnooze":false,"dismissConsentEpoch":"0","snoozeConsentEpoch":"0"}""")
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        net.fetcher.fetch()
        val alarms = app.larmu.ui.AndroidAlarmsPort.get(context)
        val port = app.larmu.ui.AndroidParticipationPort(context, alarms)
        val answer = port.setParticipating(studyId, true)
        assertTrue(answer is app.larmu.ui.platform.ParticipationResult.Done && answer.alarm.mine.optedIn, "not refused for want of a connection")
        net.flush()
        val put = server.seen.single { it.method == "PUT" && it.path == "/alarms/$studyId/participation" }
        assertTrue(put.body.contains(""""optedIn":true""") && put.body.contains(""""baseRevision":"0"""") && put.body.contains(""""allowRemoteDismiss":false"""), put.body)
        val confirmed = EngineHost.get(context).withLedger { it!!.loadConsent(ns, studyId, user)!!.confirmed }
        assertTrue(confirmed.optedIn)
        assertEquals(false, EngineHost.get(context).withLedger { it!!.writePending(ns, studyId) })
    }

    /** ROLE_CHANGED: an Admin again, a draft refused for the role goes again as it was. */
    @Test fun aDraftRefusedForTheRoleGoesAgainWhenTheRoleIsBack() = runBlocking {
        var role = "MEMBER"
        var hinted = false
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(SnapshotAlarm(study(4), versions = emptyList()))))
                s.path == "/sync" && s.query.startsWith("cursor=40") -> json(if (hinted) page(41, hint(SyncFetchReason.ROLE_CHANGED, 41, aggregate = group)) else page(40))
                s.path == "/sync" -> json(page(41))
                s.path == "/groups" -> json("""{"groups":[{"groupId":"$group","name":"Study","revision":"1","role":"$role","memberCount":2,"archived":false,""" +
                    """"membershipEpoch":"5","shareResponse":true,"shareRevision":"1"}],"groupLimit":5}""")
                s.method == "PATCH" && role == "MEMBER" -> json("""{"code":"ROLE_REQUIRED","messageKey":"x","requestId":"r"}""", 403)
                s.method == "PATCH" -> json(alarmDto(study(5, LocalTime(6, 0))))
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        net.fetcher.fetch() // the snapshot
        EngineHost.get(context).withLedger { l ->
            l!!.queueGroupDraft(ns, app.larmu.shared.domain.DraftPolicy.start(studyId, l.loadRecord(ns, studyId)!!.definition, content(LocalTime(6, 0)), "draft-key-9",
                Clock.System.now()), Clock.System.now())
        }
        net.flush()
        assertEquals("ROLE_REQUIRED", ledgerDraft()!!.rejectCode, "refused for the role: kept with the reason")
        role = "ADMIN"
        hinted = true
        net.fetcher.fetch() // the ROLE_CHANGED hint in the log
        net.flush()
        assertNull(ledgerDraft(), "sent again and taken")
        assertEquals(2, server.seen.count { it.method == "PATCH" })
    }

    /** I3-5: a group alarm's card carries its group's name as the server last listed it (the snapshot's groups, any group list). */
    @Test fun aGroupAlarmCarriesItsGroupsName() = runBlocking {
        val server = Server { s ->
            when (s.path) {
                "/sync/snapshot" -> json(snapshot(40, listOf(SnapshotAlarm(study(4), versions = emptyList()))))
                "/sync" -> json(page(40))
                else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
            }
        }
        val net = signedIn(server)
        net.fetcher.fetch()
        val port = app.larmu.ui.AndroidAlarmsPort.get(context)
        port.refresh()
        val item = until("the list") { port.alarms.value?.firstOrNull { it.id == studyId } }
        assertEquals(group to "Study", item.group!!.id to item.group!!.name)
    }

    private fun participation(optedIn: Boolean, revision: Long) = ProtocolJson.strict.decodeFromString(app.larmu.shared.protocol.ParticipationDto.serializer(),
        """{"alarmId":"$studyId","userId":"$user","optedIn":$optedIn,"revision":"$revision","snoozeMinutes":5,""" +
            """"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,"allowRemoteSnooze":false,"dismissConsentEpoch":"0","snoozeConsentEpoch":"0"}""")
    private fun studyAlarm(optedIn: Boolean, revision: Long) = SnapshotAlarm(study(4), versions = emptyList(), participation = participation(optedIn, revision))

    /** What ends a membership period: it carries the period's own epoch (`Groups.endMembership`). */
    private fun closingMessage(seq: Long) = Envelope(ProtocolCodec.SCHEMA_VERSION,
        "11111111-1111-4111-8111-0000000005%02d".format(seq), MessageType.PARTICIPATION_CHANGED.channel, MessageType.PARTICIPATION_CHANGED, OccurrenceId.PLAN_ALGORITHM_VERSION,
        emptyList(), user, device, 3, group, 5, studyId, 2, seq, issuedAt = Clock.System.now(),
        payload = ProtocolCodec.encodePayload(app.larmu.shared.protocol.ParticipationChanged(participation(false, 2))))
    private fun closing(seq: Long) = ProtocolCodec.encodeEnvelope(closingMessage(seq))

    /** A joined alarm's server: the first snapshot, then [ended] says the period is over. */
    private fun membershipServer(after: String, ended: () -> Boolean): Pair<Server, () -> Int> {
        var snapshots = 0
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(if (++snapshots == 1) snapshot(40, listOf(studyAlarm(true, 1))) else after)
                s.path == "/sync" && s.query.startsWith("cursor=40") -> json(if (ended()) page(41, closing(41)) else page(40))
                s.path == "/sync" -> json(page(41))
                s.path == "/groups" -> json("""{"groups":[${if (ended()) "" else groupJson}],"groupLimit":3}""")
                s.method == "DELETE" -> respond("", HttpStatusCode.NoContent)
                else -> json("""{"acks":1,"executions":0,"ignored":0}""")
            }
        }
        return server to { snapshots }
    }

    /** The groups read before the closing message came (the screens read them at any time): the message is stale, the alarm must not ring on. */
    @Test fun aGroupNoLongerListedIsLeftEvenIfItsLastMessageComesAfterTheList() = runBlocking {
        var ended = false
        val (server, snapshots) = membershipServer(snapshot(41, emptyList(), inGroup = false)) { ended }
        val net = signedIn(server)
        net.fetcher.fetch()
        assertTrue(reserved() > 0, "joined: it rings here")
        ended = true
        assertTrue(net.refreshMemberships(user))
        net.fetcher.fetch()
        assertEquals(2, snapshots(), "a message of a period over: what the account sees is read again")
        assertEquals(0, reserved(), "the alarm of a group left: nothing armed")
        assertNull(EngineHost.get(context).withLedger { it!!.loadRecord(ns, studyId) })
    }

    /** Left and joined again before the closing message came: the new period starts with every alarm off. */
    @Test fun aGroupJoinedAgainKeepsNoParticipationOfThePeriodBefore() = runBlocking {
        var ended = false
        val (server, snapshots) = membershipServer(snapshot(41, listOf(studyAlarm(false, 2)))) { ended }
        val net = signedIn(server)
        net.fetcher.fetch()
        assertTrue(reserved() > 0, "joined: it rings here")
        ended = true
        net.memberships.put(user, group, 6)
        net.fetcher.fetch()
        assertEquals(2, snapshots())
        assertEquals(0, reserved(), "the new period's participation is off")
        assertEquals(false, EngineHost.get(context).withLedger { it!!.loadConsent(ns, studyId, user)!!.confirmed.optedIn })
    }

    /** The sheet promises the reservations go at once (`grp_leave…`): not at the next sync. */
    @Test fun leavingAGroupCancelsItsAlarmsHereAtOnce() = runBlocking {
        var ended = false
        val (server, _) = membershipServer(snapshot(41, emptyList(), inGroup = false)) { ended }
        val net = signedIn(server)
        net.fetcher.fetch()
        assertTrue(reserved() > 0, "joined: it rings here")
        ended = true
        val answer = AndroidGroupsPort(net).leave(group, null, false)
        assertIs<app.larmu.ui.platform.GroupResult.Ok<Unit>>(answer)
        until("the reservations gone") { reserved().takeIf { it == 0 } }
        until("the alarm forgotten") { EngineHost.get(context).withLedger { l -> true.takeIf { l!!.loadRecord(ns, studyId) == null } } }
        Unit
    }

    /** Gemini review 2a: the server sends the closing message over FCM too; after the list it is stale, and the alarm must not ring on until a later sync. */
    @Test fun aClosingMessageOverFcmAfterTheListTakesASnapshot() = runBlocking {
        var ended = false
        val (server, snapshots) = membershipServer(snapshot(41, emptyList(), inGroup = false)) { ended }
        val net = signedIn(server)
        net.fetcher.fetch()
        ended = true
        assertTrue(net.refreshMemberships(user))
        assertEquals(app.larmu.shared.protocol.AckStatus.STALE, net.receiver.onMessage(ProtocolCodec.toFcmData(closingMessage(41)))?.status)
        assertEquals(2, snapshots(), "read again before the callback ends")
        assertEquals(0, reserved())
        assertNull(EngineHost.get(context).withLedger { it!!.loadRecord(ns, studyId) })
    }

    /** Gemini review 2c: left elsewhere and the message came before the list: stopping it is not enough — the card and the definition go too. */
    @Test fun aClosingMessageBeforeTheListForgetsTheAlarm() = runBlocking {
        var ended = false
        val (server, snapshots) = membershipServer(snapshot(41, emptyList(), inGroup = false)) { ended }
        val net = signedIn(server)
        net.fetcher.fetch()
        ended = true
        assertEquals(app.larmu.shared.protocol.AckStatus.APPLIED, net.receiver.onMessage(ProtocolCodec.toFcmData(closingMessage(41)))?.status)
        assertEquals(2, snapshots())
        assertNull(EngineHost.get(context).withLedger { it!!.loadRecord(ns, studyId) })
        assertEquals(emptyMap(), net.memberships.epochs(user))
    }

    /** Only this alarm left elsewhere (still in the group, same period): no snapshot; the alarm stays listed, not ringing. */
    @Test fun aLeaveOfOneAlarmElsewhereKeepsTheCard() = runBlocking {
        val (server, snapshots) = membershipServer(snapshot(41, emptyList(), inGroup = false)) { false }
        val net = signedIn(server)
        net.fetcher.fetch()
        assertEquals(app.larmu.shared.protocol.AckStatus.APPLIED, net.receiver.onMessage(ProtocolCodec.toFcmData(closingMessage(41)))?.status)
        assertEquals(1, snapshots())
        assertEquals(40L, net.ledger.cursor(user))
        assertEquals(0, reserved())
        assertEquals(false, EngineHost.get(context).withLedger { it!!.loadRecord(ns, studyId) == null })
    }

    /** Whether the period ended cannot be read now: the next sync decides with a snapshot (no cursor), as after leaving here. */
    @Test fun aLeaveWhoseGroupsCannotBeReadLeavesASnapshotToDo() = runBlocking {
        var groups = true
        var snapshots = 0
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> if (++snapshots == 1) json(snapshot(40, listOf(studyAlarm(true, 1)))) else json("{}", 503)
                s.path == "/sync" -> json(page(40))
                s.path == "/groups" -> if (groups) json("""{"groups":[$groupJson],"groupLimit":3}""") else json("{}", 503)
                else -> json("""{"acks":1,"executions":0,"ignored":0}""")
            }
        }
        val net = signedIn(server)
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context,
            androidx.work.Configuration.Builder().setExecutor(androidx.work.testing.SynchronousExecutor()).build())
        net.fetcher.fetch()
        groups = false
        net.receiver.onMessage(ProtocolCodec.toFcmData(closingMessage(41)))
        assertNull(net.ledger.cursor(user))
    }

    /** Gemini review 2b: a snapshot read before the leave and applied after it would bring the group back and make a cursor that skips the next one. */
    @Test fun leavingAGroupDropsASnapshotOnItsWay() = runBlocking {
        var ended = false
        var snapshots = 0
        val readBeforeTheLeave = kotlinx.coroutines.CompletableDeferred<Unit>()
        val stale = kotlinx.coroutines.CompletableDeferred<Unit>()
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> when (++snapshots) {
                    1 -> json(snapshot(40, listOf(studyAlarm(true, 1))))
                    2 -> { readBeforeTheLeave.complete(Unit); stale.await(); json(snapshot(41, listOf(studyAlarm(true, 1)))) }
                    else -> json(snapshot(42, emptyList(), inGroup = false))
                }
                s.path == "/sync" -> json(page(if (snapshots == 2) 41 else 42))
                s.path == "/groups" -> json("""{"groups":[${if (ended) "" else groupJson}],"groupLimit":3}""")
                s.method == "DELETE" -> respond("", HttpStatusCode.NoContent)
                else -> json("""{"acks":1,"executions":0,"ignored":0}""")
            }
        }
        val net = signedIn(server)
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context,
            androidx.work.Configuration.Builder().setExecutor(androidx.work.testing.SynchronousExecutor()).build())
        net.fetcher.fetch()
        net.ledger.resetCursor(user)
        val onItsWay = kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) { net.fetcher.fetch() }
        readBeforeTheLeave.await()
        ended = true
        assertIs<app.larmu.ui.platform.GroupResult.Ok<Unit>>(AndroidGroupsPort(net).leave(group, null, false))
        stale.complete(Unit)
        onItsWay.join()
        until("the alarm forgotten") { EngineHost.get(context).withLedger { l -> true.takeIf { l!!.loadRecord(ns, studyId) == null } } }
        assertEquals(3, snapshots, "what was read before the leave counts for nothing")
        assertEquals(emptyMap(), net.memberships.epochs(user))
        until("the cursor of the snapshot after it") { net.ledger.cursor(user)?.takeIf { it == 42L } }
        Unit
    }

    /** Joined at revision 1, its answers as the server's: the save reaches `PUT participation` and is what the alarm has with its answer. */
    private fun answeringServer(body: (ParticipationUpdate) -> String): Server = Server { s ->
        when {
            s.path == "/sync/snapshot" -> json(snapshot(40, listOf(studyAlarm(true, 1))))
            s.path == "/sync" -> json(page(40))
            s.path == "/groups" -> json("""{"groups":[$groupJson],"groupLimit":3}""")
            s.path == "/alarms/$studyId/participation" -> json(body(ProtocolJson.tolerant.decodeFromString(ParticipationUpdate.serializer(), s.body)))
            else -> json("""{"acks":1,"executions":0,"ignored":0}""")
        }
    }

    private fun answered(p: ParticipationUpdate, revision: Long, consentEpoch: Long = 0) =
        """{"alarmId":"$studyId","userId":"$user","optedIn":${p.optedIn},"revision":"$revision","snoozeMinutes":${p.snoozeMinutes},""" +
            """"dismissScope":"${p.dismissScope}","snoozeScope":"${p.snoozeScope}","allowRemoteDismiss":${p.allowRemoteDismiss},"allowRemoteSnooze":${p.allowRemoteSnooze},""" +
            """"dismissConsentEpoch":"$consentEpoch","snoozeConsentEpoch":"0"}"""

    private fun settingsPort() = app.larmu.ui.AndroidParticipationPort(context, app.larmu.ui.AndroidAlarmsPort.get(context))
    private fun consent() = EngineHost.get(context).withLedger { it!!.loadConsent(ns, studyId, user)!! }

    /** The snooze length of a joined alarm goes to the server and is the alarm's with its answer; not "연결이 필요해요". */
    @Test fun theSnoozeLengthOfAJoinedAlarmReachesTheServer() = runBlocking {
        val server = answeringServer { answered(it, 2) }
        val net = signedIn(server)
        net.fetcher.fetch()
        val port = settingsPort()
        val mine = port.groupAlarm(studyId)!!.mine
        val saved = assertIs<app.larmu.ui.platform.ParticipationResult.Done>(port.saveMySettings(studyId, mine.copy(snoozeMinutes = 10)))
        assertEquals(10, saved.alarm.mine.snoozeMinutes, "what was chosen, while it waits too")
        until("its answer taken") { consent().confirmed.snoozeMinutes.takeIf { it == 10 } }
        val sent = ProtocolJson.tolerant.decodeFromString(ParticipationUpdate.serializer(), server.seen.single { it.path == "/alarms/$studyId/participation" }.body)
        assertEquals(ParticipationUpdate(true, 10, app.larmu.shared.domain.ActionScope.SELF_DEVICES, app.larmu.shared.domain.ActionScope.SELF_DEVICES, false, false, 1), sent)
        Unit
    }

    /** 동의 켜기: "확인 대기" goes as the CAS with the scope chosen with it, and only the server's answer lets commands in. */
    @Test fun aNewConsentIsSentAndConfirmedByItsAnswer() = runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val server = answeringServer { gate.complete(Unit); answered(it, 2, consentEpoch = 1) }
        val net = signedIn(server)
        net.fetcher.fetch()
        val port = settingsPort()
        val mine = port.groupAlarm(studyId)!!.mine
        val saved = assertIs<app.larmu.ui.platform.ParticipationResult.Done>(port.saveMySettings(studyId, mine.copy(allowDismiss = true, dismissScope = app.larmu.shared.domain.ActionScope.CONSENTED_GROUP)))
        assertEquals(app.larmu.ui.platform.ConsentState.PROVISIONAL, saved.alarm.consent[app.larmu.shared.domain.ActionType.DISMISS])
        until("its answer taken") { true.takeIf { consent().confirmed.allowRemoteDismiss } }
        assertNull(consent().pendingGrant)
        val sent = ProtocolJson.tolerant.decodeFromString(ParticipationUpdate.serializer(), server.seen.single { it.path == "/alarms/$studyId/participation" }.body)
        assertTrue(sent.allowRemoteDismiss && sent.consentConfirmed && sent.dismissScope == app.larmu.shared.domain.ActionScope.CONSENTED_GROUP, "$sent")
        Unit
    }

    /** A revoke at the switch goes now, not with the next sync (FR-025). */
    @Test fun aRevokeIsSentAtOnce() = runBlocking {
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(SnapshotAlarm(study(4), versions = emptyList(), participation = participation(true, 1).copy(allowRemoteDismiss = true)))))
                s.path == "/sync" -> json(page(40))
                s.path == "/alarms/$studyId/consents/revoke" -> json(answered(ParticipationUpdate(true, 5, app.larmu.shared.domain.ActionScope.SELF_DEVICES, app.larmu.shared.domain.ActionScope.SELF_DEVICES, false, false, 1), 2, consentEpoch = 1))
                else -> json("""{"acks":1,"executions":0,"ignored":0}""")
            }
        }
        val net = signedIn(server)
        net.fetcher.fetch()
        settingsPort().revokeConsent(studyId, setOf(app.larmu.shared.domain.ActionType.DISMISS))
        until("sent") { true.takeIf { synchronized(server.seen) { server.seen.any { it.path == "/alarms/$studyId/consents/revoke" } } } }
        Unit
    }

    /**
     * Gemini review 2-2i: online, signing out sends the leave, and so what holds it: a save still waiting out a backoff goes first,
     * then the leave on its answer — before the session ends.
     */
    @Test fun signingOutSendsTheLeaveAndWhatHoldsIt() = runBlocking {
        var down = false
        val server = Server { s ->
            when {
                s.path == "/sync/snapshot" -> json(snapshot(40, listOf(studyAlarm(true, 1))))
                s.path == "/sync" -> json(page(40))
                s.path == "/alarms/$studyId/participation" -> if (down) json("{}", 503) else ProtocolJson.tolerant.decodeFromString(ParticipationUpdate.serializer(), s.body)
                    .let { json(answered(it, it.baseRevision + 1)) }
                else -> json("""{"acks":1,"executions":0,"ignored":0}""")
            }
        }
        val net = signedIn(server)
        net.fetcher.fetch()
        val port = settingsPort()
        down = true
        val mine = port.groupAlarm(studyId)!!.mine
        assertIs<app.larmu.ui.platform.ParticipationResult.Done>(port.saveMySettings(studyId, mine.copy(snoozeMinutes = 10)))
        until("tried once") { true.takeIf { synchronized(server.seen) { server.seen.any { it.path == "/alarms/$studyId/participation" } } } }
        net.flush()
        assertIs<app.larmu.ui.platform.ParticipationResult.Done>(port.setParticipating(studyId, false))
        net.flush()
        down = false
        synchronized(server.seen) { server.seen.clear() }
        net.account.signOut()
        val sent = synchronized(server.seen) { server.seen.filter { it.path == "/alarms/$studyId/participation" } }
            .map { ProtocolJson.tolerant.decodeFromString(ParticipationUpdate.serializer(), it.body) }
        assertEquals(listOf(true to 1L, false to 2L), sent.map { it.optedIn to it.baseRevision }, "the save, then the leave on its answer")
        assertEquals(10, sent.first().snoozeMinutes)
        assertEquals(0, EngineHost.get(context).withLedger { it!!.logoutWarning(ns).optOuts.toInt() }, "nothing of it left to send")
    }

    // ---------------- DI-10 (2026-12-02): an account that ends here leaves 오늘 at once ----------------

    private val other = "00000000-0000-4000-8000-0000000000bb"

    /** Every way the account ends here answered: the sync, a sign-out's revocation, a deletion, a request whose session was ended elsewhere. */
    private fun endingServer() = Server { s ->
        when (s.path) {
            "/sync/snapshot" -> json(snapshot(40, listOf(SnapshotAlarm(gymAt(2, inHours(2)), versions = emptyList()))))
            "/sync" -> json(page(40))
            "/sessions/revoke" -> respond("", HttpStatusCode.NoContent)
            "/account/deletion" -> json("""{"jobId":"del-1","status":"ACCEPTED","statusToken":"st","acceptedAt":"2026-10-25T10:00:00Z"}""", 202)
            "/account/profile" -> json("""{"code":"SESSION_REVOKED","messageKey":"x","requestId":"r","reason":"REMOTE_SIGN_OUT"}""", 401)
            else -> json("""{"acks":0,"executions":0,"ignored":0,"alarms":1}""")
        }
    }

    /** The time of day [h] hours from now (both test alarms ring every day: the nearer one is the head, whatever the time now). */
    private fun inHours(h: Int) = Clock.System.now().plus(kotlin.time.Duration.parse("${h}h")).toLocalDateTime(zone).time.let { LocalTime(it.hour, it.minute) }

    /** The head of 오늘 (A2 `heroOf`): the alarm that rings next. */
    private fun head(items: List<app.larmu.ui.platform.AlarmItem>) = items.filter { it.next != null }.minByOrNull { it.next!!.at }?.id

    /**
     * 오늘 as the app shows it once synced: the account's Gym two hours from now (armed here, the head) and one made on this phone
     * only, four hours from now. The local one's ID.
     */
    private suspend fun bothOnToday(net: AndroidNetwork.Graph): String {
        val local = EngineHost.get(context).call {
            it.createLocalAlarm(app.larmu.engine.EngineCore.NewAlarm("Local", app.larmu.shared.domain.ScheduleRule(inHours(4),
                app.larmu.shared.domain.WeekdaySet.EVERY_DAY, zone.id, Clock.System.now().toLocalDateTime(zone).date)))
        }!!
        fetched(net)
        assertEquals(setOf(alarm, local), today().map { it.id }.toSet())
        assertEquals(alarm, head(today()), "the account's alarm rings next")
        assertTrue(reserved() > 0)
        return local
    }

    /** Right after the account ended, with nothing asked of the screen (DI-10: until the app came to the front again). */
    private fun onlyLocalLeft(local: String, how: String) {
        assertEquals(listOf(local), today().map { it.id }, "$how: the account's alarm is off 오늘 at once")
        assertEquals(local, head(today()), "$how: the head is the next ring this phone still has")
        assertEquals(0, reserved(), "$how: nothing of the account is armed")
    }

    /** DI-10 (S24+, WayDroid; F6-02): signed out, 오늘 and its head kept the account's alarm until the app came back from home. */
    @Test fun aSignOutTakesTheAccountsAlarmsOffTodayAtOnce() = runBlocking {
        val net = signedIn(endingServer())
        val local = bothOnToday(net)
        net.account.signOut()
        assertNull(net.store.session.value)
        onlyLocalLeft(local, "signed out")
    }

    /** The same when the session was ended elsewhere (F6-09: a 401 SESSION_REVOKED, signed out from the web). */
    @Test fun aSessionEndedElsewhereTakesTheAccountsAlarmsOffTodayAtOnce() = runBlocking {
        val net = signedIn(endingServer())
        val local = bothOnToday(net)
        assertTrue(assertIs<app.larmu.client.ApiResult.Failure>(net.api.profile()).revokedSession)
        assertNull(net.store.session.value)
        onlyLocalLeft(local, "ended elsewhere")
    }

    /** And when the account is deleted from this phone (계정 삭제 accepted: the account ends here). */
    @Test fun aDeletionTakesTheAccountsAlarmsOffTodayAtOnce() = runBlocking {
        val net = signedIn(endingServer())
        val local = bothOnToday(net)
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val files = object : app.larmu.ui.platform.FileSavePort { override suspend fun save(suggestedName: String, mimeType: String, bytes: ByteArray) = true }
        val port = app.larmu.ui.AndroidRightsPort(activity, files, app.larmu.ui.AndroidHistoryPort(context), net, pollEvery = kotlin.time.Duration.ZERO)
        assertEquals(app.larmu.ui.platform.RightsResult.Done, port.requestDeletion(emptyMap()))
        assertNull(net.store.session.value)
        onlyLocalLeft(local, "deleted")
    }

    /** Another account signed in here (A→B): A's alarms leave 오늘 with its namespace, before B's sync brings B's. */
    @Test fun anotherAccountTakesTheFirstAccountsAlarmsOffTodayAtOnce() = runBlocking {
        val net = signedIn(endingServer())
        val local = bothOnToday(net)
        net.store.save(SessionStore.Session("s-2", other, device, 1, Instant.parse("2027-01-01T00:00:00Z"), "민준"))
        net.ledger.start(other, net.store.installationId, 1, device)
        onlyLocalLeft(local, "another account")
    }

    /** At start, a session ended while the engine did not hear of it (a crash in between) is ended there — and 오늘 says so. */
    @Test fun anAccountEndedAtStartLeavesToday() = runBlocking {
        val net = signedIn(endingServer())
        val local = bothOnToday(net)
        net.store.clear(false)
        net.account.align()
        onlyLocalLeft(local, "aligned at start")
    }
}
