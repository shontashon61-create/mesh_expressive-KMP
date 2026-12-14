package ru.mesh.expressive.data.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import ru.mesh.expressive.data.local.MemorySettings
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.model.ChildProfileSummary
import ru.mesh.expressive.data.model.FeedEventItem
import ru.mesh.expressive.data.model.GovExamItem
import ru.mesh.expressive.data.model.LessonScheduleItem
import ru.mesh.expressive.data.model.StudentProfile
import ru.mesh.expressive.data.remote.RegionRegistry
import ru.mesh.expressive.data.remote.StudentCardQrDTO
import kotlin.test.*

class RepositoryBoundaryTest {
    private val plain = MemorySettings()
    private val vault = MemorySettings()
    private val session = SessionManager(plain, vault).apply {
        isAutoUpdatesAndCounterEnabled = false
    }
    private val generation = MutableStateFlow(0L)
    private val qr = StudentCardQrDTO(qrCode = "synthetic")
    private val first = StudentProfile(id = "1", avatarUrl = "https://example.invalid/photo")
    private val pupils = listOf(ChildProfileSummary("1"), ChildProfileSummary("2"))

    private fun seeded(): MeshRepository {
        session.cachedChildrenList = pupils
        session.isParentAccount = true
        session.selectedChildId = "1"
        session.studentId = 1
        session.cachedProfile = first
        session.cachedGovExams = listOf(GovExamItem(name = "sample"))
        session.cachedEventsFeed = listOf(FeedEventItem(id = "event"))
        session.cachedCollegeStudentCardQr = qr
        session.cachedWeekSchedule = mapOf("2999-01-03" to listOf(LessonScheduleItem(id = "test")))
        return MeshRepository(session).also { it.loadCachedData() }
    }

    @Test fun noSessionCannotFakeAvatarRemovalOrModifyCachedPhoto() = runBlocking {
        val repo = seeded()
        val before = repo.studentProfile.value
        assertNotNull(before.avatarUrl)
        assertFalse(repo.deleteAvatar().first)
        assertFalse(repo.uploadAvatar(byteArrayOf(1), "image.jpg").first)
        assertEquals(before, repo.studentProfile.value)
        assertEquals(first, session.cachedProfile)
    }

    @Test fun logoutEvictsEverySeededSnapshotBeforeDemo() {
        val repo = seeded()
        assertEquals(1, repo.govExams.value.size)
        assertEquals(1, repo.eventsFeed.value.size)
        assertEquals(1, repo.weekSchedule.value.size)
        assertEquals(qr, repo.collegeStudentCardQr.value)
        repo.logout()
        assertTrue(repo.govExams.value.isEmpty())
        assertTrue(repo.eventsFeed.value.isEmpty())
        assertTrue(repo.weekSchedule.value.isEmpty())
        assertTrue(repo.childrenList.value.isEmpty())
        assertFalse(repo.isParentAccount.value)
        assertNull(repo.collegeStudentCardQr.value)
        assertNull(session.cachedProfile)
        assertNull(session.cachedGovExams)
        assertNull(session.cachedEventsFeed)
        assertNull(session.cachedWeekSchedule)
        assertNull(session.cachedCollegeStudentCardQr)
        assertNull(session.cachedChildrenList)
    }

    @Test fun unknownPupilDoesNothingAndKnownPupilClearsPreviousSnapshots() = runBlocking {
        val repo = seeded()
        repo.selectChild("3")
        assertEquals("1", session.selectedChildId)
        assertEquals(qr, repo.collegeStudentCardQr.value)
        repo.selectChild("2")
        assertEquals("2", session.selectedChildId)
        assertEquals("2", repo.studentProfile.value.id)
        assertEquals(pupils, session.cachedChildrenList)
        assertTrue(repo.isParentAccount.value)
        assertTrue(repo.govExams.value.isEmpty())
        assertTrue(repo.eventsFeed.value.isEmpty())
        assertTrue(repo.weekSchedule.value.isEmpty())
        assertNull(session.cachedCollegeStudentCardQr)
        assertNull(repo.collegeStudentCardQr.value)
        assertNull(session.cachedProfile)
    }

    @Test fun currentQrPublishedOnlyAfterProtectedWrite() {
        val pending = ProfileRequest(session, generation)
        var published: StudentCardQrDTO? = null
        assertTrue(pending.publishQr(qr) {
            assertEquals(qr, session.cachedCollegeStudentCardQr)
            published = it
        })
        assertEquals(qr, published)
        assertFalse(pending.publishQr(StudentCardQrDTO()) { fail() })
        assertEquals(qr, session.cachedCollegeStudentCardQr)
    }

    @Test fun logoutRejectsLateSnapshotAndQr() {
        val pending = ProfileRequest(session, generation)
        session.logout()
        assertFalse(pending.commit { fail() })
        assertFalse(pending.publishQr(qr) { fail() })
        assertNull(session.cachedCollegeStudentCardQr)
    }

    @Test fun sameAccountDifferentChildOrGenerationRejectsLateQr() {
        session.selectedChildId = "1"
        val pending = ProfileRequest(session, generation)
        session.selectedChildId = "2"
        assertFalse(pending.publishQr(qr) { fail() })
        session.selectedChildId = "1"
        generation.value++
        assertFalse(pending.publishQr(qr) { fail() })
        assertNull(session.cachedCollegeStudentCardQr)
    }

    @Test fun sameChildChangedProfileOrStudentRejectsOldSnapshot() {
        var pending = ProfileRequest(session, generation)
        session.studentId = 9
        assertFalse(pending.commit { fail() })
        pending = ProfileRequest(session, generation)
        session.profileId = "10"
        assertFalse(pending.commit { fail() })
    }

    @Test fun failedProtectedWriteDoesNotPublishOrFallBackToPlainSettings() {
        val key = "cached_college_student_card_qr"
        vault.ignoreWrite = key
        val pending = ProfileRequest(session, generation)
        assertFalse(pending.publishQr(qr) { fail() })
        assertFalse(plain.hasKey(key))
        assertTrue(session.storageError.value)
        assertNull(session.cachedCollegeStudentCardQr)
    }

    @Test fun noAutomaticCollegeLoginOnIosOrOutsideMoscow() {
        assertTrue(allowCollegeProbe(RegionRegistry.REGION_MOSCOW, ios = false))
        assertFalse(allowCollegeProbe(RegionRegistry.REGION_CUSTOM, ios = false))
        RegionRegistry.PRESET_REGIONS.forEach {
            assertFalse(allowCollegeProbe(it.rgn, ios = true))
            if (it.rgn != RegionRegistry.REGION_MOSCOW) {
                assertFalse(allowCollegeProbe(it.rgn, ios = false))
            }
        }
    }
}
