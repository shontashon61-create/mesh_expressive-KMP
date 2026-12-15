package ru.mesh.expressive.data.repository

import kotlinx.datetime.LocalDate
import ru.mesh.expressive.data.model.LessonScheduleItem
import kotlin.test.Test
import kotlin.test.assertEquals

class ScheduleRangeTest {
    private val range = LocalDate(2026, 12, 31)..LocalDate(2027, 1, 2)
    private val old = listOf(LessonScheduleItem(id = "old"))
    private val fresh = listOf(LessonScheduleItem(id = "fresh"))

    @Test fun emptyResponseRemovesAllOldLessonsWithinRange() {
        val cached = mapOf("2026-12-30" to old, "2026-12-31" to old, "2027-01-02" to old)
        val result = replaceScheduleRange(cached, emptyMap(), range)
        assertEquals(old, result["2026-12-30"])
        assertEquals(emptyList(), result["2026-12-31"])
        assertEquals(emptyList(), result["2027-01-01"])
        assertEquals(emptyList(), result["2027-01-02"])
    }

    @Test fun responseReplacesMissingDaysButDoesNotOverwriteOutsideRange() {
        val cached = mapOf("2026-12-31" to old, "2027-01-01" to old, "2027-01-03" to old)
        val result = replaceScheduleRange(cached, mapOf("2027-01-01" to fresh, "2027-01-03" to fresh), range)
        assertEquals(emptyList(), result["2026-12-31"])
        assertEquals(fresh, result["2027-01-01"])
        assertEquals(old, result["2027-01-03"])
    }
}
