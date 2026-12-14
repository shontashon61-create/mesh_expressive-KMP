package ru.mesh.expressive.data.ai

import kotlinx.serialization.encodeToString
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.remote.meshJson
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** SessionManager protects the entire endpoint JSON on iOS, including all provider keys. */
class AiEndpointStore(private val sessionManager: SessionManager) {

    fun load(): AiEndpointConfig {
        val raw = sessionManager.aiEndpointsJson
        if (raw.isNullOrBlank()) return AiEndpointConfig()
        return runCatching {
            meshJson.decodeFromString<AiEndpointConfig>(raw)
        }.getOrDefault(AiEndpointConfig()).sanitized()
    }

    fun save(config: AiEndpointConfig): AiEndpointConfig {
        val clean = config.sanitized()
        sessionManager.aiEndpointsJson = meshJson.encodeToString(clean)
        // Do not display a configuration as saved if the secure write failed.
        return load()
    }

    fun activeReadyEndpoint(): AiEndpoint? = load().activeReadyEndpoint()

    @OptIn(ExperimentalUuidApi::class)
    fun upsert(endpoint: AiEndpoint): AiEndpointConfig {
        val id = endpoint.id.ifBlank { Uuid.random().toString() }
        return save(load().withEndpoint(endpoint.copy(id = id)))
    }

    fun delete(id: String): AiEndpointConfig =
        save(load().withoutEndpoint(id))

    fun setActive(id: String): AiEndpointConfig =
        save(load().withActive(id))

    private fun AiEndpointConfig.sanitized(): AiEndpointConfig {
        val seen = linkedSetOf<String>()
        val clean = endpoints.mapNotNull { raw ->
            val endpoint = raw.normalized()
            if (endpoint.id.isBlank() || !seen.add(endpoint.id)) return@mapNotNull null
            endpoint
        }
        val cleanActive = activeId?.takeIf { id -> clean.any { it.id == id } }
            ?: clean.firstOrNull { it.isReady() }?.id
            ?: clean.firstOrNull()?.id
        return copy(endpoints = clean, activeId = cleanActive)
    }
}
