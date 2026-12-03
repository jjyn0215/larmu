package app.larmu.net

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
 * [refreshToken]: Firebase's, when the platform keeps one to renew without a browser (desktop, M10 L8); never logged.
 */
sealed interface IdToken {
    class Fresh(val token: String, val displayName: String?, val email: String?, val subject: String? = null, val refreshToken: String? = null) : IdToken {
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
 * Where an interactive sign-in shows itself (M10 L2): opaque to the shared code — the Android activity for the account picker,
 * nothing on the desktop (the system browser). Each platform's [IdTokenSource] knows its own.
 */
interface SignInHost

/**
 * Where sign-in gets its token (I1). [host] shows the account picker when [interactive]; a session renewal asks
 * without UI (an account already authorized for the app, picked automatically) and gets [IdToken.NeedsUser] otherwise.
 */
interface IdTokenSource {
    suspend fun token(host: SignInHost?, interactive: Boolean): IdToken
}

/** The Identity Toolkit REST calls the Firebase SDK makes itself, so neither app carries the Firebase Auth SDK (M10 L2: shared). */
object FirebaseIdTokens {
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
                json["localId"]?.jsonPrimitive?.content, json["refreshToken"]?.jsonPrimitive?.content)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        IdToken.NoConnection
    }
}
