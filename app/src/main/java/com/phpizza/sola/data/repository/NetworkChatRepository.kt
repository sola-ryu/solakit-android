package com.phpizza.sola.data.repository

import com.google.gson.JsonObject
import com.phpizza.sola.data.model.ChatMessage
import com.phpizza.sola.data.model.ChatSession
import com.phpizza.sola.data.model.MessageSender
import com.phpizza.sola.data.network.ApiClient
import com.phpizza.sola.data.network.SolakitApiService
import com.phpizza.sola.data.network.SolakitEventsClient
import com.phpizza.sola.data.network.model.ApiSessionDto
import com.phpizza.sola.data.network.model.ArchiveSessionsRequestDto
import com.phpizza.sola.data.network.model.CreateSessionRequestDto
import com.phpizza.sola.data.network.model.SubmissionRequestDto
import com.phpizza.sola.data.network.model.UpdateSessionRequestDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import java.util.UUID

class NetworkChatRepository(
    private val apiServiceSupplier: () -> SolakitApiService = { ApiClient.getService() },
    private val fallbackLocalRepo: ChatRepository = InMemoryChatRepository(),
) : ChatRepository {

    private val sessionsState = MutableStateFlow<List<ChatSession>>(emptyList())
    private val messagesState = MutableStateFlow<Map<String, List<ChatMessage>>>(emptyMap())

    override fun getSessions(): Flow<List<ChatSession>> {
        return flow {
            val apiSessions = try {
                extractItems(apiServiceSupplier().getSessions()).mapNotNull { element ->
                    runCatching { SESSION_GSON.fromJson(element, ApiSessionDto::class.java) }.getOrNull()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e else null
            }

            if (apiSessions != null) {
                val mapped = apiSessions.map { dto ->
                    ChatSession(
                        id = dto.id,
                        title = dto.title?.takeIf { it.isNotBlank() } ?: "Chat Session",
                        createdAt = parseTimestamp(dto.createdAt),
                        lastUpdatedAt = parseTimestamp(dto.lastMessageAt ?: dto.createdAt),
                        source = dto.mode,
                        isPinned = dto.pinned
                    )
                }
                sessionsState.value = mapped
                emitAll(sessionsState)
            } else {
                fallbackLocalRepo.getSessions().collect { emit(it) }
            }
        }
    }

    override fun getMessages(sessionId: String): Flow<List<ChatMessage>> {
        return flow {
            val api = apiServiceSupplier()
            val messagesResponse = api.getSessionMessages(sessionId)
            val history = extractItems(messagesResponse).mapNotNull { element ->
                val envelope = element.asJsonObject
                // Message envelopes nest the payload: {"sequence", "kind", "record": {...}}
                val message = envelope.get("record")?.takeIf { it.isJsonObject }?.asJsonObject
                    ?: envelope
                val sender = when (message.get("role")?.asString) {
                    "user" -> MessageSender.USER
                    "assistant" -> MessageSender.ASSISTANT
                    else -> return@mapNotNull null
                }
                val content = message.get("content")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                ChatMessage(
                    id = message.get("id")?.takeIf { it.isJsonPrimitive }?.asString
                        ?: UUID.randomUUID().toString(),
                    sessionId = sessionId,
                    sender = sender,
                    content = content,
                    timestamp = parseTimestamp(message.get("created_at")?.takeUnless { it.isJsonNull }?.asString)
                )
            }
            messagesState.value += (sessionId to history)
            emitAll(messagesState.asStateFlow().map { it[sessionId].orEmpty() })
        }
    }

    override suspend fun createSession(title: String): ChatSession {
        return try {
            val dto = apiServiceSupplier().createSession(
                CreateSessionRequestDto(title = title)
            )
            val session = ChatSession(
                id = dto.id,
                title = dto.title?.takeIf { it.isNotBlank() } ?: title,
                createdAt = parseTimestamp(dto.createdAt),
                lastUpdatedAt = parseTimestamp(dto.createdAt),
                source = dto.mode
            )
            sessionsState.value = listOf(session) + sessionsState.value.filterNot { it.id == session.id }
            messagesState.value = messagesState.value + (session.id to emptyList())
            session
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            fallbackLocalRepo.createSession(title)
        }
    }

    override suspend fun renameSession(sessionId: String, newTitle: String) {
        try {
            apiServiceSupplier().updateSession(sessionId, UpdateSessionRequestDto(title = newTitle))
            sessionsState.value = sessionsState.value.map {
                if (it.id == sessionId) it.copy(title = newTitle, lastUpdatedAt = System.currentTimeMillis()) else it
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            fallbackLocalRepo.renameSession(sessionId, newTitle)
        }
    }

    override suspend fun setSessionPinned(sessionId: String, pinned: Boolean) {
        try {
            apiServiceSupplier().updateSession(
                sessionId,
                UpdateSessionRequestDto(pinned = pinned)
            )
            sessionsState.value = sessionsState.value.map {
                if (it.id == sessionId) it.copy(isPinned = pinned) else it
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            fallbackLocalRepo.setSessionPinned(sessionId, pinned)
        }
    }

    override suspend fun deleteSession(sessionId: String) {
        try {
            apiServiceSupplier().archiveSessions(ArchiveSessionsRequestDto(sessionIds = listOf(sessionId)))
            sessionsState.value = sessionsState.value.filterNot { it.id == sessionId }
            messagesState.value = messagesState.value - sessionId
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            fallbackLocalRepo.deleteSession(sessionId)
        }
    }

    override suspend fun clearSessionMessages(sessionId: String) {
        messagesState.value = messagesState.value + (sessionId to emptyList())
    }

    override suspend fun addUserMessage(sessionId: String, content: String): ChatMessage {
        val userMsg = ChatMessage(
            sessionId = sessionId,
            sender = MessageSender.USER,
            content = content
        )
        val currentList = messagesState.value[sessionId] ?: emptyList()
        messagesState.value = messagesState.value + (sessionId to (currentList + userMsg))
        return userMsg
    }

    override fun generateAiResponse(sessionId: String, prompt: String): Flow<String> = flow {
        val assistantMsgId = UUID.randomUUID().toString()

        val submitResult = runCatching {
            apiServiceSupplier().createRun(
                request = SubmissionRequestDto(sessionId = sessionId, content = prompt),
                idempotencyKey = UUID.randomUUID().toString().replace("-", "")
            )
        }

        when {
            submitResult.isSuccess -> {
                // Terminal receipt ("wait" submit) with the assistant text attached.
                val outputContent = extractTextFromResponse(submitResult.getOrThrow())
                if (outputContent != null) {
                    recordStreamedText(sessionId, assistantMsgId, outputContent)
                    emit(outputContent)
                } else {
                    // Admitted but still pending (202) — follow the SSE events.
                    streamViaSse(sessionId, assistantMsgId).collect { emit(it) }
                }
            }

            submitResult.isFailure && submitResult.exceptionOrNull() is CancellationException -> {
                throw submitResult.exceptionOrNull()!!
            }

            // Network-level failure: fall back to the local demo repository.
            else -> {
                fallbackLocalRepo.generateAiResponse(sessionId, prompt).collect { emit(it) }
            }
        }

        finalizeAssistantMessage(sessionId, assistantMsgId)
    }

    /** Records the full text of a streamed submission as a streaming assistant message. */
    private fun recordStreamedText(
        sessionId: String,
        assistantMsgId: String,
        text: String
    ) {
        upsertAssistantMessage(sessionId, assistantMsgId, text, isStreaming = true)
    }

    /**
     * Subscribes to the session SSE stream and emits assistant text deltas as they
     * arrive. Deltas are appended; whole-message payloads replace the buffer.
     */
    private fun streamViaSse(sessionId: String, assistantMsgId: String): Flow<String> = callbackFlow {
        // Bridge the OkHttp SSE callbacks into the flow: each assistant-text delta
        // is sent through the channel; a terminal run state or stream close ends it.
        val client = SolakitEventsClient(
            sessionId = sessionId,
            onEvent = { _, payload ->
                when (val delta = SolakitEventsClient.extractDeltaText(payload)) {
                    null -> Unit // snapshot/heartbeat/tool event — not assistant text
                    else -> {
                        val current = messagesState.value[sessionId]
                            ?.firstOrNull { it.id == assistantMsgId }
                            ?.content ?: ""
                        val merged = mergeDelta(current, delta)
                        upsertAssistantMessage(sessionId, assistantMsgId, merged, isStreaming = true)
                        trySend(merged)
                    }
                }
                val runState = SolakitEventsClient.extractRunState(payload)
                if (runState != null && runState != "queued" && runState != "running") {
                    close()
                }
            },
            onFinished = { close() }
        )
        client.connect()
        awaitClose { client.cancel() }
    }

    /**
     * Deltas can be either incremental chunks (append) or cumulative snapshots
     * (replace) depending on the server contract; snapshots always start with the
     * buffer contents, so treat "starts with current" as a snapshot.
     */
    private fun mergeDelta(current: String, delta: String): String = when {
        current.isEmpty() -> delta
        delta.startsWith(current) -> delta
        current.startsWith(delta) -> current
        else -> current + delta
    }

    private fun upsertAssistantMessage(
        sessionId: String,
        assistantMsgId: String,
        content: String,
        isStreaming: Boolean
    ) {
        val message = ChatMessage(
            id = assistantMsgId,
            sessionId = sessionId,
            sender = MessageSender.ASSISTANT,
            content = content,
            isStreaming = isStreaming
        )
        val updatedList = (messagesState.value[sessionId] ?: emptyList()).filterNot { it.id == assistantMsgId }
        messagesState.value = messagesState.value + (sessionId to (updatedList + message))
    }

    private fun finalizeAssistantMessage(sessionId: String, assistantMsgId: String) {
        val current = (messagesState.value[sessionId] ?: emptyList()).firstOrNull { it.id == assistantMsgId }
        if (current != null && current.isStreaming) {
            upsertAssistantMessage(sessionId, assistantMsgId, current.content, isStreaming = false)
        }
        sessionsState.value = sessionsState.value.map {
            if (it.id == sessionId) it.copy(lastUpdatedAt = System.currentTimeMillis()) else it
        }
    }

    private fun extractItems(container: JsonObject?): List<JsonObject> {
        if (container == null) return emptyList()
        val root = when {
            container.has("items") && container.get("items").isJsonArray -> container.get("items").asJsonArray
            container.has("messages") && container.get("messages").isJsonArray -> container.get("messages").asJsonArray
            container.has("records") && container.get("records").isJsonArray -> container.get("records").asJsonArray
            else -> container.entrySet().firstOrNull { it.value.isJsonArray }?.value?.asJsonArray
                ?: return emptyList()
        }
        return root.mapNotNull { element -> element.takeIf { it.isJsonObject }?.asJsonObject }
    }

    private fun parseTimestamp(dateStr: String?): Long {
        if (dateStr == null) return System.currentTimeMillis()
        return try {
            java.time.Instant.parse(dateStr).toEpochMilli()
        } catch (_: Exception) {
            System.currentTimeMillis()
        }
    }

    /**
     * The submit receipt nests the run under "run" ({run, state}); assistant text
     * may ride along on terminal receipts. Returns null when the receipt carries
     * no text — the caller then follows the SSE stream instead.
     */
    private fun extractTextFromResponse(receipt: JsonObject?): String? {
        val runObj = receipt?.get("run")?.takeIf { it.isJsonObject }?.asJsonObject ?: receipt ?: return null
        return when {
            runObj.has("output") && runObj.get("output").isJsonPrimitive -> runObj.get("output").asString
            runObj.has("result") && runObj.get("result").isJsonPrimitive -> runObj.get("result").asString
            runObj.has("content") && runObj.get("content").isJsonPrimitive -> runObj.get("content").asString
            else -> null
        }
    }

    private companion object {
        val SESSION_GSON = com.google.gson.Gson()
    }
}