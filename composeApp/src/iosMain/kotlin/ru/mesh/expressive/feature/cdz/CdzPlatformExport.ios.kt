package ru.mesh.expressive.feature.cdz

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.writeToFile
import platform.UIKit.UIPasteboard
import ru.mesh.expressive.ui.platform.toNSData

@OptIn(ExperimentalForeignApi::class)
internal actual suspend fun platformSaveCdzImagesToGallery(
    images: List<PreparedCdzImage>,
): Int = withContext(Dispatchers.IO) {
    val paths = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
    val docsDir = paths.firstOrNull() as? String ?: return@withContext 0
    val targetDir = "$docsDir/MeshExpressive"
    NSFileManager.defaultManager.createDirectoryAtPath(targetDir, true, null, null)
    var saved = 0
    images.forEachIndexed { idx, img ->
        runCatching {
            if (img.bytes.isEmpty()) return@runCatching
            val data = img.bytes.toNSData()
            val path = "$targetDir/cdz_${idx + 1}_${img.fileName}"
            if (data.writeToFile(path, true)) {
                saved++
            }
        }
    }
    saved
}

// Assign one pasteboard payload, not successive assignments to .images and
// .string: the second assignment would otherwise discard the first.
internal actual suspend fun platformCopyCdzImagesAndTextToClipboard(
    textForCopies: (Int) -> String,
    images: List<PreparedCdzImage>,
): Int {
    val items = withContext(Dispatchers.Default) {
        images.mapNotNull { image ->
            if (image.bytes.isEmpty()) return@mapNotNull null
            val type = when (image.mimeType.lowercase()) {
                "image/jpeg", "image/jpg" -> "public.jpeg"
                "image/png" -> "public.png"
                "image/gif" -> "com.compuserve.gif"
                "image/webp" -> "org.webmproject.webp"
                "image/svg+xml" -> "public.svg-image"
                "image/heic" -> "public.heic"
                "image/heif" -> "public.heif"
                "image/tiff" -> "public.tiff"
                "image/bmp" -> "com.microsoft.bmp"
                else -> return@mapNotNull null
            }
            mapOf(type to image.bytes.toNSData())
        }
    }
    val prompt = mapOf("public.utf8-plain-text" to textForCopies(items.size).encodeToByteArray().toNSData())
    UIPasteboard.generalPasteboard.items = listOf(prompt) + items
    return items.size
}

internal actual fun platformCopyCdzPlainText(text: String) {
    UIPasteboard.generalPasteboard.string = text
}
