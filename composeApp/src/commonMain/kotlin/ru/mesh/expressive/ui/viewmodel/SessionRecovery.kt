package ru.mesh.expressive.ui.viewmodel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.local.withSessionStorageLock
import ru.mesh.expressive.data.remote.RegionRegistry

internal enum class RegionChoice { SELECTED, SIGN_OUT_FIRST, STORAGE }

/** Check before changing either the stored selection or the shared API origin. */
internal fun SessionManager.chooseRegion(
    requested: Int,
    customUrl: String?,
    cancelPendingLogin: () -> Unit
): RegionChoice = withSessionStorageLock {
    val changed = requested != selectedRegionId ||
        (requested == RegionRegistry.REGION_CUSTOM && customUrl != null &&
            RegionRegistry.normalizeBaseUrl(customUrl) != RegionRegistry.normalizeBaseUrl(customRegionUrl))
    if (!changed) return@withSessionStorageLock RegionChoice.SELECTED
    val signedIn = isLoggedIn
    // A locked Keychain is not evidence that the user signed out.
    if (storageError.value) return@withSessionStorageLock RegionChoice.STORAGE
    if (signedIn) return@withSessionStorageLock RegionChoice.SIGN_OUT_FIRST
    cancelPendingLogin()
    if (storageError.value) return@withSessionStorageLock RegionChoice.STORAGE
    if (customUrl != null) customRegionUrl = customUrl
    selectedRegionId = requested
    RegionChoice.SELECTED
}

internal enum class RefreshOutcome { IGNORED, VERIFIED, SIGN_IN, STORAGE }

/** Called on the ViewModel's main dispatcher. Only the current attempt owns the indicator. */
internal class SessionRefresh {
    val busy = MutableStateFlow(false)
    private var latest = 0L

    suspend fun run(
        session: SessionManager,
        renew: suspend (Long) -> String?
    ): RefreshOutcome {
        if (busy.value) return RefreshOutcome.IGNORED
        val version = session.sessionVersion
        val signedIn = session.isLoggedIn
        if (session.storageError.value) return RefreshOutcome.STORAGE
        if (!signedIn) return RefreshOutcome.IGNORED
        val attempt = ++latest
        busy.value = true
        try {
            val value = try {
                renew(version)
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                null
            } catch (_: Exception) {
                null
            }
            currentCoroutineContext().ensureActive()
            if (attempt != latest || !busy.value) return RefreshOutcome.IGNORED
            return withSessionStorageLock {
                when {
                    session.storageError.value -> RefreshOutcome.STORAGE
                    version != session.sessionVersion -> RefreshOutcome.IGNORED
                    value.isNullOrBlank() -> RefreshOutcome.SIGN_IN
                    // The provider already committed. Never write the reply back a second time.
                    session.authToken != value || !session.isLoggedIn || session.storageError.value ->
                        RefreshOutcome.STORAGE
                    else -> RefreshOutcome.VERIFIED
                }
            }
        } finally {
            if (attempt == latest) busy.value = false
        }
    }
}
