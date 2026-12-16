package ru.mesh.expressive.feature.cdz

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import ru.mesh.expressive.ui.platform.androidFileOpsContext
import ru.mesh.expressive.ui.platform.writePublishedFile
import java.io.File

internal actual suspend fun platformSaveCdzImagesToGallery(
    images: List<PreparedCdzImage>,
): Int = withContext(Dispatchers.IO) {
    val context = androidFileOpsContext() ?: return@withContext 0
    val resolver = context.contentResolver
    var saved = 0
    val ts = System.currentTimeMillis()
    images.forEachIndexed { idx, img ->
        runCatching {
            val displayName = "cdz_${ts}_${idx + 1}_${img.fileName}"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, img.mimeType)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/MeshExpressive",
                    )
                }
            }
            if (img.bytes.isEmpty()) return@runCatching
            resolver.writePublishedFile(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) { out ->
                out.write(img.bytes)
            }
            saved++
        }
    }
    saved
}

internal actual suspend fun platformCopyCdzImagesAndTextToClipboard(
    textForCopies: (Int) -> String,
    images: List<PreparedCdzImage>,
): Int {
    val context = checkNotNull(androidFileOpsContext())
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val authority = "${context.packageName}.fileprovider"
    val cacheDir = File(context.cacheDir, "cdz_share").apply { mkdirs() }

    var copied = 0
    for ((idx, img) in images.withIndex()) {
        if (img.bytes.isEmpty()) continue
        try {
            val file = File(cacheDir, "clip_${System.currentTimeMillis()}_${idx}_${img.fileName}")
            withContext(Dispatchers.IO) {
                file.writeBytes(img.bytes)
            }
            val uri = FileProvider.getUriForFile(context, authority, file)
            clipboard.setPrimaryClip(ClipData.newUri(context.contentResolver, img.tag.ifBlank { "ЦДЗ фото" }, uri))
            copied++
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            continue
        }
        delay(220L)
    }
    platformCopyCdzPlainText(textForCopies(copied))
    return copied
}

internal actual fun platformCopyCdzPlainText(text: String) {
    val context = checkNotNull(androidFileOpsContext())
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("ЦДЗ промпт", text))
}
