package ru.mesh.expressive.data.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Serializable
data class AiChatMessage(
    @SerialName("role") val role: String,
    @SerialName("content") val content: String,
)

@Serializable
data class AiChatRequest(
    @SerialName("model") val model: String,
    @SerialName("messages") val messages: List<AiChatMessage>,
    @SerialName("stream") val stream: Boolean = false,
)

@Serializable
data class AiChatResponse(
    @SerialName("choices") val choices: List<AiChatChoice> = emptyList(),
    @SerialName("error") val error: AiApiError? = null,
)

@Serializable
data class AiChatChoice(
    @SerialName("message") val message: AiChatMessageResponse? = null,
    @SerialName("text") val text: String? = null,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
data class AiChatMessageResponse(
    @SerialName("role") val role: String? = null,
    @SerialName("content") val content: JsonElement? = null,
)

@Serializable
data class AiApiError(
    @SerialName("message") val message: String? = null,
)

@Serializable
data class AiErrorEnvelope(
    @SerialName("error") val error: AiApiError? = null,
    @SerialName("message") val message: String? = null,
)

/** Текст ответа: строка или массив частей `{ "type": "text", "text": "..." }`. */
fun JsonElement?.contentText(): String? {
    val value = this ?: return null
    if (value is JsonNull) return null
    if (value is JsonPrimitive) {
        return value.contentOrNull?.takeIf { it.isNotBlank() }
    }
    if (value is JsonArray) {
        val parts = value.mapNotNull { part ->
            when (part) {
                is JsonPrimitive -> part.contentOrNull
                is JsonObject -> part.stringOrNull("text")
                    ?: part.stringOrNull("content")
                else -> null
            }?.takeIf { it.isNotBlank() }
        }
        return parts.joinToString("\n").takeIf { it.isNotBlank() }
    }
    if (value is JsonObject) {
        return value.stringOrNull("text")
            ?: value.stringOrNull("content")
    }
    return null
}

/**
 * Разбирает ответ `GET /models` у разных OpenAI-совместимых серверов:
 * `{data:[...]}`, `{models:[...]}`, просто массив или массив строк.
 */
fun extractAiModelIds(root: JsonElement?): List<String> {
    val value = root ?: return emptyList()
    val array = when (value) {
        is JsonArray -> value
        is JsonObject -> when {
            value["data"] is JsonArray -> value["data"] as JsonArray
            value["models"] is JsonArray -> value["models"] as JsonArray
            else -> null
        }
        else -> null
    } ?: return emptyList()

    return array.mapNotNull { item ->
        when (item) {
            is JsonPrimitive -> item.contentOrNull
            is JsonObject -> item.stringOrNull("id")
                ?: item.stringOrNull("name")
            else -> null
        }?.trim()?.takeIf { it.isNotBlank() }
    }.distinct()
}

internal fun JsonObject.stringOrNull(key: String): String? {
    val value = this[key] ?: return null
    if (value is JsonNull) return null
    return (value as? JsonPrimitive)?.contentOrNull
}
