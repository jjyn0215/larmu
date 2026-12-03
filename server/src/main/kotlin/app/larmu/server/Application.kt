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
import app.larmu.server.http.redacted
import app.larmu.server.http.requestId
import app.larmu.server.service.audit
import io.ktor.server.request.path
import app.larmu.server.push.DisabledPushSender
import app.larmu.server.push.FcmPushSender
import app.larmu.server.push.LogPushSender
import app.larmu.server.push.PushSender
import app.larmu.server.service.App
import app.larmu.server.service.SyncGenerationFile
import app.larmu.server.service.startSyncGeneration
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

internal const val AFTER_RESTORE = "--after-restore"

/** What `start-sync-generation` does, printed before it runs and as the refusal without [AFTER_RESTORE]. */
internal const val START_SYNC_GENERATION_EFFECT =
    "start-sync-generation starts a new sync generation (S1-d6): every user's sync log jumps to it, so every device and browser " +
        "gets 410 FULL_SYNC_REQUIRED (SERVER_RESTORED) on its next sync and takes its next snapshot as a restored server's — the " +
        "server's values replace what a device holds, whatever the revisions, and changes still queued on a device (for example a " +
        "consent grant) can be lost. Run it exactly once, right after restoring the database (PITR or a dump), after " +
        "reapply-revocations, with the service stopped (deploy/README restore runbook). Never without a restore."

/**
 * One-off maintenance commands (`server <command> …`); false: [args] name none, start the service. Neither builds the service's
 * app, so neither needs Firebase (sign-in and push are not used) — a runbook step must work when the service cannot start.
 */
internal fun runCommand(args: Array<String>, config: ServerConfig): Boolean {
    when (args.firstOrNull()) {
        "unseal-receipts" -> {
            // Rollback runbook step (docs/deploy-plan.md 4.2, s1-verification 13.3), with the service stopped, before starting an
            // image without sealing. The database as it is: a rollback tool never migrates it forward.
            Db.open(config, migrate = false).use { db ->
                val (opened, unreadable) = runBlocking { db.tx { unsealReceipts(config.keys.receipt) } }
                log.info("unsealed receipts opened={} unreadable={}", opened, unreadable)
            }
        }
        "reapply-revocations" -> {
            // Restore runbook step 5 (PRD 6.7): re-apply the external revocation journal before the service is opened again.
            // Idempotent — running it again changes nothing. The restored database is migrated to this image first, as the server
            // about to serve it would (its SQL writes V5 columns). The sync generation is a separate step (start-sync-generation).
            val dir = File(requireNotNull(args.getOrNull(1)) { "usage: reapply-revocations <journal-dir>" })
            Db.open(config).use { db ->
                val api = Api(App(config, db, Clock.System, DisabledIdTokenVerifier, NoopAuthAdmin, DisabledPushSender))
                val entries = api.rights.readJournal(dir)
                val applied = runBlocking { db.tx { with(api.rights) { reapply(entries, api.accounts) } } }
                log.info("reapplied revocations entries={} applied={}", entries.size, applied)
            }
        }
        "start-sync-generation" -> {
            // Restore runbook step 6 (S1-d7): once, right after a restore, after reapply-revocations, with the service stopped. Not
            // idempotent on purpose — every run moves every cursor to a new generation — so it needs --after-restore.
            // Exactly one journal directory and no flag but --after-restore (in any order): a second directory or a mistyped flag
            // is refused rather than ignored (s1d7 review, low).
            val usage = "usage: start-sync-generation <journal-dir> $AFTER_RESTORE"
            val (flags, positional) = args.drop(1).partition { it.startsWith("--") }
            require(positional.size == 1) { "$usage (one journal directory, got ${positional.size})" }
            require(flags.all { it == AFTER_RESTORE }) { "$usage (unknown option ${flags.first { it != AFTER_RESTORE }})" }
            require(AFTER_RESTORE in flags) { START_SYNC_GENERATION_EFFECT + "\nRe-run with $AFTER_RESTORE to confirm." }
            val dir = File(positional.single())
            log.info("start-sync-generation: {}", START_SYNC_GENERATION_EFFECT)
            Db.open(config, migrate = false).use { db ->
                val before = SyncGenerationFile.read(dir)
                val generation = runBlocking { db.tx { startSyncGeneration(before) { SyncGenerationFile.write(dir, it) } } }
                log.info("sync generation started generation={} recorded-before={}", generation, before)
            }
        }
        else -> return false
    }
    return true
}

fun main(args: Array<String>) {
    val config = ServerConfig.fromEnvironment()
    log.info("starting {}", config)
    if (runCommand(args, config)) return
    val db = Db.open(config)
    val app = buildApp(config, db)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> log.error("background failure {}", e.redacted()) })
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
