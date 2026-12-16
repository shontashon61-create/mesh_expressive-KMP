package ru.mesh.expressive.ui.platform

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.mesh.expressive.data.local.SessionManager
import java.awt.Desktop
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.net.URI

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
        val bytes = fetchAttachment(url, sessionManager)
        val safeName = safeAttachmentName(suggestedFileName)
        val dir = downloadsDir()
        val outFile = File(dir, safeName)
        val staged = File.createTempFile(".mesh-", ".part", dir)
        try {
            staged.writeBytes(bytes)
            Files.move(staged.toPath(), outFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            staged.delete()
        }
        if (openAfterDownload) {
            platformOpenAttachment(url, safeName)
        }
        PlatformDownloadResult.Success(safeName, outFile.absolutePath)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        PlatformDownloadResult.Error(e.message ?: "Ошибка загрузки файла")
    }
}

actual fun platformOpenAttachment(url: String, fileName: String) {
    val safeName = safeAttachmentName(fileName)
    val localFile = File(downloadsDir(), safeName)
    if (localFile.isFile) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(localFile)
                return
            }
        } catch (_: Exception) {}
        try {
            val os = System.getProperty("os.name")?.lowercase().orEmpty()
            val cmd = when {
                os.contains("linux") -> listOf("xdg-open", localFile.absolutePath)
                os.contains("mac") -> listOf("open", localFile.absolutePath)
                else -> listOf("cmd", "/c", "start", localFile.absolutePath)
            }
            ProcessBuilder(cmd).start()
            return
        } catch (_: Exception) {}
    }
    if (url.isNotBlank()) {
        openExternalUrl(url)
    }
}

actual fun platformGetDownloadedFileNames(): Set<String> {
    return downloadsDir().listFiles()?.filter { it.isFile && !it.name.startsWith(".mesh-") }
        ?.map { it.name }?.toSet() ?: emptySet()
}

actual suspend fun platformReadBytesFromUriOrPath(uriOrPath: String, maxBytes: Long): Pair<String, Pair<String, ByteArray>>? =
    withContext(Dispatchers.IO) {
        try {
            val file = if (uriOrPath.startsWith("file:", ignoreCase = true)) File(URI(uriOrPath)) else File(uriOrPath)
            if (!file.isFile) return@withContext null
            val mime = Files.probeContentType(file.toPath()) ?: "image/jpeg"
            val bytes = file.inputStream().use { input -> readSelectedBytes(file.length(), maxBytes, read = input::read) }
            file.name to (mime to bytes)
        } catch (e: FileSelectionError) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

actual fun platformClearWebCookies() {
    // No-op on Desktop
}
