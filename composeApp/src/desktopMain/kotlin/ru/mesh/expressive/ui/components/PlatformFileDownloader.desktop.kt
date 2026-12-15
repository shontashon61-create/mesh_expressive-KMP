package ru.mesh.expressive.ui.components

import ru.mesh.expressive.ui.platform.platformOpenAttachment
import ru.mesh.expressive.ui.platform.safeAttachmentName
import java.io.File

actual object PlatformFileDownloader {
    actual fun isDownloaded(fileName: String): Boolean {
        val dir = File(System.getProperty("user.home"), "Downloads/MeshExpressive")
        return File(dir, safeAttachmentName(fileName)).isFile
    }

    actual fun openDownloadedOrUrl(fileName: String, url: String?) {
        platformOpenAttachment(url.orEmpty(), fileName)
    }
}
