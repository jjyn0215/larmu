package app.larmu.net

import android.content.Context
import android.os.Build
import android.text.format.DateFormat
import app.larmu.BuildConfig
import app.larmu.client.LarmuApi
import app.larmu.client.OutboxSender
import app.larmu.shared.protocol.Platform
import app.larmu.storage.AlarmDatabase
import app.larmu.ui.AndroidPrefs
import app.larmu.ui.platform.AccountEnd
import app.larmu.ui.text.LanguageTags
import kotlinx.coroutines.flow.MutableStateFlow
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * The process's one API client (P9: one [LarmuApi] with its receive fence and one outbox sender per process) on OkHttp (O6),
 * the session store and the account service that signs in and renews ([AccountCore] is the client's [app.larmu.client.SessionAuth]).
 * Where the API is and how sign-in gets its token are the build's (BuildConfig: release the production origin over HTTPS and
 * Google; debug a dev server, optionally `dev:` tokens).
 */
object AndroidNetwork {
    class Graph(
        val context: Context, val http: HttpClient, override val store: SessionStore, override val account: AccountCore, override val api: LarmuApi,
        override val tokens: IdTokenSource, override val ledger: AccountLedger, private val senders: (String) -> OutboxSender, channel: PushChannel,
    ) : AppGraph {
        /** The engine for the shared message handling and sync (M10 L9). */
        override val engine: app.larmu.engine.EngineAccess = app.larmu.engine.EngineHost.access(context)
        /** Process-lifetime work of the ports (state derived from the session); IO: ledger reads wait for the engine thread. */
        override val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * Sends the signed-in account's queued rows now (offs first, design/final 철회 outbox); [resume] also brings offs waiting
         * out a backoff forward (sign-in, back online, back to the app). Null signed out. One sender per account (P9).
         */
        override suspend fun flush(resume: Boolean): OutboxSender.Report? = withContext(Dispatchers.IO) {
            val userId = store.session.value?.userId ?: return@withContext null
            val sender = senders(userId)
            runCatching { if (resume) sender.resume() else sender.flush() }.getOrNull()
        }

        /** [block] between two passes of the signed-in account's sender ([OutboxSender.betweenPasses]); null signed out or after [wait]. */
        suspend fun <T> betweenPasses(wait: kotlin.time.Duration, block: () -> T): T? {
            val userId = store.session.value?.userId ?: return null
            return senders(userId).betweenPasses(wait, block)
        }

        /** [flush] without waiting (after an off was queued, the app came back); what the answers changed is shown. */
        override fun send(resume: Boolean) { scope.launch { flush(resume)?.let { if (it.sent > 0 || it.ended > 0) shown() } } }

        /**
         * I3-4: the signed-in account brought up to date without waiting (signed in, back in the app, back online) — its queued
         * rows first (offs first, those waiting out a backoff too), then the sync (the snapshot first if there is no cursor yet),
         * then what the sync queued (its ACKs, the revisions held). A sync that fails is left to WorkManager, once there is a network.
         */
        override fun sync() {
            scope.launch {
                if (store.session.value == null) return@launch
                flush(resume = true)
                val fetched = fetcher.fetch()
                if (store.session.value == null) return@launch
                if (fetched is SyncFetcher.Result.Failed) AccountSyncWorker.enqueue(context, fetch = true) else flush()
                shown()
                runCatching { names.sync() } // this phone's own name on the account's lists (best effort, next sync again)
            }
        }

        /** What the sync, a message or a write's answer changed reaches the screens that are open (the alarms list). */
        override fun shown() = app.larmu.ui.AndroidAlarmsPort.get(context).refresh()

        /** I2: membership epochs for message validation, the FCM address, incoming messages and the REST fetch. */
        override val memberships = MembershipEpochs(context)
        val push = PushRegistration(context, this, channel)
        val names = DeviceNameSync(context, this)
        val receiver: PushReceiver by lazy { PushReceiver(context, this) }
        /** M10 L9: the shared message checks and sync (the desktop runs the same). */
        val messages: MessageHandler by lazy { MessageHandler(this) }
        override val fetcher: SyncFetcher by lazy { SyncFetcher(this, messages) }

        /** S1-d5: why the account ended here without this device asking, until the person was told (AccountPort.ended). */
        val ended = MutableStateFlow<AccountEnd?>(null)

        /** This device's session with [token] was ended elsewhere: the account ends here and the reason is kept to tell. */
        override suspend fun revokedHere(token: String, reason: String?): Boolean = account.revokedHere(token, reason)

        /** What follows the end of an account here, whoever ended it ([AccountCore.endHere]). */
        internal fun ended(userId: String) {
            push.stop()
            memberships.clear(userId)
        }

        /** The server-backed ports, one per process like the client (their state outlives an activity). */
        val groups: AndroidGroupsPort by lazy { AndroidGroupsPort(this) }
        val devices: AndroidDevicesPort by lazy { AndroidDevicesPort(context, this) }
        val schedules: AndroidGroupSchedulePort by lazy { AndroidGroupSchedulePort(this) }
    }

    @Volatile private var graph: Graph? = null

    /** The process's graph, bound to its application like [app.larmu.engine.EngineHost.get] (one per process; one per Robolectric test). */
    fun get(context: Context): Graph = graph?.takeIf { it.context === context.applicationContext } ?: synchronized(this) {
        graph?.takeIf { it.context === context.applicationContext } ?: run {
            graph?.scope?.cancel() // an earlier test's work stops with its application
            val app = context.applicationContext
            val http = HttpClient(OkHttp) {
                install(HttpTimeout) { connectTimeoutMillis = 10_000; requestTimeoutMillis = 30_000; socketTimeoutMillis = 30_000 }
            }
            build(app, http, defaultTokens(app, http), FirebasePushChannel(app))
                .also { g -> g.scope.launch { runCatching { g.account.align() } } } // I3: engine ↔ the session as it is then (I3-3 review L2)
        }.also { graph = it }
    }

    /** The account's ledger side on the engine thread; an account that ends or begins here publishes 오늘 in the same step (DI-10). */
    fun ledger(context: Context): AccountLedger =
        AccountLedger(app.larmu.engine.EngineHost.access(context)) { core -> app.larmu.ui.AndroidAlarmsPort.get(context).publish(core) }

    /** Release: Google only — the dev tokens are not even in its code (`src/debug`, I1 review L7). */
    private fun defaultTokens(context: Context, http: HttpClient): IdTokenSource =
        devTokens(context) ?: GoogleIdTokens(context, BuildConfig.GOOGLE_SERVER_CLIENT_ID, BuildConfig.FIREBASE_API_KEY, http)

    private fun build(context: Context, http: HttpClient, tokens: IdTokenSource, channel: PushChannel, baseUrl: String = BuildConfig.API_BASE_URL): Graph {
        val store = AndroidSessionStore.get(context)
        val ledger = ledger(context)
        var api: LarmuApi? = null
        var graph: Graph? = null
        val senders = ConcurrentHashMap<String, OutboxSender>()
        val outbox: (String) -> OutboxSender = { userId -> senders.getOrPut(userId) { OutboxSender(api!!, ledger.outbox(userId)) } }
        val account = AccountCore({ api!! }, store, tokens, { facts(context) }, ledger, outbox, onEnded = { userId -> graph?.ended(userId) },
            onRevoked = { reason -> graph?.ended?.value = AccountEnd.of(reason) })
        api = LarmuApi(http, baseUrl, account, allowCleartext = BuildConfig.ALLOW_CLEARTEXT)
        return Graph(context, http, store, account, api, tokens, ledger, outbox, channel).also { graph = it }
    }

    /** What this device says about itself and the account's display preferences at enrolment (PRD 4 글로벌 형식). */
    fun facts(context: Context): DeviceFacts {
        val prefs = AndroidPrefs.read(context)
        // One of the app's language IDs (BCP 47, languages.json): the server keeps it as the account's UI language.
        val language = LanguageTags.resolve(prefs.language ?: Locale.getDefault().toLanguageTag()) ?: "en"
        return DeviceFacts(
            appVersion = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull(),
            schemaVersion = AlarmDatabase.Schema.version.toInt(),
            uiLanguage = language,
            formatLocale = Locale.getDefault(Locale.Category.FORMAT).toLanguageTag(),
            zoneId = prefs.defaultZone ?: TimeZone.currentSystemDefault().id,
            h24 = prefs.h24 ?: DateFormat.is24HourFormat(context),
            name = DeviceIdentity.name(context),
            osVersion = "Android ${Build.VERSION.RELEASE}",
            platform = Platform.ANDROID,
            installKey = DeviceIdentity.installKey(context),
        )
    }

    /** Tests: the client over [http] (a MockEngine) with [tokens] instead of Google. */
    @androidx.annotation.VisibleForTesting
    fun installForTest(context: Context, http: HttpClient, tokens: IdTokenSource, baseUrl: String = "https://api.test/api/v1",
                       channel: PushChannel = NoPush): Graph = synchronized(this) {
        graph?.scope?.cancel()
        build(context.applicationContext, http, tokens, channel, baseUrl).also { graph = it }
    }

    /** Tests: no FCM. */
    object NoPush : PushChannel {
        override fun start() = Unit
        override fun stop() = Unit
    }

    @androidx.annotation.VisibleForTesting
    fun resetForTest() = synchronized(this) { graph?.scope?.cancel(); graph = null }
}
