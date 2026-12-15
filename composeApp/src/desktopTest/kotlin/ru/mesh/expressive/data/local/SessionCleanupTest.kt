package ru.mesh.expressive.data.local

import com.russhwolf.settings.PreferencesSettings
import java.util.UUID
import java.util.prefs.Preferences
import ru.mesh.expressive.data.model.SoftSkillsPeriodsCache
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SessionCleanupTest {
    @Test fun logoutRemovesPrivateStateButKeepsUiPreferences() {
        val prefs = Preferences.userRoot().node("mesh-logout-${UUID.randomUUID()}")
        try {
            val session = SessionManager(PreferencesSettings(prefs))
            session.authToken = "test-token"
            session.authCookies = "test-cookie=123"
            session.selectedChildId = "42"
            session.epguAccessToken = "test-epgu-token"
            session.cachedSoftSkillsPeriods = SoftSkillsPeriodsCache("fixture", 1L, "2026–2027", emptyList())
            session.putCdzRaw("cdz_draft_42_example_7", """{"1":{"text":"draft"}}""")
            session.putCdzRaw("cdz_draft_42_example_7_saved", "1")
            session.putCdzRaw("cdz_history_42_example", "[7]")
            session.putCdzRaw("cdz_auto_solve_duration_min", "5")

            session.logout()

            assertFalse(session.isLoggedIn)
            assertNull(session.authCookies)
            assertNull(session.selectedChildId)
            assertNull(session.epguAccessToken)
            assertNull(session.cachedSoftSkillsPeriods)
            assertNull(session.getCdzRaw("cdz_draft_42_example_7"))
            assertNull(session.getCdzRaw("cdz_draft_42_example_7_saved"))
            assertNull(session.getCdzRaw("cdz_history_42_example"))
            assertEquals("5", session.getCdzRaw("cdz_auto_solve_duration_min"))
        } finally {
            prefs.removeNode()
        }
    }
}
