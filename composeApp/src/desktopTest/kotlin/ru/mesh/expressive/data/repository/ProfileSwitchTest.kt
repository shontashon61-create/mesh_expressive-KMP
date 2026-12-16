package ru.mesh.expressive.data.repository

import androidx.lifecycle.viewModelScope
import com.russhwolf.settings.PreferencesSettings
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.model.*
import ru.mesh.expressive.data.remote.RegionRegistry
import ru.mesh.expressive.ui.viewmodel.MeshMainViewModel

class ProfileSwitchTest {
    private val pupils = listOf(ChildProfileSummary("1"), ChildProfileSummary("2"))

    // Each test has its own empty preferences and no credentials, so refresh stops before I/O.
    private fun withFamily(check: suspend (MeshRepository, SessionManager) -> Unit) {
        val prefs = Preferences.userRoot().node("mesh-test-" + UUID.randomUUID())
        try {
            val session = SessionManager(PreferencesSettings(prefs)).apply {
                selectedChildId = "1"
                studentId = 1
                cachedChildrenList = pupils
                isParentAccount = true
                cachedProfile = StudentProfile(id = "1", contingentGuid = "first", gpa = 4.5)
                cachedScheduleToday = listOf(LessonScheduleItem(id = "first-day"))
                cachedScheduleTomorrow = listOf(LessonScheduleItem(id = "next-day"))
                cachedWeekSchedule = mapOf("2999-03-01" to cachedScheduleToday.orEmpty())
                cachedGovExams = listOf(GovExamItem(name = "First exam"))
            }
            val repo = MeshRepository(session)
            repo.loadCachedData()
            assertTrue(repo.scheduleToday.value.isNotEmpty())
            assertTrue(repo.scheduleTomorrow.value.isNotEmpty())
            assertTrue(repo.weekSchedule.value.isNotEmpty())
            runBlocking { check(repo, session) }
        } finally {
            prefs.removeNode()
        }
    }

    @Test fun switchClearsBothDaysAndWeekBeforeRefresh() = withFamily { repo, session ->
        repo.selectChild("2")
        assertTrue(repo.scheduleToday.value.isEmpty())
        assertTrue(repo.scheduleTomorrow.value.isEmpty())
        assertTrue(repo.weekSchedule.value.isEmpty())
        assertNull(session.cachedWeekSchedule)
        assertNull(session.cachedScheduleToday)
        assertNull(session.cachedScheduleTomorrow)
        assertEquals("2", session.selectedChildId)
        assertEquals("2", repo.studentProfile.value.id)
        assertEquals(pupils, session.cachedChildrenList)
        assertTrue(repo.isParentAccount.value)
    }

    @Test fun switchDoesNotCopyPreviousProfileData() = withFamily { repo, _ ->
        repo.selectChild("2")
        assertEquals("", repo.studentProfile.value.contingentGuid)
        assertEquals(0.0, repo.studentProfile.value.gpa)
        assertTrue(repo.govExams.value.isEmpty())
    }

    @Test fun staleSelectionCannotClearCurrentPupil() = withFamily { repo, session ->
        repo.selectChild("3")
        assertEquals("1", session.selectedChildId)
        assertEquals("first-day", repo.scheduleToday.value.single().id)
    }

    @Test fun lateWorkbookResultAndFailureCannotRepopulateSwitchedProfile() = withFamily { repo, _ ->
        val read = repo.beginProfileRead()
        coroutineScope {
            val release = CompletableDeferred<Unit>()
            val late = async {
                release.await()
                repo.publishWorkbookOverview(read) {
                    it.copy(subjects = listOf(WorkbookSubjectItem(1, "old")))
                }
            }
            repo.selectChild("2")
            repo.selectChild("1")
            release.complete(Unit)
            assertFalse(late.await())
        }
        assertFalse(repo.publishWorkbookOverview(read) { it.copy(error = "old failure") })
        assertEquals(WorkbookUiState(), repo.workbookState.value)
        assertTrue(repo.publishWorkbookOverview(repo.beginProfileRead()) {
            it.copy(subjects = listOf(WorkbookSubjectItem(2, "new")))
        })
        assertEquals("new", repo.workbookState.value.subjects.single().name)
    }

    @Test fun staleExamAndPortfolioWritesCannotRecreateClearedCaches() = withFamily { repo, session ->
        val exams = repo.beginProfileRead()
        val portfolio = repo.beginProfileRead()
        repo.selectChild("2")
        assertFalse(exams.publish { session.cachedGovExams = listOf(GovExamItem(name = "old")) })
        assertFalse(portfolio.publish {
            session.cachedPortfolioAchievements = listOf(PortfolioAchievementItem(title = "old"))
            session.cachedPortfolioDiagnostics = listOf(PortfolioDiagnosticItem(subject = "old"))
        })
        assertNull(session.cachedGovExams)
        assertNull(session.cachedPortfolioAchievements)
        assertNull(session.cachedPortfolioDiagnostics)
        val current = repo.beginProfileRead()
        assertTrue(current.publish { session.cachedGovExams = listOf(GovExamItem(name = "new")) })
        repo.logout()
        assertFalse(current.publish { session.cachedGovExams = listOf(GovExamItem(name = "late")) })
        assertNull(session.cachedGovExams)
    }

    @Test fun logoutDrainsCancelledFullRefreshBeforeClearingCache() = withFamily { repo, session ->
        coroutineScope {
            val entered = CompletableDeferred<Unit>()
            val refresh = async {
                repo.withProfileRefresh {
                    entered.complete(Unit)
                    try {
                        delay(5_000)
                    } finally {
                        // Simulate a legacy transport publishing one last value during cancellation.
                        session.cachedProfile = StudentProfile(id = "late")
                        session.cachedGovExams = listOf(GovExamItem(name = "late"))
                    }
                }
            }
            entered.await()
            repo.logout()
            refresh.join()
            assertTrue(refresh.isCancelled)
            assertNull(session.cachedProfile)
            assertNull(session.cachedGovExams)
            assertNotEquals("late", repo.studentProfile.value.id)
            assertEquals("next", repo.withProfileRefresh { "next" })
        }
    }

    @Test fun regionChangesOnlyAfterPendingProfileCleanup() = withFamily { repo, session ->
        session.isAutoUpdatesAndCounterEnabled = false
        val vm = withContext(Dispatchers.Main) { MeshMainViewModel(repo, session) }
        val original = session.selectedRegionId
        val target = RegionRegistry.REGION_MOSCOW_COLLEGE
        coroutineScope {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val refresh = async {
                repo.withProfileRefresh {
                    entered.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) { release.await() }
                        session.cachedProfile = StudentProfile(id = "late")
                    }
                }
            }
            try {
                entered.await()
                withContext(Dispatchers.Main) { vm.selectRegion(target) }
                assertEquals(original, session.selectedRegionId)
                release.complete(Unit)
                withTimeout(5_000) { vm.selectedRegion.first { it.rgn == target } }
                assertNull(session.cachedProfile)
                assertEquals(target, session.selectedRegionId)
            } finally {
                release.complete(Unit)
                refresh.cancelAndJoin()
                withContext(Dispatchers.Main) {
                    vm.viewModelScope.cancel()
                    session.selectedRegionId = original
                }
            }
        }
    }

    @Test fun logoutDoesNotLeakWeekIntoDemo() = withFamily { repo, _ ->
        repo.logout()
        assertTrue("2999-03-01" !in repo.weekSchedule.value)
        assertTrue(repo.weekSchedule.value.values.flatten().all { it.id.startsWith("demo_") })
        assertTrue(repo.govExams.value.isEmpty())
        assertTrue(repo.scheduleToday.value.isNotEmpty())
    }
}
