package app.larmu.desktop.net

import app.larmu.desktop.PrefsFile
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI

/**
 * 새 버전이 있어요 (docs/m10-linux-plan.md 6.1): an app installed from the .deb or the .rpm reads the Linux repository's
 * `updates/linux.json` (`{"version":"0.1.1"}`) at most once a day — a plain GET with no account, cookie or identifier — and
 * [newVersion] names it while it is newer than this build. Settings and 오늘 say so; installing it is the system's (apt, dnf, the
 * software centre, from the repository the package added). The last answer is kept in [prefs], so a restart shows it at once.
 */
class UpdateCheck(
    private val http: HttpClient,
    private val url: String,
    private val current: String,
    private val prefs: PrefsFile,
    private val now: () -> Long = System::currentTimeMillis,
    private val onFound: (String) -> Unit = {},
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val state = MutableStateFlow(prefs.get(LATEST)?.takeIf { isNewer(it, current) })
    val newVersion: StateFlow<String?> = state.asStateFlow()

    /** When the next read is due: a day after the last answer, an hour after a failed try (offline at login), now if never. */
    fun nextAt(): Long {
        val answered = prefs.get(CHECKED_AT)?.toLongOrNull()
        val tried = prefs.get(TRIED_AT)?.toLongOrNull()
        val afterAnswer = answered?.plus(DAY_MS) ?: 0L
        val afterTry = tried?.takeIf { answered == null || it > answered }?.plus(RETRY_MS) ?: 0L
        return maxOf(afterAnswer, afterTry)
    }

    /**
     * One read: true when the repository answered with a version (newer or not), false when it did not (offline, an error, not
     * such a file). Cancelled (the app closing), it ends with the cancellation rather than counting as a failed read.
     */
    suspend fun check(): Boolean {
        val at = now()
        prefs.edit { it[TRIED_AT] = at.toString() }
        val latest = try {
            val response = http.get(url)
            if (response.status.isSuccess()) parse(response.bodyAsText()) else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return false
        prefs.edit { it[CHECKED_AT] = at.toString(); it[LATEST] = latest }
        val newer = latest.takeIf { isNewer(it, current) }
        if (newer != null && newer != state.value) onFound(newer)
        state.value = newer
        return true
    }

    /** Reads when due, for as long as [scope] lives (the app's network scope). */
    fun start(scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            val wait = nextAt() - now()
            if (wait > 0) sleep(minOf(wait, RETRY_MS)) else check()
        }
    }

    companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val RETRY_MS = 60L * 60 * 1000
        private const val CHECKED_AT = "update.checkedAt"
        private const val TRIED_AT = "update.triedAt"
        private const val LATEST = "update.latest"
        private val VERSION = Regex("""\d{1,6}(\.\d{1,6}){0,3}""")

        /** The repository's file beside the API, on the same origin (https://larmu.app/api/v1 → https://larmu.app/updates/linux.json). */
        fun urlFor(apiBase: String): String? = runCatching {
            val uri = URI(apiBase)
            val scheme = uri.scheme ?: return null
            val host = uri.host ?: return null
            if ((scheme != "https" && scheme != "http") || host.isEmpty()) return null
            URI(scheme, null, host, uri.port, "/updates/linux.json", null, null).toString()
        }.getOrNull()

        /** `{"version":"0.1.1"}` → 0.1.1; anything else (HTML, a missing or odd version) → null. */
        fun parse(body: String): String? = runCatching {
            Json.parseToJsonElement(body).jsonObject["version"]?.jsonPrimitive?.takeIf { it.isString }?.contentOrNull?.trim()
        }.getOrNull()?.takeIf { VERSION.matches(it) }

        /** Numeric dotted versions, a missing part as 0 (0.2 = 0.2.0); this build's own suffix (0.1.0-dev) is ignored. */
        fun isNewer(candidate: String, current: String): Boolean {
            fun parts(v: String): List<Int>? = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }
            val a = parts(candidate) ?: return false
            val b = parts(current) ?: return false
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }

        /**
         * Only a packaged app reads (the .deb and the .rpm install the launcher at /opt/larmu): a Gradle run has no launcher, and the
         * AppImage is updated another way (plan §6.1, later).
         */
        fun installedFromPackage(launcher: String? = System.getProperty("jpackage.app-path")): Boolean =
            launcher != null && launcher.startsWith("/opt/larmu/")
    }
}
