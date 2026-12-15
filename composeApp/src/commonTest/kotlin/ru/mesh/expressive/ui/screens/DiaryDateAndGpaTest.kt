package ru.mesh.expressive.ui.screens

import androidx.compose.runtime.derivedStateOf
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import ru.mesh.expressive.data.model.HomeworkItem
import ru.mesh.expressive.data.model.LessonScheduleItem
import ru.mesh.expressive.data.model.MarkItem
import ru.mesh.expressive.data.model.SubjectSummary
import ru.mesh.expressive.ui.components.computeNextSchoolDayInfo
import ru.mesh.expressive.ui.components.matchesNextSchoolDay
import ru.mesh.expressive.ui.components.matchesToday
import ru.mesh.expressive.ui.platform.DesktopBackEntry
import ru.mesh.expressive.ui.platform.DesktopBackRegistry
import ru.mesh.expressive.ui.viewmodel.rolling30DayGpa
import ru.mesh.expressive.ui.viewmodel.serverGpaForMarks

class DiaryDateAndGpaTest {
    private val today = LocalDate.parse("2026-12-15")

    @Test fun rollingWindowIsInclusiveOfTodayNotTomorrowOrDay31() {
        fun mark(date: String, value: Int, weight: Double = 1.0) =
            MarkItem(value = value, rawValue = value.toString(), date = date, weight = weight)
        val subject = SubjectSummary(marks = listOf(
            mark("2026-11-15", 2), mark("2026-11-16", 3), mark("2026-12-15T10:01", 5, 3.0),
            mark("2026-12-16", 2), mark("2026-11-31", 2)
        ))
        assertEquals(4.5, rolling30DayGpa(listOf(subject), true, today))
        assertEquals(4.0, rolling30DayGpa(listOf(subject), false, today))
    }

    @Test fun emptyMonthAndEmptyPeriodDoNotUseYearAverage() {
        val subject = SubjectSummary(marks = listOf(MarkItem(date = "2026-10-15")), serverAverage = 4.7)
        assertEquals(0.0, rolling30DayGpa(listOf(subject), true, today))
        assertEquals(0.0, serverGpaForMarks(emptyList(), false, 4.6))
        assertEquals(4.6, serverGpaForMarks(emptyList(), true, 4.6))
        assertEquals(4.7, serverGpaForMarks(listOf(subject), true, 4.6))
    }

    @Test fun relativeHomeworkLabelsAreNotTrustedWhenAbsoluteDatesExist() {
        val item = HomeworkItem(rawDueDate = "2026-12-14T12:00", dueDate = "Сегодня", targetDate = "Завтра")
        assertFalse(item.matchesToday(today))
        assertFalse(item.matchesNextSchoolDay(computeNextSchoolDayInfo(today)))
        assertTrue(item.copy(rawDueDate = "2026-12-15").matchesToday(today))
        assertTrue(item.copy(rawDueDate = "").matchesNextSchoolDay(computeNextSchoolDayInfo(today)))
    }

    @Test fun fridayToMondayUsesActualCalendarDates() {
        val info = computeNextSchoolDayInfo(LocalDate.parse("2026-12-18"))
        assertEquals("2026-12-21", info.targetIso)
        assertTrue(HomeworkItem(rawTargetDate = info.targetIso).matchesNextSchoolDay(info))
        assertTrue(HomeworkItem(rawDueDate = "2026-12-19").matchesNextSchoolDay(info))
    }

    @Test fun lessonFlagExpiresAtEndEvenBeforeRefresh() {
        val lesson = LessonScheduleItem(date = today.toString(), startTime = "10:00", endTime = "10:45", isOngoing = true)
        val start = Instant.parse("2026-12-15T10:00:00Z")
        val end = Instant.parse("2026-12-15T10:45:00Z")
        assertTrue(isLessonCurrentlyOngoing(lesson.copy(isOngoing = false), start, TimeZone.UTC))
        assertFalse(isLessonCurrentlyOngoing(lesson, end, TimeZone.UTC))
        assertFalse(isLessonCurrentlyOngoing(lesson.copy(date = "2026-12-14"), start, TimeZone.UTC))
        assertFalse(isLessonCurrentlyOngoing(lesson.copy(isCanceled = true), start, TimeZone.UTC))
        val utc = lesson.copy(beginUtcMs = start.toEpochMilliseconds(), endUtcMs = end.toEpochMilliseconds())
        assertFalse(isLessonCurrentlyOngoing(utc, end, TimeZone.UTC))
    }

    @Test fun sundaySearchMapsMondayToTheNextWeekNotSaturday() {
        val sunday = LocalDate.parse("2026-12-20")
        assertNull(schedulePosition(sunday, tomorrow = false))
        assertNull(schedulePosition(LocalDate.parse("2026-12-19"), tomorrow = true))
        assertEquals(1 to 0, schedulePosition(sunday, tomorrow = true))
        assertEquals(0 to 1, schedulePosition(today, tomorrow = false))
        assertEquals(0 to 2, schedulePosition(today, tomorrow = true))
    }

    @Test fun cachedLessonsFromYesterdayAreNotDisplayedAsToday() {
        val current = LessonScheduleItem(date = "2026-12-15")
        assertEquals(listOf(current), listOf(current, current.copy(date = "2026-12-14")).forDiaryDate(today.toString()))
    }

    @Test fun desktopBackEnabledIsObservableAfterRegistration() {
        val registry = DesktopBackRegistry()
        val entry = DesktopBackEntry(false) {}
        registry.register(entry)
        val enabled = derivedStateOf { registry.canNavigateBack }
        assertFalse(enabled.value)
        entry.enabled = true
        assertTrue(enabled.value)
        entry.enabled = false
        assertFalse(enabled.value)
    }
}
