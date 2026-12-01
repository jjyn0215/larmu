package app.larmu.desktop.auth

import app.larmu.net.IdToken
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A new Firebase ID token from the Firebase refresh token, without a browser (plan §5 갱신): `securetoken.googleapis.com`. The
 * answer rotates the refresh token. 400 (revoked, the account disabled, a changed password…) → [IdToken.NeedsUser]: sign in again.
 */
object FirebaseRefresh {
    const val ENDPOINT = "https://securetoken.googleapis.com/v1/token"

    suspend fun refresh(http: HttpClient, apiKey: String, refreshToken: String, endpoint: String = ENDPOINT): IdToken = try {
        val response = http.submitForm("$endpoint?key=${apiKey.encodeURLParameter()}", Parameters.build {
            append("grant_type", "refresh_token"); append("refresh_token", refreshToken)
        })
        when (response.status.value) {
            in 200..299 -> {
                val json = Json.parseToJsonElement(response.bodyAsText()).jsonObject
                val token = json["id_token"]?.jsonPrimitive?.content
                if (token.isNullOrEmpty()) IdToken.Failed("FIREBASE_NO_TOKEN")
                else IdToken.Fresh(token, null, null, json["user_id"]?.jsonPrimitive?.content, json["refresh_token"]?.jsonPrimitive?.content ?: refreshToken)
            }
            400, 401, 403 -> IdToken.NeedsUser
            else -> IdToken.Failed("FIREBASE_${response.status.value}")
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        IdToken.NoConnection
    }
}
