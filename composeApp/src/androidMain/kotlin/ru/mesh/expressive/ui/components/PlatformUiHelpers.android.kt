package ru.mesh.expressive.ui.components

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    BackHandler(enabled = enabled, onBack = onBack)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
actual fun isPlatformImeVisible(): Boolean = WindowInsets.isImeVisible

@Composable
actual fun rememberPlatformToast(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { message: String ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
actual fun rememberPlatformImagePicker(onPicked: (String?) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        onPicked(uri?.toString())
    }
    return remember(launcher) {
        { launcher.launch("image/*") }
    }
}

@Composable
actual fun rememberPlatformCameraLauncher(onCaptured: (String?) -> Unit): () -> Unit {
    val context = LocalContext.current
    val latestCapture = rememberUpdatedState(onCaptured)
    var pendingUriStr by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingUriStr
        pendingUriStr = null
        if (success && uri != null) {
            onCaptured(uri)
        } else {
            onCaptured(null)
        }
    }
    return remember(context, launcher) {
        {
            try {
                val dir = File(context.cacheDir, "camera").apply { mkdirs() }
                val tempFile = File.createTempFile("IMG_", ".jpg", dir)
                val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", tempFile)
                pendingUriStr = uri.toString()
                launcher.launch(uri)
            } catch (_: Exception) {
                pendingUriStr = null
                latestCapture.value(null)
                Toast.makeText(context, "Не удалось открыть камеру", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

@Composable
actual fun rememberBrokenCameraJpegProvider(): () -> String? {
    val context = LocalContext.current
    return remember(context) {
        {
            val tempFile = File(File(context.cacheDir, "camera").apply { mkdirs() }, "BROKEN_IMG_${System.currentTimeMillis()}.jpg")
            tempFile.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x00, 0x00))
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                tempFile
            ).toString()
        }
    }
}
