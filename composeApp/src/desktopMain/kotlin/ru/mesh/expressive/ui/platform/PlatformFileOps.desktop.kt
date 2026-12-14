package ru.mesh.expressive.ui.platform

import ru.mesh.expressive.util.AppLog
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.readRawBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.remote.createConfiguredHttpClient
import java.awt.Desktop
import java.io.File
import java.nio.file.Files

private fun sanitizeFileName(name: String): String =
    name.replace(Regex("[^a-zA-Zа-яА-Я0-9._\\- ]"), "_").trim().ifBlank { "file" }

private fun downloadsDir(): File {
    val dir = File(System.getProperty("user.home"), "Downloads/MeshExpressive")
    if (!dir.exists()) dir.mkdirs()
    return dir
}

actual suspend fun platformDownloadFile(
    url: String,
    suggestedFileName: String,
    sessionManager: SessionManager?,
    openAfterDownload: Boolean
): PlatformDownloadResult = withContext(Dispatchers.IO) {
    try {
        val client = createConfiguredHttpClient()
        val response = client.get(url) {
            val token = sessionManager?.authToken
            if (!token.isNullOrBlank()) {
                val clean = if (token.startsWith("Bearer ")) token else "Bearer $token"
                header("Authorization", clean)
                header("Auth-Token", clean.removePrefix("Bearer ").trim())
            }
        }
        val bytes = response.readRawBytes()
        val safeName = sanitizeFileName(suggestedFileName)
        val outFile = File(downloadsDir(), safeName)
        outFile.writeBytes(bytes)
        if (openAfterDownload) {
            platformOpenAttachment(url, safeName)
        }
        PlatformDownloadResult.Success(safeName, outFile.absolutePath)
    } catch (e: Exception) {
        PlatformDownloadResult.Error(e.message ?: "Ошибка загрузки файла")
    }
}

actual fun platformOpenAttachment(url: String, fileName: String) {
    val safeName = sanitizeFileName(fileName)
    val localFile = File(downloadsDir(), safeName)
    if (localFile.exists()) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(localFile)
                return
            }
        } catch (error: Exception) {
            AppLog.w("Desktop.openFile", error)
        }
        try {
            val os = System.getProperty("os.name")?.lowercase().orEmpty()
            val cmd = when {
                os.contains("linux") -> listOf("xdg-open", localFile.absolutePath)
                os.contains("mac") -> listOf("open", localFile.absolutePath)
                else -> listOf("cmd", "/c", "start", localFile.absolutePath)
            }
            ProcessBuilder(cmd).start()
            return
        } catch (error: Exception) {
            AppLog.w("Desktop.openFileFallback", error)
        }
    }
    if (url.isNotBlank()) {
        openExternalUrl(url)
    }
}

actual fun platformGetDownloadedFileNames(): Set<String> {
    return downloadsDir().listFiles()?.map { it.name }?.toSet() ?: emptySet()
}

actual suspend fun platformReadBytesFromUriOrPath(uriOrPath: String): Pair<String, Pair<String, ByteArray>>? =
    withContext(Dispatchers.IO) {
        try {
            val file = File(uriOrPath)
            if (!file.exists()) return@withContext null
            val mime = Files.probeContentType(file.toPath()) ?: "image/jpeg"
            val bytes = file.readBytes()
            file.name to (mime to bytes)
        } catch (_: Exception) {
            null
        }
    }

actual fun platformClearWebCookies() {
    // No-op on Desktop
}
