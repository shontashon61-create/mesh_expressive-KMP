package ru.mesh.expressive.ui.components

import ru.mesh.expressive.ui.platform.isAndroidDownloadAvailable
import ru.mesh.expressive.ui.platform.platformOpenAttachment

actual object PlatformFileDownloader {
    actual fun isDownloaded(fileName: String): Boolean = isAndroidDownloadAvailable(fileName)

    actual fun openDownloadedOrUrl(fileName: String, url: String?) {
        platformOpenAttachment(url.orEmpty(), fileName)
    }
}
