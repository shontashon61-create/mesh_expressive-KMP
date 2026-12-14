package ru.mesh.expressive.data.repository

import ru.mesh.expressive.data.model.EventCalendarResponse
import ru.mesh.expressive.data.model.EventCalendarItemDTO
import ru.mesh.expressive.data.remote.EpguDatamartResponse
import kotlin.test.*

class ScheduleSnapshotTest {
    private val start = "2026-01-30"
    private val end = "2026-02-01"

    @Test fun completeCalendarClearsCancelledDaysAcrossMonthBoundary() {
        val snapshot = scheduleSnapshot(mapOf(start to listOf("Art")), start, end)!!
        val original = mapOf("2026-01-20" to listOf("PE"), end to listOf("Math"))
        val merged = original + snapshot
        assertEquals(4, merged.size)
        assertEquals(emptyList(), merged[end])
        assertEquals(emptyList(), merged["2026-01-31"])
        assertEquals(listOf("PE"), merged["2026-01-20"])
    }

    @Test fun missingCountsAndMalformedResponsesDoNotAuthorizeErasure() {
        val valid = EventCalendarResponse(0, emptyList())
        assertTrue(valid.isCompleteCalendar(start, end))
        assertFalse(valid.copy(response = null).isCompleteCalendar(start, end))
        assertFalse(valid.copy(totalCount = null).isCompleteCalendar(start, end))
        assertFalse(valid.copy(totalCount = 3).isCompleteCalendar(start, end))
        assertFalse(EventCalendarResponse(1, listOf(EventCalendarItemDTO(startAt = "bad"))).isCompleteCalendar(start, end))
        assertNull(scheduleSnapshot<String>(emptyMap(), end, start))
        assertNull(scheduleSnapshot<String>(emptyMap(), "not a date", end))
    }

    @Test fun everyRequestedWeekMustBelongToCurrentStudentAndBeComplete() {
        val one = EpguDatamartResponse("lessons", "pupil", "one", data = emptyList())
        val two = one.copy(intervalId = "two")
        fun check(vararg response: EpguDatamartResponse) =
            coversLessonWeeks(response.toList(), "lessons", "pupil", listOf("one", "two"))
        assertTrue(check(one, two))
        assertFalse(check(one))
        assertFalse(check(one, two.copy(data = null)))
        assertFalse(check(one, two.copy(studentId = "other")))
        assertFalse(check(one, two.copy(dataStatus = "error")))
        assertFalse(check(one, two.copy(prevHash = "delta")))
        assertFalse(check(one, two.copy(objType = "marks")))
    }
}
