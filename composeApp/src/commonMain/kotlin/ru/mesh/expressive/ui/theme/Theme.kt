package ru.mesh.expressive.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

private val LightColorScheme = lightColorScheme(
    primary = MdPrimaryLight,
    onPrimary = MdOnPrimaryLight,
    primaryContainer = MdPrimaryContainerLight,
    onPrimaryContainer = MdOnPrimaryContainerLight,
    secondary = MdSecondaryLight,
    onSecondary = MdOnSecondaryLight,
    secondaryContainer = MdSecondaryContainerLight,
    onSecondaryContainer = MdOnSecondaryContainerLight,
    tertiary = MdTertiaryLight,
    onTertiary = MdOnTertiaryLight,
    tertiaryContainer = MdTertiaryContainerLight,
    onTertiaryContainer = MdOnTertiaryContainerLight,
    surface = MdSurfaceLight,
    onSurface = MdOnSurfaceLight,
    surfaceVariant = MdSurfaceVariantLight,
    onSurfaceVariant = MdOnSurfaceVariantLight,
    surfaceContainer = MdSurfaceContainerLight,
    surfaceContainerHigh = MdSurfaceContainerHighLight,
    surfaceContainerHighest = MdSurfaceContainerHighestLight,
    surfaceContainerLow = MdSurfaceContainerLowLight,
    surfaceContainerLowest = MdSurfaceContainerLowestLight
)

private val DarkColorScheme = darkColorScheme(
    primary = MdPrimaryDark,
    onPrimary = MdOnPrimaryDark,
    primaryContainer = MdPrimaryContainerDark,
    onPrimaryContainer = MdOnPrimaryContainerDark,
    secondary = MdSecondaryDark,
    onSecondary = MdOnSecondaryDark,
    secondaryContainer = MdSecondaryContainerDark,
    onSecondaryContainer = MdOnSecondaryContainerDark,
    tertiary = MdTertiaryDark,
    onTertiary = MdOnTertiaryDark,
    tertiaryContainer = MdTertiaryContainerDark,
    onTertiaryContainer = MdOnTertiaryContainerDark,
    surface = MdSurfaceDark,
    onSurface = MdOnSurfaceDark,
    surfaceVariant = MdSurfaceVariantDark,
    onSurfaceVariant = MdOnSurfaceVariantDark,
    surfaceContainer = MdSurfaceContainerDark,
    surfaceContainerHigh = MdSurfaceContainerHighDark,
    surfaceContainerHighest = MdSurfaceContainerHighestDark,
    surfaceContainerLow = MdSurfaceContainerLowDark,
    surfaceContainerLowest = MdSurfaceContainerLowestDark
)

private val MonochromeLightColorScheme = lightColorScheme(
    primary = Color(0xFF111111),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE5E5E5),
    onPrimaryContainer = Color(0xFF111111),
    secondary = Color(0xFF4A4A4A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8E8E8),
    onSecondaryContainer = Color(0xFF202020),
    tertiary = Color(0xFF555555),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFECECEC),
    onTertiaryContainer = Color(0xFF202020),
    background = Color(0xFFF7F7F7),
    surface = Color.White,
    onSurface = Color(0xFF111111),
    surfaceVariant = Color(0xFFEAEAEA),
    onSurfaceVariant = Color(0xFF484848),
    surfaceContainer = Color(0xFFF0F0F0),
    surfaceContainerHigh = Color(0xFFE8E8E8),
    surfaceContainerHighest = Color(0xFFDFDFDF),
    surfaceContainerLow = Color(0xFFF5F5F5),
    surfaceContainerLowest = Color.White
)

private val MonochromeDarkColorScheme = darkColorScheme(
    primary = Color.White,
    onPrimary = Color(0xFF111111),
    primaryContainer = Color(0xFF353535),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFFCACACA),
    onSecondary = Color(0xFF202020),
    secondaryContainer = Color(0xFF303030),
    onSecondaryContainer = Color(0xFFECECEC),
    tertiary = Color(0xFFBDBDBD),
    onTertiary = Color(0xFF202020),
    tertiaryContainer = Color(0xFF383838),
    onTertiaryContainer = Color(0xFFECECEC),
    background = Color.Black,
    surface = Color.Black,
    onSurface = Color(0xFFF2F2F2),
    surfaceVariant = Color(0xFF242424),
    onSurfaceVariant = Color(0xFFCACACA),
    surfaceContainer = Color(0xFF111111),
    surfaceContainerHigh = Color(0xFF1A1A1A),
    surfaceContainerHighest = Color(0xFF242424),
    surfaceContainerLow = Color(0xFF0B0B0B),
    surfaceContainerLowest = Color.Black
)

private val winterNight by lazy {
    generateM3ColorScheme(Color(0xFF55D8B9), true).copy(
        primary = Color(0xFF89F2CC), onPrimary = Color(0xFF00382D),
        background = Color(0xFF09192E), surface = Color(0xFF09192E),
        surfaceContainerLowest = Color(0xFF061323), surfaceContainerLow = Color(0xFF102641),
        surfaceContainer = Color(0xFF16304C), surfaceContainerHigh = Color(0xFF1F3C58),
        surfaceContainerHighest = Color(0xFF294863), onSurface = Color(0xFFF2F9FF)
    )
}
private val winterDay by lazy {
    generateM3ColorScheme(Color(0xFF007E6E), false).copy(
        background = Color(0xFFF0F8FF), surface = Color(0xFFF0F8FF),
        surfaceContainerLow = Color(0xFFE5F3FF), onSurface = Color(0xFF102641)
    )
}

val LocalIsDarkTheme = staticCompositionLocalOf { false }
const val VISUAL_STYLE_CLASSIC = "CLASSIC"
const val VISUAL_STYLE_MONOCHROME = "MONOCHROME"
const val VISUAL_STYLE_NEW_YEAR = "NEW_YEAR"
val LocalVisualStyle = staticCompositionLocalOf { VISUAL_STYLE_CLASSIC }

@Composable
fun MeshExpressiveTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    amoledDark: Boolean = false,
    visualStyle: String = VISUAL_STYLE_CLASSIC,
    accentId: String = ACCENT_MONET_ID,
    customAccentArgb: Int = 0xFF6750A4.toInt(),
    wallpaperAccentArgb: Int = 0xFF6750A4.toInt(),
    translucentCards: Boolean = false,
    cardAlpha: Float = 0.75f,
    hasWallpaper: Boolean = false,
    appFontId: String = APP_FONT_SYSTEM,
    appFontScale: Float = 1.0f,
    appFontWeightDelta: Int = 0,
    content: @Composable () -> Unit
) {
    val effectiveDarkTheme = darkTheme
    val baseColorScheme = if (visualStyle == VISUAL_STYLE_NEW_YEAR) {
        if (darkTheme) winterNight else winterDay
    } else if (visualStyle == VISUAL_STYLE_MONOCHROME) {
        if (darkTheme) MonochromeDarkColorScheme else MonochromeLightColorScheme
    } else {
        when {
            accentId == ACCENT_MONET_ID -> {
                (if (dynamicColor) platformDynamicColorScheme(darkTheme) else null)
                    ?: if (darkTheme) DarkColorScheme else LightColorScheme
            }
            accentId == ACCENT_WALLPAPER_ID -> generateM3ColorScheme(Color(wallpaperAccentArgb), darkTheme)
            accentId == ACCENT_CUSTOM_ID -> generateM3ColorScheme(Color(customAccentArgb), darkTheme)
            else -> {
                val preset = PRESET_ACCENTS.find { it.id == accentId }
                if (preset != null) {
                    generateM3ColorScheme(preset.seedColor, darkTheme)
                } else {
                    if (darkTheme) DarkColorScheme else LightColorScheme
                }
            }
        }
    }

    val amoledColorScheme = if (effectiveDarkTheme && amoledDark) {
        baseColorScheme.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceDim = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF0A0A0A),
            surfaceContainer = Color(0xFF121212),
            surfaceContainerHigh = Color(0xFF1A1A1A),
            surfaceContainerHighest = Color(0xFF222222),
            surfaceVariant = Color(0xFF161616)
        )
    } else {
        baseColorScheme
    }

    val translucentColorScheme = if (translucentCards) {
        val clampedAlpha = cardAlpha.coerceIn(0.35f, 1f)
        amoledColorScheme.copy(
            surfaceContainerLowest = amoledColorScheme.surfaceContainerLowest.copy(alpha = clampedAlpha),
            surfaceContainerLow = amoledColorScheme.surfaceContainerLow.copy(alpha = clampedAlpha),
            surfaceContainer = amoledColorScheme.surfaceContainer.copy(alpha = clampedAlpha),
            surfaceContainerHigh = amoledColorScheme.surfaceContainerHigh.copy(alpha = clampedAlpha),
            surfaceContainerHighest = amoledColorScheme.surfaceContainerHighest.copy(alpha = clampedAlpha),
            surfaceVariant = amoledColorScheme.surfaceVariant.copy(alpha = clampedAlpha)
        )
    } else {
        amoledColorScheme
    }

    val colorScheme = if (hasWallpaper) {
        translucentColorScheme.copy(
            background = Color.Transparent,
            surface = Color.Transparent
        )
    } else {
        translucentColorScheme
    }

    ApplyPlatformSystemBars(darkTheme = effectiveDarkTheme)

    @OptIn(ExperimentalMaterial3Api::class)
    val customRippleConfiguration = remember(colorScheme.primary) {
        RippleConfiguration(
            color = colorScheme.primary,
            rippleAlpha = RippleAlpha(
                draggedAlpha = 0.08f,
                focusedAlpha = 0.08f,
                hoveredAlpha = 0.06f,
                pressedAlpha = 0.10f
            )
        )
    }

    val fontFamily = appFontFamily(appFontId, appFontWeightDelta)
    val typography = remember(fontFamily, appFontScale, appFontWeightDelta) {
        buildAppTypography(fontFamily, appFontScale, appFontWeightDelta)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    CompositionLocalProvider(
        LocalRippleConfiguration provides customRippleConfiguration,
        LocalIsDarkTheme provides effectiveDarkTheme,
        LocalVisualStyle provides visualStyle
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content
        )
    }
}
