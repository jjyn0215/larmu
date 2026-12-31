package app.larmu.core.data.contract

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.account.AccountRepository
import app.larmu.core.data.account.DevIdTokens
import app.larmu.core.data.account.FACTS
import app.larmu.core.data.account.MemorySessionStore
import app.larmu.core.data.account.POLICY
import app.larmu.core.data.account.SignInRequest
import app.larmu.core.data.account.SignInResult
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.net.AckBatchDto
import app.larmu.core.data.net.AckRequestDto
import app.larmu.core.data.net.ApiClient
import app.larmu.core.data.net.ApiJson
import app.larmu.core.data.net.ApiResult
import app.larmu.core.data.net.LarmuApi
import app.larmu.core.data.net.apiCall
import app.larmu.core.data.sync.AccountAlarms
import app.larmu.core.data.sync.AccountCore
import app.larmu.core.data.sync.AccountHandoff
import app.larmu.core.data.sync.AccountLedger
import app.larmu.core.data.sync.AccountSync
import app.larmu.core.data.sync.SyncResult
import app.larmu.core.data.sync.disagreement
import app.larmu.core.logic.plan.OccurrenceIds
import app.larmu.core.logic.protocol.AckStatus
import dagger.Lazy
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * R3-2's sync contract against the real Go server (ADR 0044, CI `android contract (go)` as [AccountContractTest]): the app's
 * own client, ledger (Room in memory, hence Robolectric) and sync run, decoding strictly — the snapshot, the page, each event's
 * envelope and body ([AccountSync] `strict`) and error bodies. The writes are this test's own raw calls (the outbox is R3-4).
 * The SQL hook the CI script passes (-PlarmuContractSql: an executable that runs its stdin with psql in the stack's database)
 * raises the account's event floor for the 410 test and expires the remote snooze for the convergence test's late read. The
 * remote snooze waits for a real minute: the server's clock is the wall clock. Three new accounts, each sign-in two
 * `POST /devices` (before and after enrolling): with [AccountContractTest]'s 23, 29 of the server's 30 per address in 10
 * minutes. The late read is a second ledger of the same signed-in device: no account more, nor for the revocation's ACK.
 */
@RunWith(RobolectricTestRunner::class)
class SyncContractTest {
    private companion object {
        val STRICT = ApiJson.strict
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }

    private val baseUrl: String? = System.getProperty("larmu.contract.baseUrl")?.takeIf { it.isNotBlank() }
    private val sqlHook: String? = System.getProperty("larmu.contract.sql")?.takeIf { it.isNotBlank() }
    private lateinit var api: LarmuApi
    private val http = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()
    private val databases = mutableListOf<LarmuDatabase>()
    private val databaseOf = mutableMapOf<AccountLedger, LarmuDatabase>()

    @Before
    fun setUp() {
        assumeTrue("no -PlarmuContractBaseUrl: the contract tests need the server", baseUrl != null)
        api = ApiClient.create(baseUrl!!, json = STRICT)
    }

    @After
    fun close() = databases.forEach { it.close() }

    private fun ledger(): AccountLedger {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
        databases += db
        return AccountLedger(Lazy { db }).also { databaseOf[it] = db }
    }

    /** The alarm core as sync sees it (R3-2b): takes the ledger's deliveries into its occurrence ledger, then lets the held ACKs go. */
    private fun core(ledger: AccountLedger): AccountCore {
        val db = databaseOf.getValue(ledger)
        val handoff = AccountHandoff(Lazy { db }, RoomLedgerStore(Lazy { db }), AccountAlarms(Lazy { db }, MemorySessionStore()))
        return AccountCore {
            handoff.drain(Instant.now())
            handoff.release()
            true
        }
    }

    private suspend fun signedIn(): Pair<AccountRepository, MemorySessionStore> {
        val store = MemorySessionStore()
        val key = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "")
        val accounts = AccountRepository(api, store, listOf(DevIdTokens()), { FACTS.copy(installKey = key) }, POLICY, errors = STRICT)
        val who = "ct-" + UUID.randomUUID().toString().replace("-", "").take(20)
        assertEquals(SignInResult.Done(receiving = true, enrolled = true), accounts.signIn(SignInRequest.Dev(who)))
        return accounts to store
    }

    private fun sync(accounts: AccountRepository, ledger: AccountLedger) =
        AccountSync(accounts, ledger, core(ledger), Clock.systemUTC(), errors = STRICT, strict = true, pageLimit = 2)

    /** One of this test's own writes; the answer's JSON object (null for 204). */
    private fun write(token: String, method: String, path: String, body: String?): JsonObject? {
        val request = Request.Builder()
            .url(baseUrl!!.trimEnd('/') + path)
            .header("Authorization", LarmuApi.bearer(token))
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .method(method, body?.toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body.string()
            assertTrue("$method $path: ${response.code} $text", response.isSuccessful)
            return text.takeIf { it.isNotBlank() }?.let { Json.parseToJsonElement(it).jsonObject }
        }
    }

    private fun fetch(token: String, path: String): JsonObject {
        val request = Request.Builder().url(baseUrl!!.trimEnd('/') + path).header("Authorization", LarmuApi.bearer(token)).get().build()
        http.newCall(request).execute().use { response ->
            val text = response.body.string()
            assertTrue("GET $path: ${response.code} $text", response.isSuccessful)
            return Json.parseToJsonElement(text).jsonObject
        }
    }

    private fun rule(time: String, weekdays: Int) = """{"localTime":"$time","weekdays":$weekdays,"zoneId":"Asia/Seoul","startDate":"${LocalDate.now(SEOUL).plusDays(1)}"}"""

    private fun JsonObject.at(vararg path: String): String = path.dropLast(1).fold(this) { o, k -> o.getValue(k).jsonObject }.getValue(path.last()).jsonPrimitive.content

    @Test
    fun aSnapshotAndTheEventsAfterItEndAtTheSameLedger() = runTest(timeout = 4.minutes) {
        assumeTrue("no -PlarmuContractSql: the remote snooze read after it expired needs the stack's database", sqlHook != null)
        // Bob's ledger; Alice is in his group and snoozes it for him.
        val (accounts, store) = signedIn()
        val (_, aliceStore) = signedIn()
        val session = store.session.value!!
        val token = session.token
        val alice = aliceStore.session.value!!.token

        // Family: Alice's group with Bob in it, a group alarm both consent to remote dismisses and snoozes of, its occurrence the
        // next whole minute at least 15 s away (it must start after the alarm is made, by the server's clock: the wall clock).
        val group = write(alice, "POST", "/groups", """{"name":"Family","color":2}""")!!.at("groupId")
        val invite = write(alice, "POST", "/groups/$group/invites", """{"maxUses":1}""")!!.at("token")
        write(token, "POST", "/invites/accept", """{"token":"$invite"}""")
        val soon = Instant.now().plusSeconds(15)
        val planned = soon.truncatedTo(ChronoUnit.MINUTES).let { if (it == soon) it else it.plusSeconds(60) }
        val local = planned.atZone(SEOUL)
        val minute = """{"localTime":"%02d:%02d","weekdays":127,"zoneId":"Asia/Seoul","startDate":"${local.toLocalDate()}"}""".format(local.hour, local.minute)
        val familyId = write(alice, "POST", "/alarms", """{"scope":"GROUP","groupId":"$group","title":"Family","schedule":$minute}""")!!.at("definition", "alarmId")
        for ((who, snooze) in listOf(alice to 5, token to 10)) {
            val base = (fetch(who, "/alarms/$familyId")["participation"] as? JsonObject)?.get("revision")?.jsonPrimitive?.content ?: "0"
            write(who, "PUT", "/alarms/$familyId/participation",
                """{"optedIn":true,"snoozeMinutes":$snooze,"dismissScope":"CONSENTED_GROUP","snoozeScope":"CONSENTED_GROUP","allowRemoteDismiss":true,"allowRemoteSnooze":true,"baseRevision":"$base","consentConfirmed":true}""")
        }

        val first = ledger()
        assertEquals(SyncResult.Done(snapshots = 1, events = 0, acked = 0, acksLeft = 0), sync(accounts, first).sync())
        assertEquals("Bob's ledger knows Family's group", listOf(group), first.view().groups.map { it.groupId })
        // A second ledger of the same device from the same moment: it reads the same events after the remote snooze expired.
        val late = ledger()
        assertEquals(SyncResult.Done(snapshots = 1, events = 0, acked = 0, acksLeft = 0), sync(accounts, late).sync())
        assertEquals(first.state()!!.cursor, late.state()!!.cursor)

        // Every kind the server writes for one person: two alarms, an edit with a new rule, the participation, this device's
        // binding (each a PARTICIPATION_CHANGED for it), a delete.
        val daily = write(token, "POST", "/alarms", """{"scope":"PERSONAL","title":"Daily","schedule":${rule("07:00", 127)}}""")!!
        val dailyId = daily.at("definition", "alarmId")
        val once = write(token, "POST", "/alarms", """{"scope":"PERSONAL","title":"Once","schedule":${rule("09:30", 0)}}""")!!
        val onceId = once.at("definition", "alarmId")
        write(token, "PATCH", "/alarms/$dailyId", """{"title":"Daily, later","schedule":${rule("07:15", 31)},"baseRevision":"1"}""")
        val part = daily.at("participation", "revision")
        val changed = write(token, "PUT", "/alarms/$dailyId/participation",
            """{"optedIn":true,"snoozeMinutes":10,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,"allowRemoteSnooze":false,"baseRevision":"$part"}""")!!
        assertEquals("10", changed.getValue("snoozeMinutes").jsonPrimitive.content)
        write(token, "PUT", "/devices/${session.deviceId}/alarm-bindings/$dailyId", """{"enabled":false,"baseRevision":"0"}""")
        write(token, "DELETE", "/alarms/$onceId?baseRevision=1", null)

        // And a remote snooze (R3-2a review): Bob's phone rings Family (the ringing evidence, fresh for 30 s) and Alice snoozes
        // it for the group. Bob gets a SNOOZE_OCCURRENCE with the count in its body and no own state; a snapshot gives his own
        // state with the server's remote count.
        while (Instant.now() < planned.plusSeconds(1)) Thread.sleep(250)
        val occurrence = OccurrenceIds.occurrenceId(familyId, 1, planned)
        val report = write(token, "POST", "/sync/acks",
            """{"executions":[{"occurrenceId":"$occurrence","alarmId":"$familyId","scheduleVersion":"1","plannedAt":"$planned","status":"RINGING","executionSeq":"1","ringingCycleId":"cycle-b1","startedAt":"$planned"}]}""")!!
        assertEquals("the ringing report is taken: $report", "1", report.at("executions"))
        val at = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val acted = write(alice, "POST", "/occurrences/$occurrence/actions",
            """{"actionId":"${UUID.randomUUID()}","type":"SNOOZE","requestedScope":"CONSENTED_GROUP","baseMemberRevision":"0","clientActionAt":"$at","snoozeUntil":"${at.plusSeconds(300)}"}""")!!
        assertEquals("Alice's snooze reaches Bob: $acted", listOf("ACCEPTED", "1"), listOf(acted.at("fanOut", "status"), acted.at("fanOut", "targeted")))

        val read = sync(accounts, first).sync() as SyncResult.Done
        assertEquals("read from the events, no snapshot: $read", 0, read.snapshots)
        assertTrue("events: $read", read.events >= 7)
        assertEquals("every event acknowledged and taken", read.events, read.acked)
        assertEquals(0, read.acksLeft)

        val fresh = ledger()
        assertEquals(1, (sync(accounts, fresh).sync() as SyncResult.Done).snapshots)

        val built = first.view()
        assertEquals("a ledger built from the events is the one a snapshot gives", fresh.view(), built)
        val alarm = built.alarms.single { it.alarmId == dailyId }
        assertEquals("Daily, later", alarm.title)
        assertEquals(listOf(1L, 2L), built.versions.filter { it.alarmId == dailyId }.map { it.version })
        assertEquals(10, built.participations.single { it.alarmId == dailyId }.snoozeMinutes)
        assertEquals(false, built.bindings.single { it.alarmId == dailyId }.enabled)
        val tomb = built.alarms.single { it.alarmId == onceId }
        assertNotNull(tomb.deletedAt)
        assertNull(tomb.title)
        val own = built.ownStates.single { it.occurrenceId == occurrence }
        assertEquals(listOf("NONE", "0", "1"), listOf(own.kind, own.revision.toString(), own.remoteSnoozeCount.toString()))
        val effect = built.effects.single { it.occurrenceId == occurrence }
        assertEquals(listOf("SNOOZE", "1", "cycle-b1"), listOf(effect.type, effect.remoteSnoozeCount.toString(), effect.ringingCycleId))
        assertEquals(first.state()!!.cursor, fresh.state()!!.cursor)

        // The same remote snooze read after it expired (R3-2 step 1 second review): the command and its effect expire together
        // (the SQL hook moves both to when they were made). Go leaves the command out of the page and moves the cursor past it,
        // so nothing the late ledger reads carries the count; a snapshot has it on Bob's own state (the gate's). The ledgers
        // agree but for that count, which the events' one lacks (ADR 0044 decisions 5 and 9).
        sql(
            "UPDATE sync_events SET expires_at = issued_at WHERE user_id = '${session.userId}' AND effect_id IS NOT NULL;\n" +
                "UPDATE remote_effects SET expires_at = created_at WHERE target_user_id = '${session.userId}';",
        )
        val lateRead = sync(accounts, late).sync() as SyncResult.Done
        assertEquals("read from the events, no snapshot: $lateRead", 0, lateRead.snapshots)
        assertEquals("the same events but the remote snooze: $lateRead", read.events - 1, lateRead.events)
        val after = ledger()
        assertEquals(1, (sync(accounts, after).sync() as SyncResult.Done).snapshots)
        assertEquals("the cursor moved past it", after.state()!!.cursor, late.state()!!.cursor)
        val lateView = late.view()
        val afterView = after.view()
        assertTrue("the late ledger never got the count", lateView.ownStates.none { it.occurrenceId == occurrence })
        assertTrue("nor the effect", lateView.effects.none { it.occurrenceId == occurrence })
        assertTrue("an expired effect is in no snapshot", afterView.effects.none { it.occurrenceId == occurrence })
        val gate = afterView.ownStates.single { it.occurrenceId == occurrence }
        assertEquals(listOf("NONE", "0", "1"), listOf(gate.kind, gate.revision.toString(), gate.remoteSnoozeCount.toString()))
        assertNull(disagreement(lateView, afterView))
        assertEquals("but for that row the same", afterView.copy(ownStates = afterView.ownStates - gate), lateView)

        // A revocation's ACK (R3-2b review): Bob turns remote snoozes off for Family. Alice's snooze is still PENDING (Bob's
        // device answered it STALE: this test's alarm core rings nothing), so Go revokes it and tells Bob with a
        // REMOTE_EFFECT_REVOKED. The ACK names the server's event: Go takes every one (none ignored), none is left. (Go refuses
        // the group snooze scope without the person's own consent: CONSENT_REQUIRED; the scope goes back to their devices.)
        val consent = fetch(token, "/alarms/$familyId").getValue("participation").jsonObject.getValue("revision").jsonPrimitive.content
        write(token, "PUT", "/alarms/$familyId/participation",
            """{"optedIn":true,"snoozeMinutes":10,"dismissScope":"CONSENTED_GROUP","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":true,"allowRemoteSnooze":false,"baseRevision":"$consent"}""")
        val revoked = sync(accounts, first).sync() as SyncResult.Done
        assertTrue("the participation and the revocation: $revoked", revoked.events >= 2)
        assertEquals("every event acknowledged and taken: $revoked", revoked.events, revoked.acked)
        assertEquals("none ignored: $revoked", 0, revoked.ignored)
        assertEquals(0, revoked.acksLeft)
        assertTrue("the ledger has it revoked", first.view().effects.single { it.occurrenceId == occurrence }.revoked)

        // POST /sync/acks: a later status replaces the earlier (an upsert); an event the server does not have is ignored.
        val acks = AckBatchDto(listOf(AckRequestDto(UUID.randomUUID().toString(), AckStatus.RECEIVED)))
        val answer = (accounts.authorized { b -> apiCall(STRICT) { api.acks(b, acks) } } as ApiResult.Ok).value
        assertEquals(0, answer.acks)
        assertEquals(1, answer.ignored)
    }

    @Test
    fun aCursorBelowTheAccountsEventFloorIsGoneAndASnapshotTakesOver() = runTest {
        assumeTrue("no -PlarmuContractSql: the 410 test needs the stack's database", sqlHook != null)
        val (accounts, store) = signedIn()
        val session = store.session.value!!
        val ledger = ledger()
        sync(accounts, ledger).sync()
        val before = ledger.state()!!.cursor!!
        val made = write(session.token, "POST", "/alarms", """{"scope":"PERSONAL","title":"After the floor","schedule":${rule("06:00", 127)}}""")!!
        val id = made.at("definition", "alarmId")
        assertTrue(Regex("[0-9a-f-]{36}").matches(session.userId))
        sql("UPDATE users SET event_floor = event_seq WHERE id = '${session.userId}';")

        val gone = apiCall(STRICT) { api.syncPage(LarmuApi.bearer(session.token), before.toString()) } as ApiResult.Failure
        assertEquals(410, gone.status)
        assertEquals(AccountSync.FULL_SYNC_REQUIRED, gone.code)
        assertNull("the same sync generation: not a restore", gone.reason)

        assertEquals(SyncResult.Done(snapshots = 1, events = 0, acked = 0, acksLeft = 0), sync(accounts, ledger).sync())
        assertEquals("After the floor", ledger.view().alarms.single { it.alarmId == id }.title)
        assertTrue(ledger.state()!!.cursor!! > before)
    }

    private fun sql(statement: String) {
        val process = ProcessBuilder(sqlHook!!).redirectErrorStream(true).start()
        process.outputStream.use { it.write(statement.toByteArray()) }
        val out = process.inputStream.bufferedReader().readText()
        assertTrue("SQL hook: $out", process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0)
    }
}
