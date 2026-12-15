package ru.mesh.expressive.util

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.UIKit.UIApplication
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import ru.mesh.expressive.ui.platform.PlatformMessages

/** Returns whether the request could be queued; the completion reports the OS result. */
internal fun requestIosOpenUrl(url: String, onResult: (Boolean) -> Unit): Boolean {
    val nsUrl = NSURL.URLWithString(url.trim()) ?: return false
    if (nsUrl.scheme.isNullOrBlank()) return false
    dispatch_async(dispatch_get_main_queue()) {
        UIApplication.sharedApplication.openURL(nsUrl, options = emptyMap<Any?, Any>(), completionHandler = onResult)
    }
    return true
}

actual fun platformOpenUrl(url: String): Boolean = requestIosOpenUrl(url) { opened ->
    if (!opened) PlatformMessages.emit("Не удалось открыть ссылку")
}

@OptIn(ExperimentalForeignApi::class)
actual fun platformCreateBrokenCameraJpegUri(bytes: ByteArray): String? {
    return try {
        val path = "${NSTemporaryDirectory()}IMG_broken.jpg"
        val nsData = bytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
        }
        if (nsData.writeToFile(path, atomically = true)) {
            NSURL.fileURLWithPath(path).absoluteString
        } else {
            null
        }
    } catch (_: Exception) {
        null
    }
}
