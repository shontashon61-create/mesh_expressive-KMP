package ru.mesh.expressive.data.repository

import kotlinx.datetime.LocalDate
import ru.mesh.expressive.data.model.AttendanceSummary
import ru.mesh.expressive.data.model.EmiasRecord
import ru.mesh.expressive.data.remote.AttendanceLessonItemDTO
import ru.mesh.expressive.data.remote.EmiasMedicalRecommendationDTO
import ru.mesh.expressive.data.remote.EpguLessonDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AttendanceRecordsTest {
    @Test
    fun onlyObservedDatesAndTypesAreDisplayed() {
        val today = LocalDate.parse("2026-09-10")
        val item = EmiasMedicalRecommendationDTO(date = "2026-09-01", type = "SICK", studentProfileId = 1L)
        val records = recommendationRecords(listOf(
            item, item.copy(date = "2026-09-02"), item.copy(date = "2026-09-04"),
            item.copy(date = "2026-09-10", type = "EXEMPT"),
            item.copy(date = "2026-09-05", studentProfileId = 2L),
            EmiasMedicalRecommendationDTO(date = "2026-09-06")
        ), today, 1L)
        assertEquals(listOf("2026-09-10", "2026-09-04", "2026-09-02"), records.map { it.endDate })
        assertEquals("Освобождение", records.first().certificateNumber)
        assertTrue(records.all { it.diagnosis.isEmpty() && it.clinicName.isEmpty() && it.physicalCultureExemptionUntil.isEmpty() })
        val cached = AttendanceSummary(emiasCertificates = records + EmiasRecord(id = "emias_2026-01-01_0"))
        assertEquals(records, cached.withoutSyntheticCertificates().emiasCertificates)
    }

    @Test
    fun exemptionDoesNotImplyIllness() {
        assertTrue(!AttendanceLessonItemDTO(healthStatus = "EXEMPT").isIllness())
        assertTrue(AttendanceLessonItemDTO(healthStatus = "SICK").isIllness())
    }

    @Test
    fun attendanceCountersCountLessonsRatherThanDays() {
        val lesson = EpguLessonDto(startDatetime = "2026-03-01T10:00", skippingId = "1", typeValue = 1)
        val result = GosuslugiMapper.mapAttendance(listOf(
            lesson, lesson.copy(skippingId = "2", typeValue = 2), lesson.copy(skippingId = "3", typeValue = 3)
        ))
        assertEquals(2, result.excusedAbsences)
        assertEquals(1, result.unexcusedAbsences)
        assertEquals(3, result.totalAbsenceLessons)
    }
}
