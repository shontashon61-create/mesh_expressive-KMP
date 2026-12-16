package ru.mesh.expressive.ui.platform

import android.graphics.BitmapFactory
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext

private var appContextRef: Context? = null

@Composable
actual fun InitPlatformUi() {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(context) {
        appContextRef = context
        initAndroidFileOps(context)
    }
}

actual fun showPlatformToast(message: String) {
    PlatformMessages.emit(message)
    val ctx = appContextRef ?: return
    Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
}

actual fun openExternalUrl(url: String) {
    val ctx = appContextRef ?: return
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
    } catch (_: Exception) {}
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    BackHandler(enabled = enabled, onBack = onBack)
}

@Composable
actual fun rememberImagePickerLauncher(onPicked: (pathOrUri: String?) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}
        }
        onPicked(uri?.toString())
    }
    return { launcher.launch("image/*") }
}

@Composable
actual fun rememberFilePickerLauncher(onPicked: (PickedFile?) -> Unit): () -> Unit {
    val resolver = LocalContext.current.applicationContext.contentResolver
    val scope = rememberCoroutineScope()
    val reader = remember(scope) { DocumentReader(scope) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            onPicked(null)
        } else {
            reader.load(onPicked) {
                resolver.readPickedFile(
                    uri, DOCUMENT_READ_LIMIT, "file_${System.currentTimeMillis()}", "application/octet-stream"
                )
            }
        }
    }
    return {
        reader.cancel()
        launcher.launch(arrayOf("*/*"))
    }
}

actual fun isAndroidPlatform(): Boolean = true

actual fun isDesktopPlatform(): Boolean = false

actual fun decodeImageBitmap(bytes: ByteArray): ImageBitmap? = runCatching {
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}.getOrNull()
