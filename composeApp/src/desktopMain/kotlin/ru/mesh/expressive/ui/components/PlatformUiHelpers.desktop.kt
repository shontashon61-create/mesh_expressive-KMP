package ru.mesh.expressive.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import ru.mesh.expressive.ui.platform.PlatformMessages
import ru.mesh.expressive.ui.platform.RegisterDesktopBackHandler
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    RegisterDesktopBackHandler(enabled = enabled, onBack = onBack)
}

@Composable
actual fun isPlatformImeVisible(): Boolean = false

@Composable
actual fun rememberPlatformToast(): (String) -> Unit {
    return remember { { message: String -> PlatformMessages.emit(message) } }
}

@Composable
actual fun rememberPlatformImagePicker(onPicked: (String?) -> Unit): () -> Unit {
    return remember(onPicked) {
        {
            val dialog = FileDialog(null as Frame?, "Выберите изображение", FileDialog.LOAD)
            dialog.setFilenameFilter { _, name ->
                val lower = name.lowercase()
                lower.endsWith(".png") || lower.endsWith(".jpg") ||
                    lower.endsWith(".jpeg") || lower.endsWith(".webp")
            }
            dialog.isVisible = true
            val dir = dialog.directory
            val file = dialog.file
            if (dir != null && file != null) {
                onPicked(File(dir, file).absolutePath)
            } else {
                onPicked(null)
            }
        }
    }
}

@Composable
actual fun rememberPlatformCameraLauncher(onCaptured: (String?) -> Unit): () -> Unit {
    return remember(onCaptured) { { onCaptured(null) } }
}

@Composable
actual fun rememberBrokenCameraJpegProvider(): () -> String? {
    return remember { { null } }
}
