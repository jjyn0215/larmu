package app.larmu.desktop.auth

import app.larmu.desktop.PrefsFile
import app.larmu.net.IdToken
import app.larmu.net.SessionStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** M10 L8 (plan §5, §8 인증): the browser sign-in's pieces, the Firebase renewal and where secrets are kept. */
class AuthTest {
    private val dir = Files.createTempDirectory("larmu-auth")

    @AfterTest fun clean() { dir.toFile().deleteRecursively() }

    private fun json(body: String, status: HttpStatusCode = HttpStatusCode.OK) = MockEngine { respond(body, status, headersOf(HttpHeaders.ContentType, "application/json")) }

    /** ubuntu-vm 0.1.1: a build without Google's OAuth client still showed "Google로 로그인", which could only fail. */
    @Test fun googleSignInIsOfferedOnlyWhenTheBuildHasIt() {
        assertFalse(app.larmu.desktop.net.DesktopNetwork.googleConfigured("", ""))
        assertFalse(app.larmu.desktop.net.DesktopNetwork.googleConfigured("client", ""))
        assertFalse(app.larmu.desktop.net.DesktopNetwork.googleConfigured("", "key"))
        assertTrue(app.larmu.desktop.net.DesktopNetwork.googleConfigured("client", "key"))
    }

    @Test fun pkceIsRfc7636S256() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val v = Pkce.verifier()
        assertTrue(v.length in 43..128 && v.all { it.isLetterOrDigit() || it in "-._~" })
        assertFalse(Pkce.state() == Pkce.state())
    }

    @Test fun redirectParsing() {
        assertEquals(Redirect.Code("4/abc"), LoopbackOAuth.parseRedirect("state=s1&code=4%2Fabc&scope=openid", "s1"))
        assertEquals(Redirect.Refused("STATE_MISMATCH"), LoopbackOAuth.parseRedirect("state=other&code=x", "s1"))
        assertEquals(Redirect.Refused("NO_STATE"), LoopbackOAuth.parseRedirect("code=x", "s1"))
        assertEquals(Redirect.Refused("MALFORMED"), LoopbackOAuth.parseRedirect("state=s1&code=%zz", "s1"), "a broken escape, no exception (review 2-10)")
        assertEquals(Redirect.Denied, LoopbackOAuth.parseRedirect("state=s1&error=access_denied", "s1"))
        assertNull(LoopbackOAuth.parseRedirect(null, "s1"), "a request without a query (favicon) waits on")
    }

    @Test fun theBrowserComesBackToTheLoopbackAndTheCodeIsExchangedWithTheVerifier() = runBlocking {
        var sent = ""
        val http = HttpClient(MockEngine { request ->
            sent = String(request.body.toByteArray())
            respond("""{"id_token":"google-id","access_token":"a"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        lateinit var link: String
        val oauth = LoopbackOAuth("client-1", "secret-1", http, open = { url ->
            link = url
            thread {
                val q = URI(url).rawQuery.split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
                val back = "${q["redirect_uri"]}/?state=${q["state"]}&code=the-code"
                java.net.http.HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI(back)).build(), HttpResponse.BodyHandlers.ofString())
            }
            true
        }, done = { "ok" }, timeout = 20.seconds)
        val result = oauth.signIn()
        assertIs<GoogleSignIn.Done>(result)
        assertEquals("google-id", result.idToken)
        assertTrue(link.startsWith(LoopbackOAuth.AUTH) && "code_challenge_method=S256" in link && "redirect_uri=http%3A%2F%2F127.0.0.1%3A" in link, link)
        // The desktop opens it the way it opens the policies (DesktopNetwork.openBrowser): it must pass the same check, unchanged.
        assertEquals(link, app.larmu.ui.platform.LarmuLinks.check(link)?.url, "the sign-in's link is one the desktop opens")
        assertTrue("code=the-code" in sent && "code_verifier=" in sent && "grant_type=authorization_code" in sent && "client_secret=secret-1" in sent, sent)
    }

    @Test fun anotherStateIsRefusedAndNotExchanged() = runBlocking {
        var exchanged = false
        val http = HttpClient(MockEngine { exchanged = true; respond("{}") })
        val oauth = LoopbackOAuth("client-1", "s", http, open = { url ->
            thread {
                val redirect = java.net.URLDecoder.decode(url.substringAfter("redirect_uri=").substringBefore('&'), Charsets.UTF_8)
                java.net.http.HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI("$redirect/?state=forged&code=x")).build(), HttpResponse.BodyHandlers.ofString())
            }
            true
        }, timeout = 20.seconds)
        assertEquals(GoogleSignIn.Failed("STATE_MISMATCH"), oauth.signIn())
        assertFalse(exchanged)
    }

    @Test fun firebaseRefreshRotatesAndA400NeedsTheUser() = runBlocking {
        val ok = FirebaseRefresh.refresh(HttpClient(json("""{"id_token":"fid","refresh_token":"r2","user_id":"sub-1","expires_in":"3600"}""")), "k", "r1")
        assertIs<IdToken.Fresh>(ok)
        assertEquals("fid", ok.token); assertEquals("sub-1", ok.subject); assertEquals("r2", ok.refreshToken)
        assertEquals(IdToken.NeedsUser, FirebaseRefresh.refresh(HttpClient(json("""{"error":{"message":"TOKEN_EXPIRED"}}""", HttpStatusCode.BadRequest)), "k", "r1"))
        assertEquals(IdToken.NoConnection, FirebaseRefresh.refresh(HttpClient(MockEngine { throw java.io.IOException("offline") }), "k", "r1"))
    }

    @Test fun aSilentRenewalUsesTheKeptRefreshTokenNeverTheBrowser() = runBlocking {
        var browser = false
        val google = LoopbackOAuth("c", "s", HttpClient(json("{}")), open = { browser = true; true }, timeout = 1.seconds)
        val kept = mutableListOf<String>()
        val tokens = DesktopIdTokens(google, HttpClient(json("""{"id_token":"fid","refresh_token":"r2","user_id":"sub"}""")), "key", { "r1" }, { kept += it })
        assertIs<IdToken.Fresh>(tokens.token(null, interactive = false))
        assertEquals(listOf("r2"), kept)
        assertFalse(browser)
        assertEquals(IdToken.NeedsUser, DesktopIdTokens(google, HttpClient(json("{}")), "key", { null }, {}).token(null, interactive = false))
    }

    @Test fun fileSecretsAreOwnerOnly() {
        val file = dir.resolve("cfg/credentials")
        val store = FileSecretStore(file)
        assertTrue(store.put("session", "s3cret"))
        assertEquals("s3cret", FileSecretStore(file).get("session"))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.parent)))
        store.delete("session")
        assertNull(store.get("session"))
        assertEquals(SecretStore.Kind.FILE, SecretStore.open(dir.resolve("cfg")) { null }.kind, "no Secret Service: the file")
    }

    @Test fun theSessionAndItsRefreshTokenGoTogether() {
        val secrets = FileSecretStore(dir.resolve("credentials"))
        val prefs = PrefsFile(dir.resolve("settings.properties"))
        val store = DesktopSessionStore(secrets, prefs)
        assertTrue(store.installationId.startsWith("desktop-"))
        store.keepRefreshToken("r1")
        store.save(SessionStore.Session("tok", "u1", "d1", 3, Instant.parse("2027-03-01T00:00:00Z"), "Jiyun", "sub-1"))
        store.setEmail("jiyun@example.com")
        val again = DesktopSessionStore(secrets, prefs)
        assertNull(again.session.value, "not read at construction (review 2-8)")
        assertEquals("tok", again.load()?.token)
        assertEquals("tok", again.session.value?.token)
        assertEquals("ji•••@example.com", again.session.value?.maskedEmail)
        assertEquals(store.installationId, again.installationId)
        assertEquals("r1", again.refreshToken())
        assertFalse("jiyun@example.com" in Files.readString(dir.resolve("credentials")), "only the masked address is kept")
        again.clear(deleted = true)
        assertNull(DesktopSessionStore(secrets, prefs).load())
        assertNull(again.refreshToken(), "no way back into the account after it ended here")
        assertEquals("u1", again.deletedAccount)
    }
}
