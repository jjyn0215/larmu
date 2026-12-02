package app.larmu.server

import app.larmu.server.auth.AuthAdmin
import app.larmu.server.auth.DevInsecureIdTokenVerifier
import app.larmu.server.auth.IdTokenVerifier
import app.larmu.server.db.Db
import app.larmu.server.push.PushMessage
import app.larmu.server.push.PushResult
import app.larmu.server.push.PushSender
import app.larmu.server.service.App
import app.larmu.server.service.PlanTable
import app.larmu.server.worker.DeliveryWorker
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.protocol.DeviceLoginResponse
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.WebSessionResponse
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import java.sql.DriverManager
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import org.testcontainers.containers.PostgreSQLContainer

/** One PostgreSQL 17.5 container per test JVM; every test gets its own freshly migrated database. */
object Pg {
    private val container: PostgreSQLContainer<Nothing> by lazy { PostgreSQLContainer<Nothing>("postgres:17.5-bookworm").apply { start() } }
    private val counter = AtomicInteger()
    val user get() = container.username
    val password get() = container.password

    fun url(db: String) = container.jdbcUrl.replace(Regex("/[^/?]+(\\?|$)"), "/$db$1")

    fun freshDatabase(): String {
        val name = "t${counter.incrementAndGet()}_${UUID.randomUUID().toString().take(8)}"
        DriverManager.getConnection(container.jdbcUrl, user, password).use { it.createStatement().use { s -> s.execute("CREATE DATABASE $name") } }
        return name
    }

    /** Drops a test's database (its open connections too): the suite's ~230 databases in the one container filled the disk. */
    fun drop(name: String) {
        DriverManager.getConnection(container.jdbcUrl, user, password).use { it.createStatement().use { s -> s.execute("DROP DATABASE IF EXISTS $name WITH (FORCE)") } }
    }
}

class TestClock(var current: Instant) : Clock {
    override fun now(): Instant = current
    fun advance(d: Duration) { current += d }
}

class FakePush : PushSender {
    val sent = CopyOnWriteArrayList<PushMessage>()
    val attempts = CopyOnWriteArrayList<PushMessage>()
    @Volatile var behaviour: (PushMessage) -> PushResult = { PushResult.Sent }
    override suspend fun send(message: PushMessage): PushResult {
        attempts += message
        return behaviour(message).also { if (it == PushResult.Sent) sent += message }
    }
}

class FakeAuthAdmin : AuthAdmin {
    val deleted = CopyOnWriteArrayList<String>()
    @Volatile var ok = true
    override suspend fun deleteUser(subject: String): Boolean { if (ok) deleted += subject; return ok }
}

/**
 * Isolated server environment: fresh DB, controllable clock, fake Firebase verifier/admin and FCM sender ([verifier] overrides
 * dev-insecure). [plans] are the production limits unless a test needs others (S1-d).
 */
class TestEnv(start: Instant = Instant.parse("2026-10-19T21:50:00Z"), verifier: IdTokenVerifier? = null, plans: PlanTable = PlanTable()) : AutoCloseable {
    val dbName = Pg.freshDatabase()
    val db = Db.open(Pg.url(dbName), Pg.user, Pg.password, poolSize = 8)
    val clock = TestClock(start)
    val push = FakePush()
    val admin = FakeAuthAdmin()
    val journalDir = Files.createTempDirectory("revocations").toFile()
    val config = ServerConfig("127.0.0.1", 0, Pg.url(dbName), Pg.user, Pg.password, masterKey = ByteArray(32) { 7 },
        authVerifier = AuthVerifierMode.DEV_INSECURE, pushMode = PushMode.LOG, webOrigins = setOf("https://app.example"), webCookieSecure = false,
        revocationJournalDir = journalDir.absolutePath, pollInterval = 1.seconds)
    val app = App(config, db, clock, verifier ?: DevInsecureIdTokenVerifier(clock), admin, push, plans)
    val api = Api(app)

    fun worker(id: String = "w-test", lease: Duration = 30.seconds) = DeliveryWorker(app, id, pollInterval = 1.seconds, leaseDuration = lease)

    fun http(block: suspend Http.() -> Unit) = testApplication {
        application { module(api) }
        Http(client, this@TestEnv).block()
    }

    override fun close() { db.close(); journalDir.deleteRecursively(); runCatching { Pg.drop(dbName) } }
}

class Res(val status: HttpStatusCode, val body: String, val headers: Headers) {
    val json: JsonObject get() = ProtocolJson.tolerant.parseToJsonElement(body).jsonObject
    fun str(key: String) = json[key]!!.jsonPrimitive.content
    val code: String? get() = runCatching { str("code") }.getOrNull()
    inline fun <reified T> decode(): T = ProtocolJson.tolerant.decodeFromString(serializer<T>(), body)
    fun expect(expected: HttpStatusCode, code: String? = null): Res {
        assertEquals(expected, status, "unexpected status, body=$body")
        if (code != null) assertEquals(code, this.code, "unexpected code, body=$body")
        return this
    }
    override fun toString() = "$status $body"
}

private val idemCounter = AtomicInteger()
fun newKey() = "k-${UUID.randomUUID()}-${idemCounter.incrementAndGet()}"

class Http(val client: HttpClient, val env: TestEnv) {
    suspend fun call(method: HttpMethod, path: String, body: String? = null, token: String? = null, cookie: String? = null, csrf: String? = null,
                     idem: String? = if (method == HttpMethod.Get) null else newKey(), extra: Map<String, String> = emptyMap(), origin: String? = null): Res {
        val r = client.request("/api/v1$path") {
            this.method = method
            if (origin != null && extra.keys.none { it.equals("Origin", ignoreCase = true) }) header("Origin", origin)
            if (token != null) header("Authorization", "Bearer $token")
            if (cookie != null) header("Cookie", "la_session=$cookie")
            if (csrf != null) header("X-CSRF-Token", csrf)
            if (idem != null) header("Idempotency-Key", idem)
            extra.forEach { (k, v) -> header(k, v) }
            if (body != null) { contentType(ContentType.Application.Json); setBody(body) }
        }
        return Res(r.status, r.bodyAsText(), r.headers)
    }

    /** [age] null: today's clients (no age check, user decision 2026-11-29); true/false: what an older app sends with its policy version. */
    suspend fun enroll(subject: String, age: Boolean? = null, zone: String = "Asia/Seoul"): Res = call(HttpMethod.Post, "/account/enroll",
        """{"idToken":"dev:$subject",${age?.let { "\"age16Confirmed\":$it,\"agePolicyVersion\":\"2026-10\"," } ?: ""}"termsVersion":"1","privacyVersion":"1",
           "displayName":"${subject.replaceFirstChar { it.uppercase() }}","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"$zone"}""")

    /** [alarmEnabled] null leaves the field out (S1-d4: keep the stored value). */
    suspend fun device(subject: String, installation: String = "install-$subject-1", platform: String = "ANDROID", alarmEnabled: Boolean? = true,
                       pushToken: String? = "fcm-token-$subject-$installation-0123456789", installKey: String? = null): Res = call(HttpMethod.Post, "/devices",
        """{"idToken":"dev:$subject","installationId":"$installation","platform":"$platform",${alarmEnabled?.let { "\"alarmEnabled\":$it," } ?: ""}"planAlgorithmVersion":1,
           "schemaVersion":1${pushToken?.let { ",\"pushToken\":\"$it\"" } ?: ""}${installKey?.let { ",\"installKey\":\"$it\"" } ?: ""}}""")

    /** Enrolled user + Android device session. */
    suspend fun user(subject: String, installation: String = "install-$subject-1", alarmEnabled: Boolean = true, pushToken: Boolean = true): Actor {
        enroll(subject).expect(HttpStatusCode.OK)
        return login(subject, installation, alarmEnabled, pushToken)
    }

    suspend fun login(subject: String, installation: String = "install-$subject-1", alarmEnabled: Boolean = true, pushToken: Boolean = true,
                      platform: String = "ANDROID"): Actor {
        val r = device(subject, installation, platform, alarmEnabled, if (pushToken) "fcm-token-$subject-$installation-0123456789" else null).expect(HttpStatusCode.Created)
        val login = r.decode<DeviceLoginResponse>()
        return Actor(this, subject, login.session.userId, login.device.deviceId, token = login.session.sessionToken)
    }

    /** [deviceName] is sent as given (S1-d3: the server keeps it only when it meets the G3 rule). */
    suspend fun web(subject: String, deviceName: String? = null): Actor = webActor(subject, call(HttpMethod.Post, "/sessions/web",
        """{"idToken":"dev:$subject"${deviceName?.let { ",\"deviceName\":${JsonPrimitive(it)}" } ?: ""}}""", origin = WEB_ORIGIN)
        .expect(HttpStatusCode.Created))

    /** A browser session registered for “이 브라우저에서 울리기” (S1-d), as `/ring-plan` requires. */
    suspend fun ringingWeb(subject: String): Actor =
        web(subject).also { it.put("/devices/${it.deviceId}/ringer", """{"enabled":true}""").expect(HttpStatusCode.OK) }

    /** The browser behind a `POST /sessions/web` answer [r] (its cookie, CSRF token and session answer). */
    fun webActor(subject: String, r: Res): Actor {
        val cookie = r.headers.getAll("Set-Cookie")!!.first { it.startsWith("la_session=") }.substringAfter("la_session=").substringBefore(';')
        val session = r.decode<WebSessionResponse>()
        return Actor(this, subject, session.userId, session.deviceId, cookie = cookie, csrf = session.csrfToken, origin = WEB_ORIGIN, webSession = session)
    }
}

const val WEB_ORIGIN = "https://app.example"

/** A signed-in client: native (bearer token) or browser (cookie + CSRF + Origin, as a real browser sends them). */
class Actor(val http: Http, val subject: String, val userId: String, val deviceId: String, val token: String? = null, val cookie: String? = null,
            val csrf: String? = null, val origin: String? = null, val webSession: WebSessionResponse? = null) {
    suspend fun call(method: HttpMethod, path: String, body: String? = null, idem: String? = if (method == HttpMethod.Get) null else newKey(),
                     csrf: String? = this.csrf, extra: Map<String, String> = emptyMap(), origin: String? = this.origin) =
        http.call(method, path, body, token, cookie, csrf, idem, extra, origin)
    suspend fun get(path: String) = call(HttpMethod.Get, path)
    suspend fun post(path: String, body: String = "{}", idem: String? = newKey()) = call(HttpMethod.Post, path, body, idem)
    suspend fun put(path: String, body: String, idem: String? = newKey()) = call(HttpMethod.Put, path, body, idem)
    suspend fun patch(path: String, body: String, idem: String? = newKey()) = call(HttpMethod.Patch, path, body, idem)
    suspend fun delete(path: String, idem: String? = newKey()) = call(HttpMethod.Delete, path, null, idem)
}

// ------------------------------------------------------------------ common scenario helpers

/** Daily 07:00 Asia/Seoul from 2026-10-20 → first occurrence 2026-10-19T22:00:00Z (10 minutes after the default clock). */
const val DAILY_0700 = """{"localTime":"07:00","weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-10-20"}"""
val FIRST_PLANNED: Instant = Instant.parse("2026-10-19T22:00:00Z")

suspend fun Actor.createGroup(name: String = "Family"): String = post("/groups", """{"name":"$name"}""").expect(HttpStatusCode.Created).str("groupId")

suspend fun Actor.invite(groupId: String, uses: Int = 5): String =
    post("/groups/$groupId/invites", """{"ttlHours":24,"maxUses":$uses}""").expect(HttpStatusCode.Created).str("token")

suspend fun Actor.join(token: String): Res = post("/invites/accept", """{"token":"$token"}""")

suspend fun Actor.groupAlarm(groupId: String, title: String = "Wake up"): String =
    post("/alarms", """{"scope":"GROUP","groupId":"$groupId","title":"$title","schedule":$DAILY_0700}""").expect(HttpStatusCode.Created)
        .json["definition"]!!.jsonObject["alarmId"]!!.jsonPrimitive.content

suspend fun Actor.personalAlarm(title: String = "Mine"): String =
    post("/alarms", """{"scope":"PERSONAL","title":"$title","schedule":$DAILY_0700}""").expect(HttpStatusCode.Created)
        .json["definition"]!!.jsonObject["alarmId"]!!.jsonPrimitive.content

/** Opt in with both remote permissions and GROUP scopes (explicit consent). */
suspend fun Actor.participate(alarmId: String, dismiss: Boolean = true, snooze: Boolean = true, groupScope: Boolean = true, snoozeMinutes: Int = 5): Res {
    val current = get("/alarms/$alarmId").json["participation"]?.jsonObject?.get("revision")?.jsonPrimitive?.content ?: "0"
    val dScope = if (groupScope && dismiss) "CONSENTED_GROUP" else "SELF_DEVICES"
    val sScope = if (groupScope && snooze) "CONSENTED_GROUP" else "SELF_DEVICES"
    return put("/alarms/$alarmId/participation", """{"optedIn":true,"snoozeMinutes":$snoozeMinutes,"dismissScope":"$dScope","snoozeScope":"$sScope",
        "allowRemoteDismiss":$dismiss,"allowRemoteSnooze":$snooze,"baseRevision":"$current","consentConfirmed":true}""")
}

fun occurrenceId(alarmId: String, planned: Instant = FIRST_PLANNED, version: Long = 1) = OccurrenceId.of(alarmId, version, planned)

suspend fun Actor.ringing(alarmId: String, seq: Long = 1, cycle: String = "cycle-$subject-$seq", planned: Instant = FIRST_PLANNED): Res =
    post("/sync/acks", """{"executions":[{"occurrenceId":"${occurrenceId(alarmId, planned)}","alarmId":"$alarmId","scheduleVersion":"1",
        "plannedAt":"$planned","status":"RINGING","executionSeq":"$seq","ringingCycleId":"$cycle"}]}""", idem = null)

suspend fun Actor.act(alarmId: String, type: String, scope: String = "SELF_DEVICES", base: Long = 0, at: Instant, actionId: String = UUID.randomUUID().toString(),
                      snoozeMinutes: Int = 5, idem: String? = newKey(), planned: Instant = FIRST_PLANNED): Res {
    val until = if (type == "SNOOZE") ",\"snoozeUntil\":\"${at + kotlin.time.Duration.parse("${snoozeMinutes}m")}\"" else ""
    return post("/occurrences/${occurrenceId(alarmId, planned)}/actions",
        """{"actionId":"$actionId","type":"$type","requestedScope":"$scope","baseMemberRevision":"$base","clientActionAt":"$at"$until}""", idem)
}
