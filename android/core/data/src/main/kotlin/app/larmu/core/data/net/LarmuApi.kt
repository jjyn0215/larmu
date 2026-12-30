package app.larmu.core.data.net

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST

/**
 * The server's account and device routes this app uses (/api/v1, server-go/internal/server/accounts.go). The session token goes
 * in each call's Authorization header, so a caller knows which token an answer was for (a 401 ends only that session).
 */
interface LarmuApi {
    @POST("account/enroll")
    suspend fun enroll(@Body body: EnrollRequest): Response<ProfileDto>

    @GET("account/profile")
    suspend fun profile(@Header("Authorization") bearer: String): Response<ProfileDto>

    @POST("devices")
    suspend fun registerDevice(@Body body: DeviceRegistration): Response<DeviceLoginResponse>

    /** DESKTOP only: a native Android session is renewed by signing in again (403 SESSION_REFRESH_UNSUPPORTED). */
    @POST("sessions/refresh")
    suspend fun refreshSession(@Header("Authorization") bearer: String, @Header("Idempotency-Key") key: String): Response<SessionGrant>

    @POST("sessions/revoke")
    suspend fun revokeSession(
        @Header("Authorization") bearer: String,
        @Header("Idempotency-Key") key: String,
        @Body body: SessionRevokeRequest,
    ): Response<Unit>

    companion object {
        fun bearer(token: String) = "Bearer $token"
    }
}
