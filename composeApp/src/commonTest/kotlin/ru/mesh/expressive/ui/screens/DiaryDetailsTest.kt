package ru.mesh.expressive.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import ru.mesh.expressive.data.model.*

class DiaryDetailsTest {
    @Test fun cleanVisitDoesNotCountAsExcusedAbsence() {
        val cleanDay = AttendanceDayRecord(visit = SchoolVisitRecord())
        val plan = AttendanceDayRecord(missedLessons = listOf(MissedLessonItem(isPlanned = true)))
        assertTrue(filterAttendanceDays(listOf(cleanDay, plan), AttendanceFilter.EXCUSED).isEmpty())
        assertEquals(1, filterAttendanceDays(listOf(cleanDay, plan), AttendanceFilter.PLANNED).size)
    }

    @Test fun filterDoesNotCopyUnrelatedBadgesOrOtherLessons() {
        val mixed = AttendanceDayRecord(
            hasIllness = true, plannedAbsence = PlannedAbsenceItem(),
            missedLessons = listOf(MissedLessonItem(isExcused = false), MissedLessonItem(isExcused = true))
        )
        val unexcused = filterAttendanceDays(listOf(mixed), AttendanceFilter.UNEXCUSED).single()
        assertFalse(unexcused.hasIllness)
        assertFalse(unexcused.isExcused)
        assertNull(unexcused.plannedAbsence)
        assertFalse(unexcused.missedLessons.single().isExcused)
    }

    @Test fun offsetMustNeverBeGuessedForLargePortfolioIds() {
        val event = PortfolioAchievementItem(id = 10_000_123, sourceId = 10_000_123)
        assertEquals(10_000_123L, event.detailId())
        assertEquals(123L, event.copy(sourceId = 123).detailId())
        assertNull(event.copy(sourceId = null).detailId())
        assertEquals(42L, PortfolioAchievementItem(id = 42).detailId())
    }

    @Test fun deletedRefsDoNotReturnFromCachedFiles() {
        val cached = listOf(PortfolioFileAttachment(4, "old"), PortfolioFileAttachment(5, "ok"))
        val refs = listOf(PortfolioFileRefDTO(4, deleted = true), PortfolioFileRefDTO(6, "new"))
        assertEquals(listOf(6L, 5L), portfolioFiles(cached, refs).map { it.id })
    }

    @Test fun examsUseTheirOwnScale() {
        val grade = GovExamItem(normalizedMarkValue = "5", formaGia = "ОГЭ")
        val score = GovExamItem(normalizedMarkValue = "95", normalizedMarkBasis = "100")
        assertTrue(grade.scoreFraction()!! > score.scoreFraction()!!)
        assertEquals(0.05f, grade.copy(formaGia = "ЕГЭ").scoreFraction())
        assertEquals(0.75f, grade.copy(percentMarkValue = 75).scoreFraction())
        assertNull(grade.copy(formaGia = "").scoreFraction())
        assertNull(grade.copy(isCredit = true).scoreFraction())
    }
}
