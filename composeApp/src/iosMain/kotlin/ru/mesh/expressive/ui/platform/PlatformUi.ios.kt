package ru.mesh.expressive.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image
import ru.mesh.expressive.util.platformOpenUrl

@Composable
actual fun InitPlatformUi() {
    // No-op on iOS
}

actual fun showPlatformToast(message: String) {
    PlatformMessages.emit(message)
}

actual fun openExternalUrl(url: String) {
    if (!platformOpenUrl(url)) PlatformMessages.emit("Некорректная ссылка")
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    IosBackHandlerEffect(enabled, onBack)
}

@Composable
actual fun rememberImagePickerLauncher(onPicked: (pathOrUri: String?) -> Unit): () -> Unit {
    return remember(onPicked) { { launchIosPhotoPicker(onPicked) } }
}

@Composable
actual fun rememberFilePickerLauncher(onPicked: (PickedFile?) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val reader = remember(scope) { DocumentReader(scope) }
    return {
        reader.cancel()
        launchIosDocumentPicker { url ->
            if (url == null) onPicked(null)
            else reader.load(onPicked) { readIosPickedFile(url, DOCUMENT_READ_LIMIT) }
        }
    }
}

actual fun isAndroidPlatform(): Boolean = false

actual fun isDesktopPlatform(): Boolean = false

actual fun decodeImageBitmap(bytes: ByteArray): ImageBitmap? = runCatching {
    Image.makeFromEncoded(bytes).toComposeImageBitmap()
}.getOrNull()
