package ru.mesh.expressive.util

import java.awt.Desktop
import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun desktopBrowserUri(url: String): URI? {
    val parsed = runCatching { URI(url) }.getOrNull() ?: return null
    if (parsed.scheme?.lowercase() !in setOf("https", "http") ||
        parsed.host.isNullOrBlank() || parsed.userInfo != null) return null
    return parsed
}

actual fun platformOpenUrl(url: String): Boolean {
    val parsed = desktopBrowserUri(url) ?: return false
    try {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(parsed)
            return true
        }
    } catch (_: Exception) {
        // A system association may not exist; keep the UI on the current screen.
    }
    val os = System.getProperty("os.name").orEmpty().lowercase()
    // Never use a command interpreter for browser URLs. Windows has no safe
    // synchronous fallback here.
    if (os.startsWith("windows")) return false
    val href = parsed.toASCIIString()
    val openers = if (os.contains("mac")) listOf(listOf("open", href))
                 else listOf(listOf("xdg-open", href), listOf("gio", "open", href))
    return openers.any { cmd ->
        runCatching {
            val process = ProcessBuilder(cmd)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            // If the process exits synchronously, it must report success.
            !process.waitFor(250, java.util.concurrent.TimeUnit.MILLISECONDS) || process.exitValue() == 0
        }.getOrDefault(false)
    }
}

actual fun platformCreateBrokenCameraJpegUri(bytes: ByteArray): String? {
    return try {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val tempDir = File(System.getProperty("java.io.tmpdir") ?: "/tmp")
        val file = File(tempDir, "IMG_${timestamp}.jpg")
        file.writeBytes(bytes)
        file.toURI().toString()
    } catch (_: Exception) {
        null
    }
}
