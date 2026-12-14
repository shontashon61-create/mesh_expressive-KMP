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

    private fun checkedBase(raw: String): String {
        val normalized = normalizeAiBaseUrl(raw).trimEnd('/')
        require(normalized.isNotEmpty()) { "Проверьте HTTPS-адрес сервиса ИИ" }
        return normalized
    }

    suspend fun listModels(
        baseUrl: String,
        authorization: String?,
    ): ApiResponse<JsonElement> = executeAiJsonRequest(
        url = "${checkedBase(baseUrl)}/models",
        authorization = authorization,
    ) { url ->
        client.get(url) {
            bindAiOrigin(baseUrl.trim())
            if (!authorization.isNullOrBlank()) header("Authorization", authorization)
        }
    }

    suspend fun chat(
        baseUrl: String,
        authorization: String?,
        request: AiChatRequest,
    ): ApiResponse<AiChatResponse> = executeAiJsonRequest(
        url = "${checkedBase(baseUrl)}/chat/completions",
        authorization = authorization,
    ) { url ->
        client.post(url) {
            bindAiOrigin(baseUrl.trim())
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
        val url = "${checkedBase(baseUrl)}/chat/completions"
        return client.preparePost(url) {
            bindAiOrigin(baseUrl.trim())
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
            val errBody = runCatching { resp.bodyAsText() }.getOrDefault("")
            return ApiResponse(
                statusCode = status,
                data = null,
                errorText = errBody,
                headers = respHeaders,
            )
        }
        val text = runCatching { resp.bodyAsText() }.getOrDefault("")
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
