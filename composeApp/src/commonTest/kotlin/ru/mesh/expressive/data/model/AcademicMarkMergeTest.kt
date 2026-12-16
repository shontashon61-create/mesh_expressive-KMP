package ru.mesh.expressive.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import ru.mesh.expressive.util.DateUtils

class AcademicMarkMergeTest {
    private val dated = MarkItem(id = "42", date = "2026-12-07", value = 3, rawValue = "3")
    private val fixed = dated.copy(value = 5, rawValue = "5*")
    private val period = SubjectPeriodInfo(
        title = "2 четверть", startDate = "2026-11-02", endDate = "2026-12-26",
        marks = listOf(dated), average = 3.0, serverAverage = 3.0, count = 1
    )
    private val option = StudyPeriodOption("q2", period.title, startDate = period.startDate, endDate = period.endDate)

    private fun scope(marks: List<MarkItem>, quarter: SubjectPeriodInfo) = DateUtils.scopeSubjectToPeriod(
        SubjectSummary(marks = marks, periods = listOf(quarter)), option, true, null, "2026-12-16"
    )

    @Test fun correctionRefreshesQuarterAndInvalidatesOutdatedServerAverage() {
        val history = dated.copy(id = "33", date = "2026-09-11")
        val merged = mergeRecentMarks(listOf(history, dated), listOf(fixed))
        val current = period.afterShortRefresh(merged, SubjectMarksShortItemDTO())
        assertEquals(listOf(fixed, history), merged)
        assertEquals(listOf(fixed), current.marks)
        assertNull(current.serverAverage)
        val scoped = scope(merged, current)
        assertEquals(5.0, scoped.getEffectiveAverage(showWeighted = true))
        assertEquals(listOf(fixed), scope(merged, period).marks)
    }

    @Test fun aFreshPeriodAverageWinsButOtherPeriodAverageIsNotBorrowed() {
        val short = SubjectMarksShortItemDTO(
            period = "1 четверть", average = "3.50",
            periods = listOf(SubjectMarksPeriodItemDTO(title = period.title, value = "4,80"))
        )
        assertEquals(4.8, period.afterShortRefresh(listOf(fixed), short).serverAverage)
        assertNull(period.afterShortRefresh(listOf(fixed), short.copy(periods = null)).serverAverage)
        assertEquals(period, period.afterShortRefresh(listOf(dated), short.copy(periods = null)))
    }

    @Test fun movingAMarkOutOfTheQuarterDoesNotResurrectTheOldCopy() {
        val moved = fixed.copy(date = "2027-01-16")
        assertTrue(scope(listOf(moved), period).marks.isEmpty())
        assertTrue(period.afterShortRefresh(listOf(moved), SubjectMarksShortItemDTO()).marks.isEmpty())
    }

    @Test fun idlessGradesAreMatchedAcrossSourcesButNotWithinThem() {
        val anon = dated.copy(id = "")
        val other = anon.copy(weight = 2.0)
        val newer = fixed.copy(id = "")
        val source = listOf(anon, anon, other, newer)
        val year = mergeMarkSources(source, listOf(anon, other), source.map { it.copy(createdAt = it.date) })
        assertEquals(4, year.size)
        val scoped = scope(year, period.copy(marks = listOf(anon, other), serverAverage = null))
        assertEquals(4, scoped.marks.size)
        assertEquals(2, scoped.marks.count { it == anon })
        assertEquals(3.5, scoped.getEffectiveAverage(showWeighted = false))
        assertEquals(2, mergeRecentMarks(emptyList(), listOf(anon, anon)).size)
    }

    @Test fun correctedAnonymousGradeAndDeletedGradeDoNotReappearInQuarter() {
        val anonymous = dated.copy(id = "")
        val corrected = fixed.copy(id = "")
        val before = period.copy(marks = listOf(anonymous, dated), count = 2)
        val year = mergeRecentMarks(before.marks, listOf(corrected))
        val current = before.afterShortRefresh(year, SubjectMarksShortItemDTO())
        assertEquals(listOf(corrected), current.marks)
        assertEquals(1, current.count)
        assertEquals(5.0, scope(year, current).getEffectiveAverage(showWeighted = true))
    }

    @Test fun partialRefreshRetainsOriginalDateAndScaleWhenOmitted() {
        val detailed = dated.copy(createdAt = "2026-12-07T09:05:01", scale = GradeScale.TEN)
        val recent = fixed.copy(date = "", createdAt = "")
        assertEquals(
            detailed.copy(value = fixed.value, rawValue = fixed.rawValue),
            mergeRecentMarks(listOf(detailed), listOf(recent)).single()
        )
    }

    @Test fun periodWithoutDatesStillReceivesAnIdCorrection() {
        val undated = period.copy(startDate = "", endDate = "")
        val merged = undated.afterShortRefresh(listOf(fixed, dated.copy(id = "77")), SubjectMarksShortItemDTO())
        assertEquals(listOf(fixed), merged.marks)
    }
}
