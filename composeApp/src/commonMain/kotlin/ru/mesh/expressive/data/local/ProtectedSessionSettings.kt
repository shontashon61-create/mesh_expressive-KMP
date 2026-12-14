package ru.mesh.expressive.data.local

import com.russhwolf.settings.Settings
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** null is only for platforms whose storage policy is unchanged. Never downgrade on iOS. */
internal expect fun platformSessionKeychain(): Settings?
internal expect fun <T> withSessionStorageLock(block: () -> T): T

/** All protected values in SessionManager are Strings. Never enumerate or clear the system keychain. */
internal val sessionSecretKeys = setOf(
    "auth_token", "auth_cookies", "mos_id_session", "mos_access_token", "mos_refresh_token",
    "mesh_refresh_token", "oauth_code_verifier", "oauth_state", "oauth_client_id",
    "oauth_client_secret", "oauth_client_id_po", "oauth_client_secret_po",
    "oauth_client_device_type", "oauth_client_device_type_po", "epgu_user_id", "epgu_session_id",
    "epgu_access_token", "epgu_refresh_token", "epgu_ent_token", "epgu_device_id",
    "epgu_student_id", "epgu_refresh_state", "epgu_time_marker", "epgu_client_secret",
    "epgu_role", "epgu_mdm_id", "ai_endpoints_json", "cached_college_student_card_qr"
)

/**
 * The public marker is an installation/session label, NOT a key. Only the Keychain holds secrets.
 * Deleting or changing the label makes orphaned records unreadable by this app. This also covers
 * a reinstall where Keychain records may survive removal of the preferences. All mutations share
 * the logout lock. Callers must also guard asynchronous responses via withCurrentSession.
 */
internal class ProtectedSessionSettings(
    private val ordinary: Settings,
    private val keychain: Settings,
    private val onError: () -> Unit,
    private val onInvalidate: () -> Unit,
    private val canCommit: () -> Boolean
) : Settings by ordinary {
    private companion object {
        const val MARKER = "mesh_keychain_generation_v1"
        const val BLOCKED = "blocked"
    }

    private var blocked = false

    init {
        withSessionStorageLock {
            try {
                val marker = ordinary.getStringOrNull(MARKER)
                when {
                    marker == null && !ordinary.hasKey(MARKER) -> migrate()
                    marker?.startsWith("active:") == true -> removeLegacy()
                    else -> { // Interrupted migration or failed deletion. Never import leftovers.
                        onError()
                        revoke()
                    }
                }
            } catch (_: Exception) {
                failClosed()
            }
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun freshMarker() = "active:" + Uuid.random().toString()

    private fun mark(value: String) {
        ordinary.putString(MARKER, value)
        check(ordinary.getStringOrNull(MARKER) == value)
    }

    private fun activeMarker(): String {
        check(!blocked)
        val marker = ordinary.getStringOrNull(MARKER)
        check(marker != null && marker.startsWith("active:"))
        return marker
    }

    private fun migrate() {
        val next = freshMarker()
        mark(BLOCKED)
        for (key in sessionSecretKeys) {
            if (!ordinary.hasKey(key)) {
                if (keychain.hasKey(key)) eraseVerified(key)
                continue
            }
            val value = checkNotNull(ordinary.getStringOrNull(key))
            writeVerified(key, next, value)
        }
        // Every old row has been read back. A crash before commit instead forces re-login.
        removeLegacy()
        mark(next)
    }

    private fun writeVerified(key: String, marker: String, value: String) {
        val tagged = marker + "\n" + value
        keychain.putString(key, tagged)
        check(keychain.getStringOrNull(key) == tagged)
    }

    private fun removeLegacy() {
        for (key in sessionSecretKeys) {
            if (ordinary.hasKey(key)) ordinary.remove(key)
            check(!ordinary.hasKey(key))
        }
    }

    override fun getStringOrNull(key: String): String? {
        if (key !in sessionSecretKeys) return ordinary.getStringOrNull(key)
        return withSessionStorageLock {
            if (blocked || !canCommit()) return@withSessionStorageLock null
            try {
                val prefix = activeMarker() + "\n"
                keychain.getStringOrNull(key)?.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)
            } catch (_: Exception) {
                // A locked device must not cause a plaintext fallback or delete a committed login.
                onError()
                null
            }
        }
    }

    override fun getString(key: String, defaultValue: String): String =
        getStringOrNull(key) ?: defaultValue

    override fun hasKey(key: String): Boolean =
        if (key in sessionSecretKeys) getStringOrNull(key) != null else ordinary.hasKey(key)

    override fun putString(key: String, value: String) {
        if (key == MARKER) return
        if (key !in sessionSecretKeys) return ordinary.putString(key, value)
        withSessionStorageLock {
            // Stop the remainder of an asynchronous write batch after any invalidation.
            if (!canCommit()) return@withSessionStorageLock
            if (blocked) {
                onError()
                return@withSessionStorageLock
            }
            try {
                writeVerified(key, activeMarker(), value)
            } catch (_: Exception) {
                failClosed()
            }
        }
    }

    override fun remove(key: String) {
        if (key == MARKER) return
        if (key !in sessionSecretKeys) return ordinary.remove(key)
        withSessionStorageLock {
            if (blocked || !canCommit()) return@withSessionStorageLock
            try {
                ordinary.remove(key)
                check(!ordinary.hasKey(key))
                eraseVerified(key)
            } catch (_: Exception) {
                failClosed()
            }
        }
    }

    private fun eraseVerified(key: String) {
        keychain.remove(key)
        check(keychain.getStringOrNull(key) == null)
    }

    private fun failClosed() {
        onError()
        onInvalidate()
        revoke()
    }

    /** Revoke before attempting deletion. A failed cleanup stays blocked and is retried at launch. */
    fun revoke() = withSessionStorageLock {
        blocked = true
        var ok = runCatching { mark(BLOCKED) }.isSuccess
        for (key in sessionSecretKeys) {
            if (runCatching { ordinary.remove(key); check(!ordinary.hasKey(key)) }.isFailure) ok = false
            if (runCatching { eraseVerified(key) }.isFailure) ok = false
        }
        if (ok && runCatching { mark(freshMarker()) }.isSuccess) {
            blocked = false
        } else {
            // If marker writes are refused, remove the old label as a last resort.
            // A missing label cannot restore an old Keychain generation.
            if (runCatching { mark(BLOCKED) }.isFailure) {
                runCatching { ordinary.remove(MARKER) }
            }
            onError()
        }
    }

    override fun clear() = withSessionStorageLock {
        revoke()
        // Keep the tombstone during a full settings reset if a Keychain deletion was refused.
        ordinary.keys.filterNot { it == MARKER }.forEach { ordinary.remove(it) }
    }
}
