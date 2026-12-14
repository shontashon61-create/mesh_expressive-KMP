package ru.mesh.expressive.ui.platform

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.mesh.expressive.data.model.LessonScheduleItem
import kotlin.test.*

class WidgetDayTest {
    private val day = LocalDate(2026, 12, 14)
    private val lesson = LessonScheduleItem(
        lessonNumber = 2, subject = "Физика", room = "305", date = day.toString(),
        startTime = "10:00", endTime = "10:45", teacherName = "private", homework = "private"
    )

    @Test
    fun filtersInvalidCanceledOutsideDayAndHiddenLessons() {
        val list = listOf(lesson, lesson, lesson.copy(startTime = "24:00"),
            lesson.copy(startTime = "11:00"), lesson.copy(isCanceled = true),
            lesson.copy(date = "2026-12-15"), lesson.copy(source = "AE"), lesson.copy(subject = ""))
        val only = widgetLessons(day, TimeZone.UTC, list, showRoom = false, hideExtra = true).single()
        assertEquals("", only.room)
        assertEquals(2700L, only.end - only.start)
        val data = Json.encodeToString(only)
        assertFalse("305" in data || "private" in data || "teacher" in data || "homework" in data)
    }

    @Test
    fun sortsByTimeAndRespectsRoomAndActivitySettings() {
        val early = lesson.copy(startTime = "9:00:00", endTime = "09:45", source = "EC", lessonNumber = 1)
        val snapshot = widgetLessons(day, TimeZone.UTC, listOf(lesson, early), true, false)
        assertEquals(listOf(1, 2), snapshot.map { it.number })
        assertEquals("305", snapshot.first().room)
    }
}
