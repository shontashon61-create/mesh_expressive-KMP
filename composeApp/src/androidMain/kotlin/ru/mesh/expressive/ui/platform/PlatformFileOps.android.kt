package ru.mesh.expressive.ui.platform

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.mesh.expressive.data.local.SessionManager
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private var fileOpsContext: Context? = null

fun initAndroidFileOps(context: Context) {
    fileOpsContext = context.applicationContext
}

internal fun androidFileOpsContext(): Context? = fileOpsContext

private val relativeDownloadsPath = "${Environment.DIRECTORY_DOWNLOADS}/MeshExpressive/"

private fun privateDownloads(context: Context) = File(context.filesDir, "downloads")

/** Never publish an empty or partially written MediaStore row. */
internal fun ContentResolver.writePublishedFile(
    collection: Uri,
    values: ContentValues,
    write: (OutputStream) -> Unit
): Uri {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) values.put(MediaStore.MediaColumns.IS_PENDING, 1)
    val uri = checkNotNull(insert(collection, values)) { "Не удалось создать файл" }
    var published = false
    try {
        checkNotNull(openOutputStream(uri)) { "Не удалось открыть файл" }.use(write)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            check(update(uri, done, null, null) > 0) { "Не удалось сохранить файл" }
        }
        published = true
        return uri
    } finally {
        if (!published) runCatching { delete(uri, null, null) }
    }
}

private fun storedDownloads(context: Context, requestedName: String? = null): Map<String, Uri> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        return privateDownloads(context).listFiles().orEmpty()
            .filter { it.isFile && !it.name.startsWith(".mesh-") && (requestedName == null || requestedName == it.name) }
            .associate { it.name to FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it) }
    }
    val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME)
    val where = buildString {
        append("${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0")
        if (requestedName != null) append(" AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?")
    }
    val args = listOfNotNull(relativeDownloadsPath, requestedName).toTypedArray()
    val found = mutableMapOf<String, Uri>()
    context.contentResolver.query(collection, columns, where, args, "${MediaStore.MediaColumns._ID} DESC")?.use { cursor ->
        while (cursor.moveToNext()) {
            val name = cursor.getString(1) ?: continue
            if (name !in found) found[name] = ContentUris.withAppendedId(collection, cursor.getLong(0))
        }
    }
    return found
}

private fun downloadedUri(context: Context, fileName: String): Uri? = runCatching {
    val safeName = safeAttachmentName(fileName)
    storedDownloads(context, safeName)[safeName]
}.getOrNull()

internal fun isAndroidDownloadAvailable(fileName: String): Boolean =
    fileOpsContext?.let { downloadedUri(it, fileName) != null } == true

private fun viewDownload(context: Context, uri: Uri): Boolean = runCatching {
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, context.contentResolver.getType(uri) ?: "*/*")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
    true
}.getOrDefault(false)

actual suspend fun platformDownloadFile(
    url: String,
    suggestedFileName: String,
    sessionManager: SessionManager?,
    openAfterDownload: Boolean
): PlatformDownloadResult = withContext(Dispatchers.IO) {
    try {
        val ctx = checkNotNull(fileOpsContext) { "Нет доступа к хранилищу" }
        val bytes = fetchAttachment(url, sessionManager)
        val safeName = safeAttachmentName(suggestedFileName)
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(safeName.substringAfterLast('.', "").lowercase())
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime ?: "application/octet-stream")
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDownloadsPath)
            }
            ctx.contentResolver.writePublishedFile(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) {
                it.write(bytes)
            }
        } else {
            // No broad external-storage permission is needed on API 26–28.
            val dir = privateDownloads(ctx).apply { mkdirs() }
            val staged = File.createTempFile(".mesh-", ".part", dir)
            val out = File(dir, safeName)
            try {
                staged.writeBytes(bytes)
                Files.move(staged.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                staged.delete()
            }
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", out)
        }
        val actualName = runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: safeName
        if (openAfterDownload && !viewDownload(ctx, uri)) {
            withContext(Dispatchers.Main) { showPlatformToast("Файл сохранён, но нет приложения для открытия") }
        }
        PlatformDownloadResult.Success(actualName, uri.toString())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        PlatformDownloadResult.Error(e.message ?: "Ошибка загрузки файла")
    }
}

actual fun platformOpenAttachment(url: String, fileName: String) {
    val ctx = fileOpsContext
    if (ctx != null) {
        val uri = downloadedUri(ctx, fileName)
        if (uri != null && viewDownload(ctx, uri)) return
    }
    if (url.isNotBlank()) openExternalUrl(url)
}

actual fun platformGetDownloadedFileNames(): Set<String> =
    runCatching { fileOpsContext?.let { storedDownloads(it).keys } }.getOrNull().orEmpty()

internal suspend fun ContentResolver.readPickedFile(
    uri: Uri,
    maxBytes: Long,
    defaultName: String,
    defaultMime: String
): PickedFile {
    val mime = getType(uri)?.takeIf { it.isNotBlank() } ?: defaultMime
    var name = defaultName
    var size: Long? = null
    // Metadata is optional; some document providers serve only a stream.
    try {
        query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0) name = cursor.getString(nameIndex)?.takeIf { it.isNotBlank() } ?: name
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Enforce the limit during streaming even without a size hint.
    }
    val bytes = checkNotNull(openInputStream(uri)).use { input ->
        // Leave headroom for array growth, multipart data and the rest of the app.
        val runtime = Runtime.getRuntime()
        val used = runtime.totalMemory() - runtime.freeMemory()
        val budget = (runtime.maxMemory() - used) / 3
        readSelectedBytes(size, maxBytes, budget, input::read)
    }
    return PickedFile(name, bytes, mime)
}

actual suspend fun platformReadBytesFromUriOrPath(uriOrPath: String, maxBytes: Long): Pair<String, Pair<String, ByteArray>>? =
    withContext(Dispatchers.IO) {
        val ctx = fileOpsContext ?: return@withContext null
        try {
            val file = ctx.contentResolver.readPickedFile(
                Uri.parse(uriOrPath), maxBytes, "work_${System.currentTimeMillis()}.jpg", "image/jpeg"
            )
            file.name to (file.mimeType to file.bytes)
        } catch (e: FileSelectionError) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

actual fun platformClearWebCookies() {
    try {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    } catch (_: Exception) {}
}
