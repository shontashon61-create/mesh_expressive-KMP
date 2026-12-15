package ru.mesh.expressive.util

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DateUtilsRegressionTest {
    private val now = Instant.parse("2026-12-15T12:00:00Z")
    private val zone = TimeZone.of("Europe/Moscow")

    @Test fun offsetTimestampsUseTheLocalDateAndTime() {
        assertEquals("Сегодня, 15 декабря в 01:15", DateUtils.formatRelativeDateTime("2026-12-14T22:15:00Z", zone, now))
        assertEquals("Сегодня, 15 декабря в 02:15", DateUtils.formatRelativeDateTime("2026-12-14 18:15:00-0500", zone, now))
    }

    @Test fun timezoneFreeDatesAndTimesAreNotShifted() {
        assertEquals("Сегодня, 15 декабря", DateUtils.formatRelativeDateTime("2026-12-15", zone, now))
        assertEquals("Сегодня, 15 декабря в 08:15", DateUtils.formatRelativeDateTime("2026-12-15 08:15", zone, now))
    }

    @Test fun invalidCalendarDatesAreNotUsedForTerms() {
        assertEquals("", DateUtils.normalizePeriodDate("31.02.2026", 2025))
        assertEquals("", DateUtils.normalizePeriodDate("2026-13-01", 2025))
        assertEquals("2028-02-29", DateUtils.normalizePeriodDate("29.2", 2027))
        assertEquals("2026-01-28", DateUtils.normalizePeriodDate("28.01", 2025))
        assertEquals("2025-10-28", DateUtils.normalizePeriodDate("28.1", 2025))
    }

    @Test fun selectedAcademicYearControlsFallbackTerms() {
        val periods = DateUtils.resolveStudyPeriods(emptyList(), emptyList(), "QUARTERS", todayOverride = "2024-01-23")
        assertEquals("2023-09-01", periods.first().startDate)
        assertTrue(periods.single { it.isCurrent }.startDate.startsWith("2024-01"))
    }
}
