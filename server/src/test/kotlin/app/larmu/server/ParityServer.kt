package app.larmu.server

import app.larmu.server.db.Db
import app.larmu.server.service.ReceiptSeal
import app.larmu.server.worker.Listener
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.InetSocketAddress
import java.sql.DriverManager
import java.util.Base64
import java.util.UUID
import kotlin.system.exitProcess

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
 *
 * Every reset also starts the production [Listener] on that database (with a no-op outbox callback: no delivery worker), so
 * the event streams wake as with WORKER_ENABLED; reset answers once it listens.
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

    @JvmStatic
    fun main(args: Array<String>) {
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

    private fun configFor(jdbcUrl: String) = ServerConfig(
        "127.0.0.1", 0, jdbcUrl, base.dbUser, base.dbPassword, deployEnv = base.deployEnv, authVerifier = base.authVerifier,
        pushMode = base.pushMode, masterKey = masterKey, webOrigins = base.webOrigins, webCookieSecure = base.webCookieSecure,
        revocationJournalDir = base.revocationJournalDir, workerEnabled = false, dbPoolSize = 4,
        successionInactiveAfter = base.successionInactiveAfter,
    )

    private fun reset(req: JsonObject): JsonElement {
        stop()
        clock.current = Instant.parse(field(req, "now"))
        val config = configFor(field(req, "jdbcUrl"))
        val opened = Db.open(config, migrate = false)
        db = opened
        val app = buildApp(config, opened, clock)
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
        val api = Api(app)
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
        db?.close()
        db = null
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
