package app.larmu.core.data.account

/**
 * A debug build's sign-in against a dev-insecure server (`AUTH_VERIFIER=dev-insecure`, never production): `dev:<subject>`,
 * which that server reads as a Google identity with `<subject>@dev.invalid`. Only in debug builds (this source set); bound
 * only when the build asks for it (`-PlarmuDevAuth=true`, [app.larmu.core.data.di.DevAuthModule]).
 */
class DevIdTokens : IdTokenSource {
    override val provider = IdTokenSource.DEV

    override fun available() = true

    override suspend fun interactive(request: SignInRequest): IdToken {
        val subject = (request as? SignInRequest.Dev)?.subject?.trim() ?: return IdToken.Failed("NOT_DEV")
        return token(subject)
    }

    override suspend fun silent(subject: String, refresh: String?): IdToken = token(subject)

    private fun token(subject: String): IdToken =
        if (SUBJECT.matches(subject)) IdToken.Fresh("dev:$subject", subject, subject, "$subject@dev.invalid") else IdToken.Failed("INVALID_DEV_SUBJECT")

    private companion object {
        val SUBJECT = Regex("^[A-Za-z0-9_-]{1,64}$")
    }
}
