package ru.mesh.expressive.ui.platform

import ru.mesh.expressive.util.AppLog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.webkit.CookieManager
import androidx.core.content.FileProvider
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.readRawBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.remote.createConfiguredHttpClient
import java.io.File

private var fileOpsContext: Context? = null

fun initAndroidFileOps(context: Context) {
    fileOpsContext = context.applicationContext
}

internal fun androidFileOpsContext(): Context? = fileOpsContext

private fun sanitizeFileName(name: String): String =
    name.replace(Regex("[^a-zA-Zа-яА-Я0-9._\\- ]"), "_").trim().ifBlank { "file" }

private fun downloadsDir(): File {
    val dir = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        "MeshExpressive"
    )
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
    val ctx = fileOpsContext
    val safeName = sanitizeFileName(fileName)
    val localFile = File(downloadsDir(), safeName)
    if (ctx != null && localFile.exists()) {
        try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", localFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            return
        } catch (error: Exception) {
            AppLog.w("Android.openFile", error)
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
        val ctx = fileOpsContext ?: return@withContext null
        try {
            val uri = Uri.parse(uriOrPath)
            val resolver = ctx.contentResolver
            val mimeType = resolver.getType(uri) ?: "image/jpeg"
            var fileName = "work_${System.currentTimeMillis()}.jpg"
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) {
                    fileName = cursor.getString(idx) ?: fileName
                }
            }
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return@withContext null
            fileName to (mimeType to bytes)
        } catch (_: Exception) {
            null
        }
    }

actual fun platformClearWebCookies() {
    try {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    } catch (error: Exception) {
        AppLog.w("Android.clearWebData", error)
    }
}
