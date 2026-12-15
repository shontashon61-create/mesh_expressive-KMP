package ru.mesh.expressive.ui.platform

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.readRawBytes
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.remote.RegionRegistry
import ru.mesh.expressive.data.remote.createConfiguredHttpClient

/** A failed HTTP request is not a document and must never replace a good local copy. */
internal suspend fun fetchAttachment(url: String, sessionManager: SessionManager?): ByteArray {
    val endpoint = Url(url)
    val client = createConfiguredHttpClient()
    return try {
        val response = client.get(endpoint) {
            if (endpoint.protocol == URLProtocol.HTTPS && RegionRegistry.isKnownSchoolHost(endpoint.host)) {
                val token = sessionManager?.authToken?.removePrefix("Bearer ")?.trim()
                if (!token.isNullOrBlank()) {
                    header("Authorization", "Bearer $token")
                    header("Auth-Token", token)
                }
            }
        }
        check(response.status.value == 200) { "Не удалось получить файл: HTTP ${response.status.value}" }
        val bytes = response.readRawBytes()
        currentCoroutineContext().ensureActive()
        check(bytes.isNotEmpty()) { "Сервер вернул пустой файл" }
        bytes
    } finally {
        client.close()
    }
}

internal fun safeAttachmentName(name: String): String =
    name.replace(Regex("[^a-zA-Zа-яА-ЯёЁ0-9._\\- ]"), "_").trim()
        .takeUnless { it.isBlank() || it == "." || it == ".." } ?: "file"
