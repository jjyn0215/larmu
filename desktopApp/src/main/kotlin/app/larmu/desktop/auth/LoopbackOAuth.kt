package app.larmu.desktop.auth

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** RFC 7636 PKCE (S256) and the OAuth `state`. */
object Pkce {
    private val random = SecureRandom()
    private fun b64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun verifier(): String = b64(ByteArray(64).also(random::nextBytes))
    fun state(): String = b64(ByteArray(32).also(random::nextBytes))
    fun challenge(verifier: String): String = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
}

/** How the browser came back. */
sealed interface Redirect {
    data class Code(val code: String) : Redirect
    data object Denied : Redirect
    data class Refused(val reason: String) : Redirect
}

/** What the Google part of a sign-in came to. */
sealed interface GoogleSignIn {
    class Done(val idToken: String) : GoogleSignIn { override fun toString() = "Done(<redacted>)" }
    data object Cancelled : GoogleSignIn
    data object NoConnection : GoogleSignIn
    data class Failed(val reason: String) : GoogleSignIn
}

/**
 * Google sign-in for an installed app (plan §5 step 1–2): the system browser opens Google's consent page with PKCE S256 and a
 * `state`; Google sends the browser back to a one-time server on `http://127.0.0.1:<free port>`; the code is exchanged for a
 * Google ID token. Nothing of the code or the tokens is logged. [open] opens the browser (false: none could, the link is put on
 * the clipboard by the caller). [done] is the page the browser shows afterwards.
 */
class LoopbackOAuth(
    private val clientId: String,
    private val clientSecret: String,
    private val http: HttpClient,
    private val open: suspend (String) -> Boolean,
    private val done: () -> String = { "Larmu" },
    private val timeout: Duration = 5.minutes,
    private val authEndpoint: String = AUTH,
    private val tokenEndpoint: String = TOKEN,
) {
    /** The link last opened (shown or copied when no browser opened). */
    @Volatile var lastLink: String? = null
        private set

    suspend fun signIn(): GoogleSignIn {
        if (clientId.isEmpty()) return GoogleSignIn.Failed("NOT_CONFIGURED")
        val verifier = Pkce.verifier()
        val state = Pkce.state()
        val result = CompletableDeferred<Redirect>()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { exchange ->
            val redirect = parseRedirect(exchange.requestURI.rawQuery, state)
            val ok = redirect is Redirect.Code
            val page = "<!doctype html><meta charset=utf-8><title>Larmu</title><p style=\"font:16px sans-serif\">${escape(done())}</p>".toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(if (ok) 200 else 400, page.size.toLong())
            exchange.responseBody.use { it.write(page) }
            if (redirect != null) result.complete(redirect)
        }
        server.start()
        try {
            val redirectUri = "http://127.0.0.1:${server.address.port}"
            val link = authEndpoint + "?" + listOf(
                "client_id" to clientId, "redirect_uri" to redirectUri, "response_type" to "code", "scope" to "openid email profile",
                "code_challenge" to Pkce.challenge(verifier), "code_challenge_method" to "S256", "state" to state, "prompt" to "select_account",
            ).joinToString("&") { (k, v) -> "$k=${v.encodeURLParameter()}" }
            lastLink = link
            open(link)
            return when (val r = withTimeoutOrNull(timeout) { result.await() }) {
                null, Redirect.Denied -> GoogleSignIn.Cancelled
                is Redirect.Refused -> GoogleSignIn.Failed(r.reason)
                is Redirect.Code -> exchange(r.code, verifier, redirectUri)
            }
        } finally {
            server.stop(0)
        }
    }

    private suspend fun exchange(code: String, verifier: String, redirectUri: String): GoogleSignIn = try {
        val response = http.submitForm(tokenEndpoint, Parameters.build {
            append("code", code); append("client_id", clientId); append("client_secret", clientSecret)
            append("redirect_uri", redirectUri); append("grant_type", "authorization_code"); append("code_verifier", verifier)
        })
        if (response.status.value !in 200..299) GoogleSignIn.Failed("GOOGLE_${response.status.value}")
        else Json.parseToJsonElement(response.bodyAsText()).jsonObject["id_token"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }
            ?.let { GoogleSignIn.Done(it) } ?: GoogleSignIn.Failed("GOOGLE_NO_ID_TOKEN")
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        GoogleSignIn.NoConnection
    }

    companion object {
        const val AUTH = "https://accounts.google.com/o/oauth2/v2/auth"
        const val TOKEN = "https://oauth2.googleapis.com/token"

        /**
         * The browser's request to the loopback server: the code when the state is ours, Denied when the person said no, Refused
         * for another state (not our request) or a broken answer; null for anything else (a favicon request), which waits on.
         */
        fun parseRedirect(rawQuery: String?, expectedState: String): Redirect? {
            // A malformed escape (`%zz`, a lone `%`) is a broken request, never an exception out of the loopback server (review 2-10).
            val q = runCatching {
                rawQuery.orEmpty().split('&').filter { '=' in it }.associate { p ->
                    URLDecoder.decode(p.substringBefore('='), Charsets.UTF_8) to URLDecoder.decode(p.substringAfter('='), Charsets.UTF_8)
                }
            }.getOrElse { return Redirect.Refused("MALFORMED") }
            if (q.isEmpty()) return null
            val state = q["state"] ?: return Redirect.Refused("NO_STATE")
            if (!MessageDigest.isEqual(state.toByteArray(), expectedState.toByteArray())) return Redirect.Refused("STATE_MISMATCH")
            q["error"]?.let { return if (it == "access_denied") Redirect.Denied else Redirect.Refused("GOOGLE_$it") }
            return q["code"]?.takeIf { it.isNotEmpty() }?.let { Redirect.Code(it) } ?: Redirect.Refused("NO_CODE")
        }

        private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }
}
