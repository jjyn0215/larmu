package app.larmu.core.data.account

import android.app.Activity

/**
 * An ID token for the server's sign-in calls: a Firebase ID token from Google (ADR 0043 decision 1), or a debug build's
 * `dev:<subject>` for a dev-insecure server. [subject] the identity it is for (the Firebase uid, or the dev subject).
 */
sealed interface IdToken {
    /**
     * [refresh]: the Firebase refresh token that came with a Google sign-in or renewal, kept with the session so a renewal needs
     * neither the person nor Credential Manager (ADR 0043 decision 10); null for dev tokens. Neither token is ever logged.
     */
    class Fresh(val token: String, val subject: String, val displayName: String?, val email: String?, val refresh: String? = null) : IdToken {
        override fun toString() = "Fresh(token=<redacted>)"
    }

    /** The person closed the account picker. */
    data object Cancelled : IdToken

    /** A renewal cannot get this account's token without the person: they sign in again. */
    data object NeedsUser : IdToken

    /** This phone cannot sign in with Google (no Google Play services, or this build has no Google configuration). */
    data object Unavailable : IdToken

    data object NoConnection : IdToken

    data class Failed(val reason: String) : IdToken
}

/** What an interactive sign-in asks for: Google's account picker on [activity], or a debug build's dev subject. */
sealed interface SignInRequest {
    class Google(val activity: Activity) : SignInRequest

    data class Dev(val subject: String) : SignInRequest
}

interface IdTokenSource {
    /** The [Session.provider] this source signs in. */
    val provider: String

    /** Whether it can sign in on this phone at all (the account screen says so before anyone taps). */
    fun available(): Boolean

    suspend fun interactive(request: SignInRequest): IdToken

    /**
     * A renewal without the person and without any screen, for [subject] only (another account's token is never returned),
     * from [refresh] (the session's [Session.providerRefresh]). [IdToken.NeedsUser] when it cannot: the session ends and the
     * person signs in again.
     */
    suspend fun silent(subject: String, refresh: String?): IdToken

    companion object {
        const val GOOGLE = "google"
        const val DEV = "dev"
    }
}
