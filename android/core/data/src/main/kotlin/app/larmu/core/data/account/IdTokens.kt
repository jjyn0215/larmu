package app.larmu.core.data.account

import android.app.Activity

/**
 * An ID token for the server's sign-in calls: a Firebase ID token from Google (ADR 0043 decision 1), or a debug build's
 * `dev:<subject>` for a dev-insecure server. [subject] the identity it is for (the Firebase uid, or the dev subject).
 */
sealed interface IdToken {
    class Fresh(val token: String, val subject: String, val displayName: String?, val email: String?) : IdToken {
        override fun toString() = "Fresh(token=<redacted>)"
    }

    /** The person closed the account picker. */
    data object Cancelled : IdToken

    /** A renewal found no account it may pick without the person. */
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

    /** A renewal without the person, for [subject] only: another account's token is never returned. */
    suspend fun silent(subject: String): IdToken

    companion object {
        const val GOOGLE = "google"
        const val DEV = "dev"
    }
}

/**
 * A debug build's sign-in against a dev-insecure server (`AUTH_VERIFIER=dev-insecure`, never production): `dev:<subject>`,
 * which that server reads as a Google identity with `<subject>@dev.invalid`. Bound only when the build allows it.
 */
class DevIdTokens : IdTokenSource {
    override val provider = IdTokenSource.DEV

    override fun available() = true

    override suspend fun interactive(request: SignInRequest): IdToken {
        val subject = (request as? SignInRequest.Dev)?.subject?.trim() ?: return IdToken.Failed("NOT_DEV")
        return token(subject)
    }

    override suspend fun silent(subject: String): IdToken = token(subject)

    private fun token(subject: String): IdToken =
        if (SUBJECT.matches(subject)) IdToken.Fresh("dev:$subject", subject, subject, "$subject@dev.invalid") else IdToken.Failed("INVALID_DEV_SUBJECT")

    private companion object {
        val SUBJECT = Regex("^[A-Za-z0-9_-]{1,64}$")
    }
}
