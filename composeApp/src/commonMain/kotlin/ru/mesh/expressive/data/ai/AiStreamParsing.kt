package ru.mesh.expressive.data.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import ru.mesh.expressive.data.remote.meshJson

/** Один SSE-чанк `chat.completion.chunk`. */
@Serializable
data class AiChatStreamChunk(
    @SerialName("choices") val choices: List<AiChatStreamChoice> = emptyList(),
    @SerialName("error") val error: AiApiError? = null,
)

@Serializable
data class AiChatStreamChoice(
    @SerialName("delta") val delta: AiChatMessageResponse? = null,
    @SerialName("message") val message: AiChatMessageResponse? = null,
    @SerialName("text") val text: String? = null,
    @SerialName("finish_reason") val finishReason: String? = null,
)

/** Текст потокового чанка: сохраняет пробелы и переводы строк. */
fun JsonElement?.streamText(): String? {
    val value = this ?: return null
    if (value is JsonNull) return null
    if (value is JsonPrimitive) {
        return value.contentOrNull?.takeIf { it.isNotEmpty() }
    }
    if (value is JsonArray) {
        val parts = value.mapNotNull { part ->
            when (part) {
                is JsonPrimitive -> part.contentOrNull
                is JsonObject -> part.stringOrNull("text")
                    ?: part.stringOrNull("content")
                else -> null
            }
        }
        return parts.joinToString("").takeIf { it.isNotEmpty() }
    }
    if (value is JsonObject) {
        return value.stringOrNull("text")
            ?: value.stringOrNull("content")
    }
    return null
}

/**
 * Разбирает один SSE-payload (`data: {...}`) OpenAI-совместимого сервера.
 *
 * Чанки бывают с `delta.content`, с полным `message.content` (провайдер
 * проигнорировал `stream`) и с `error`. Ошибку возвращаем текстом, чтобы слой
 * репозитория мог обернуть её в [ru.mesh.expressive.data.repository.AiRequestException].
 */
internal class AiSseChunkDecoder(
    private val json: Json = meshJson,
) {
    fun decode(payload: String): AiSseDelta {
        val trimmed = payload.trim()
        if (trimmed == "[DONE]") return AiSseDelta(done = true)
        if (trimmed.isEmpty()) return AiSseDelta()

        val chunk = runCatching {
            json.decodeFromString<AiChatStreamChunk>(trimmed)
        }.getOrNull() ?: return AiSseDelta(error = AI_INCOMPLETE)

        if (chunk.error != null) return AiSseDelta(error = AI_PROVIDER_ERROR)
        val choice = chunk.choices.firstOrNull() ?: return AiSseDelta()
        val text = choice.delta?.content?.streamText()
            ?: choice.message?.content?.contentText()
            ?: choice.text?.takeIf { it.isNotEmpty() }
        return AiSseDelta(
            text = text,
            done = !choice.finishReason.isNullOrBlank(),
            error = aiFinishError(choice.finishReason),
        )
    }
}

internal data class AiSseDelta(
    val text: String? = null,
    val done: Boolean = false,
    val error: String? = null,
)

internal const val AI_PROVIDER_ERROR = "Сервис ИИ вернул ошибку. Проверьте модель и повторите позже."
internal const val AI_INCOMPLETE = "Ответ ИИ получен не полностью. Повторите запрос."

internal fun aiFinishError(reason: String?): String? = when (reason) {
    "length" -> "Ответ обрезан по лимиту модели. Попробуйте отправить меньше заданий."
    "content_filter" -> "Сервис ИИ остановил ответ из-за ограничений содержимого."
    else -> null
}
