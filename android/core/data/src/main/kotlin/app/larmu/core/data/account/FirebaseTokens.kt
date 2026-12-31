package app.larmu.core.data.account

import java.io.IOException
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The Firebase Auth REST calls the Firebase SDK would make (ADR 0043 decisions 1 and 10), so the app carries no Firebase Auth
 * SDK: a Google ID token traded for a Firebase ID token and refresh token (`accounts:signInWithIdp`), and the refresh token
 * traded for a new Firebase ID token without the person or any screen (`securetoken.googleapis.com/v1/token`, which may rotate
 * it). Nothing of any token is logged.
 */
internal object FirebaseTokens {
    const val SIGN_IN = "https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp"
    const val REFRESH = "https://securetoken.googleapis.com/v1/token"

    suspend fun signIn(
        http: OkHttpClient,
        apiKey: String,
        googleIdToken: String,
        googleName: String?,
        googleEmail: String?,
        endpoint: String = SIGN_IN,
    ): IdToken {
        val body = buildJsonObject {
            put("postBody", "id_token=${URLEncoder.encode(googleIdToken, "UTF-8")}&providerId=google.com")
            put("requestUri", "http://localhost")
            put("returnSecureToken", true)
            put("returnIdpCredential", false)
        }.toString().toRequestBody(JSON)
        return post(http, endpoint, apiKey, body, definitive = false) { json ->
            val token = json.text("idToken")
            val subject = json.text("localId")
            if (token.isNullOrEmpty() || subject.isNullOrEmpty()) IdToken.Failed("FIREBASE_NO_TOKEN")
            else IdToken.Fresh(token, subject, json.text("displayName") ?: googleName, json.text("email") ?: googleEmail, json.text("refreshToken"))
        }
    }

    /** 400, 401 or 403 (the refresh token revoked or expired, the account disabled or gone): [IdToken.NeedsUser]. */
    suspend fun refresh(http: OkHttpClient, apiKey: String, refreshToken: String, endpoint: String = REFRESH): IdToken {
        val body = FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refreshToken).build()
        return post(http, endpoint, apiKey, body, definitive = true) { json ->
            val token = json.text("id_token")
            val subject = json.text("user_id")
            if (token.isNullOrEmpty() || subject.isNullOrEmpty()) IdToken.Failed("FIREBASE_NO_TOKEN")
            else IdToken.Fresh(token, subject, null, null, json.text("refresh_token") ?: refreshToken)
        }
    }

    private suspend fun post(
        http: OkHttpClient,
        endpoint: String,
        apiKey: String,
        body: RequestBody,
        definitive: Boolean,
        read: (JsonObject) -> IdToken,
    ): IdToken = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("$endpoint?key=${URLEncoder.encode(apiKey, "UTF-8")}").post(body).build()
        try {
            http.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful -> {
                        val json = runCatching { Json.parseToJsonElement(response.body.string()).jsonObject }.getOrNull()
                        json?.let(read) ?: IdToken.Failed("FIREBASE_UNREADABLE")
                    }
                    definitive && response.code in 400..403 -> IdToken.NeedsUser
                    else -> IdToken.Failed("FIREBASE_${response.code}")
                }
            }
        } catch (e: IOException) {
            IdToken.NoConnection
        }
    }

    private fun JsonObject.text(name: String) = this[name]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }

    private val JSON = "application/json".toMediaType()
}
