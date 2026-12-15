package ru.mesh.expressive.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo

actual fun extractWallpaperSeedColor(path: String?): Color? = null

@Composable
actual fun platformDynamicColorScheme(darkTheme: Boolean): ColorScheme? = null

@Composable
actual fun ApplyPlatformSystemBars(darkTheme: Boolean) = Unit

@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun rememberScreenHeightPx(): Float {
    val height = LocalWindowInfo.current.containerSize.height
    return if (height > 0) height.toFloat() else 2400f
}
