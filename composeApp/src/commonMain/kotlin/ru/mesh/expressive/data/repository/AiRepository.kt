package ru.mesh.expressive.data.repository

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readUTF8Line
import kotlinx.serialization.json.Json
import ru.mesh.expressive.data.ai.AI_INCOMPLETE
import ru.mesh.expressive.data.ai.AI_PROVIDER_ERROR
import ru.mesh.expressive.data.ai.AiChatMessage
import ru.mesh.expressive.data.ai.AiChatRequest
import ru.mesh.expressive.data.ai.AiChatResponse
import ru.mesh.expressive.data.ai.AiEndpoint
import ru.mesh.expressive.data.ai.AiSseChunkDecoder
import ru.mesh.expressive.data.ai.aiFinishError
import ru.mesh.expressive.data.ai.contentText
import ru.mesh.expressive.data.ai.extractAiModelIds
import ru.mesh.expressive.data.remote.AiApiService
import ru.mesh.expressive.data.remote.createPlatformHttpClient
import ru.mesh.expressive.data.remote.meshJson

class AiRequestException(message: String) : Exception(message)

/**
 * Клиент сторонних OpenAI-совместимых API на Ktor 3.
 *
 * Ключ не логируется и не попадает в тексты ошибок.
 */
class AiRepository(
    private val json: Json = meshJson,
    private val httpClient: HttpClient = defaultHttpClient(),
) {
    private val apiService = AiApiService(httpClient)
    private val streamingClient: HttpClient by lazy {
        httpClient.config {
            install(HttpTimeout) {
                connectTimeoutMillis = 30_000L
                socketTimeoutMillis = STREAM_READ_TIMEOUT_MILLIS
                requestTimeoutMillis = STREAM_READ_TIMEOUT_MILLIS
            }
        }
    }
    private val streamingApiService by lazy { AiApiService(streamingClient) }

    suspend fun listModels(endpoint: AiEndpoint): Result<List<String>> = aiRequest(readOnly = true) {
        val response = apiService.listModels(
            baseUrl = endpoint.baseUrl,
            authorization = authorization(endpoint),
        )
        checkAiStatus(response.code(), response.header(HttpHeaders.RetryAfter))
        extractAiModelIds(response.body())
    }

    private fun chatRequest(endpoint: AiEndpoint, userPrompt: String, systemPrompt: String, stream: Boolean) =
        AiChatRequest(
            model = endpoint.model.trim(),
            messages = listOf(
                AiChatMessage(role = "system", content = systemPrompt),
                AiChatMessage(role = "user", content = userPrompt),
            ),
            stream = stream,
        )

    suspend fun complete(
        endpoint: AiEndpoint,
        userPrompt: String,
        systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    ): Result<String> = aiRequest {
        val response = apiService.chat(
            baseUrl = endpoint.baseUrl,
            authorization = authorization(endpoint),
            request = chatRequest(endpoint, userPrompt, systemPrompt, stream = false),
        )
        checkAiStatus(response.code(), response.header(HttpHeaders.RetryAfter))
        response.body()?.answerText().requireAnswer()
    }

    /**
     * Потоковый вариант [complete]. Только итоговый результат, а не отдельные
     * дельты [onDelta], можно передавать на сохранение в ЦДЗ.
     */
    suspend fun completeStreaming(
        endpoint: AiEndpoint,
        userPrompt: String,
        systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
        onDelta: (String) -> Unit,
    ): Result<String> = aiRequest {
        val statement = streamingApiService.prepareChatStream(
            baseUrl = endpoint.baseUrl,
            authorization = authorization(endpoint),
            accept = "text/event-stream",
            request = chatRequest(endpoint, userPrompt, systemPrompt, stream = true),
        )
        statement.execute { response ->
            checkAiStatus(response.status.value, response.headers[HttpHeaders.RetryAfter])
            val type = response.headers[HttpHeaders.ContentType].orEmpty()
            if (type.contains("application/json", ignoreCase = true)) {
                val raw = response.bodyAsText()
                val whole = parseWholeResponse(raw)
                if (whole != null) {
                    onDelta(whole)
                    whole
                } else {
                    // Некоторые серверы присылают SSE с заголовком application/json.
                    readEventStream(ByteReadChannel(raw.encodeToByteArray()), onDelta)
                }
            } else {
                readEventStream(response.bodyAsChannel(), onDelta)
            }
        }.requireAnswer()
    }

    private fun String?.requireAnswer(): String =
        this?.trim()?.takeIf { it.isNotEmpty() } ?: throw AiRequestException("Модель вернула пустой ответ.")

    private fun AiChatResponse.answerText(): String? {
        if (error != null) throw AiRequestException(AI_PROVIDER_ERROR)
        val choice = choices.firstOrNull() ?: return null
        aiFinishError(choice.finishReason)?.let { throw AiRequestException(it) }
        return choice.message?.content?.contentText() ?: choice.text
    }

    private fun parseWholeResponse(raw: String): String? =
        runCatching { json.decodeFromString<AiChatResponse>(raw) }.getOrNull()?.answerText()

    private suspend fun readEventStream(
        channel: ByteReadChannel,
        onDelta: (String) -> Unit,
    ): String {
        val decoder = AiSseChunkDecoder(json)
        val full = StringBuilder()
        val rawBody = StringBuilder()
        var sawData = false
        var sawRawChunk = false
        var multilineJson = false
        while (true) {
            val line = channel.readUTF8Line()?.trimStart('\uFEFF') ?: break
            if (!sawData) rawBody.appendLine(line)
            if (multilineJson) continue
            val payload = when {
                line.startsWith("data:", ignoreCase = true) -> {
                    sawData = true
                    line.substringAfter(':').trim()
                }
                line.trimStart().startsWith("{") -> line.trim()
                else -> continue
            }
            val delta = decoder.decode(payload)
            // Без SSE-префикса первая неполная строка может быть началом обычного
            // многострочного JSON. Проверяем его целиком, не генерируя дельты.
            if (!sawData && !sawRawChunk && delta.error == AI_INCOMPLETE) {
                multilineJson = true
                continue
            }
            delta.error?.let { throw AiRequestException(it) }
            if (!sawData) sawRawChunk = true
            delta.text?.takeIf { it.isNotEmpty() }?.let {
                full.append(it)
                onDelta(it)
            }
            if (delta.done) return full.toString()
        }
        // Без [DONE] или finish_reason допускается лишь целый непотоковый ответ.
        if (!sawData) {
            val whole = parseWholeResponse(rawBody.toString())
            if (!whole.isNullOrBlank()) {
                if (full.isEmpty()) onDelta(whole)
                return whole
            }
        }
        if (full.isNotEmpty() || sawData || multilineJson) throw AiRequestException(AI_INCOMPLETE)
        return ""
    }

    private fun authorization(endpoint: AiEndpoint): String? =
        endpoint.apiKey.trim().takeIf { it.isNotBlank() }?.let { "Bearer $it" }

    companion object {
        private const val DEFAULT_SYSTEM_PROMPT =
            "Ты решаешь задания ЦДЗ. Внимательно прочитай условие и варианты. " +
                "Верни только валидный JSON в формате из сообщения пользователя, без пояснений."
        private const val STREAM_READ_TIMEOUT_MILLIS = 300_000L

        private fun defaultHttpClient(): HttpClient = createPlatformHttpClient(true).config {
            install(ContentNegotiation) {
                json(meshJson)
            }
            install(HttpTimeout) {
                connectTimeoutMillis = 30_000L
                requestTimeoutMillis = 240_000L
                socketTimeoutMillis = 180_000L
            }
        }
    }
}
