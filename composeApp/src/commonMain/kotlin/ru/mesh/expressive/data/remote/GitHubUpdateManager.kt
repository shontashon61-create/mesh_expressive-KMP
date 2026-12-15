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
        private const val GITHUB_REPO = "ametistik1337/mesh_expressive"
        private const val BUFFER_SIZE = 32 * 1024
    }

    suspend fun checkForUpdates(): GitHubReleaseInfo? = withContext(Dispatchers.IO) {
        try {
            val response = httpClient.get("https://api.github.com/repos/$GITHUB_REPO/releases/latest") {
                header("User-Agent", "MeshExpressive-KMP")
                header("Accept", "application/vnd.github+json")
            }

            if (response.status.isSuccess()) {
                val responseText = response.bodyAsText()
                val json = meshJson.parseToJsonElement(responseText).jsonObject
                val tagName = json["tag_name"]?.jsonPrimitive?.content ?: ""
                val name = json["name"]?.jsonPrimitive?.content ?: tagName
                val body = json["body"]?.jsonPrimitive?.content ?: ""
                val htmlUrl = json["html_url"]?.jsonPrimitive?.content
                    ?: "https://github.com/$GITHUB_REPO/releases/latest"

                var apkDownloadUrl: String? = null
                var iosDownloadUrl: String? = null
                val desktopAssets = mutableListOf<Pair<String, String>>()
                val assets = json["assets"]?.jsonArray
                if (assets != null) {
                    for (elem in assets) {
                        val asset = elem.jsonObject
                        val assetName = asset["name"]?.jsonPrimitive?.content ?: ""
                        val url = asset["browser_download_url"]?.jsonPrimitive?.content ?: continue
                        val lower = assetName.lowercase()
                        when {
                            lower.endsWith(".apk") && apkDownloadUrl == null -> apkDownloadUrl = url
                            lower.endsWith(".ipa") && iosDownloadUrl == null -> iosDownloadUrl = url
                            else -> desktopAssets += lower to url
                        }
                    }
                }
                val desktopDownloadUrl = desktopInstallerUrl(desktopAssets)

                val currentVersion = getCurrentAppVersion()
                if (isNewerVersion(tagName, currentVersion)) {
                    return@withContext GitHubReleaseInfo(
                        tagName = tagName,
                        name = name,
                        body = body,
                        htmlUrl = htmlUrl,
                        apkDownloadUrl = apkDownloadUrl,
                        desktopDownloadUrl = desktopDownloadUrl,
                        iosDownloadUrl = iosDownloadUrl
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        null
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

// Only Windows supports desktop in-app installation. Other packages belong on the release page.
internal fun desktopInstallerUrl(assets: List<Pair<String, String>>): String? =
    listOf(".msi", ".exe").firstNotNullOfOrNull { suffix ->
        assets.firstOrNull { (name, url) ->
            name.endsWith(suffix, ignoreCase = true) && url.substringBefore('?').endsWith(suffix, ignoreCase = true)
        }?.second
    }

internal fun isNewerRelease(remoteTag: String, currentVersion: String): Boolean {
    fun version(value: String): Pair<List<Int>, List<String>>? {
        val tag = value.trim().removePrefix("v").removePrefix("V").substringBefore('+')
        val parts = tag.substringBefore('-').split('.').map { part ->
            if (part.any { !it.isDigit() }) return null
            part.toIntOrNull() ?: return null
        }
        val suffix = tag.substringAfter('-', "").split('.').filter { it.isNotBlank() }
        return parts to suffix
    }
    val (remote, remotePre) = version(remoteTag) ?: return false
    val (current, currentPre) = version(currentVersion) ?: return false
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
