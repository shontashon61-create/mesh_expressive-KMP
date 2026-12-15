package ru.mesh.expressive.data.repository

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DemoDiaryTest {
    @Test fun demoUsesRealDatesInScheduleAndHomeworkWithoutFutureMarks() {
        val (schedule, tasks) = DemoMockDataProvider.diary(LocalDate(2026, 12, 31))
        assertEquals(setOf("2026-12-31", "2027-01-01"), schedule.keys)
        assertTrue(schedule["2026-12-31"].orEmpty().any { it.mark != null })
        assertTrue(schedule["2027-01-01"].orEmpty().all { it.mark == null && !it.isPoint })
        assertTrue(tasks.isNotEmpty())
        assertTrue(tasks.all { it.rawTargetDate == "2027-01-01" && it.rawDueDate == "2027-01-01" })
    }

    @Test fun fridayExercisesAndLessonsPointToMonday() {
        val (schedule, tasks) = DemoMockDataProvider.diary(LocalDate(2027, 1, 1))
        assertFalse("2027-01-02" in schedule)
        assertTrue(schedule["2027-01-04"].orEmpty().isNotEmpty())
        assertTrue(tasks.all { it.rawTargetDate == "2027-01-04" })
    }
}
