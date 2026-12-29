package app.larmu.server

import app.larmu.server.auth.AuthAdmin
import app.larmu.server.auth.FirebaseAuthAdmin
import app.larmu.server.db.Db
import app.larmu.server.push.FcmPushSender
import app.larmu.server.push.PushMessage
import app.larmu.server.push.PushResult
import app.larmu.server.push.PushSender
import app.larmu.server.service.App
import app.larmu.server.service.ReceiptSeal
import app.larmu.server.service.Rights
import app.larmu.server.worker.DeliveryWorker
import app.larmu.server.worker.Housekeeping
import app.larmu.server.worker.Listener
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.google.api.client.http.HttpTransport
import com.google.api.client.http.LowLevelHttpRequest
import com.google.api.client.http.LowLevelHttpResponse
import com.google.auth.oauth2.AccessToken
import com.google.auth.oauth2.GoogleCredentials
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.security.Provider
import java.security.SecureRandom
import java.security.SecureRandomSpi
import java.security.Security
import java.sql.DriverManager
import java.util.Base64
import java.util.Date
import java.util.UUID
import kotlin.system.exitProcess
import org.slf4j.LoggerFactory

/**
 * The parity harness's Kotlin side (docs/server-go-plan.md 3.2, server-go/parity): the frozen server's own wiring
 * ([buildApp], [module]) behind a control port, so the harness drives it and the Go server (cmd/server hooks.go, same routes
 * and answers) through the same scenarios. Test sources only: never in the image (BoundaryTest checks the runtime classpath).
 *
 *  POST /_test/reset {jdbcUrl, now}  a fresh API server on 127.0.0.1:0 over that database, clock at now → {"baseUrl"}
 *  POST /_test/clock {now}           moves the clock
 *  POST /_test/stop                  ends the API server and its pool (the database goes to the other implementation)
 *  POST /_test/plaintexts {jdbcUrl}  every ciphertext of that database opened with this server's keys and formats
 *  POST /_test/seal-receipt {userId, idemKey, body}  that receipt body sealed by this server → {"needsSeal", "sealed"}
 *  POST /_test/listener {drop}       the LISTEN connection ignores notifications while drop is true (Listener.dropNotifications)
 *  POST /_test/worker                one [DeliveryWorker.drain] at the scenario's clock → {"claimed"}
 *  POST /_test/pushes                the messages the recording sender got since the last call, in order (and forgets them)
 *  POST /_test/push-results {token: [result…]}  what the next sends to each address come to: SENT, RETRY:<code>,
 *                                    TERMINAL:<code> or DEAD_TOKEN:<code> (an invalid address); past the list, SENT
 *  POST /_test/fcm {answers}         from now until the next reset the worker's messages go to the production
 *                                    [FcmPushSender] over a [FakeGoogle] FCM, and these answers join its script
 *  POST /_test/fcm-requests          the requests that fake got since the last call, in order (and forgets them) → {"requests", "left"}
 *  POST /_test/pairing-draws {draws}  the next draws of the pairing codes' random ([PairingDraws]), in order; a reset
 *                                    forgets the ones left
 *  POST /_test/housekeeping          one [Housekeeping.runOnce] at the scenario's clock (its journal directory is the reset's
 *                                    journalDir) → {}
 *  POST /_test/rights-jobs           the rights part of a housekeeping pass ([Housekeeping.runOnce]: completeExports, then
 *                                    processDeletions) at the scenario's clock → {"exports", "deletions"}
 *  POST /_test/auth-admin {answers}  from now until the next reset the account deletions go to the production
 *                                    [FirebaseAuthAdmin] over a [FakeGoogle] Identity Toolkit, and these answers join its script
 *  POST /_test/auth-admin-requests   the requests that fake got since the last call, in order (and forgets them) → {"requests", "left"}
 *  POST /_test/command {args}        a maintenance command ([runCommand]) on the scenario's database → {"result": {name: number…}}
 *                                    (the numbers it logs), or {"refused": message} for a require failure ([command])
 *
 * Every reset also starts the production [Listener] on that database (with a no-op outbox callback), so the event streams
 * wake as with WORKER_ENABLED; reset answers once it listens. The [DeliveryWorker] over a [RecordingPushSender] never runs in
 * the background: the harness drains it, one row at a time (parallelism 1) in claim order, so both implementations send in
 * the same order.
 */
object ParityServer {
    private class ParityClock : Clock {
        @Volatile var current: Instant = Instant.fromEpochMilliseconds(0)
        override fun now(): Instant = current
    }

    private val clock = ParityClock()
    private lateinit var base: ServerConfig
    private lateinit var masterKey: ByteArray
    private var server: EmbeddedServer<*, *>? = null
    private var db: Db? = null
    private var listener: Listener? = null
    private var listening: CoroutineScope? = null
    private var worker: DeliveryWorker? = null
    private var rights: Rights? = null
    /** This server's [Housekeeping] (a reset is a process start: its legacy receipt seal runs again). */
    private var housekeeping: Housekeeping? = null
    /** The scenario server's configuration and [Api] (for [command]). */
    private var config: ServerConfig? = null
    private var api: Api? = null
    private var sent: RecordingPushSender? = null
    private var fcm: FakeGoogle? = null
    private var fcmApp: FirebaseApp? = null
    private var admin: ForwardingAuthAdmin? = null
    private var identity: FakeGoogle? = null
    private var identityApp: FirebaseApp? = null

    /**
     * The parity build's [PushSender]: records each message and answers with the scripted result, or, once the harness
     * switched it to FCM, hands the message to the production [FcmPushSender] over a [FakeGoogle] FCM (hooks.go pushRecorder).
     */
    private class RecordingPushSender : PushSender {
        private val sent = mutableListOf<JsonObject>()
        private val results = mutableMapOf<String, ArrayDeque<String>>()
        @Volatile var fcm: PushSender? = null

        override suspend fun send(message: PushMessage): PushResult {
            val scripted = synchronized(this) {
                sent += JsonObject(linkedMapOf(
                    "token" to JsonPrimitive(message.token),
                    "data" to JsonObject(message.data.mapValues { JsonPrimitive(it.value) }),
                    "priority" to JsonPrimitive(message.priority.name),
                    "ttlMillis" to JsonPrimitive(message.ttl.inWholeMilliseconds),
                    "eventType" to JsonPrimitive(message.eventType),
                ))
                if (fcm == null) result(results[message.token]?.removeFirstOrNull() ?: "SENT") else null
            }
            return scripted ?: checkNotNull(fcm).send(message)
        }

        @Synchronized fun take(): JsonArray = JsonArray(sent.toList()).also { sent.clear() }

        @Synchronized fun script(token: String, list: List<String>) {
            list.forEach(::result)
            results.getOrPut(token) { ArrayDeque() }.addAll(list)
        }

        companion object {
            fun result(s: String): PushResult {
                val kind = s.substringBefore(':')
                val code = s.substringAfter(':', "")
                return when {
                    kind == "SENT" && code.isEmpty() -> PushResult.Sent
                    kind == "RETRY" && code.isNotEmpty() -> PushResult.Retry(code)
                    kind == "TERMINAL" && code.isNotEmpty() -> PushResult.Terminal(code, tokenInvalid = false)
                    kind == "DEAD_TOKEN" && code.isNotEmpty() -> PushResult.Terminal(code, tokenInvalid = true)
                    else -> throw IllegalArgumentException("push result $s")
                }
            }
        }
    }

    /**
     * The parity build's FCM and Identity Toolkit: an [HttpTransport] under the production FirebaseApp's HTTP stack
     * (credentials, retries, error handling all as in production) that records each request and answers from the
     * harness's script, and past the script with 200 and [usual] (hooks.go fakeGoogle, same answers). Header names in
     * lower case, repeated ones joined.
     */
    private class FakeGoogle(private val usual: String) : HttpTransport() {
        private val requests = mutableListOf<JsonObject>()
        private val answers = ArrayDeque<JsonObject>()

        @Synchronized fun queue(list: List<JsonObject>) { answers.addAll(list) }

        @Synchronized fun take(): JsonObject = JsonObject(linkedMapOf(
            "requests" to JsonArray(requests.toList()),
            "left" to JsonPrimitive(answers.size),
        )).also { requests.clear() }

        @Synchronized private fun record(method: String, url: String, headers: Map<String, String>, body: String): JsonObject? {
            requests += JsonObject(linkedMapOf(
                "method" to JsonPrimitive(method),
                "url" to JsonPrimitive(url),
                "headers" to JsonObject(headers.mapValues { JsonPrimitive(it.value) }),
                "body" to JsonPrimitive(body),
            ))
            return answers.removeFirstOrNull()
        }

        override fun buildRequest(method: String, url: String): LowLevelHttpRequest = object : LowLevelHttpRequest() {
            private val headers = linkedMapOf<String, String>()

            override fun addHeader(name: String, value: String) {
                val key = name.lowercase()
                headers[key] = headers[key]?.let { "$it, $value" } ?: value
            }

            override fun execute(): LowLevelHttpResponse {
                val out = ByteArrayOutputStream()
                streamingContent?.writeTo(out)
                contentType?.let { headers["content-type"] = it }
                contentEncoding?.let { headers["content-encoding"] = it }
                val answer = record(method, url, headers, out.toByteArray().decodeToString())
                    ?: return Answer(200, listOf("Content-Type" to JSON), usual)
                if (answer["io"]?.jsonPrimitive?.booleanOrNull == true) throw IOException("parity: the connection broke")
                val given = (answer["headers"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap()
                val list = given.toList().toMutableList()
                if (given.keys.none { it.equals("Content-Type", ignoreCase = true) }) list.add(0, "Content-Type" to JSON)
                return Answer(answer["status"]?.jsonPrimitive?.intOrNull ?: 200, list, answer["body"]?.jsonPrimitive?.content ?: "")
            }
        }

        private class Answer(private val status: Int, private val headers: List<Pair<String, String>>, body: String) : LowLevelHttpResponse() {
            private val bytes = body.encodeToByteArray()
            private fun header(name: String) = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
            override fun getContent(): InputStream = ByteArrayInputStream(bytes)
            override fun getContentEncoding(): String? = header("Content-Encoding")
            override fun getContentLength(): Long = bytes.size.toLong()
            override fun getContentType(): String? = header("Content-Type")
            override fun getStatusLine(): String = "HTTP/1.1 $status"
            override fun getStatusCode(): Int = status
            override fun getReasonPhrase(): String? = null
            override fun getHeaderCount(): Int = headers.size
            override fun getHeaderName(index: Int): String = headers[index].first
            override fun getHeaderValue(index: Int): String = headers[index].second
        }

        companion object {
            const val PROJECT = "parity-project"
            const val TOKEN = "parity-fcm-token"
            const val JSON = "application/json; charset=UTF-8"
        }
    }

    /** A FirebaseApp whose transport is [fake], with a fixed access token (2100: never refreshed). */
    private fun fakeApp(fake: FakeGoogle, name: String): FirebaseApp {
        val options = FirebaseOptions.builder()
            .setCredentials(GoogleCredentials.create(AccessToken(FakeGoogle.TOKEN, Date(4_102_444_800_000L))))
            .setProjectId(FakeGoogle.PROJECT)
            .setHttpTransport(fake)
            .build()
        return FirebaseApp.initializeApp(options, name + "-" + UUID.randomUUID())
    }

    /** POST /_test/fcm: the production [FcmPushSender] over a FirebaseApp whose transport is a [FakeGoogle] (hooks.go useFCM). */
    private fun useFcm(req: JsonObject) {
        val recorder = checkNotNull(sent) { "no server" }
        val fake = fcm ?: FakeGoogle("""{"name":"projects/${FakeGoogle.PROJECT}/messages/0"}""").also { fake ->
            val app = fakeApp(fake, "parity-fcm")
            fcmApp = app
            fcm = fake
            recorder.fcm = FcmPushSender(app)
        }
        fake.queue((req["answers"] as? JsonArray ?: JsonArray(emptyList())).map { it.jsonObject })
    }

    /** The app's [AuthAdmin] in the parity build: the development one (Noop) until [useAuthAdmin] (hooks.go forwardingAdmin). */
    private class ForwardingAuthAdmin(@Volatile var to: AuthAdmin) : AuthAdmin {
        override suspend fun deleteUser(subject: String): Boolean = to.deleteUser(subject)
    }

    /**
     * POST /_test/auth-admin: the production [FirebaseAuthAdmin] over a FirebaseApp whose transport is a [FakeGoogle]
     * playing Identity Toolkit (hooks.go useAuthAdmin).
     */
    private fun useAuthAdmin(req: JsonObject) {
        val forwarding = checkNotNull(admin) { "no server" }
        val fake = identity ?: FakeGoogle("""{"kind":"identitytoolkit#DeleteAccountResponse"}""").also { fake ->
            val app = fakeApp(fake, "parity-auth")
            identityApp = app
            identity = fake
            forwarding.to = FirebaseAuthAdmin(app)
        }
        fake.queue((req["answers"] as? JsonArray ?: JsonArray(emptyList())).map { it.jsonObject })
    }

    @JvmStatic
    fun main(args: Array<String>) {
        // Before anything loads PairingsKt, whose SecureRandom is made when it is loaded.
        Security.insertProviderAt(ParityRandomProvider(), 1)
        val env = System.getenv()
        if (env["TEST_HOOKS"] != "1") { System.err.println("TEST_HOOKS=1 is required"); exitProcess(2) }
        base = ServerConfig.fromEnvironment()
        if (base.isProduction) { System.err.println("TEST_HOOKS: refused with DEPLOY_ENV=production"); exitProcess(2) }
        masterKey = Base64.getDecoder().decode(requireNotNull(env["APP_MASTER_KEY"]) { "APP_MASTER_KEY is required" })
        val addrFile = File(requireNotNull(env["TEST_HOOKS_ADDR_FILE"]) { "TEST_HOOKS_ADDR_FILE is required" })
        val control = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 16)
        control.createContext("/_test/reset") { ex -> handle(ex) { reset(it) } }
        control.createContext("/_test/clock") { ex -> handle(ex) { clock.current = Instant.parse(field(it, "now")); null } }
        control.createContext("/_test/stop") { ex -> handle(ex) { stop(); null } }
        control.createContext("/_test/plaintexts") { ex -> handle(ex) { plaintexts(field(it, "jdbcUrl")) } }
        control.createContext("/_test/seal-receipt") { ex -> handle(ex) { sealReceipt(it) } }
        control.createContext("/_test/listener") { ex ->
            handle(ex) { req ->
                val drop = requireNotNull(req["drop"]) { "drop is required" }.jsonPrimitive.content.toBooleanStrict()
                checkNotNull(listener) { "no server" }.dropNotifications = drop
                null
            }
        }
        control.createContext("/_test/worker") { ex ->
            handle(ex) { JsonObject(mapOf("claimed" to JsonPrimitive(runBlocking { checkNotNull(worker) { "no server" }.drain() }))) }
        }
        control.createContext("/_test/pushes") { ex -> handle(ex) { checkNotNull(sent) { "no server" }.take() } }
        control.createContext("/_test/push-results") { ex ->
            handle(ex) { req ->
                val recorder = checkNotNull(sent) { "no server" }
                for ((token, list) in req) recorder.script(token, (list as JsonArray).map { it.jsonPrimitive.content })
                null
            }
        }
        control.createContext("/_test/fcm") { ex -> handle(ex) { useFcm(it); null } }
        control.createContext("/_test/fcm-requests") { ex -> handle(ex) { checkNotNull(fcm) { "not on FCM" }.take() } }
        control.createContext("/_test/auth-admin") { ex -> handle(ex) { useAuthAdmin(it); null } }
        control.createContext("/_test/auth-admin-requests") { ex ->
            handle(ex) { checkNotNull(identity) { "not on the production auth admin" }.take() }
        }
        control.createContext("/_test/housekeeping") { ex ->
            handle(ex) {
                runBlocking { checkNotNull(housekeeping) { "no server" }.runOnce() }
                JsonObject(emptyMap())
            }
        }
        control.createContext("/_test/command") { ex ->
            handle(ex) { req -> command(req) }
        }
        control.createContext("/_test/rights-jobs") { ex ->
            handle(ex) {
                val r = checkNotNull(rights) { "no server" }
                val exports = runBlocking { checkNotNull(db) { "no server" }.tx { with(r) { completeExports() } } }
                val deletions = runBlocking { r.processDeletions() }
                JsonObject(mapOf("exports" to JsonPrimitive(exports), "deletions" to JsonPrimitive(deletions)))
            }
        }
        control.createContext("/_test/pairing-draws") { ex ->
            handle(ex) { req ->
                PairingDraws.add((req["draws"] as JsonArray).map { it.jsonPrimitive.content.toInt() })
                null
            }
        }
        control.start()
        val tmp = File(addrFile.path + ".tmp")
        tmp.writeText("127.0.0.1:${control.address.port}")
        check(tmp.renameTo(addrFile)) { "cannot write $addrFile" }
        Runtime.getRuntime().addShutdownHook(Thread { stop(); control.stop(0) })
    }

    private fun handle(ex: HttpExchange, block: (JsonObject) -> JsonElement?) {
        try {
            if (ex.requestMethod != "POST") { ex.sendResponseHeaders(405, -1); return }
            val body = ex.requestBody.readBytes().decodeToString().ifBlank { "{}" }
            val answer = synchronized(this) { block(Json.parseToJsonElement(body).jsonObject) }
            if (answer == null) { ex.sendResponseHeaders(204, -1); return }
            val bytes = answer.toString().encodeToByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        } catch (e: Exception) {
            val bytes = (e::class.simpleName + ": " + e.message).encodeToByteArray()
            ex.sendResponseHeaders(500, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        } finally {
            ex.close()
        }
    }

    private fun field(o: JsonObject, name: String) = requireNotNull(o[name]) { "$name is required" }.jsonPrimitive.content

    private fun configFor(jdbcUrl: String, journalDir: String?) = ServerConfig(
        "127.0.0.1", 0, jdbcUrl, base.dbUser, base.dbPassword, deployEnv = base.deployEnv, authVerifier = base.authVerifier,
        pushMode = base.pushMode, masterKey = masterKey, webOrigins = base.webOrigins, webCookieSecure = base.webCookieSecure,
        revocationJournalDir = journalDir, workerEnabled = false, dbPoolSize = 4,
        successionInactiveAfter = base.successionInactiveAfter,
    )

    private fun reset(req: JsonObject): JsonElement {
        stop()
        PairingDraws.clear()
        clock.current = Instant.parse(field(req, "now"))
        // The harness gives one journal directory per run (kept across a switch, as the production volume is across a rollback).
        val config = configFor(field(req, "jdbcUrl"), req["journalDir"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() })
        val opened = Db.open(config, migrate = false)
        db = opened
        val built = buildApp(config, opened, clock)
        val recorder = RecordingPushSender()
        val forwarding = ForwardingAuthAdmin(built.authAdmin)
        admin = forwarding
        val app = App(config, opened, clock, built.verifier, forwarding, recorder)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val l = Listener(config.jdbcUrl, config.dbUser, config.dbPassword, {}, app.hub)
        listening = scope
        listener = l
        l.start(scope)
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!l.connected) {
            check(System.nanoTime() < deadline) { "LISTEN did not connect in 10 s" }
            Thread.sleep(10)
        }
        sent = recorder
        worker = DeliveryWorker(app, parallelism = 1)
        val api = Api(app)
        this.config = config
        this.api = api
        rights = api.rights
        housekeeping = Housekeeping(app, api.rights, null)
        val started = embeddedServer(Netty, port = 0, host = "127.0.0.1") { module(api) }.start(wait = false)
        server = started
        val port = runBlocking { started.engine.resolvedConnectors().first().port }
        return JsonObject(mapOf("baseUrl" to JsonPrimitive("http://127.0.0.1:$port")))
    }

    private fun stop() {
        server?.stop(100, 2_000)
        server = null
        listening?.cancel()
        listening = null
        listener = null
        worker = null
        rights = null
        housekeeping = null
        config = null
        api = null
        sent = null
        fcm = null
        fcmApp?.delete()
        fcmApp = null
        admin = null
        identity = null
        identityApp?.delete()
        identityApp = null
        db?.close()
        db = null
    }

    /**
     * A maintenance command on the scenario's database (hooks.go command). unseal-receipts and start-sync-generation are
     * [runCommand] itself over this server's configuration (neither reads the clock), and their numbers are the `name={}`
     * arguments of what it logs. reapply-revocations reads the clock (its revocation times) and runCommand runs it on an App
     * over Clock.System, so here it is runCommand's lines for it over the scenario's app ([Db.open] there migrates; this
     * database is migrated already). A require failure — the command line, or a sync generation out of range — answers
     * {"refused": message}, as the Go hook answers its usage errors and that range error.
     */
    private fun command(req: JsonObject): JsonElement {
        val args = requireNotNull(req["args"]) { "args is required" }.jsonArray.map { it.jsonPrimitive.content }.toTypedArray()
        val config = checkNotNull(config) { "no server" }
        val result = try {
            if (args.firstOrNull() == "reapply-revocations") {
                val dir = File(requireNotNull(args.getOrNull(1)) { "usage: reapply-revocations <journal-dir>" })
                val a = checkNotNull(api) { "no server" }
                val entries = a.rights.readJournal(dir)
                val applied = runBlocking { checkNotNull(db) { "no server" }.tx { with(a.rights) { reapply(entries, a.accounts) } } }
                mapOf("entries" to JsonPrimitive(entries.size), "applied" to JsonPrimitive(applied))
            } else {
                logged { check(runCommand(args, config)) { "not a command: ${args.firstOrNull()}" } }
            }
        } catch (e: IllegalArgumentException) {
            return JsonObject(mapOf("refused" to JsonPrimitive(e.message)))
        }
        return JsonObject(mapOf("result" to JsonObject(result)))
    }

    /** The `name={}` arguments of what [block] logs on Application.kt's logger ("app.larmu.server" itself), in order. */
    private fun logged(block: () -> Unit): Map<String, JsonElement> {
        val logger = LoggerFactory.getLogger("app.larmu.server") as Logger
        val level = logger.level
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.level = Level.INFO
        logger.addAppender(appender)
        try {
            block()
        } finally {
            logger.detachAppender(appender)
            logger.level = level
        }
        val out = linkedMapOf<String, JsonElement>()
        for (e in synchronized(appender) { appender.list.toList() }.filter { it.loggerName == "app.larmu.server" }) {
            Regex("""(\S+)=\{}""").findAll(e.message).forEachIndexed { i, m ->
                out[m.groupValues[1]] = JsonPrimitive(e.argumentArray[i] as Number)
            }
        }
        return out
    }

    /** [ReceiptSeal] as this server seals: whether it would seal the body itself, and the body sealed for that row. */
    private fun sealReceipt(req: JsonObject): JsonElement {
        val body = field(req, "body")
        val sealed = ReceiptSeal.seal(Keys(masterKey).receipt, UUID.fromString(field(req, "userId")), field(req, "idemKey"), body)
        return JsonObject(mapOf("needsSeal" to JsonPrimitive(ReceiptSeal.needsSeal(body)), "sealed" to JsonPrimitive(sealed)))
    }

    private fun plaintexts(jdbcUrl: String): JsonElement {
        val keys = Keys(masterKey)
        val out = linkedMapOf<String, JsonElement>()
        fun put(key: String, value: String?) { out[key] = value?.let { JsonPrimitive(it) } ?: JsonNull }
        DriverManager.getConnection(jdbcUrl, base.dbUser, base.dbPassword).use { c ->
            c.createStatement().use { s ->
                s.executeQuery("SELECT id, push_token_cipher FROM devices WHERE push_token_cipher IS NOT NULL").use { r ->
                    while (r.next()) put("devices.push_token_cipher/" + r.getString(1), runCatching { Crypto.decrypt(keys.pushToken, r.getBytes(2)) }.getOrNull())
                }
                s.executeQuery("SELECT id, rotated_grant, rotated_key_hash FROM sessions WHERE rotated_grant IS NOT NULL").use { r ->
                    while (r.next()) {
                        val aad = "session_refresh:v1\n${r.getString(1)}\n${r.getString(3) ?: ""}".encodeToByteArray()
                        put("sessions.rotated_grant/" + r.getString(1), runCatching { Crypto.decrypt(keys.sessionReplay, r.getBytes(2), aad) }.getOrNull())
                    }
                }
                s.executeQuery("SELECT user_id, idem_key, response_body FROM action_receipts WHERE response_body LIKE 'sealed:%'").use { r ->
                    while (r.next()) {
                        val user = r.getString(1)
                        put("action_receipts.response_body/$user/" + r.getString(2), ReceiptSeal.open(keys.receipt, UUID.fromString(user), r.getString(2), r.getString(3)))
                    }
                }
            }
        }
        return JsonObject(out)
    }
}

/**
 * The pairing codes' draws (POST /_test/pairing-draws, hooks.go pairingDraws): Pairings.kt draws its codes from a file-level
 * SecureRandom made when PairingsKt is loaded ([java.util.Random.nextInt] over `next(31)`, then
 * [java.util.Collections.shuffle]). Each scripted draw is one `next(31)`: the four bytes that read back as that value, so
 * both implementations make the same codes and choices from the same script. Past the script, the system's bytes.
 */
object PairingDraws {
    private val queue = ArrayDeque<Int>()

    @Synchronized fun add(draws: List<Int>) {
        draws.forEach { require(it >= 0) { "a draw is 31 bits, not $it" } }
        queue.addAll(draws)
    }

    @Synchronized fun clear() = queue.clear()

    @Synchronized fun next(): Int? = queue.removeFirstOrNull()
}

/**
 * The parity build's default SecureRandom ([ParityRandomProvider], first in the provider list): the system's DRBG, except the
 * one PairingsKt's static initializer makes, which serves [PairingDraws] while there are any. Public with a no-argument
 * constructor: the provider makes it by reflection.
 */
class ParityRandomSpi : SecureRandomSpi() {
    private val system = SecureRandom.getInstance("DRBG", "SUN")
    private val pairings = Throwable().stackTrace.any { it.className == "app.larmu.server.service.PairingsKt" && it.methodName == "<clinit>" }

    override fun engineSetSeed(seed: ByteArray) = system.setSeed(seed)

    override fun engineNextBytes(bytes: ByteArray) {
        val draw = if (pairings) PairingDraws.next() else null
        if (draw == null) return system.nextBytes(bytes)
        check(bytes.size == 4) { "a pairing draw is next(31), four bytes, not ${bytes.size}" }
        val v = draw shl 1
        for (i in 0 until 4) bytes[i] = (v ushr (24 - 8 * i)).toByte()
    }

    override fun engineGenerateSeed(numBytes: Int): ByteArray = system.generateSeed(numBytes)
}

/** The provider of [ParityRandomSpi]: its one SecureRandom is the default of `SecureRandom()` once it is first. */
class ParityRandomProvider : Provider("LarmuParityRandom", "1.0", "parity: scripted pairing draws") {
    init {
        putService(Service(this, "SecureRandom", "ParityDraws", ParityRandomSpi::class.java.name, null, null))
    }
}
