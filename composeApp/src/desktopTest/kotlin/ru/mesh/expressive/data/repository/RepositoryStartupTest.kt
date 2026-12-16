package ru.mesh.expressive.data.repository

import com.russhwolf.settings.PreferencesSettings
import com.russhwolf.settings.Settings
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.model.StudentProfile

class RepositoryStartupTest {
    @Test fun startupRestoresCacheButDoesNotFetchUntilTheOwnerAsks() {
        val prefs = Preferences.userRoot().node("mesh-startup-" + UUID.randomUUID())
        try {
            val attempts = AtomicInteger()
            val refresh = CountDownLatch(1)
            val settings = object : Settings by PreferencesSettings(prefs) {
                override fun getStringOrNull(key: String): String? {
                    if (key != "auth_token") return prefs.get(key, null)
                    // Only the startup isLoggedIn check succeeds. All refreshes stop before I/O.
                    if (attempts.incrementAndGet() == 1) return "fixture"
                    refresh.countDown()
                    return null
                }
            }
            val session = SessionManager(settings)
            session.cachedProfile = StudentProfile(id = "cached")
            val repo = MeshRepository(session)
            assertEquals("cached", repo.studentProfile.value.id)
            assertFalse(refresh.await(500, TimeUnit.MILLISECONDS))
            runBlocking { repo.fetchRemoteData(forceRefresh = true) }
            assertEquals(2, attempts.get())
        } finally {
            prefs.removeNode()
        }
    }
}
