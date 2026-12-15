package ru.mesh.expressive.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal var platformAppContext: Context? = null

fun initAndroidPlatformUtils(context: Context) {
    platformAppContext = context.applicationContext
}

actual fun platformOpenUrl(url: String): Boolean {
    val ctx = platformAppContext ?: return false
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        ctx.startActivity(intent)
        true
    } catch (_: Exception) {
        Toast.makeText(ctx, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show()
        false
    }
}

actual fun platformCreateBrokenCameraJpegUri(bytes: ByteArray): String? {
    val ctx = platformAppContext ?: return null
    return try {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(File(ctx.cacheDir, "camera").apply { mkdirs() }, "IMG_${timestamp}.jpg")
        file.writeBytes(bytes)
        FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file).toString()
    } catch (_: Exception) {
        null
    }
}
