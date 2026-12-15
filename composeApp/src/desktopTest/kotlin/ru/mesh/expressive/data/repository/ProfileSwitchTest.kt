package ru.mesh.expressive.data.repository

import com.russhwolf.settings.PreferencesSettings
import java.util.UUID
import java.util.prefs.Preferences
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.model.*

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

    @Test fun logoutDoesNotLeakWeekIntoDemo() = withFamily { repo, _ ->
        repo.logout()
        assertTrue("2999-03-01" !in repo.weekSchedule.value)
        assertTrue(repo.weekSchedule.value.values.flatten().all { it.id.startsWith("demo_") })
        assertTrue(repo.govExams.value.isEmpty())
        assertTrue(repo.scheduleToday.value.isNotEmpty())
    }
}
