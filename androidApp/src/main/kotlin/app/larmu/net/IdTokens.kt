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
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * What the server's sign-in calls take: a fresh Firebase ID token (or, on a dev server, a `dev:` one), the name it carries and
 * [subject], the identity it is for (Firebase `localId`) — a renewal compares it with the signed-in one before using it.
 */
sealed interface IdToken {
    class Fresh(val token: String, val displayName: String?, val email: String?, val subject: String? = null) : IdToken {
        override fun toString() = "Fresh(token=<redacted>)"
    }
    /** The user closed the picker. */
    data object Cancelled : IdToken
    /** Without the user it cannot be had (a renewal found no authorized account to pick silently). */
    data object NeedsUser : IdToken
    data object NoConnection : IdToken
    data class Failed(val reason: String) : IdToken
}

/**
 * Where sign-in gets its token (I1). [activity] shows the account picker when [interactive]; a session renewal asks
 * without UI (an account already authorized for the app, picked automatically) and gets [IdToken.NeedsUser] otherwise.
 */
interface IdTokenSource {
    suspend fun token(activity: Activity?, interactive: Boolean): IdToken
}

/**
 * Google through Credential Manager (`GetGoogleIdOption`, serverClientId = the web OAuth client of the Firebase project, P3),
 * then that Google ID token exchanged for a Firebase ID token — the one the server verifies — with the Identity Toolkit
 * REST call the Firebase SDK makes itself (`accounts:signInWithIdp`), so the app does not carry the Firebase SDK.
 */
class GoogleIdTokens(context: Context, private val serverClientId: String, private val apiKey: String, private val http: HttpClient) : IdTokenSource {
    private val context = context.applicationContext

    override suspend fun token(activity: Activity?, interactive: Boolean): IdToken {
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
        return firebaseToken(http, apiKey, google.idToken, google.displayName, google.id)
    }

    companion object {
        const val IDENTITY_TOOLKIT = "https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp"

        /** Google ID token → Firebase ID token (`accounts:signInWithIdp`, `returnSecureToken`); nothing of it is logged. */
        suspend fun firebaseToken(http: HttpClient, apiKey: String, googleIdToken: String, displayName: String?, email: String?): IdToken = try {
            val body = buildJsonObject {
                put("postBody", "id_token=${googleIdToken.encodeURLParameter()}&providerId=google.com")
                put("requestUri", "http://localhost")
                put("returnSecureToken", true)
                put("returnIdpCredential", false)
            }
            val response = http.post("$IDENTITY_TOOLKIT?key=${apiKey.encodeURLParameter()}") {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
            val text = response.bodyAsText()
            if (response.status.value !in 200..299) IdToken.Failed("FIREBASE_${response.status.value}")
            else {
                val json = Json.parseToJsonElement(text).jsonObject
                val token = json["idToken"]?.jsonPrimitive?.content
                if (token.isNullOrEmpty()) IdToken.Failed("FIREBASE_NO_TOKEN")
                else IdToken.Fresh(token, json["displayName"]?.jsonPrimitive?.content ?: displayName, json["email"]?.jsonPrimitive?.content ?: email,
                    json["localId"]?.jsonPrimitive?.content)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            IdToken.NoConnection
        }
    }
}
