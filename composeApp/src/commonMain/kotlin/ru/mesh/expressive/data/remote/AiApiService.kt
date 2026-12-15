package ru.mesh.expressive.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.HttpStatement
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import ru.mesh.expressive.data.ai.AiChatRequest
import ru.mesh.expressive.data.ai.AiChatResponse
import ru.mesh.expressive.data.ai.normalizeAiBaseUrl

/**
 * Минимальный OpenAI-совместимый контракт на Ktor 3.
 */
class AiApiService(private val client: HttpClient) {

    suspend fun listModels(
        baseUrl: String,
        authorization: String?,
    ): ApiResponse<JsonElement> = executeAiJsonRequest(
        url = "${normalizeAiBaseUrl(baseUrl).trimEnd('/')}/models",
        authorization = authorization,
    ) { url ->
        client.get(url) {
            if (!authorization.isNullOrBlank()) header("Authorization", authorization)
        }
    }

    suspend fun chat(
        baseUrl: String,
        authorization: String?,
        request: AiChatRequest,
    ): ApiResponse<AiChatResponse> = executeAiJsonRequest(
        url = "${normalizeAiBaseUrl(baseUrl).trimEnd('/')}/chat/completions",
        authorization = authorization,
    ) { url ->
        client.post(url) {
            if (!authorization.isNullOrBlank()) header("Authorization", authorization)
            contentType(ContentType.Application.Json)
            setBody(meshJson.encodeToString(request))
        }
    }

    /**
     * Тот же endpoint в режиме SSE. Тело не буферизуется целиком —
     * вызывающий код читает его построчно из [HttpResponse.bodyAsChannel].
     */
    suspend fun prepareChatStream(
        baseUrl: String,
        authorization: String?,
        accept: String?,
        request: AiChatRequest,
    ): HttpStatement {
        val url = "${normalizeAiBaseUrl(baseUrl).trimEnd('/')}/chat/completions"
        return client.preparePost(url) {
            if (!authorization.isNullOrBlank()) header("Authorization", authorization)
            if (!accept.isNullOrBlank()) header("Accept", accept)
            contentType(ContentType.Application.Json)
            setBody(meshJson.encodeToString(request))
        }
    }

    private suspend inline fun <reified T> executeAiJsonRequest(
        url: String,
        authorization: String?,
        crossinline block: suspend (String) -> HttpResponse,
    ): ApiResponse<T> {
        val resp = block(url)
        val status = resp.status.value
        val respHeaders = resp.headers.entries().associate { it.key to it.value }
        if (status !in 200..299) {
            return ApiResponse(
                statusCode = status,
                data = null,
                headers = respHeaders,
            )
        }
        val text = resp.bodyAsText()
        val parsed: T? = when (T::class) {
            JsonElement::class -> if (text.isBlank()) null else meshJson.parseToJsonElement(text) as T
            String::class -> text as T
            else -> if (text.isBlank()) null else meshJson.decodeFromString<T>(text)
        }
        return ApiResponse(
            statusCode = status,
            data = parsed,
            headers = respHeaders,
        )
    }
}
