package app.larmu.net

import android.app.Activity
import android.content.Context
import app.larmu.BuildConfig

/** Debug builds with `-PlarmuDevAuth=true`: sign in to a dev server with [DevIdTokens] instead of Google. */
internal fun devTokens(context: Context): IdTokenSource? =
    if (BuildConfig.DEV_AUTH) DevIdTokens({ SessionStore.get(context).installationId }) else null

/**
 * A server run with `AUTH_VERIFIER=dev-insecure` (local development only) takes `dev:<subject>:<authTime>` as a verified
 * Google identity. Debug builds with `-PlarmuDevAuth=true` sign in this way — one dev identity per installation, with a
 * fresh auth time so the rights re-auth (10 minutes, D8) passes. Debug source set only: a release APK has no such class.
 */
class DevIdTokens(private val subject: () -> String, private val now: () -> Long = { System.currentTimeMillis() / 1000 }) : IdTokenSource {
    override suspend fun token(activity: Activity?, interactive: Boolean): IdToken =
        subject().let { s -> IdToken.Fresh("dev:$s:${now()}", "Larmu dev", null, s) }
}
