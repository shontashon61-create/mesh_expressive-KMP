package ru.mesh.expressive.data.repository

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import ru.mesh.expressive.data.model.*
import ru.mesh.expressive.ui.screens.defaultScheduleDay
import ru.mesh.expressive.ui.screens.openFollowingWeek
import ru.mesh.expressive.ui.screens.schedulePosition
import ru.mesh.expressive.util.CollegeScheduleUtils

class AcademicScheduleTest {
    @Test fun normalSixDayWeekAndSundayClubAreBothReachable() {
        val sunday = LocalDate(2026, 12, 20)
        val saturday = LocalDate(2026, 12, 19)
        val club = CustomClubItem(id = "42", title = "Волейбол", daysOfWeek = setOf(7))
        fun hasSunday(lesson: CustomClubItem) = CollegeScheduleUtils.mergeScheduleWithCustomClubs(
            emptyList(), sunday.toString(), listOf(lesson)
        ).isNotEmpty()
        assertTrue(hasSunday(club))
        assertNull(schedulePosition(saturday, true, hasSunday(club.copy(isEnabled = false))))
        assertEquals(0 to 6, schedulePosition(saturday, true, hasSunday(club)))
        assertEquals(0 to 6, schedulePosition(sunday, false, hasSunday(club)))
        assertEquals(1 to 0, schedulePosition(sunday, true, hasSunday(club)))
        assertFalse(openFollowingWeek(saturday, todayEmpty = true, tomorrowEmpty = false))
        assertFalse(openFollowingWeek(sunday, todayEmpty = false, tomorrowEmpty = false))
        assertTrue(openFollowingWeek(sunday, todayEmpty = true, tomorrowEmpty = false))
    }

    @Test fun sundayBecomesTheDefaultWhenActivityDataArrivesLate() {
        val sunday = LocalDate(2026, 12, 20)
        assertEquals(0, defaultScheduleDay(sunday, tomorrow = true, hasSundayActivities = false, todayEmpty = true))
        assertEquals(6, defaultScheduleDay(sunday, tomorrow = true, hasSundayActivities = true, todayEmpty = false))
        val saturday = LocalDate(2026, 12, 19)
        assertEquals(5, defaultScheduleDay(saturday, tomorrow = true, hasSundayActivities = false, todayEmpty = false))
        assertEquals(6, defaultScheduleDay(saturday, tomorrow = false, hasSundayActivities = true, todayEmpty = true))
    }

    @Test fun oldWeekRemainsVisibleAcrossAnUnrelatedRefreshButNotOnDisk() {
        val day = "2026-09-01"
        val old = listOf(LessonScheduleItem(id = "old", date = day))
        val today = LocalDate(2026, 12, 16)
        val previous = mapOf(day to old)
        val live = replaceScheduleRange(previous, emptyMap(), today..LocalDate(2026, 12, 20))
        val cached = scheduleForDisk(live, today.toString())
        assertFalse(day in cached)
        assertEquals(emptyList(), cached[today.toString()])
        assertEquals(old, live[day])
        val first = LocalDate.parse(day)
        assertEquals(emptyList(), replaceScheduleRange(live, emptyMap(), first..first)[day])
    }

    @Test fun fullAndRangeRequestsMapExactlyTheSameLessons() {
        val date = "2026-12-15"
        val event = EventCalendarItemDTO(
            subjectName = "История", roomNumber = "12", startAt = date + "T12:15:00",
            finishAt = date + "T13:00:00", courseLessonType = "THEMATIC_TEST",
            homework = EventHomeworkDTO(descriptions = listOf("§ 3", " § 3 ")),
            marks = listOf(EventMarkDTO(id = 1, value = "4*")),
            materials = EventMaterialsCountDTO(countExecute = 2)
        )
        val events = listOf(event, event.copy(id = 7, startAt = date + "T11:00:00", homework = null),
            event.copy(startAt = "bad date"))
        val homework = mutableListOf<LessonScheduleItem>()
        val full = mapScheduleEvents(events) { _, lesson -> homework += lesson }
        assertEquals(mapScheduleEvents(events), full)
        val lessons = full.getValue(date)
        assertEquals(listOf("7", "ev_2_" + date), lessons.map { it.id })
        assertEquals(lessons.last(), homework.single())
        assertEquals("§ 3", homework.single().homework)
        assertEquals("Каб. 12", lessons.last().room)
        assertEquals("12:15", lessons.last().startTime)
        assertEquals(2, lessons.last().materialsCount)
        assertEquals(4, lessons.last().marks.single().value)
        assertTrue(lessons.last().isControlWork)
    }

    @Test fun workbookChangesAtStartAndDeadlineWithoutReopeningTheScreen() {
        val lesson = LessonScheduleItem(id = "77", beginUtcMs = 1_000L, endUtcMs = 3_000L)
        val windows = WorkbookTimeUtils.lessonWindows(
            listOf(lesson, lesson.copy(id = "88", isCanceled = true), lesson.copy(id = "99", source = "EC"))
        )
        assertTrue(WorkbookTimeUtils.activeWindows(windows, 999L).isEmpty())
        val atStart = WorkbookTimeUtils.activeWindows(windows, 1_000L)
        assertEquals(77L, atStart.single().lessonScheduleItemId)
        assertEquals(atStart, WorkbookTimeUtils.activeWindows(windows, 2_000L))
        val deadline = 3_000L + WorkbookTimeUtils.ACTIVE_EDIT_AFTER_LESSON_END_MS
        assertEquals(atStart, WorkbookTimeUtils.activeWindows(windows, deadline - 1))
        assertTrue(WorkbookTimeUtils.activeWindows(windows, deadline).isEmpty())
        val changed = WorkbookTimeUtils.lessonWindows(listOf(lesson.copy(beginUtcMs = 2_000L)))
        assertTrue(WorkbookTimeUtils.activeWindows(changed, 1_500L).isEmpty())
    }
}
