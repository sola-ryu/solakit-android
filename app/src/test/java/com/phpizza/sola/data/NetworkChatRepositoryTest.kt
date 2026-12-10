package com.phpizza.sola.data

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.phpizza.sola.data.network.SolakitApiService
import com.phpizza.sola.data.network.model.ApiSessionDto
import com.phpizza.sola.data.network.model.ArchiveSessionsRequestDto
import com.phpizza.sola.data.network.model.CreateSessionRequestDto
import com.phpizza.sola.data.network.model.LoginRequestDto
import com.phpizza.sola.data.network.model.SubmissionRequestDto
import com.phpizza.sola.data.network.model.UpdateSessionRequestDto
import com.phpizza.sola.data.repository.NetworkChatRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response

class NetworkChatRepositoryTest {

    private lateinit var fakeApiService: FakeSolakitApiService
    private lateinit var repository: NetworkChatRepository

    @Before
    fun setUp() {
        fakeApiService = FakeSolakitApiService()
        repository = NetworkChatRepository(
            apiServiceSupplier = { fakeApiService }
        )
    }

    @Test
    fun getSessions_fetchesFromNetwork() = runBlocking {
        fakeApiService.sessions.add(
            ApiSessionDto(id = "s_100", title = "Network Session", createdAt = "2026-03-01T12:00:00Z")
        )

        val sessions = repository.getSessions().first()
        assertEquals(1, sessions.size)
        assertEquals("s_100", sessions.first().id)
        assertEquals("Network Session", sessions.first().title)
    }

    @Test
    fun createSession_callsApiAndReturnsSession() = runBlocking {
        val created = repository.createSession("API Chat")

        assertNotNull(created)
        assertEquals("API Chat", created.title)
        assertEquals(1, fakeApiService.createdSessions.size)
        assertEquals("API Chat", fakeApiService.createdSessions.first().title)
    }

    @Test
    fun renameSession_updatesTitleViaApi() = runBlocking {
        val created = repository.createSession("Original Title")
        repository.renameSession(created.id, "Renamed API Chat")

        assertEquals("Renamed API Chat", fakeApiService.sessions.find { it.id == created.id }?.title)
    }

    @Test
    fun deleteSession_archivesSessionViaApi() = runBlocking {
        val created = repository.createSession("To Archive")
        repository.deleteSession(created.id)

        assertTrue(fakeApiService.archivedSessionIds.contains(created.id))
    }

    @Test
    fun generateAiResponse_streamsResponseFromApi() = runBlocking {
        val session = repository.createSession("Run Session")
        val emissions = repository.generateAiResponse(session.id, "Hello AI").toList()

        assertTrue(emissions.isNotEmpty())
        assertEquals("Hello from API!", emissions.last())
    }

    @Test
    fun generateAiResponse_sendsSubmissionWithIdempotencyKey() = runBlocking {
        val session = repository.createSession("Idempotent Session")
        repository.generateAiResponse(session.id, "Retry me").toList()

        val submission = fakeApiService.lastSubmission
        assertNotNull(submission)
        assertEquals(session.id, submission?.sessionId)
        assertEquals("Retry me", submission?.content)
        assertTrue(fakeApiService.lastIdempotencyKey!!.matches(Regex("^[0-9a-f]{32}$")))
    }

    @Test
    fun getMessages_parsesMessageEnvelope() = runBlocking {
        val session = repository.createSession("Message Session")
        fakeApiService.messagesResponse = JsonObject().apply {
            add("items", JsonParser.parseString("""
                [
                  {"sequence": 1, "kind": "message", "truncated": false, "record": {"id": "m1", "role": "user", "content": "Hi", "created_at": "2026-03-01T12:00:00Z"}},
                  {"sequence": 2, "kind": "message", "truncated": false, "record": {"id": "m2", "role": "assistant", "content": "Hello!", "created_at": "2026-03-01T12:00:01Z"}},
                  {"sequence": 3, "kind": "message", "truncated": false, "record": {"id": "m3", "role": "tool", "content": "{tool output}", "created_at": "2026-03-01T12:00:02Z"}}
                ]
            """))
        }

        val messages = repository.getMessages(session.id).first()
        // The tool-role record is filtered out; user and assistant records are mapped.
        assertEquals(2, messages.size)
        assertEquals("Hi", messages[0].content)
        assertEquals("Hello!", messages[1].content)
    }

    private class FakeSolakitApiService : SolakitApiService {
        val sessions = mutableListOf<ApiSessionDto>()
        val createdSessions = mutableListOf<CreateSessionRequestDto>()
        val archivedSessionIds = mutableListOf<String>()
        var lastSubmission: SubmissionRequestDto? = null
        var lastIdempotencyKey: String? = null
        var messagesResponse: JsonObject = JsonObject()

        override suspend fun login(request: LoginRequestDto): Response<JsonObject> =
            Response.success(JsonObject().apply { addProperty("token", "fake-token") })

        override suspend fun getSessionInfo(): JsonObject = JsonObject()

        override suspend fun getSessions(limit: Int, query: String?, archived: Boolean): JsonObject {
            val items = com.google.gson.JsonArray()
            sessions.forEach { session ->
                items.add(JsonParser.parseString(
                    """{"id": "${session.id}", "title": "${session.title}", "created_at": "${session.createdAt}"}"""
                ))
            }
            return JsonObject().apply { add("items", items) }
        }

        override suspend fun createSession(request: CreateSessionRequestDto): ApiSessionDto {
            createdSessions.add(request)
            val newSession = ApiSessionDto(
                id = "s_${System.currentTimeMillis()}",
                title = request.title,
                mode = request.mode,
                createdAt = "2026-03-01T12:00:00Z"
            )
            sessions.add(newSession)
            return newSession
        }

        override suspend fun getSession(sessionId: String): ApiSessionDto {
            return sessions.first { it.id == sessionId }
        }

        override suspend fun updateSession(
            sessionId: String,
            request: UpdateSessionRequestDto
        ): ApiSessionDto {
            val index = sessions.indexOfFirst { it.id == sessionId }
            val updated = sessions[index].copy(title = request.title ?: sessions[index].title)
            sessions[index] = updated
            return updated
        }

        override suspend fun archiveSessions(request: ArchiveSessionsRequestDto): JsonObject {
            archivedSessionIds.addAll(request.sessionIds)
            sessions.removeAll { it.id in request.sessionIds }
            return JsonObject().apply { addProperty("archived", request.sessionIds.size) }
        }

        override suspend fun getSessionMessages(
            sessionId: String,
            after: Int,
            limit: Int
        ): JsonObject = messagesResponse

        override suspend fun createRun(
            request: SubmissionRequestDto,
            idempotencyKey: String,
            wait: Double
        ): JsonObject {
            lastSubmission = request
            lastIdempotencyKey = idempotencyKey
            return JsonObject().apply {
                addProperty("output", "Hello from API!")
            }
        }

        override suspend fun getRun(runId: String, wait: Double): com.phpizza.sola.data.network.model.ApiRunDto =
            com.phpizza.sola.data.network.model.ApiRunDto(id = runId, state = "completed")

        override suspend fun getRunRecords(
            runId: String,
            after: Int,
            limit: Int
        ): JsonObject = JsonObject()
    }
}