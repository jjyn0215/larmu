package app.larmu.net

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException

/** The activity an interactive sign-in shows the account picker on (M10 L2: [SignInHost] is opaque to the shared account core). */
class ActivityHost(val activity: Activity) : SignInHost

/**
 * Google through Credential Manager (`GetGoogleIdOption`, serverClientId = the web OAuth client of the Firebase project, P3),
 * then that Google ID token exchanged for a Firebase ID token — the one the server verifies — with the Identity Toolkit
 * REST call the Firebase SDK makes itself (`accounts:signInWithIdp`), so the app does not carry the Firebase SDK.
 */
class GoogleIdTokens(context: Context, private val serverClientId: String, private val apiKey: String, private val http: HttpClient) : IdTokenSource {
    private val context = context.applicationContext

    override suspend fun token(host: SignInHost?, interactive: Boolean): IdToken {
        val activity = (host as? ActivityHost)?.activity
        if (serverClientId.isEmpty() || apiKey.isEmpty()) return IdToken.Failed("NOT_CONFIGURED")
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(serverClientId)
            .setFilterByAuthorizedAccounts(!interactive)
            .setAutoSelectEnabled(!interactive)
            .build()
        val google = try {
            val result = CredentialManager.create(context).getCredential(activity ?: context, GetCredentialRequest.Builder().addCredentialOption(option).build())
            val credential = result.credential as? CustomCredential ?: return IdToken.Failed("UNEXPECTED_CREDENTIAL")
            if (credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) return IdToken.Failed("UNEXPECTED_CREDENTIAL")
            GoogleIdTokenCredential.createFrom(credential.data)
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            return IdToken.Cancelled
        } catch (e: NoCredentialException) {
            return if (interactive) IdToken.Failed("NO_GOOGLE_ACCOUNT") else IdToken.NeedsUser
        } catch (e: GetCredentialException) {
            return IdToken.Failed(e.type)
        }
        return FirebaseIdTokens.firebaseToken(http, apiKey, google.idToken, google.displayName, google.id)
    }
}
