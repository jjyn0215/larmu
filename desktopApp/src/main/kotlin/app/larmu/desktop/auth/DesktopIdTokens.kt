package app.larmu.desktop.auth

import app.larmu.net.FirebaseIdTokens
import app.larmu.net.IdToken
import app.larmu.net.IdTokenSource
import app.larmu.net.SignInHost
import io.ktor.client.HttpClient

/**
 * The desktop's [IdTokenSource] (plan §5): interactive — the browser sign-in ([LoopbackOAuth]) then Identity Toolkit, as Android
 * after its picker; silent (a renewal) — the kept Firebase refresh token, never a browser. Every refresh token it gets is kept
 * ([keepRefresh]) so the next renewal can use it.
 */
class DesktopIdTokens(
    private val google: LoopbackOAuth,
    private val http: HttpClient,
    private val apiKey: String,
    private val refreshToken: () -> String?,
    private val keepRefresh: (String) -> Unit,
) : IdTokenSource {
    override suspend fun token(host: SignInHost?, interactive: Boolean): IdToken {
        if (apiKey.isEmpty()) return IdToken.Failed("NOT_CONFIGURED")
        val token = if (interactive) {
            when (val g = google.signIn()) {
                is GoogleSignIn.Done -> FirebaseIdTokens.firebaseToken(http, apiKey, g.idToken, null, null)
                GoogleSignIn.Cancelled -> IdToken.Cancelled
                GoogleSignIn.NoConnection -> IdToken.NoConnection
                is GoogleSignIn.Failed -> IdToken.Failed(g.reason)
            }
        } else {
            val kept = refreshToken() ?: return IdToken.NeedsUser
            FirebaseRefresh.refresh(http, apiKey, kept)
        }
        (token as? IdToken.Fresh)?.refreshToken?.let(keepRefresh)
        return token
    }
}
