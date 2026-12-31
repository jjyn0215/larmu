package app.larmu.core.data.net

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Query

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

    /** One consistent read of what this session may hold, and the cursor after it (R3-2). */
    @GET("sync/snapshot")
    suspend fun snapshot(@Header("Authorization") bearer: String): Response<SyncSnapshotDto>

    /** The events after [cursor] (410 FULL_SYNC_REQUIRED once the log has moved past it). */
    @GET("sync")
    suspend fun syncPage(
        @Header("Authorization") bearer: String,
        @Query("cursor") cursor: String,
        @Query("limit") limit: Int? = null,
    ): Response<SyncPageDto>

    @POST("sync/acks")
    suspend fun acks(@Header("Authorization") bearer: String, @Body body: AckBatchDto): Response<AckBatchResultDto>

    companion object {
        fun bearer(token: String) = "Bearer $token"
    }
}
