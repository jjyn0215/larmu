package app.larmu.desktop.net

import app.larmu.desktop.DesktopBuildConfig
import app.larmu.desktop.DesktopPaths
import app.larmu.desktop.PrefsFile
import app.larmu.desktop.auth.DesktopIdTokens
import app.larmu.desktop.auth.DesktopSessionStore
import app.larmu.desktop.auth.LoopbackOAuth
import app.larmu.desktop.auth.SecretStore
import app.larmu.desktop.engine.DesktopEngineHost
import app.larmu.desktop.ring.contractString
import app.larmu.client.LarmuApi
import app.larmu.client.OutboxSender
import app.larmu.net.AccountCore
import app.larmu.net.AccountLedger
import app.larmu.net.DeviceFacts
import app.larmu.net.IdTokenSource
import app.larmu.shared.protocol.Platform
import app.larmu.storage.AlarmDatabase
import app.larmu.ui.platform.AccountEnd
import app.larmu.ui.platform.AppPrefs
import app.larmu.ui.platform.DesktopLocaleFormat
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_desk_browserDone
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.getString
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * The desktop's account side (plan §4, §5): one API client with its receive fence, the session in the secret store, the shared
 * [AccountCore] (sign-in, silent renewal, revocation, sign-out — as on Android) and one outbox sender per account. The sync and
 * the server-backed screens build on it (L9).
 */
class DesktopNetwork(
    paths: DesktopPaths,
    prefs: PrefsFile,
    val host: DesktopEngineHost,
    private val appPrefs: () -> AppPrefs,
    val http: HttpClient = defaultHttp(),
    val secrets: SecretStore = SecretStore.open(paths.config),
    baseUrl: String = DesktopBuildConfig.API_BASE_URL,
    tokens: IdTokenSource? = null,
    /** Waits before a lost session refresh is asked again with the same key (tests: short). */
    refreshRetries: List<kotlin.time.Duration>? = null,
) : AutoCloseable {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val store = DesktopSessionStore(secrets, prefs)
    /** On the engine thread, right after the account ended or began here: 오늘 published (DesktopGraph sets it, DI-10). */
    @Volatile var shown: (app.larmu.engine.EngineCore) -> Unit = {}
    val ledger = AccountLedger(host) { core -> shown(core) }
    /** S1-d5: why the account ended here without this device asking, until the person was told. */
    val ended = MutableStateFlow<AccountEnd?>(null)
    /** What follows the end of an account here, whoever ended it (the sync stops, L9). */
    @Volatile var onEnded: (String) -> Unit = {}

    val tokens: IdTokenSource = tokens ?: devTokens { store.installationId } ?: DesktopIdTokens(
        LoopbackOAuth(DesktopBuildConfig.GOOGLE_CLIENT_ID, DesktopBuildConfig.GOOGLE_CLIENT_SECRET, http, open = ::openBrowser,
            done = { contractString { getString(Res.string.app_desk_browserDone) } }),
        http, DesktopBuildConfig.FIREBASE_API_KEY, store::refreshToken, store::keepRefreshToken,
    )

    private val senders = ConcurrentHashMap<String, OutboxSender>()
    private lateinit var client: LarmuApi
    val api: LarmuApi get() = client
    val outbox: (String) -> OutboxSender = { userId -> senders.getOrPut(userId) { OutboxSender(client, ledger.outbox(userId)) } }

    val account = AccountCore({ client }, store, this.tokens, ::facts, ledger, outbox,
        onEnded = { userId -> onEnded(userId) }, onRevoked = { reason -> ended.value = AccountEnd.of(reason) }, refreshable = true,
        refreshRetries = refreshRetries ?: AccountCore.REFRESH_RETRIES)

    init {
        client = LarmuApi(http, baseUrl, account, allowCleartext = baseUrl.startsWith("http://"))
    }

    /** What this PC says about itself (`POST /devices`): its host name (the device row's default name, G3), the distribution. */
    fun facts(): DeviceFacts {
        val prefs = appPrefs()
        // One of the app's language IDs (BCP 47, languages.json): the server keeps it as the account's UI language.
        val language = app.larmu.ui.text.LanguageTags.resolve(prefs.language ?: Locale.getDefault().toLanguageTag()) ?: "en"
        return DeviceFacts(
            appVersion = DesktopBuildConfig.APP_VERSION,
            schemaVersion = AlarmDatabase.Schema.version.toInt(),
            uiLanguage = language,
            formatLocale = Locale.getDefault(Locale.Category.FORMAT).toLanguageTag(),
            zoneId = prefs.defaultZone ?: TimeZone.currentSystemDefault().id,
            h24 = prefs.h24 ?: DesktopLocaleFormat().is24Hour(),
            name = hostName(),
            osVersion = osName(),
            platform = Platform.DESKTOP,
        )
    }

    override fun close() {
        scope.cancel()
        (secrets as? AutoCloseable)?.let { runCatching { it.close() } } // the Secret Service connection (review 2-8)
        runCatching { http.close() }
    }

    companion object {
        fun defaultHttp() = HttpClient(OkHttp) {
            install(HttpTimeout) { connectTimeoutMillis = 10_000; requestTimeoutMillis = 30_000; socketTimeoutMillis = 30_000 }
        }

        /** The dev sign-in, only when asked for and present (never in a package). */
        fun devTokens(subject: () -> String): IdTokenSource? {
            if (System.getProperty("larmu.devAuth") != "true") return null
            return runCatching {
                Class.forName("app.larmu.desktop.dev.DevIdTokens").getConstructor(kotlin.jvm.functions.Function0::class.java).newInstance(subject) as IdTokenSource
            }.getOrNull()
        }

        /** The system browser (`xdg-open`, else AWT); when none opens, the link goes to the clipboard to paste into one. */
        /**
         * `xdg-open` (left to run on its own: some keep running while the browser starts, review 2-10 — an answer within 5 s
         * that it failed tries the next way), else AWT's browse; neither: the address goes to the clipboard.
         */
        fun openBrowser(url: String): Boolean {
            val opened = runCatching {
                val p = ProcessBuilder("xdg-open", url).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                !p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS) || p.exitValue() == 0
            }.getOrDefault(false) ||
                runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)); true }.getOrDefault(false)
            if (!opened) runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(url), null) }
            return opened
        }

        fun hostName(etc: Path = Path.of("/etc/hostname")): String =
            (runCatching { Files.readString(etc).trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
                ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull() ?: "Linux PC").take(40)

        /** `/etc/os-release` PRETTY_NAME (Ubuntu 24.04.1 LTS), else the kernel's name. */
        fun osName(release: Path = Path.of("/etc/os-release")): String =
            runCatching { Files.readAllLines(release).firstOrNull { it.startsWith("PRETTY_NAME=") }?.substringAfter('=')?.trim('"') }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: "Linux ${System.getProperty("os.version")}"
    }
}
