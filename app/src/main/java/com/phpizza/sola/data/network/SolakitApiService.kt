package com.phpizza.sola.data.network

import com.google.gson.JsonObject
import com.phpizza.sola.data.network.model.ApiRunDto
import com.phpizza.sola.data.network.model.ApiSessionDto
import com.phpizza.sola.data.network.model.ArchiveSessionsRequestDto
import com.phpizza.sola.data.network.model.CreateSessionRequestDto
import com.phpizza.sola.data.network.model.LoginRequestDto
import com.phpizza.sola.data.network.model.SubmissionRequestDto
import com.phpizza.sola.data.network.model.UpdateSessionRequestDto
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface SolakitApiService {

    @POST("api/v1/auth/login")
    suspend fun login(
        @Body request: LoginRequestDto
    ): Response<JsonObject>

    @GET("api/v1/auth/session")
    suspend fun getSessionInfo(): JsonObject

    @GET("api/v1/sessions")
    suspend fun getSessions(
        @Query("limit") limit: Int = 50,
        @Query("q") query: String? = null,
        @Query("archived") archived: Boolean = false
    ): JsonObject

    @POST("api/v1/sessions")
    suspend fun createSession(
        @Body request: CreateSessionRequestDto
    ): ApiSessionDto

    @GET("api/v1/sessions/{session_id}")
    suspend fun getSession(
        @Path("session_id") sessionId: String
    ): ApiSessionDto

    @PATCH("api/v1/sessions/{session_id}")
    suspend fun updateSession(
        @Path("session_id") sessionId: String,
        @Body request: UpdateSessionRequestDto
    ): ApiSessionDto

    @POST("api/v1/sessions/archive")
    suspend fun archiveSessions(
        @Body request: ArchiveSessionsRequestDto
    ): JsonObject

    @GET("api/v1/sessions/{session_id}/messages")
    suspend fun getSessionMessages(
        @Path("session_id") sessionId: String,
        @Query("after") after: Int = 0,
        @Query("limit") limit: Int = 100
    ): JsonObject

    @POST("api/v1/runs")
    suspend fun createRun(
        @Body request: SubmissionRequestDto,
        @Header("Idempotency-Key") idempotencyKey: String,
        @Query("wait") wait: Double = 30.0
    ): JsonObject

    @GET("api/v1/runs/{run_id}")
    suspend fun getRun(
        @Path("run_id") runId: String,
        @Query("wait") wait: Double = 30.0
    ): ApiRunDto

    @GET("api/v1/runs/{run_id}/records")
    suspend fun getRunRecords(
        @Path("run_id") runId: String,
        @Query("after") after: Int = 0,
        @Query("limit") limit: Int = 100
    ): JsonObject
}