package ru.mesh.expressive.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import ru.mesh.expressive.data.model.StudentWorkAttachmentInfo
import ru.mesh.expressive.data.model.WorkbookActiveLessonItem
import ru.mesh.expressive.data.model.WorkbookUiState

class GiftAndWorkbookReviewTest {
    private val first = RecipientOption("A101", "Ученик А", "")
    private val second = RecipientOption("B202", "Ученик Б", "")
    private val self = RecipientOption("C303", "Мой профиль", "")

    private fun resolve(mode: RecipientSelectionMode, manual: String) =
        resolveGiftRecipient(mode, first.id, manual, listOf(first), listOf(second), self)

    @Test
    fun manualSelectionNeverReusesThePreviousName() {
        assertEquals(first, resolve(RecipientSelectionMode.CLASSMATES, ""))
        assertNull(resolve(RecipientSelectionMode.MANUAL, ""))
        assertNull(resolve(RecipientSelectionMode.MANUAL, "ZZ999"))
        assertEquals(second, resolve(RecipientSelectionMode.MANUAL, " b202 "))
        assertNull(resolve(RecipientSelectionMode.MANUAL, "B20"))
        assertEquals(first, resolve(RecipientSelectionMode.MANUAL, "A101"))
        assertNull(resolve(RecipientSelectionMode.SCHOOL, "A101"))
    }

    @Test
    fun missingDemoAndAliasIdsAreNotDestinationsForManualEntry() {
        val eligible = listOf(
            first, first.copy(id = ""), first.copy(id = "DEMO1002"),
            first.copy(id = "B202", name = " "), first.copy(id = " self ")
        ).availableGiftRecipients()
        assertEquals(listOf(first), eligible)
        assertNull(resolve(RecipientSelectionMode.MANUAL, "SELF"))
        assertNull(resolve(RecipientSelectionMode.MANUAL, "my_self"))
        assertNull(resolve(RecipientSelectionMode.MANUAL, "DEMO1002"))
        assertNull(resolveGiftRecipient(RecipientSelectionMode.MANUAL, first.id, first.id, emptyList(), emptyList(), self))
        assertEquals(self, resolveGiftRecipient(RecipientSelectionMode.CLASSMATES, "SELF", "", eligible, emptyList(), self))
    }

    @Test
    fun deletionRequiresTheSameEditableAttachmentAndAnOpenDeadline() {
        val file = StudentWorkAttachmentInfo("f1", "test.jpg", "", "jpg", 0, 100L, "student")
        val lesson = WorkbookActiveLessonItem(
            lessonScheduleItemId = 11L, subjectName = "Физика", date = "", startTime = "", endTime = "",
            beginMs = 100L, endMs = 200L, deadlineMs = 300L, studentWorkId = 12L, files = listOf(file)
        )
        val state = WorkbookUiState(activeLessons = listOf(lesson))
        val target = WorkbookDeleteTarget(11L, 12L, file.id, file.fileName, lesson.subjectName)
        assertTrue(target.isAvailable(state, 250L))
        assertFalse(target.isAvailable(state, 300L))
        assertFalse(target.isAvailable(state.copy(uploadingLessonId = 11L), 250L))
        assertFalse(target.isAvailable(state.copy(activeLessons = emptyList()), 250L))
        assertFalse(target.copy(workId = 13L).isAvailable(state, 250L))
        assertFalse(target.copy(fileId = "f2").isAvailable(state, 250L))
        assertFalse(target.copy(fileName = "new.jpg").isAvailable(state, 250L))
        val teacher = lesson.copy(files = listOf(file.copy(uploadedBy = "teacher")))
        assertFalse(target.isAvailable(state.copy(activeLessons = listOf(teacher)), 250L))
    }
}
