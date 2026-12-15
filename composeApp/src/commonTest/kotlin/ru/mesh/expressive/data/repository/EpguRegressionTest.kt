package ru.mesh.expressive.data.repository

import ru.mesh.expressive.data.remote.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class EpguRegressionTest {
    @Test
    fun vacationFallsBetweenStudyPeriods() {
        fun day(d: String) = EpguPeriodDto(periodIsStudy = true, periodStartDate = d, periodEndDate = d)
        val classes = listOf(EpguClassDto(periods = listOf(day("2026-03-01"), day("2026-03-03"))))
        assertEquals(listOf("workday", "vacation", "workday"),
            GosuslugiMapper.mapPeriodSchedule(classes, "2026-03-01", "2026-03-03").map { it.type })
    }

    @Test
    fun lateAttendanceIsNotAnAbsence() {
        val lesson = EpguLessonDto(startDatetime = "2026-03-01T10:00", skippingId = "1", typeValue = 4)
        assertEquals(0, GosuslugiMapper.mapAttendance(listOf(lesson)).totalAbsenceLessons)
    }

    @Test
    fun inactiveMaterialsAreNotOfferedAsDigitalHomework() {
        val item = EpguHomeworkDto(additionalContent = listOf(
            EpguHomeworkMaterialDto(active = false, materialUrl = "https://example.test/old")
        ))
        assertFalse(GosuslugiMapper.mapHomeworks(listOf(item)).single().hasDigitalTest)
    }
}
