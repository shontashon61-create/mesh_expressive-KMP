package ru.mesh.expressive.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import com.russhwolf.settings.Settings

// An optional layer, not a replacement for the user's saved style or accent.
internal const val VISUAL_STYLE_WINTER = "WINTER"
internal val LocalSeason = staticCompositionLocalOf<SeasonPreferences?> { null }
internal val LocalSeasonReduceMotion = compositionLocalOf { false }

internal class SeasonPreferences(
    read: (String, Boolean) -> Boolean,
    private val write: (String, Boolean) -> Unit
) {
    constructor(store: Settings = Settings()) : this(store::getBoolean, store::putBoolean)

    var winter by mutableStateOf(read(DESIGN, false))
        private set
    var motion by mutableStateOf(read(MOTION, true))
        private set

    fun choose(enabled: Boolean) {
        if (winter == enabled) return
        write(DESIGN, enabled)
        winter = enabled
    }

    fun allowMotion(enabled: Boolean) {
        if (motion == enabled) return
        write(MOTION, enabled)
        motion = enabled
    }

    fun animateWelcome(reduced: Boolean) = winter && motion && !reduced

    private companion object {
        const val DESIGN = "appearance_new_year"
        const val MOTION = "appearance_new_year_motion"
    }
}

private val midnight = darkColorScheme(
    background = Color(0xFF0A1627), onBackground = Color(0xFFF3F8FF),
    surface = Color(0xFF0A1627), onSurface = Color(0xFFF3F8FF),
    surfaceContainerLowest = Color(0xFF07111F), surfaceContainerLow = Color(0xFF112036),
    surfaceContainer = Color(0xFF172A42), surfaceContainerHigh = Color(0xFF1E354F),
    surfaceContainerHighest = Color(0xFF29435D), surfaceVariant = Color(0xFF243E55),
    surfaceTint = Color(0xFFA3EDD7), onSurfaceVariant = Color(0xFFCADCEB),
    surfaceDim = Color(0xFF091728), surfaceBright = Color(0xFF304960),
    primary = Color(0xFF9CEDD2), onPrimary = Color(0xFF062C28),
    primaryContainer = Color(0xFF144940), onPrimaryContainer = Color(0xFFC9FFEA),
    secondary = Color(0xFFFED297), onSecondary = Color(0xFF3B240C),
    secondaryContainer = Color(0xFF58401F), onSecondaryContainer = Color(0xFFFFE9C9),
    tertiary = Color(0xFFB2D6FF), onTertiary = Color(0xFF0B2A46),
    tertiaryContainer = Color(0xFF21476B), onTertiaryContainer = Color(0xFFDFEFFF),
    outline = Color(0xFFA5BACE), outlineVariant = Color(0xFF425974),
    inversePrimary = Color(0xFF006551)
)

private val frost = lightColorScheme(
    background = Color(0xFFEFF6FC), onBackground = Color(0xFF10243B),
    surface = Color(0xFFF6FAFF), onSurface = Color(0xFF10243B),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF0F7FE),
    surfaceContainer = Color(0xFFE6F0FA), surfaceContainerHigh = Color(0xFFDFEAF6),
    surfaceContainerHighest = Color(0xFFD8E5F3), surfaceVariant = Color(0xFFDDEBF6),
    surfaceTint = Color(0xFF006551), onSurfaceVariant = Color(0xFF3B5069),
    surfaceDim = Color(0xFFD8E5F3), surfaceBright = Color.White,
    primary = Color(0xFF00614F), onPrimary = Color.White,
    primaryContainer = Color(0xFFBBF3E2), onPrimaryContainer = Color(0xFF053C31),
    secondary = Color(0xFF824911), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE2BC), onSecondaryContainer = Color(0xFF452500),
    tertiary = Color(0xFF204F7E), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD1E6FF), onTertiaryContainer = Color(0xFF0A2A47),
    outline = Color(0xFF586D82), outlineVariant = Color(0xFFAABFD5),
    inversePrimary = Color(0xFF9CEDD2)
)

internal fun winterColors(dark: Boolean) = if (dark) midnight else frost
