package ru.mesh.expressive.feature.cdz

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.ClipboardOwner
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import java.nio.file.Files

internal actual suspend fun platformSaveCdzImagesToGallery(
    images: List<PreparedCdzImage>,
): Int = withContext(Dispatchers.IO) {
    val home = System.getProperty("user.home").orEmpty()
    val dir = File(File(home, "Pictures"), "MeshExpressive").apply { mkdirs() }
    val ts = System.currentTimeMillis()
    var saved = 0
    images.forEachIndexed { idx, img ->
        runCatching {
            if (img.bytes.isEmpty()) return@runCatching
            val out = File(dir, "cdz_${ts}_${idx + 1}_${img.fileName}")
            out.writeBytes(img.bytes)
            saved++
        }
    }
    saved
}

// A single transferable lets text fields paste the prompt and file-aware
// targets paste all the images. Keep the files only while the clipboard owns them.
private class CdzDesktopClipboard(
    private val prompt: String,
    private val files: List<File>
) : Transferable, ClipboardOwner {
    override fun getTransferDataFlavors(): Array<DataFlavor> =
        if (files.isEmpty()) arrayOf(DataFlavor.stringFlavor)
        else arrayOf(DataFlavor.javaFileListFlavor, DataFlavor.stringFlavor)

    override fun isDataFlavorSupported(flavor: DataFlavor): Boolean = flavor in transferDataFlavors

    override fun getTransferData(flavor: DataFlavor): Any = when {
        flavor == DataFlavor.stringFlavor -> prompt
        flavor == DataFlavor.javaFileListFlavor && files.isNotEmpty() -> files.toList()
        else -> throw UnsupportedFlavorException(flavor)
    }

    override fun lostOwnership(clipboard: Clipboard, contents: Transferable) {
        files.forEach { it.delete() }
    }
}

internal actual suspend fun platformCopyCdzImagesAndTextToClipboard(
    textForCopies: (Int) -> String,
    images: List<PreparedCdzImage>,
): Int = copyToDesktopClipboard(Toolkit.getDefaultToolkit().systemClipboard, textForCopies, images)

internal suspend fun copyToDesktopClipboard(
    clipboard: Clipboard,
    textForCopies: (Int) -> String,
    images: List<PreparedCdzImage>
): Int {
    val files = mutableListOf<File>()
    var published = false
    try {
        withContext(Dispatchers.IO) {
            for (image in images) {
                if (image.bytes.isEmpty()) continue
                val extension = image.fileName.substringAfterLast('.', "jpg").filter { it.isLetterOrDigit() }
                val file = try {
                    Files.createTempFile("mesh-cdz-", ".$extension").toFile()
                } catch (_: Exception) {
                    continue
                }
                try {
                    file.deleteOnExit()
                    file.writeBytes(image.bytes)
                    files += file
                } catch (_: Exception) {
                    file.delete()
                }
            }
        }
        val payload = CdzDesktopClipboard(textForCopies(files.size), files)
        clipboard.setContents(payload, payload)
        published = true
        return files.size
    } finally {
        if (!published) files.forEach { it.delete() }
    }
}

internal actual fun platformCopyCdzPlainText(text: String) {
    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
}
