package ru.mesh.expressive.data.local

import androidx.lifecycle.viewModelScope
import com.russhwolf.settings.PreferencesSettings
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import ru.mesh.expressive.data.remote.RegionRegistry
import ru.mesh.expressive.data.repository.MeshRepository
import ru.mesh.expressive.ui.viewmodel.MainTab
import ru.mesh.expressive.ui.viewmodel.MeshMainViewModel

class SessionRefreshGateTest {
    @Test fun resultsAndErrorsStayInvalidAfterReturningToSameAccount() = runBlocking {
        val gate = SessionRefreshGate()
        val old = gate.begin()
        var value = 1
        gate.reset {
            assertFalse(gate.accepting)
            assertFailsWith<CancellationException> { gate.begin() }
            assertFailsWith<CancellationException> { old.publish { value = 99 } }
            value = 2
        }
        gate.reset { value = 1 }
        assertFailsWith<CancellationException> { old.publish { value = 99 } }
        assertFailsWith<CancellationException> { old.publish { value = 0 } }
        assertEquals(1, value)
        gate.begin().publish { value = 3 }
        assertEquals(3, value)
    }

    @Test fun resetDrainsAWriteAlreadyInProgressBeforeClearing() = runBlocking {
        val gate = SessionRefreshGate()
        val old = gate.begin()
        val entering = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val events = mutableListOf<String>()
        val writer = launch(Dispatchers.Default) {
            old.publish {
                entering.complete(Unit)
                check(release.await(5, TimeUnit.SECONDS))
                events += "write"
            }
        }
        withTimeout(5_000) { entering.await() }
        val reset = launch(start = CoroutineStart.UNDISPATCHED) { gate.reset { events += "clear" } }
        try {
            assertFalse(reset.isCompleted)
        } finally {
            release.countDown()
        }
        writer.join()
        reset.join()
        assertEquals(listOf("write", "clear"), events)
    }

    @Test fun failedClearDoesNotReviveOldGeneration() = runBlocking {
        val gate = SessionRefreshGate()
        val old = gate.begin()
        assertFailsWith<IllegalStateException> { gate.reset { error("interrupted") } }
        assertFailsWith<CancellationException> { old.publish { error("stale") } }
        gate.reset { }
        gate.begin().ensureCurrent()
    }

    @Test fun cancelledOwnerCannotCommitEvenBeforeAccountChanges() = runBlocking {
        val gate = SessionRefreshGate()
        val attempt = gate.begin()
        var applied = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                attempt.publish { applied = true }
            }
        }
        job.cancelAndJoin()
        assertFalse(applied)
    }

    @Test fun cancelledFallbackCannotPublishOrReleaseTheNextOwner() = runBlocking {
        withTimeout(5_000) {
            val gate = SessionRefreshGate()
            val oldStarted = CompletableDeferred<Unit>()
            val releaseOld = CompletableDeferred<Unit>()
            val oldFinished = CompletableDeferred<Unit>()
            val newStarted = CompletableDeferred<Unit>()
            val releaseNew = CompletableDeferred<Unit>()
            val events = mutableListOf<String>()
            gate.launchOnce(this) { old ->
                oldStarted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        releaseOld.await()
                        assertFailsWith<CancellationException> { old.publish { events += "late" } }
                        oldFinished.complete(Unit)
                    }
                }
            }
            try {
                oldStarted.await()
                gate.launchOnce(this) { events += "duplicate" }
                gate.reset { events += "clear" }
                gate.launchOnce(this) { fresh ->
                    fresh.publish { events += "fresh" }
                    newStarted.complete(Unit)
                    releaseNew.await()
                }
                newStarted.await()
                releaseOld.complete(Unit)
                oldFinished.await()
                yield()
                gate.launchOnce(this) { events += "duplicate" }
                yield()
            } finally {
                releaseOld.complete(Unit)
                releaseNew.complete(Unit)
            }
            assertEquals(listOf("clear", "fresh"), events)
        }
    }

    @Test fun logoutCacheResetAndRegionChangeInvalidatePendingWork() = runBlocking {
        val prefs = Preferences.userRoot().node("mesh-refresh-" + UUID.randomUUID())
        try {
            // Empty isolated preferences; no login, account, provider call or network.
            val session = SessionManager(PreferencesSettings(prefs))
            session.isAutoUpdatesAndCounterEnabled = false
            val repo = MeshRepository(session)
            withContext(Dispatchers.Main) {
                val vm = MeshMainViewModel(repo, session)
                val original = session.selectedRegionId
                try {
                    val actions = listOf<() -> Unit>(vm::logout, vm::clearCache, {
                        vm.selectRegion(RegionRegistry.REGION_MOSCOW_COLLEGE)
                    })
                    for (action in actions) {
                        val pending = session.refreshes.begin()
                        vm.dismissTokenRefreshOverlay()
                        action()
                        assertFailsWith<CancellationException> { pending.publish { error("stale") } }
                        assertFalse(vm.isTokenRefreshing.value)
                        assertFalse(vm.isTokenRefreshOverlayDismissed.value)
                        assertFalse(vm.showReAuthDialog.value)
                        assertEquals(MainTab.AUTH, vm.currentTab.value)
                    }
                    assertEquals(RegionRegistry.REGION_MOSCOW_COLLEGE, vm.selectedRegion.value.rgn)
                } finally {
                    vm.viewModelScope.cancel()
                    session.selectedRegionId = original
                }
            }
        } finally {
            prefs.removeNode()
        }
    }
}
