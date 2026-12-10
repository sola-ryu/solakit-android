package com.phpizza.sola.data.network.model

import com.google.gson.annotations.SerializedName

data class LoginRequestDto(
    @SerializedName("password") val password: String,
    @SerializedName("transport") val transport: String = "bearer"
)

data class CreateSessionRequestDto(
    @SerializedName("title") val title: String = "",
    @SerializedName("mode") val mode: String = "shared"
)

data class UpdateSessionRequestDto(
    @SerializedName("title") val title: String? = null,
    @SerializedName("archived") val archived: Boolean? = null,
    @SerializedName("pinned") val pinned: Boolean? = null,
    @SerializedName("mode") val mode: String? = null
)

data class ArchiveSessionsRequestDto(
    @SerializedName("session_ids") val sessionIds: List<String>
)

data class SubmissionRequestDto(
    @SerializedName("session_id") val sessionId: String,
    @SerializedName("content") val content: String,
    @SerializedName("profile") val profile: String? = null
)

data class ApiSessionDto(
    @SerializedName("id") val id: String,
    @SerializedName("created_at") val createdAt: String? = null,
    @SerializedName("mode") val mode: String? = null,
    @SerializedName("title") val title: String? = null,
    @SerializedName("archived") val archived: Boolean = false,
    @SerializedName("pinned") val pinned: Boolean = false,
    @SerializedName("last_message_at") val lastMessageAt: String? = null
)

data class ApiRunDto(
    @SerializedName("id") val id: String,
    @SerializedName("session_id") val sessionId: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    @SerializedName("state") val state: String? = null,
    @SerializedName("profile") val profile: String? = null
)