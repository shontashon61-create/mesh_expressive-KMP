package ru.mesh.expressive.data.local

import com.russhwolf.settings.Settings
import ru.mesh.expressive.data.ai.AiEndpoint
import ru.mesh.expressive.data.ai.AiEndpointConfig
import ru.mesh.expressive.data.ai.AiEndpointStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** No NSUserDefaults, Keychain, network or real account data. */
class ProtectedSessionSettingsTest {
    private val plain = MemorySettings()
    private val vault = MemorySettings()
    private fun session() = SessionManager(plain, vault)

    @Test
    fun verifiesAllLegacyValuesBeforeDeletingAny() {
        sessionSecretKeys.forEach { plain.putString(it, "synthetic:" + it) }
        plain.putString("theme_mode", "DARK")
        val verified = mutableSetOf<String>()
        vault.onRead = { verified.add(it) }
        plain.beforeRemove = { if (it in sessionSecretKeys) assertTrue(verified.containsAll(sessionSecretKeys)) }

        val first = session()
        assertTrue(first.isLoggedIn)
        assertFalse(first.storageError.value)
        assertEquals("synthetic:auth_cookies", first.authCookies)
        assertEquals("synthetic:epgu_session_id", first.epguSessionId)
        assertEquals("synthetic:ai_endpoints_json", first.aiEndpointsJson)
        assertEquals("synthetic:oauth_client_secret_po", first.oauthClientSecretPo)
        assertTrue(plain.keys.intersect(sessionSecretKeys).isEmpty())
        assertEquals("DARK", first.themeMode)

        plain.putString("auth_token", "obsolete")
        assertEquals("synthetic:auth_token", session().jwtToken)
        assertFalse(plain.hasKey("auth_token"))
    }

    @Test
    fun oldRefreshStateMigrationStillWorksWithoutPlaintext() {
        plain.putString("epgu_session_id", "synthetic")
        plain.putString("oauth_state", "new-state")
        assertEquals("new-state", session().epguRefreshState)
        assertEquals("new-state", session().epguRefreshState)
        assertTrue(plain.keys.intersect(sessionSecretKeys).isEmpty())
    }

    @Test
    fun droppedMigrationWriteRequiresNewLoginAndNeverUsesPlaintext() {
        plain.putString("auth_token", "synthetic")
        plain.putString("auth_cookies", "test=1")
        vault.ignoreWrite = "auth_cookies"
        val first = session()
        assertFalse(first.isLoggedIn)
        assertTrue(first.storageError.value)
        assertNull(first.authCookies)
        assertTrue(plain.keys.intersect(sessionSecretKeys).isEmpty())
        assertTrue(vault.keys.isEmpty())
        first.dismissStorageError()
        assertFalse(first.storageError.value)
        assertFalse(session().isLoggedIn)
    }

    @Test
    fun interruptedMigrationCannotBeReplayed() {
        plain.putString("mesh_keychain_generation_v1", "blocked")
        plain.putString("auth_token", "old")
        vault.putString("auth_cookies", "partial")
        val first = session()
        assertTrue(first.storageError.value)
        assertFalse(first.isLoggedIn)
        assertTrue(plain.keys.intersect(sessionSecretKeys).isEmpty())
        assertTrue(vault.keys.isEmpty())
        assertFalse(session().isLoggedIn)
    }

    @Test
    fun lockedReadIsNotAPlaintextFallbackAndDoesNotDeleteLogin() {
        val first = session()
        first.authToken = "synthetic"
        plain.putString("auth_token", "obsolete")
        vault.locked = true
        assertNull(first.authToken)
        assertTrue(first.storageError.value)
        vault.locked = false
        assertEquals("synthetic", first.authToken)
        assertEquals("synthetic", session().authToken)
        assertFalse(plain.hasKey("auth_token"))
    }

    @Test
    fun logoutRevokesFailedDeletionsAndRetriesWhenUnlocked() {
        val first = session()
        first.authToken = "synthetic"
        first.authCookies = "test=1"
        first.aiEndpointsJson = "synthetic-ai"
        vault.locked = true
        first.logout()
        assertTrue(first.storageError.value)
        assertFalse(first.isLoggedIn)
        assertTrue(vault.hasKey("auth_token"))
        assertFalse(session().isLoggedIn)
        vault.locked = false
        assertNull(first.authToken)
        val recovered = session()
        assertFalse(recovered.isLoggedIn)
        assertNull(recovered.aiEndpointsJson)
        assertTrue(vault.keys.isEmpty())
        recovered.authToken = "fresh"
        assertEquals("fresh", session().authToken)
    }

    @Test
    fun logoutAndClearInvalidateLateWritesAndRemoveAllSecrets() {
        val first = session()
        val before = first.sessionVersion
        assertTrue(first.withCurrentSession(before) {
            first.jwtToken = "synthetic"
            first.authCookies = "a=1\nb=2"
            first.oauthClientSecret = "synthetic-client"
            first.oauthClientSecretPo = "synthetic-other"
            first.epguRefreshToken = "synthetic-refresh"
            first.aiEndpointsJson = "synthetic-config"
            first.themeMode = "DARK"
        })
        assertEquals("a=1\nb=2", session().authCookies)
        assertTrue(plain.keys.intersect(sessionSecretKeys).isEmpty())
        first.logout()
        assertFalse(first.withCurrentSession(before) { first.jwtToken = "stale" })
        assertTrue(vault.keys.isEmpty())
        assertFalse(session().isLoggedIn)
        assertEquals("DARK", first.themeMode)
        val afterLogout = first.sessionVersion
        first.authToken = "new"
        first.clear()
        assertFalse(first.withCurrentSession(afterLogout) { first.jwtToken = "stale" })
        assertTrue(vault.keys.isEmpty())
        assertFalse(session().isLoggedIn)
        assertFalse(plain.hasKey("theme_mode"))
    }

    @Test
    fun reinstallDoesNotReviveOrphanedCredentials() {
        session().authToken = "synthetic"
        plain.clear()
        assertFalse(session().isLoggedIn)
    }

    @Test
    fun aiConfigUsesOnlyTheVaultAndNeverReportsADroppedWriteAsSaved() {
        val first = session()
        val store = AiEndpointStore(first)
        val endpoint = AiEndpoint("sample", "test", "https://example.invalid", "synthetic", "example")
        val config = AiEndpointConfig(listOf(endpoint), endpoint.id)
        assertEquals(config, store.save(config))
        assertEquals(config, AiEndpointStore(session()).load())
        assertFalse(plain.hasKey("ai_endpoints_json"))
        vault.ignoreWrite = "ai_endpoints_json"
        assertTrue(store.upsert(endpoint.copy(apiKey = "replacement")).endpoints.isEmpty())
        assertTrue(first.storageError.value)
        assertFalse(plain.hasKey("ai_endpoints_json"))
    }

    @Test
    fun failedBatchDiscardsLaterWritesEvenIfTheVaultRecovers() {
        val first = session()
        val version = first.sessionVersion
        vault.ignoreWrite = "mos_refresh_token"
        assertFalse(first.withCurrentSession(version) {
            first.authToken = "part-one"
            first.mosRefreshToken = "write-lost"
            first.authCookies = "part-three"
        })
        assertTrue(first.storageError.value)
        assertFalse(first.isLoggedIn)
        assertTrue(vault.keys.isEmpty())
        assertNull(session().authCookies)
    }

    @Test
    fun refusedTombstoneAndLockedVaultCannotReopenTheOldGeneration() {
        val first = session()
        first.authToken = "synthetic"
        plain.ignoreWrite = "mesh_keychain_generation_v1"
        vault.locked = true
        first.logout()
        assertTrue(first.storageError.value)
        assertFalse(first.isLoggedIn)
        plain.ignoreWrite = null
        vault.locked = false
        assertFalse(session().isLoggedIn)
        assertTrue(vault.keys.isEmpty())
    }

    @Test
    fun unrelatedPreferencesRetainExistingPlatformBehavior() {
        val first = SessionManager(plain, null)
        first.jwtToken = "synthetic"
        first.themeMode = "LIGHT"
        assertEquals("synthetic", plain.getStringOrNull("auth_token"))
        first.logout()
        assertNull(first.jwtToken)
        assertEquals("LIGHT", first.themeMode)
    }
}

internal class MemorySettings : Settings {
    private val values = mutableMapOf<String, Any>()
    var locked = false
    var ignoreWrite: String? = null
    var beforeRemove: (String) -> Unit = {}
    var onRead: (String) -> Unit = {}
    override val keys: Set<String> get() = values.keys.toSet()
    override val size get() = values.size
    override fun clear() { values.clear() }
    override fun remove(key: String) {
        check(!locked)
        beforeRemove(key)
        values.remove(key)
    }
    override fun hasKey(key: String) = values.containsKey(key)
    override fun putString(key: String, value: String) {
        check(!locked)
        if (key != ignoreWrite) values[key] = value
    }
    override fun getStringOrNull(key: String): String? {
        check(!locked)
        onRead(key)
        return values[key] as? String
    }
    override fun getString(key: String, defaultValue: String) = getStringOrNull(key) ?: defaultValue
    override fun putInt(key: String, value: Int) { values[key] = value }
    override fun getIntOrNull(key: String) = values[key] as? Int
    override fun getInt(key: String, defaultValue: Int) = getIntOrNull(key) ?: defaultValue
    override fun putLong(key: String, value: Long) { values[key] = value }
    override fun getLongOrNull(key: String) = values[key] as? Long
    override fun getLong(key: String, defaultValue: Long) = getLongOrNull(key) ?: defaultValue
    override fun putFloat(key: String, value: Float) { values[key] = value }
    override fun getFloatOrNull(key: String) = values[key] as? Float
    override fun getFloat(key: String, defaultValue: Float) = getFloatOrNull(key) ?: defaultValue
    override fun putDouble(key: String, value: Double) { values[key] = value }
    override fun getDoubleOrNull(key: String) = values[key] as? Double
    override fun getDouble(key: String, defaultValue: Double) = getDoubleOrNull(key) ?: defaultValue
    override fun putBoolean(key: String, value: Boolean) { values[key] = value }
    override fun getBooleanOrNull(key: String) = values[key] as? Boolean
    override fun getBoolean(key: String, defaultValue: Boolean) = getBooleanOrNull(key) ?: defaultValue
}
