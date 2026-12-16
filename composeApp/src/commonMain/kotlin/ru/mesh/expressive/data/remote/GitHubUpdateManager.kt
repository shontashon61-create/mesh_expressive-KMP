package ru.mesh.expressive.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class GitHubReleaseInfo(
    val tagName: String,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val desktopDownloadUrl: String? = null,
    val iosDownloadUrl: String? = null
)

class GitHubUpdateManager(
    private val httpClient: HttpClient = createConfiguredHttpClient()
) {
    companion object {
        private const val BUFFER_SIZE = 32 * 1024
    }

    // null means a successful check with no newer stable release, never a transport error.
    suspend fun checkForUpdates(): GitHubReleaseInfo? = withContext(Dispatchers.IO) {
        try {
            val response = httpClient.get("https://api.github.com/repos/$UPDATE_REPOSITORY/releases/latest") {
                header("User-Agent", "MeshExpressive-KMP")
                header("Accept", "application/vnd.github+json")
            }
            if (!response.status.isSuccess()) throw updateHttpFailure(response.status.value)
            parseStableRelease(response.bodyAsText(), getCurrentAppVersion())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: UpdateCheckFailure) {
            throw error
        } catch (error: Exception) {
            throw UpdateCheckFailure("Не удалось связаться с GitHub", error)
        }
    }

    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean =
        isNewerRelease(remoteTag, currentVersion)

    suspend fun downloadUpdate(
        downloadUrl: String,
        tagName: String,
        onProgress: (Float) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val safeTag = tagName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val ext = downloadUrl.substringBefore('?').substringAfterLast('.', "apk")
            .lowercase()
            .takeIf { it.matches(Regex("[a-z0-9]{2,10}")) } ?: "apk"
        val cacheDir = getPlatformCacheDir().trimEnd('/', '\\')
        val outPath = "$cacheDir/mesh_update_$safeTag.$ext"
        val tempPath = "$cacheDir/mesh_update_$safeTag.$ext.part"
        deleteFileIfExists(outPath)
        deleteFileIfExists(tempPath)

        try {
            httpClient.prepareGet(downloadUrl) {
                header("User-Agent", "MeshExpressive-KMP")
            }.execute { resp ->
                if (!resp.status.isSuccess()) {
                    throw IllegalStateException("HTTP ${resp.status.value}")
                }
                val totalBytes = if (resp.headers[HttpHeaders.ContentEncoding] == null) {
                    resp.contentLength() ?: -1L
                } else -1L
                val channel = resp.bodyAsChannel()
                val buf = ByteArray(BUFFER_SIZE)
                var downloaded = 0L
                var isFirstChunk = true
                while (!channel.isClosedForRead) {
                    val read = channel.readAvailable(buf, 0, buf.size)
                    if (read < 0) break
                    if (read == 0) continue
                    val slice = if (read == buf.size) buf else buf.copyOf(read)
                    writeFileBytes(tempPath, slice, append = !isFirstChunk)
                    isFirstChunk = false
                    downloaded += read
                    if (totalBytes > 0L) {
                        onProgress((downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                    }
                }
                check(downloaded > 0L && (totalBytes < 0L || downloaded == totalBytes)) {
                    "Файл обновления загружен не полностью"
                }
            }

            if (!renameFile(tempPath, outPath)) {
                throw IllegalStateException("Не удалось сохранить файл обновления")
            }
            onProgress(1f)
            Result.success(outPath)
        } catch (e: CancellationException) {
            deleteFileIfExists(tempPath)
            throw e
        } catch (e: Exception) {
            deleteFileIfExists(tempPath)
            Result.failure(e)
        }
    }
}

internal class UpdateCheckFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

internal fun updateHttpFailure(status: Int) = UpdateCheckFailure(
    if (status == 404) "Стабильный релиз не найден или недоступен (HTTP 404)"
    else "Ошибка проверки обновлений: GitHub вернул HTTP $status"
)

internal fun parseStableRelease(response: String, currentVersion: String): GitHubReleaseInfo? {
    try {
        val json = Json.parseToJsonElement(response).jsonObject
        val tag = json["tag_name"]?.jsonPrimitive?.takeIf { it.isString }?.content
            ?: throw UpdateCheckFailure("В ответе GitHub нет версии релиза")
        val newer = newerReleaseOrNull(tag, currentVersion)
            ?: throw UpdateCheckFailure("Не удалось сравнить версии приложения и релиза")
        if (!newer) return null

        val assets = json["assets"]?.jsonArray.orEmpty().mapNotNull { elem ->
            val asset = elem.jsonObject
            val name = asset["name"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: return@mapNotNull null
            val url = asset["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            name to url
        }
        return GitHubReleaseInfo(
            tagName = tag,
            name = json["name"]?.jsonPrimitive?.contentOrNull ?: tag,
            body = json["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            htmlUrl = json["html_url"]?.jsonPrimitive?.contentOrNull
                ?: "https://github.com/$UPDATE_REPOSITORY/releases/latest",
            apkDownloadUrl = assets.firstOrNull { it.first.endsWith(".apk") }?.second,
            desktopDownloadUrl = desktopInstallerUrl(assets),
            iosDownloadUrl = assets.firstOrNull { it.first.endsWith(".ipa") }?.second
        )
    } catch (failure: UpdateCheckFailure) {
        throw failure
    } catch (error: IllegalArgumentException) {
        throw UpdateCheckFailure("Не удалось прочитать данные релиза GitHub", error)
    }
}

// Only Windows supports desktop in-app installation. Other packages belong on the release page.
internal fun desktopInstallerUrl(assets: List<Pair<String, String>>): String? =
    listOf(".msi", ".exe").firstNotNullOfOrNull { suffix ->
        assets.firstOrNull { (name, url) ->
            name.endsWith(suffix, ignoreCase = true) && url.substringBefore('?').endsWith(suffix, ignoreCase = true)
        }?.second
    }

internal fun isNewerRelease(remoteTag: String, currentVersion: String): Boolean =
    newerReleaseOrNull(remoteTag, currentVersion) == true

private val versionFormat = Regex("""[vV]?[0-9]+(?:\.[0-9]+)*(?:-[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*)?(?:\+[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*)?""")

private fun newerReleaseOrNull(remoteTag: String, currentVersion: String): Boolean? {
    fun version(value: String): Pair<List<Int>, List<String>>? {
        if (!versionFormat.matches(value.trim())) return null
        val tag = value.trim().removePrefix("v").removePrefix("V").substringBefore('+')
        val parts = tag.substringBefore('-').split('.').map { part ->
            if (part.any { !it.isDigit() }) return null
            part.toIntOrNull() ?: return null
        }
        val suffix = tag.substringAfter('-', "").split('.').filter { it.isNotBlank() }
        return parts to suffix
    }
    val (remote, remotePre) = version(remoteTag) ?: return null
    val (current, currentPre) = version(currentVersion) ?: return null
    for (i in 0 until maxOf(remote.size, current.size)) {
        val comparison = remote.getOrElse(i) { 0 }.compareTo(current.getOrElse(i) { 0 })
        if (comparison != 0) return comparison > 0
    }
    if (remotePre.isEmpty() || currentPre.isEmpty()) return currentPre.isNotEmpty()
    for (i in 0 until minOf(remotePre.size, currentPre.size)) {
        val a = remotePre[i]
        val b = currentPre[i]
        val na = a.toIntOrNull()
        val nb = b.toIntOrNull()
        val comparison = when {
            na != null && nb != null -> na.compareTo(nb)
            na != null -> -1
            nb != null -> 1
            else -> a.compareTo(b)
        }
        if (comparison != 0) return comparison > 0
    }
    return remotePre.size > currentPre.size
}
