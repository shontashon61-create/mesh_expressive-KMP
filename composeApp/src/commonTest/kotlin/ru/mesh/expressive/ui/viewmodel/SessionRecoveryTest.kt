package ru.mesh.expressive.ui.viewmodel

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import ru.mesh.expressive.data.local.MemorySettings
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.remote.RegionRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** No device, browser, passwords, external services or real storage. */
class SessionRecoveryTest {
    private val vault = MemorySettings()
    private val session = SessionManager(MemorySettings(), vault)
    private val operation = SessionRefresh()

    @Test fun activeSessionBlocksRegionAndCustomUrlChanges() {
        session.authToken = "fixture"
        val previous = session.selectedRegionId
        val oldUrl = session.customRegionUrl
        for (next in listOf(RegionRegistry.REGION_MOSCOW_COLLEGE, RegionRegistry.REGION_CUSTOM)) {
            assertEquals(RegionChoice.SIGN_OUT_FIRST, session.chooseRegion(next, "https://school.example") {
                error("Blocked selection must not cancel the current session")
            })
            assertEquals(previous, session.selectedRegionId)
            assertEquals(oldUrl, session.customRegionUrl)
            assertEquals(previous, RegionRegistry.currentRegion.rgn)
        }
    }

    @Test fun sameRegionIsANoOpAndSignedOutSelectionWorks() {
        session.authToken = "fixture"
        var cancellations = 0
        assertEquals(RegionChoice.SELECTED, session.chooseRegion(session.selectedRegionId, null) { cancellations++ })
        assertEquals(0, cancellations)
        session.logout()
        assertEquals(RegionChoice.SELECTED, session.chooseRegion(50, null) { cancellations++ })
        assertEquals(1, cancellations)
        assertEquals(50, session.selectedRegionId)
        assertEquals(50, RegionRegistry.currentRegion.rgn)
    }

    @Test fun unavailableVaultDoesNotPermitARegionSwitch() {
        session.authToken = "fixture"
        vault.locked = true
        assertEquals(RegionChoice.STORAGE, session.chooseRegion(50, null) { error("Storage unavailable") })
        assertTrue(session.storageError.value)
        assertEquals(RegionRegistry.REGION_MOSCOW, session.selectedRegionId)
    }

    @Test fun anotherProviderSessionAlsoBlocksSelection() {
        session.selectedRegionId = RegionRegistry.REGION_GOSUSLUGI_RF
        session.epguSessionId = "session-fixture"
        session.epguAccessToken = "fixture"
        assertEquals(RegionChoice.SIGN_OUT_FIRST, session.chooseRegion(50, null) { error("Still signed in") })
        assertEquals(RegionRegistry.REGION_GOSUSLUGI_RF, session.selectedRegionId)
    }

    @Test fun failedWriteEndsIndicatorAndAllowsRetry() = runBlocking {
        session.authToken = "old-fixture"
        vault.ignoreWrite = "auth_token"
        val result = operation.run(session) { version ->
            assertTrue(operation.busy.value)
            assertFalse(session.withCurrentSession(version) { session.authToken = "unsaved-fixture" })
            "unsaved-fixture"
        }
        assertEquals(RefreshOutcome.STORAGE, result)
        assertTrue(session.storageError.value)
        assertFalse(session.isLoggedIn)
        assertFalse(operation.busy.value)
        vault.ignoreWrite = null
        session.dismissStorageError()
        session.authToken = "new-fixture"
        assertEquals(RefreshOutcome.VERIFIED, operation.run(session) { "new-fixture" })
        assertFalse(operation.busy.value)
    }

    @Test fun neverActivatesAnUncommittedReply() = runBlocking {
        session.authToken = "old-fixture"
        assertEquals(RefreshOutcome.STORAGE, operation.run(session) { "not-committed" })
        assertEquals("old-fixture", session.authToken)
        assertFalse(operation.busy.value)
    }

    @Test fun lateResultAfterLogoutDoesNotReactivateTheAccount() = runBlocking {
        session.authToken = "fixture"
        val result = operation.run(session) { session.logout(); "late-fixture" }
        assertEquals(RefreshOutcome.IGNORED, result)
        assertFalse(session.isLoggedIn)
        assertFalse(operation.busy.value)
    }

    @Test fun failureAndCancellationReleaseTheIndicator() = runBlocking {
        session.authToken = "fixture"
        assertEquals(RefreshOutcome.SIGN_IN, operation.run(session) { error("offline") })
        assertFalse(operation.busy.value)
        val active = launch(start = CoroutineStart.UNDISPATCHED) { operation.run(session) { awaitCancellation() } }
        assertTrue(operation.busy.value)
        active.cancelAndJoin()
        assertFalse(operation.busy.value)
    }

    @Test fun lateCompletionCannotHideANewerAttempt() = runBlocking {
        session.authToken = "fixture"
        val first = CompletableDeferred<String>()
        val second = CompletableDeferred<String>()
        val previous = async(start = CoroutineStart.UNDISPATCHED) { operation.run(session) { first.await() } }
        operation.busy.value = false // previous overlay was dismissed
        val retry = async(start = CoroutineStart.UNDISPATCHED) { operation.run(session) { second.await() } }
        first.complete("obsolete")
        assertEquals(RefreshOutcome.IGNORED, previous.await())
        assertTrue(operation.busy.value)
        second.complete("fixture")
        assertEquals(RefreshOutcome.VERIFIED, retry.await())
        assertFalse(operation.busy.value)
    }
}
