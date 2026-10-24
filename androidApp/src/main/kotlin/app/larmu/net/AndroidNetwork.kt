package app.larmu.net

import android.content.Context
import android.text.format.DateFormat
import app.larmu.BuildConfig
import app.larmu.client.LarmuApi
import app.larmu.storage.AlarmDatabase
import app.larmu.ui.AndroidPrefs
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.datetime.TimeZone
import java.util.Locale

/**
 * The process's one API client (P9: one [LarmuApi] with its receive fence and one outbox sender per process) on OkHttp (O6),
 * the session store and the account service that signs in and renews ([AccountService] is the client's [app.larmu.client.SessionAuth]).
 * Where the API is and how sign-in gets its token are the build's (BuildConfig: release the production origin over HTTPS and
 * Google; debug a dev server, optionally `dev:` tokens).
 */
object AndroidNetwork {
    class Graph(val context: Context, val http: HttpClient, val store: SessionStore, val account: AccountService, val api: LarmuApi, val tokens: IdTokenSource) {
        /** Process-lifetime work of the ports (state derived from the session). */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** The server-backed ports, one per process like the client (their state outlives an activity). */
        val groups: AndroidGroupsPort by lazy { AndroidGroupsPort(this) }
        val devices: AndroidDevicesPort by lazy { AndroidDevicesPort(context, this) }
        val schedules: AndroidGroupSchedulePort by lazy { AndroidGroupSchedulePort(this) }
    }

    @Volatile private var graph: Graph? = null

    fun get(context: Context): Graph = graph ?: synchronized(this) {
        graph ?: run {
            val app = context.applicationContext
            val http = HttpClient(OkHttp) {
                install(HttpTimeout) { connectTimeoutMillis = 10_000; requestTimeoutMillis = 30_000; socketTimeoutMillis = 30_000 }
            }
            build(app, http, defaultTokens(app, http))
        }.also { graph = it }
    }

    private fun defaultTokens(context: Context, http: HttpClient): IdTokenSource =
        if (BuildConfig.DEV_AUTH) DevIdTokens({ SessionStore.get(context).installationId })
        else GoogleIdTokens(context, BuildConfig.GOOGLE_SERVER_CLIENT_ID, BuildConfig.FIREBASE_API_KEY, http)

    private fun build(context: Context, http: HttpClient, tokens: IdTokenSource, baseUrl: String = BuildConfig.API_BASE_URL): Graph {
        val store = SessionStore.get(context)
        var api: LarmuApi? = null
        val account = AccountService({ api!! }, store, tokens, { facts(context) })
        api = LarmuApi(http, baseUrl, account, allowCleartext = BuildConfig.ALLOW_CLEARTEXT)
        return Graph(context, http, store, account, api, tokens)
    }

    /** What this device says about itself and the account's display preferences at enrolment (PRD 4 글로벌 형식). */
    fun facts(context: Context): DeviceFacts {
        val prefs = AndroidPrefs.read(context)
        val language = prefs.language ?: Locale.getDefault().language
        return DeviceFacts(
            appVersion = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull(),
            schemaVersion = AlarmDatabase.Schema.version.toInt(),
            uiLanguage = if (language == "ko") "ko" else "en",
            formatLocale = Locale.getDefault(Locale.Category.FORMAT).toLanguageTag(),
            zoneId = prefs.defaultZone ?: TimeZone.currentSystemDefault().id,
            h24 = prefs.h24 ?: DateFormat.is24HourFormat(context),
        )
    }

    /** Tests: the client over [http] (a MockEngine) with [tokens] instead of Google. */
    @androidx.annotation.VisibleForTesting
    fun installForTest(context: Context, http: HttpClient, tokens: IdTokenSource, baseUrl: String = "https://api.test/api/v1"): Graph = synchronized(this) {
        build(context.applicationContext, http, tokens, baseUrl).also { graph = it }
    }

    @androidx.annotation.VisibleForTesting
    fun resetForTest() = synchronized(this) { graph = null }
}
