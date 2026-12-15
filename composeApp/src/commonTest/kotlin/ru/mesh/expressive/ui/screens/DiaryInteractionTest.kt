package ru.mesh.expressive.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import ru.mesh.expressive.data.model.GradeScale
import ru.mesh.expressive.data.model.HomeworkItem
import ru.mesh.expressive.data.model.LessonScheduleItem
import ru.mesh.expressive.data.model.MarkItem
import ru.mesh.expressive.data.model.StudentWorkAttachmentInfo
import ru.mesh.expressive.data.model.WorkbookActiveLessonItem
import ru.mesh.expressive.data.model.WorkbookUiState
import ru.mesh.expressive.ui.components.formatMarkBadgeText
import ru.mesh.expressive.ui.viewmodel.matchHomeworkLessonId

class DiaryInteractionTest {
    private val point = MarkItem(rawValue = ".", value = 0, isPoint = true, pointDate = "2001-01-01")
    private val studentFile = StudentWorkAttachmentInfo("photo", "page.jpg", "", "jpg", 1, 100, "student")
    private val lesson = WorkbookActiveLessonItem(
        lessonScheduleItemId = 42, subjectName = "История", date = "2026-09-01",
        startTime = "10:00", endTime = "10:40", beginMs = 100, endMs = 140,
        deadlineMs = 145, studentWorkId = 88, files = listOf(studentFile)
    )

    @Test
    fun expiredPointUsesOnlyConfirmedScale() {
        for (scale in listOf(GradeScale.UNKNOWN, GradeScale.TEN)) {
            val actual = point.copy(scale = scale)
            assertTrue(actual.isPointExpired)
            assertEquals(0, actual.effectiveValue)
            assertEquals("•", formatMarkBadgeText(".", 0, true, true, actual.effectiveValue))
        }
        val five = point.copy(scale = GradeScale.FIVE)
        assertEquals(2, five.effectiveValue)
        assertEquals("2", formatMarkBadgeText(".", 0, true, true, five.effectiveValue))
        assertEquals(0, five.copy(pointDate = "2999-01-01").effectiveValue)
    }

    @Test
    fun doubledLessonUsesUnambiguousHomeworkDescription() {
        val homework = HomeworkItem(subject = "История", description = "§ 2")
        val first = LessonScheduleItem(id = "11", subject = "История", homework = "§ 1")
        val second = first.copy(id = "12", homework = "§ 2 ")
        val pair = listOf(first, second)
        assertEquals(12L, matchHomeworkLessonId(homework, pair, true))
        assertNull(matchHomeworkLessonId(homework.copy(description = ""), pair, true))
        assertNull(matchHomeworkLessonId(homework, listOf(first), false))
        assertNull(matchHomeworkLessonId(homework, listOf(first.copy(homework = "§ 2"), second), true))
    }

    @Test
    fun subjectIdIsStrongerThanSameName() {
        val homework = HomeworkItem(subject = "История", subjectId = 2)
        val sameName = LessonScheduleItem(id = "11", subject = "История", subjectId = 1)
        assertNull(matchHomeworkLessonId(homework, listOf(sameName), true))
        assertEquals(11L, matchHomeworkLessonId(homework.copy(subjectId = 1), listOf(sameName), true))
    }

    @Test
    fun clubTimesAreRealAndOrdered() {
        assertTrue(validClubTimes("09:00", "11:00"))
        assertTrue(validClubTimes("9:05", ""))
        assertFalse(validClubTimes("9:5", "10:00"))
        assertFalse(validClubTimes("09:05", "09:05"))
        assertFalse(validClubTimes("23:00", "01:00"))
        assertFalse(validClubTimes("24:00", ""))
        assertFalse(validClubTimes("10:60", ""))
        assertFalse(validClubTimes("", "10:00"))
    }

    @Test
    fun editWindowIncludesGraceButExcludesDeadline() {
        assertFalse(lesson.isEditableAt(99))
        assertTrue(lesson.isEditableAt(100))
        assertTrue(lesson.isEditableAt(140))
        assertFalse(lesson.isEditableAt(145))
    }

    @Test
    fun replacementRechecksCurrentFileAndOrderAfterCameraReturns() {
        fun stateFor(item: WorkbookActiveLessonItem) = WorkbookUiState(activeLessons = listOf(item))
        val moved = lesson.copy(files = listOf(studentFile.copy(ordinal = 3)))
        assertEquals(3, stateFor(moved).editableFile(lesson, studentFile, 120)?.second?.ordinal)
        assertNull(stateFor(moved).editableFile(lesson, studentFile, 145))
        assertNull(stateFor(moved.copy(studentWorkId = 99)).editableFile(lesson, studentFile, 120))
        assertNull(stateFor(moved.copy(files = emptyList())).editableFile(lesson, studentFile, 120))
        val teacherCopy = moved.copy(files = listOf(studentFile.copy(uploadedBy = "teacher")))
        assertNull(stateFor(teacherCopy).editableFile(lesson, studentFile, 120))
        assertNull(stateFor(moved).copy(uploadingLessonId = 42).editableFile(lesson, studentFile, 120))
    }
}
