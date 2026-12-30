package app.larmu.core.data.account

import android.content.Context
import android.content.pm.PackageManager
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlin.coroutines.cancellation.CancellationException
import okhttp3.OkHttpClient

/**
 * The Firebase project's Google sign-in values, read from the build's (gitignored) google-services.json: [webClientId] the web
 * OAuth client Credential Manager asks the Google ID token for, [apiKey] the Identity Toolkit key. Empty when the build has none.
 */
data class GoogleConfig(val webClientId: String, val apiKey: String) {
    val configured: Boolean get() = webClientId.isNotEmpty() && apiKey.isNotEmpty()

    override fun toString() = "GoogleConfig(configured=$configured)"
}

/**
 * Google through Credential Manager, then that Google ID token traded for the Firebase ID token the server verifies
 * ([FirebaseTokens.signIn]), so the app carries no Firebase Auth SDK (ADR 0043 decision 1).
 *
 * Credential Manager runs only when the person asked, on their activity, and always shows the account picker. A renewal
 * ([silent]) never uses it: Credential Manager cannot be told which account to pick (`GetGoogleIdOption` has no account hint),
 * auto-select stops working with two authorized accounts, and without an activity it may put a screen in front of whatever
 * is open. A renewal trades the Firebase refresh token the sign-in brought ([FirebaseTokens.refresh]): this account's, no
 * screen; without one, or when Firebase refuses it, [IdToken.NeedsUser] (ADR 0043 decision 10).
 */
class GoogleIdTokens(
    context: Context,
    private val config: GoogleConfig,
    private val http: OkHttpClient,
    private val refreshEndpoint: String = FirebaseTokens.REFRESH,
) : IdTokenSource {
    private val app = context.applicationContext

    override val provider = IdTokenSource.GOOGLE

    override fun available(): Boolean = config.configured && playServices(app)

    override suspend fun interactive(request: SignInRequest): IdToken {
        val activity = (request as? SignInRequest.Google)?.activity ?: return IdToken.Failed("NOT_GOOGLE")
        if (!available()) return IdToken.Unavailable
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(config.webClientId)
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(false)
            .build()
        val google = try {
            val credential = CredentialManager.create(app)
                .getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build())
                .credential
            if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                return IdToken.Failed("UNEXPECTED_CREDENTIAL")
            }
            GoogleIdTokenCredential.createFrom(credential.data)
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            return IdToken.Cancelled
        } catch (e: NoCredentialException) {
            return IdToken.Failed("NO_GOOGLE_ACCOUNT")
        } catch (e: GetCredentialProviderConfigurationException) {
            return IdToken.Unavailable
        } catch (e: GetCredentialUnsupportedException) {
            return IdToken.Unavailable
        } catch (e: GetCredentialException) {
            return IdToken.Failed(e.type.substringAfterLast('.').take(64))
        }
        return FirebaseTokens.signIn(http, config.apiKey, google.idToken, google.displayName, google.email)
    }

    override suspend fun silent(subject: String, refresh: String?): IdToken {
        if (refresh.isNullOrEmpty() || config.apiKey.isEmpty()) return IdToken.NeedsUser
        val renewed = FirebaseTokens.refresh(http, config.apiKey, refresh, refreshEndpoint)
        return if (renewed is IdToken.Fresh && renewed.subject != subject) IdToken.NeedsUser else renewed
    }

    companion object {
        private const val GMS = "com.google.android.gms"

        /** Google Play services installed and enabled (the manifest's <queries> lets this app see it). */
        fun playServices(context: Context): Boolean = try {
            context.packageManager.getApplicationInfo(GMS, 0).enabled
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }
}
