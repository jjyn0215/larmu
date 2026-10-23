package app.larmu.server

import app.larmu.server.auth.AuthAdmin
import app.larmu.server.auth.DevInsecureIdTokenVerifier
import app.larmu.server.auth.DisabledIdTokenVerifier
import app.larmu.server.auth.FirebaseAuthAdmin
import app.larmu.server.auth.FirebaseIdTokenVerifier
import app.larmu.server.auth.FirebaseSupport
import app.larmu.server.auth.IdTokenVerifier
import app.larmu.server.auth.NoopAuthAdmin
import app.larmu.server.db.Db
import app.larmu.server.http.installErrors
import app.larmu.server.http.requestId
import app.larmu.server.service.audit
import io.ktor.server.request.path
import app.larmu.server.push.DisabledPushSender
import app.larmu.server.push.FcmPushSender
import app.larmu.server.push.LogPushSender
import app.larmu.server.push.PushSender
import app.larmu.server.service.App
import app.larmu.server.service.unsealReceipts
import app.larmu.server.worker.DeliveryWorker
import app.larmu.server.worker.Housekeeping
import app.larmu.server.worker.Listener
import io.ktor.server.application.Application
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Clock
import org.slf4j.LoggerFactory
import java.io.File

private val log = LoggerFactory.getLogger("app.larmu.server")

/** Process health only (kept for the M0 health test and the Compose healthcheck). */
fun Application.healthModule() {
    routing {
        get("/api/health") { call.respondText("ok") }
        route("/api/v1") { }
    }
}

/** Single JVM: API + delivery worker + LISTEN + housekeeping under one supervisor (PRD 6.2). */
class ServerRuntime(val app: App, val api: Api) {
    val worker = DeliveryWorker(app)
    val listener = Listener(app.config.jdbcUrl, app.config.dbUser, app.config.dbPassword, worker::wake, app.hub)
    val housekeeping = Housekeeping(app, api.rights, worker.metrics)

    fun start(scope: CoroutineScope) {
        listener.start(scope)
        worker.start(scope)
        housekeeping.start(scope)
    }

    val ready: Boolean get() = !app.config.workerEnabled || listener.connected
}

fun Application.module(api: Api) {
    installErrors { call, e ->
        val actor = call.cachedPrincipal()?.userId
        api.app.db.tx { audit(api.app, call.requestId, if (e.status.value == 429) "RATE_LIMITED" else "AUTHZ_DENIED", actor, "route", call.request.path(), e.code) }
    }
    apiRoutes(api)
}

fun buildApp(config: ServerConfig, db: Db, clock: Clock = Clock.System): App {
    val firebase = if (config.authVerifier == AuthVerifierMode.FIREBASE || config.pushMode == PushMode.FCM) FirebaseSupport.app(config) else null
    val verifier: IdTokenVerifier = when (config.authVerifier) {
        AuthVerifierMode.FIREBASE -> FirebaseIdTokenVerifier(firebase!!)
        AuthVerifierMode.DEV_INSECURE -> { log.warn("AUTH_VERIFIER=dev-insecure: local development only, never production"); DevInsecureIdTokenVerifier(clock) }
        AuthVerifierMode.DISABLED -> DisabledIdTokenVerifier
    }
    val authAdmin: AuthAdmin = if (config.authVerifier == AuthVerifierMode.FIREBASE) FirebaseAuthAdmin(firebase!!) else NoopAuthAdmin
    val push: PushSender = when (config.pushMode) {
        PushMode.FCM -> FcmPushSender(firebase!!)
        PushMode.LOG -> LogPushSender
        PushMode.DISABLED -> DisabledPushSender
    }
    return App(config, db, clock, verifier, authAdmin, push)
}

fun main(args: Array<String>) {
    val config = ServerConfig.fromEnvironment()
    log.info("starting {}", config)
    val db = Db.open(config)
    val app = buildApp(config, db)
    if (args.firstOrNull() == "reapply-revocations") {
        // Restore runbook step (PRD 6.7): re-apply the external revocation journal before the service is opened again.
        val dir = File(requireNotNull(args.getOrNull(1)) { "usage: reapply-revocations <journal-dir>" })
        val api = Api(app)
        val entries = api.rights.readJournal(dir)
        val applied = runBlocking { app.db.tx { with(api.rights) { reapply(entries, api.accounts) } } }
        log.info("reapplied revocations entries={} applied={}", entries.size, applied)
        db.close()
        return
    }
    if (args.firstOrNull() == "unseal-receipts") {
        // Rollback runbook step (docs/s1-verification.md 13.3): with the service stopped, before starting an image without sealing.
        val (opened, unreadable) = runBlocking { app.db.tx { unsealReceipts(app.keys.receipt) } }
        log.info("unsealed receipts opened={} unreadable={}", opened, unreadable)
        db.close()
        return
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> log.error("background failure {}", e::class.simpleName, e) })
    lateinit var runtime: ServerRuntime
    val api = Api(app) { runtime.ready }
    runtime = ServerRuntime(app, api)
    if (config.workerEnabled) runtime.start(scope)
    val server = embeddedServer(Netty, port = config.port, host = config.host) { module(api) }
    java.lang.Runtime.getRuntime().addShutdownHook(Thread {
        server.stop(1_000, 10_000)
        scope.cancel()
        db.close()
    })
    server.start(wait = true)
}
