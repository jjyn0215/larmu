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
import java.io.IOException
import java.net.URLEncoder
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The Firebase project's Google sign-in values, read from the build's (gitignored) google-services.json: [webClientId] the web
 * OAuth client Credential Manager asks the Google ID token for, [apiKey] the Identity Toolkit key. Empty when the build has none.
 */
data class GoogleConfig(val webClientId: String, val apiKey: String) {
    val configured: Boolean get() = webClientId.isNotEmpty() && apiKey.isNotEmpty()

    override fun toString() = "GoogleConfig(configured=$configured)"
}

/**
 * Google through Credential Manager, then that Google ID token traded for the Firebase ID token the server verifies with the
 * Identity Toolkit REST call (`accounts:signInWithIdp`), so the app carries no Firebase Auth SDK (ADR 0043 decision 1).
 * Nothing of either token is logged.
 */
class GoogleIdTokens(context: Context, private val config: GoogleConfig, private val http: OkHttpClient) : IdTokenSource {
    private val app = context.applicationContext

    override val provider = IdTokenSource.GOOGLE

    override fun available(): Boolean = config.configured && playServices(app)

    override suspend fun interactive(request: SignInRequest): IdToken {
        val activity = (request as? SignInRequest.Google)?.activity ?: return IdToken.Failed("NOT_GOOGLE")
        return when (val picked = google(activity, interactive = true)) {
            is Picked.Got -> exchange(picked.credential)
            is Picked.Not -> picked.outcome
        }
    }

    override suspend fun silent(subject: String): IdToken = when (val picked = google(app, interactive = false)) {
        is Picked.Got -> exchange(picked.credential).let { if (it is IdToken.Fresh && it.subject != subject) IdToken.NeedsUser else it }
        is Picked.Not -> picked.outcome
    }

    private sealed interface Picked {
        class Got(val credential: GoogleIdTokenCredential) : Picked

        class Not(val outcome: IdToken) : Picked
    }

    private suspend fun google(context: Context, interactive: Boolean): Picked {
        if (!available()) return Picked.Not(IdToken.Unavailable)
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(config.webClientId)
            .setFilterByAuthorizedAccounts(!interactive)
            .setAutoSelectEnabled(!interactive)
            .build()
        return try {
            val credential = CredentialManager.create(app)
                .getCredential(context, GetCredentialRequest.Builder().addCredentialOption(option).build())
                .credential
            if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                Picked.Got(GoogleIdTokenCredential.createFrom(credential.data))
            } else {
                Picked.Not(IdToken.Failed("UNEXPECTED_CREDENTIAL"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            Picked.Not(if (interactive) IdToken.Cancelled else IdToken.NeedsUser)
        } catch (e: NoCredentialException) {
            Picked.Not(if (interactive) IdToken.Failed("NO_GOOGLE_ACCOUNT") else IdToken.NeedsUser)
        } catch (e: GetCredentialProviderConfigurationException) {
            Picked.Not(IdToken.Unavailable)
        } catch (e: GetCredentialUnsupportedException) {
            Picked.Not(IdToken.Unavailable)
        } catch (e: GetCredentialException) {
            Picked.Not(IdToken.Failed(e.type.substringAfterLast('.').take(64)))
        }
    }

    private suspend fun exchange(google: GoogleIdTokenCredential): IdToken = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("postBody", "id_token=${URLEncoder.encode(google.idToken, "UTF-8")}&providerId=google.com")
            put("requestUri", "http://localhost")
            put("returnSecureToken", true)
            put("returnIdpCredential", false)
        }.toString().toRequestBody(JSON)
        val request = Request.Builder().url("$IDENTITY_TOOLKIT?key=${URLEncoder.encode(config.apiKey, "UTF-8")}").post(body).build()
        try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext IdToken.Failed("FIREBASE_${response.code}")
                val json = runCatching { Json.parseToJsonElement(response.body.string()).jsonObject }.getOrNull()
                    ?: return@withContext IdToken.Failed("FIREBASE_UNREADABLE")
                val token = json.text("idToken")
                val subject = json.text("localId")
                if (token.isNullOrEmpty() || subject.isNullOrEmpty()) IdToken.Failed("FIREBASE_NO_TOKEN")
                else IdToken.Fresh(token, subject, json.text("displayName") ?: google.displayName, json.text("email") ?: google.id)
            }
        } catch (e: IOException) {
            IdToken.NoConnection
        }
    }

    private fun JsonObject.text(name: String) = this[name]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }

    companion object {
        private const val IDENTITY_TOOLKIT = "https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp"
        private val JSON = "application/json".toMediaType()
        private const val GMS = "com.google.android.gms"

        /** Google Play services installed and enabled (the manifest's <queries> lets this app see it). */
        fun playServices(context: Context): Boolean = try {
            context.packageManager.getApplicationInfo(GMS, 0).enabled
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }
}
