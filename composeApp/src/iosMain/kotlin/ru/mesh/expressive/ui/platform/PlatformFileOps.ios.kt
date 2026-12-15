package ru.mesh.expressive.ui.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import ru.mesh.expressive.util.requestIosOpenUrl
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPCookieStorage
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import ru.mesh.expressive.data.local.SessionManager

actual suspend fun platformDownloadFile(
    url: String,
    suggestedFileName: String,
    sessionManager: SessionManager?,
    openAfterDownload: Boolean
): PlatformDownloadResult {
    // iOS delegates these links to the system. Never report success as a local download.
    if (url.isBlank()) return PlatformDownloadResult.Error("Нет ссылки на файл")
    val opened = suspendCancellableCoroutine<Boolean> { continuation ->
        val queued = requestIosOpenUrl(url) { ok ->
            if (continuation.isActive) continuation.resume(ok)
        }
        if (!queued) continuation.resume(false)
    }
    return if (opened) PlatformDownloadResult.OpenedExternally
    else PlatformDownloadResult.Error("Не удалось открыть ссылку на файл")
}

actual fun platformOpenAttachment(url: String, fileName: String) {
    if (url.isNotBlank()) {
        openExternalUrl(url)
    }
}

actual fun platformGetDownloadedFileNames(): Set<String> = emptySet()

actual suspend fun platformReadBytesFromUriOrPath(uriOrPath: String): Pair<String, Pair<String, ByteArray>>? =
    withContext(Dispatchers.Default) {
        val url = if (uriOrPath.startsWith("file://", ignoreCase = true)) {
            NSURL.URLWithString(uriOrPath)
        } else {
            NSURL.fileURLWithPath(uriOrPath)
        } ?: return@withContext null
        val data = NSData.dataWithContentsOfURL(url) ?: return@withContext null
        val bytes = data.toByteArray().takeIf { it.isNotEmpty() } ?: return@withContext null
        val fileName = url.lastPathComponent?.takeIf { it.isNotBlank() } ?: "file"
        val extension = url.pathExtension?.takeIf { it.isNotBlank() }
            ?: fileName.substringAfterLast('.', "")
        fileName to (iosMimeTypeForExtension(extension) to bytes)
    }

// Was a no-op on iOS: after logout the old MESH / Gosuslugi web session stayed in the
// cookie stores and could be picked up by the next login or web view.
actual fun platformClearWebCookies() {
    val storage = NSHTTPCookieStorage.sharedHTTPCookieStorage
    storage.cookies?.forEach { item ->
        (item as? NSHTTPCookie)?.let { storage.deleteCookie(it) }
    }
    dispatch_async(dispatch_get_main_queue()) {
        WKWebsiteDataStore.defaultDataStore().removeDataOfTypes(
            WKWebsiteDataStore.allWebsiteDataTypes(),
            modifiedSince = NSDate.dateWithTimeIntervalSince1970(0.0),
            completionHandler = {}
        )
    }
}
