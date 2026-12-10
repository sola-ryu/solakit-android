package com.phpizza.sola.data.repository

import com.google.gson.JsonObject
import com.phpizza.sola.data.model.ChatMessage
import com.phpizza.sola.data.model.ChatSession
import com.phpizza.sola.data.model.MessageSender
import com.phpizza.sola.data.network.ApiClient
import com.phpizza.sola.data.network.SolakitApiService
import com.phpizza.sola.data.network.model.ApiSessionDto
import com.phpizza.sola.data.network.model.ArchiveSessionsRequestDto
import com.phpizza.sola.data.network.model.CreateSessionRequestDto
import com.phpizza.sola.data.network.model.SubmissionRequestDto
import com.phpizza.sola.data.network.model.UpdateSessionRequestDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds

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

        val responseObj: JsonObject? = try {
            apiServiceSupplier().createRun(
                request = SubmissionRequestDto(sessionId = sessionId, content = prompt),
                idempotencyKey = UUID.randomUUID().toString().replace("-", "")
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }

        if (responseObj != null) {
            val outputContent = extractTextFromResponse(responseObj)
            val words = outputContent.split(" ")
            val currentText = StringBuilder()

            for (i in words.indices) {
                if (i > 0) currentText.append(" ")
                currentText.append(words[i])

                val assistantMsg = ChatMessage(
                    id = assistantMsgId,
                    sessionId = sessionId,
                    sender = MessageSender.ASSISTANT,
                    content = currentText.toString(),
                    isStreaming = i < (words.size - 1)
                )
                val updatedList = (messagesState.value[sessionId] ?: emptyList()).filterNot { it.id == assistantMsgId }
                messagesState.value = messagesState.value + (sessionId to (updatedList + assistantMsg))

                emit(currentText.toString())
                delay(30.milliseconds)
            }
        } else {
            fallbackLocalRepo.generateAiResponse(sessionId, prompt).collect { text ->
                emit(text)
            }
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

    private fun extractTextFromResponse(jsonObj: JsonObject): String {
        return when {
            jsonObj.has("output") -> jsonObj.get("output").asString
            jsonObj.has("result") -> jsonObj.get("result").asString
            jsonObj.has("message") -> jsonObj.get("message").asString
            jsonObj.has("content") -> jsonObj.get("content").asString
            else -> jsonObj.toString()
        }
    }

    private companion object {
        val SESSION_GSON = com.google.gson.Gson()
    }
}