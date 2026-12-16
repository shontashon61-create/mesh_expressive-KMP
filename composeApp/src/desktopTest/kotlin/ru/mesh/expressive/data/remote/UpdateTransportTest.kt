package ru.mesh.expressive.data.remote

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.HttpRequestPipeline
import io.ktor.http.URLProtocol
import java.io.IOException
import java.net.InetSocketAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class UpdateTransportTest {
    @Test fun failedHttpAndMalformedBodyAreNotReportedAsCurrent() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val client = HttpClient(OkHttp)
        try {
            val replies = listOf(
                404 to "not found", 503 to "unavailable", 200 to "{",
                200 to """{"tag_name":"v1.0.0"}""", 200 to """{"tag_name":"v99.0.1"}"""
            ).iterator()
            server.createContext("/repos/$UPDATE_REPOSITORY/releases/latest") { exchange ->
                exchange.use {
                    val (status, body) = replies.next()
                    val data = body.toByteArray()
                    it.sendResponseHeaders(status, data.size.toLong())
                    it.responseBody.write(data)
                }
            }
            server.start()
            client.requestPipeline.intercept(HttpRequestPipeline.Before) {
                context.url.apply {
                    protocol = URLProtocol.HTTP
                    host = "127.0.0.1"
                    port = server.address.port
                }
            }
            val manager = GitHubUpdateManager(client)
            for (status in listOf(404, 503)) {
                val failure = assertFailsWith<UpdateCheckFailure> { manager.checkForUpdates() }
                assertTrue(status.toString() in failure.message.orEmpty())
            }
            assertFailsWith<UpdateCheckFailure> { manager.checkForUpdates() }
            assertNull(manager.checkForUpdates())
            assertEquals("v99.0.1", manager.checkForUpdates()?.tagName)
        } finally {
            client.close()
            server.stop(0)
        }
    }

    @Test fun transportFailureIsReportedAndCancellationPropagates() = runBlocking {
        val client = HttpClient(OkHttp)
        try {
            var cancelled = false
            client.requestPipeline.intercept(HttpRequestPipeline.Before) {
                if (cancelled) throw CancellationException("cancelled")
                throw IOException("offline")
            }
            val manager = GitHubUpdateManager(client)
            assertFailsWith<UpdateCheckFailure> { manager.checkForUpdates() }
            cancelled = true
            assertFailsWith<CancellationException> { manager.checkForUpdates() }
            Unit
        } finally {
            client.close()
        }
    }
}
