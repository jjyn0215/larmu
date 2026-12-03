package app.larmu.desktop.dev

import app.larmu.net.IdToken
import app.larmu.net.IdTokenSource
import app.larmu.net.SignInHost

/**
 * `-Dlarmu.devAuth=true` with `./gradlew :desktopApp:run -PlarmuDevAuth=true` only (plan §5 개발): a server run with
 * `AUTH_VERIFIER=dev-insecure` takes `dev:<subject>:<authTime>` as a verified Google identity, as Android's debug DevIdTokens.
 * This source set is never packaged (checkDesktopBoundary); the app finds it by name.
 */
class DevIdTokens(private val subject: () -> String) : IdTokenSource {
    override suspend fun token(host: SignInHost?, interactive: Boolean): IdToken =
        subject().let { s -> IdToken.Fresh("dev:$s:${System.currentTimeMillis() / 1000}", "Larmu dev", null, s) }
}
