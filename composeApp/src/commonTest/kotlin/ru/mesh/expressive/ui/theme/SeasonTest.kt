package ru.mesh.expressive.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.*

class SeasonTest {
    @Test
    fun optInSurvivesRestartWithoutChangingPersonalization() {
        val old = mapOf("is_snow_enabled" to true, "is_amoled_dark" to true)
        val store = old.toMutableMap()
        fun boot() = SeasonPreferences({ key, default -> store[key] ?: default }, { key, value -> store[key] = value })
        val first = boot()
        assertFalse(first.winter)
        assertFalse(first.animateWelcome(false))
        assertEquals(old, store)
        first.choose(true)
        assertTrue(boot().winter)
        assertTrue(boot().animateWelcome(false))
        assertFalse(boot().animateWelcome(true))
        assertTrue(boot().motion)
        boot().allowMotion(false)
        assertFalse(boot().animateWelcome(false))
        boot().choose(false)
        assertFalse(boot().winter)
        boot().choose(true)
        assertFalse(boot().motion)
        assertTrue(boot().winter)
        boot().allowMotion(true)
        assertTrue(boot().animateWelcome(false))
        assertEquals(old, store.filterKeys { it in old })
    }

    @Test
    fun textContrastOnWinterSurfaces() {
        fun check(a: Color, b: Color) {
            val x = a.luminance()
            val y = b.luminance()
            assertTrue((maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f) >= 4.5f, "$a on $b")
        }
        for (dark in listOf(false, true)) with(winterColors(dark)) {
            for (bg in listOf(background, surface, surfaceContainer, surfaceContainerHighest, surfaceVariant)) {
                check(onSurface, bg)
                check(onSurfaceVariant, bg)
                check(primary, bg)
            }
            check(onPrimary, primary)
            check(onSecondary, secondary)
            check(onTertiary, tertiary)
            check(onPrimaryContainer, primaryContainer)
            check(onSecondaryContainer, secondaryContainer)
            check(onTertiaryContainer, tertiaryContainer)
        }
    }
}
