package ru.mesh.expressive.data.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import ru.mesh.expressive.data.remote.IosOriginPolicy
import ru.mesh.expressive.data.remote.ParsedUrl

private val EMBEDDED_HTTP_URL_REGEX = Regex("""https?://[^\s"'`<>,;)]+""", RegexOption.IGNORE_CASE)
private val KEY_PREFIX_REGEX = Regex("""^(?:base_url|baseUrl|url)\s*[:=]\s*""", RegexOption.IGNORE_CASE)

/**
 * Один OpenAI-совместимый endpoint.
 *
 * [baseUrl] хранится уже нормализованным: без хвостового `/`, без
 * `/chat/completions` и `/models`. Ключ и модель не имеют значений по
 * умолчанию: пока пользователь их не указал, endpoint не считается готовым.
 */
@Serializable
data class AiEndpoint(
    @SerialName("id") val id: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("base_url") val baseUrl: String = "",
    @SerialName("api_key") val apiKey: String = "",
    @SerialName("model") val model: String = "",
)

@Serializable
data class AiEndpointConfig(
    @SerialName("endpoints") val endpoints: List<AiEndpoint> = emptyList(),
    @SerialName("active_id") val activeId: String? = null,
)

/**
 * Приводит адрес к виду, пригодному для Ktor `baseUrl`.
 *
 * Полный адрес `.../chat/completions` или `.../models` тоже принимается:
 * пользователь может скопировать его из документации провайдера.
 */
fun normalizeAiBaseUrl(raw: String): String {
    var value = raw.trim()
    if (value.isBlank()) return ""
    val embedded = EMBEDDED_HTTP_URL_REGEX.find(value)?.value
    if (IosOriginPolicy.enforced) {
        // Never extract a different recipient from pasted text or an old saved configuration.
        if (!IosOriginPolicy.isAiBase(value)) return ""
    } else if (embedded != null) {
        value = embedded
    } else {
        value = value.replace(KEY_PREFIX_REGEX, "")
            .trim()
            .trim('"', '\'', '`', ',', ';')
            .trim()
        if (value.isBlank()) return ""
        if (!value.startsWith("http://", ignoreCase = true) &&
            !value.startsWith("https://", ignoreCase = true)
        ) {
            value = "https://$value"
        }
    }
    value = if (IosOriginPolicy.enforced) value.trimEnd('/')
        else value.trimEnd('/', '"', '\'', '`', ',', ';')
    val suffix = when {
        value.endsWith("/chat/completions", ignoreCase = true) -> "/chat/completions"
        value.endsWith("/models", ignoreCase = true) -> "/models"
        else -> null
    }
    if (suffix != null) value = value.dropLast(suffix.length).trimEnd('/')
    return value
}

fun isValidAiBaseUrl(raw: String): Boolean {
    val normalized = normalizeAiBaseUrl(raw)
    if (normalized.isBlank()) return false
    if (IosOriginPolicy.enforced) return IosOriginPolicy.host(normalized) != null
    val parsed = ParsedUrl.parse("$normalized/")
    if (parsed.scheme != "http" && parsed.scheme != "https") return false
    val hostOnly = parsed.host.substringBefore(':')
    return hostOnly.isNotBlank() &&
        !parsed.host.contains('"') &&
        !parsed.host.contains('=') &&
        !parsed.host.contains(' ')
}

fun AiEndpoint.normalized(): AiEndpoint = copy(
    name = name.trim(),
    // Keep an invalid legacy address editable, but never activate or send to it.
    baseUrl = normalizeAiBaseUrl(baseUrl).ifBlank { if (IosOriginPolicy.enforced) baseUrl.trim() else "" },
    apiKey = apiKey.trim(),
    model = model.trim(),
)

fun AiEndpoint.isReady(): Boolean =
    id.isNotBlank() && baseUrl.isNotBlank() && model.isNotBlank() &&
        (!IosOriginPolicy.enforced || isValidAiBaseUrl(baseUrl))

/**
 * Активный endpoint нужен кнопке молнии в ЦДЗ. Если он выбран, но модель
 * ещё не заполнена, кнопка не должна появляться.
 */
fun AiEndpointConfig.activeReadyEndpoint(): AiEndpoint? {
    val active = activeId?.let { id -> endpoints.firstOrNull { it.id == id } }
        ?: endpoints.firstOrNull()
    return active?.takeIf { it.isReady() }
}

fun AiEndpointConfig.withEndpoint(endpoint: AiEndpoint): AiEndpointConfig {
    val normalized = endpoint.normalized()
    if (normalized.id.isBlank()) return this
    val existingIndex = endpoints.indexOfFirst { it.id == normalized.id }
    val updated = if (existingIndex >= 0) {
        endpoints.toMutableList().also { it[existingIndex] = normalized }
    } else {
        endpoints + normalized
    }
    val nextActive = when {
        activeId != null && updated.any { it.id == activeId } -> activeId
        updated.size == 1 -> normalized.id
        else -> activeId
    }
    return copy(endpoints = updated, activeId = nextActive)
}

fun AiEndpointConfig.withoutEndpoint(id: String): AiEndpointConfig {
    val updated = endpoints.filterNot { it.id == id }
    val nextActive = when {
        updated.isEmpty() -> null
        activeId == id || activeId == null -> updated.firstOrNull { it.isReady() }?.id
            ?: updated.first().id
        else -> activeId
    }
    return copy(endpoints = updated, activeId = nextActive)
}

fun AiEndpointConfig.withActive(id: String): AiEndpointConfig =
    if (endpoints.any { it.id == id }) copy(activeId = id) else this
