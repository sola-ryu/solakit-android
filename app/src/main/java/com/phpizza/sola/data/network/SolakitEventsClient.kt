package com.phpizza.sola.data.network

import okhttp3.Request
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Subscribes to the session Server-Sent Events stream
 * (`GET /api/v1/sessions/{id}/events`) and forwards parsed event payloads.
 *
 * The API spec documents the stream as "snapshot, replay, previews" — exact event
 * names aren't published in openapi.json, so event handling is heuristic:
 * payload JSON is inspected for text/delta-looking fields, while `id` fields feed
 * the `Last-Event-ID` resume cursor.
 */
class SolakitEventsClient(
    private val sessionId: String,
    private val onEvent: (id: String?, payload: String) -> Unit,
    private val onFinished: () -> Unit
) {

    private val latch = CountDownLatch(1)
    private var eventSource: EventSource? = null

    fun connect() {
        val request = Request.Builder()
            .url("${ApiClient.getBaseUrl().trimEnd('/')}/api/v1/sessions/$sessionId/events")
            .header("Accept", "text/event-stream")
            .build()

        eventSource = EventSources.createFactory(ApiClient.eventStreamHttpClient)
            .newEventSource(request, object : EventSourceListener() {
                override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                    if (data.isNotBlank() && data != "[DONE]") {
                        onEvent(id, data)
                    }
                }

                override fun onClosed(eventSource: EventSource) {
                    onFinished()
                    latch.countDown()
                }

                override fun onFailure(eventSource: EventSource, t: Throwable?, response: okhttp3.Response?) {
                    onFinished()
                    latch.countDown()
                }
            })
    }

    /** Blocks the calling coroutine's thread until the stream closes; safe from a worker dispatcher. */
    fun awaitComplete(timeoutSeconds: Long = 300): Boolean =
        latch.await(timeoutSeconds, TimeUnit.SECONDS)

    fun cancel() {
        eventSource?.cancel()
        latch.countDown()
    }

    companion object {
        /**
         * Best-effort extraction of assistant text from an SSE data payload.
         * Tries, in order:
         *  - a top-level text field (delta / content / text / output)
         *  - a nested record/message envelope (run records nest under "record")
         * Returns null when the payload carries no assistant text
         * (snapshots, heartbeats, tool events, ...).
         */
        fun extractDeltaText(payload: String): String? {
            val json = runCatching { JSONObject(payload) }.getOrNull() ?: return null
            return extractFrom(json)
        }

        private fun extractFrom(obj: JSONObject): String? {
            for (field in listOf("delta", "content", "text", "output", "content_delta")) {
                val value = obj.opt(field)
                if (value is String && value.isNotEmpty()) return value
            }
            // Envelopes: {"sequence":.., "kind":.., "record":{...}}
            val record = obj.opt("record")
            if (record is JSONObject) {
                val role = record.optString("role")
                if (role.isBlank() || role == "assistant") {
                    extractFrom(record)?.let { return it }
                }
            }
            return null
        }

        /** Detects terminal run-state transitions like {"state":"completed"} / {"run":{...}}. */
        fun extractRunState(payload: String): String? {
            val json = runCatching { JSONObject(payload) }.getOrNull() ?: return null
            json.optString("state").takeIf { it.isNotBlank() }?.let { return it }
            val run = json.opt("run")
            if (run is JSONObject) {
                run.optString("state").takeIf { it.isNotBlank() }?.let { return it }
            }
            return null
        }
    }
}