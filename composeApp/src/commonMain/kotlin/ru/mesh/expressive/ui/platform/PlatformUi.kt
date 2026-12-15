package ru.mesh.expressive.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlin.math.pow
import kotlin.math.roundToLong

class DesktopBackEntry(
    enabled: Boolean,
    var onBack: () -> Unit
) {
    var enabled by mutableStateOf(enabled)
}

class DesktopBackRegistry {
    private val entries = mutableStateListOf<DesktopBackEntry>()

    val canNavigateBack: Boolean
        get() = entries.any { it.enabled }

    fun register(entry: DesktopBackEntry) {
        if (entry !in entries) {
            entries.add(entry)
        }
    }

    fun unregister(entry: DesktopBackEntry) {
        entries.remove(entry)
    }

    fun dispatchBack(): Boolean {
        val target = entries.lastOrNull { it.enabled } ?: return false
        target.onBack()
        return true
    }
}

val LocalDesktopBackRegistry = staticCompositionLocalOf<DesktopBackRegistry?> { null }

@Composable
fun RegisterDesktopBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val registry = LocalDesktopBackRegistry.current ?: return
    val currentOnBack by rememberUpdatedState(onBack)
    val entry = remember { DesktopBackEntry(enabled, currentOnBack) }
    SideEffect {
        entry.enabled = enabled
        entry.onBack = currentOnBack
    }
    DisposableEffect(registry, entry) {
        registry.register(entry)
        onDispose { registry.unregister(entry) }
    }
}

val LocalContentBottomPadding = staticCompositionLocalOf { 120.dp }

@Composable
fun platformContentBottomPadding(): Dp = LocalContentBottomPadding.current

data class PickedFile(
    val name: String,
    val bytes: ByteArray,
    val mimeType: String
)

object PlatformMessages {
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun emit(message: String) {
        _messages.tryEmit(message)
    }
}

@Composable
expect fun InitPlatformUi()

expect fun showPlatformToast(message: String)

expect fun openExternalUrl(url: String)

@Composable
expect fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit)

@Composable
expect fun rememberImagePickerLauncher(onPicked: (pathOrUri: String?) -> Unit): () -> Unit

@Composable
expect fun rememberFilePickerLauncher(onPicked: (PickedFile?) -> Unit): () -> Unit

expect fun isAndroidPlatform(): Boolean

expect fun isDesktopPlatform(): Boolean

expect fun decodeImageBitmap(bytes: ByteArray): ImageBitmap?

fun formatDecimal(value: Double, decimals: Int = 2): String {
    if (value.isNaN() || value.isInfinite()) return "0.00"
    val factor = 10.0.pow(decimals)
    val rounded = (value * factor).roundToLong()
    val sign = if (rounded < 0) "-" else ""
    val absVal = kotlin.math.abs(rounded)
    val intPart = absVal / factor.toLong()
    val fracPart = (absVal % factor.toLong()).toString().padStart(decimals, '0')
    return if (decimals <= 0) "$sign$intPart" else "$sign$intPart.$fracPart"
}
