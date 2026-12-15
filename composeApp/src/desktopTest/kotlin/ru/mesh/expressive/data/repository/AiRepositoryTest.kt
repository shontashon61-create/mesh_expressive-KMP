package ru.mesh.expressive.data.repository

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*
import kotlinx.coroutines.*
import ru.mesh.expressive.data.ai.AiEndpoint

/** Exercise the real ЦДЗ streaming entry point against a loopback-only fake provider. */
class AiRepositoryTest {
    private data class Reply(
        val status: Int,
        val body: String = "unavailable",
        val retryAfter: String? = null,
        val type: String = "application/json",
    )

    private class Probe(private val repo: AiRepository, private val endpoint: AiEndpoint) {
        val requests = CopyOnWriteArrayList<String>()
        val routes = CopyOnWriteArrayList<String>()
        val deltas = mutableListOf<String>()
        val responded = CompletableDeferred<Unit>()
        suspend fun models() = repo.listModels(endpoint)
        suspend fun complete() = repo.complete(endpoint, "example")
        suspend fun submit() = repo.completeStreaming(endpoint, "example") { deltas += it }
    }

    private fun exercise(vararg replies: Reply, check: suspend Probe.() -> Unit) = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val client = HttpClient(OkHttp)
        try {
            val probe = Probe(
                AiRepository(httpClient = client),
                AiEndpoint(baseUrl = "http://127.0.0.1:${server.address.port}/v1", model = "example"),
            )
            server.createContext("/v1/") { exchange ->
                exchange.use {
                    val reply = replies.getOrElse(probe.requests.size) { Reply(400) }
                    probe.routes += it.requestMethod + " " + it.requestURI.path
                    probe.requests += it.requestBody.bufferedReader().use { reader -> reader.readText() }
                    it.responseHeaders.add("Content-Type", reply.type)
                    reply.retryAfter?.let { value -> it.responseHeaders.add("Retry-After", value) }
                    val bytes = reply.body.toByteArray()
                    it.sendResponseHeaders(reply.status, bytes.size.toLong())
                    it.responseBody.write(bytes)
                }
                probe.responded.complete(Unit)
            }
            server.start()
            withTimeout(15_000L) { probe.check() }
        } finally {
            client.close()
            server.stop(0)
        }
    }

    @Test fun transientFailureStreamsEachDeltaOnlyOnce() = exercise(
        Reply(503),
        Reply(200, """data: {"choices":[{"delta":{"content":"OK"}}]}

data: [DONE]

""", type = "text/event-stream"),
    ) {
        assertEquals("OK", submit().getOrThrow())
        assertEquals(listOf("OK"), deltas)
        assertEquals(2, requests.size)
        assertEquals(requests.first(), requests.last())
        assertEquals(listOf("POST /v1/chat/completions", "POST /v1/chat/completions"), routes)
        assertTrue(requests.first().contains("\"stream\":true"))
    }

    @Test fun persistentFailureStopsAndHidesRawError() = exercise(
        Reply(503, retryAfter = "1"),
        Reply(503, """{"error":{"message":"private provider details"}}"""),
    ) {
        val message = assertIs<AiRequestException>(submit().exceptionOrNull()).message.orEmpty()
        assertTrue("503" in message && "временно недоступен" in message)
        assertFalse("private" in message)
        assertTrue(deltas.isEmpty())
        assertEquals(2, requests.size)
    }

    @Test fun longRetryAfterLeavesManualRetryAvailable() = exercise(
        Reply(503, retryAfter = "60"), Reply(200, """{"choices":[{"text":"OK"}]}"""),
    ) {
        assertTrue(submit().isFailure)
        assertEquals(1, requests.size)
        assertEquals("OK", submit().getOrThrow())
        assertEquals(listOf("OK"), deltas)
    }

    @Test fun unauthorizedDoesNotRetry() = exercise(Reply(401)) {
        assertTrue("401" in submit().exceptionOrNull()?.message.orEmpty())
        assertEquals(1, requests.size)
    }

    @Test fun noReplayAfterPartialStreamEvenIfErrorMentions503() = exercise(
        Reply(200, """data: {"choices":[{"delta":{"content":"partial"}}]}

data: {"error":{"message":"HTTP 503"}}

""", type = "text/event-stream"),
    ) {
        assertTrue(submit().isFailure)
        assertEquals(listOf("partial"), deltas)
        assertEquals(1, requests.size)
    }

    @Test fun cancellationDuringBackoffStopsRetry() = exercise(Reply(503, retryAfter = "5")) {
        coroutineScope {
            val job = async { submit() }
            responded.await()
            delay(100)
            assertTrue(job.isActive)
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
            assertEquals(1, requests.size)
        }
    }

    @Test fun rateLimitWithShortRetryAfterCanRecover() = exercise(
        Reply(429, retryAfter = "1"), Reply(200, """{"choices":[{"message":{"content":"OK"}}]}"""),
    ) {
        assertEquals("OK", complete().getOrThrow())
        assertEquals(2, requests.size)
    }

    @Test fun unqualifiedRateLimitAndAmbiguousErrorsDoNotReplayPost() = exercise(
        Reply(429), Reply(502), Reply(504), Reply(500), Reply(403),
    ) {
        for (code in listOf(429, 502, 504, 500, 403)) {
            val message = submit().exceptionOrNull()?.message.orEmpty()
            assertTrue(code.toString() in message && "unavailable" !in message, message)
        }
        assertEquals(5, requests.size)
    }

    @Test fun modelListingMayRetryBadGateway() = exercise(
        Reply(502), Reply(200, """{"data":[{"id":"sample"}]}"""),
    ) {
        assertEquals(listOf("sample"), models().getOrThrow())
        assertEquals(listOf("GET /v1/models", "GET /v1/models"), routes)
    }

    @Test fun missingTerminatorDoesNotReturnPartialAnswer() = exercise(
        Reply(200, """data: {"choices":[{"delta":{"content":"partial"}}]}""", type = "text/event-stream"),
    ) {
        assertTrue("не полностью" in submit().exceptionOrNull()?.message.orEmpty())
        assertEquals(listOf("partial"), deltas)
        assertEquals(1, requests.size)
    }

    @Test fun malformedEventDoesNotSilentlyDropPartOfAnswer() = exercise(
        Reply(200, """data: {"choices":[{"delta":{"content":"partial"}}]}

data: {bad

data: [DONE]
""", type = "text/event-stream"),
    ) {
        assertTrue(submit().isFailure)
        assertEquals(1, requests.size)
    }

    @Test fun stopMarkerAndMislabeledSseAreSupported() = exercise(
        Reply(200, """data: {"choices":[{"delta":{"content":"OK"},"finish_reason":"stop"}]}

data: {"choices":[{"delta":{"content":"ignored"}}]}
"""),
    ) {
        assertEquals("OK", submit().getOrThrow())
        assertEquals(listOf("OK"), deltas)
    }

    @Test fun wrongMimeTypeDoesNotBreakPrettyPrintedJson() = exercise(
        Reply(200, """{"choices": [
          {"message": {"content": "OK"}}
        ]}""", type = "text/plain"),
    ) {
        assertEquals("OK", submit().getOrThrow())
        assertEquals(listOf("OK"), deltas)
        assertEquals(1, requests.size)
    }

    @Test fun truncatedAndFilteredAnswersAreNotUsable() = exercise(
        Reply(200, """{"choices":[{"text":"short","finish_reason":"length"}]}"""),
        Reply(200, """data: {"choices":[{"delta":{},"finish_reason":"content_filter"}]}""", type = "text/event-stream"),
    ) {
        assertTrue("лимиту" in submit().exceptionOrNull()?.message.orEmpty())
        assertTrue("ограничений" in submit().exceptionOrNull()?.message.orEmpty())
        assertTrue(deltas.isEmpty())
        assertEquals(2, requests.size)
    }

    @Test fun timeoutAndIoFailureAreNeverRetriedOrExposed() = runBlocking {
        var requests = 0
        for (failure in listOf(SocketTimeoutException("private URL"), java.io.IOException("private URL"))) {
            val result = aiRequest<Unit> { requests++; throw failure }
            val message = result.exceptionOrNull()?.message.orEmpty()
            assertTrue(message.isNotEmpty() && "private" !in message)
            assertTrue(if (failure is SocketTimeoutException) "ожидания" in message else "соединения" in message)
        }
        assertEquals(2, requests)
    }

    @Test fun retryAfterRespectsSecondsAndHttpDateWithoutOverflow() {
        assertEquals(1_000L, aiRetryDelayMillis(null))
        assertEquals(1_000L, aiRetryDelayMillis("0"))
        assertEquals(5_000L, aiRetryDelayMillis(" 5 "))
        assertEquals(3_000L, aiRetryDelayMillis("Thu, 01 Jan 1970 00:00:03 GMT", 0))
        assertNull(aiRetryDelayMillis("Thu, 01 Jan 1970 00:01:00 GMT", 0))
        assertNull(aiRetryDelayMillis("999999999999999999999"))
        assertNull(aiRetryDelayMillis("invalid"))
        assertNull(aiRetryDelayMillis("-1"))
    }
}
