package ru.mesh.expressive.data.repository

import ru.mesh.expressive.data.model.HomeworkItem
import ru.mesh.expressive.data.model.HomeworksShortItemDTO
import ru.mesh.expressive.data.model.LessonMaterialItem
import ru.mesh.expressive.data.model.LessonMaterialUrlDTO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HomeworkMatchingTest {
    @Test
    fun distinctHomeworkEntriesWithIdenticalTextStaySeparate() {
        val one = HomeworkItem(id = "1", homeworkEntryStudentId = 1, subject = "Физика", description = "ЦДЗ")
        val two = one.copy(id = "2", homeworkEntryStudentId = 2)
        assertEquals(listOf(one, two), mergeHomeworkLists(listOf(one, two, one), emptyList()))
    }

    @Test
    fun doNotMarkAnotherHomeworkFromTheSameLesson() {
        val one = HomeworksShortItemDTO(1, lessonId = 7, subjectName = "Физика", description = "№ 1")
        val two = one.copy(homeworkEntryStudentId = 2, description = "№ 2")
        val target = HomeworkItem(lessonId = 7, subject = "Физика", description = "№ 2")
        assertEquals(two, matchHomeworkEntry(target, listOf(one, two)))
        assertNull(matchHomeworkEntry(target.copy(description = "№ 3"), listOf(one, two)))
    }

    @Test
    fun freshLinkMustCorrespondToTheSelectedMaterial() {
        val one = LessonMaterialItem("ЦДЗ", materialUuid = "aaa", homeworkEntryId = 100)
        val two = one.copy(materialUuid = "bbb", homeworkEntryId = 200)
        assertEquals(two, matchLaunchMaterial(listOf(one, two), "bbb", 200, ""))
        assertNull(matchLaunchMaterial(listOf(one, two), "ccc", null, ""))
        assertNull(matchLaunchMaterial(listOf(one, two), null, null, ""))
    }

    @Test
    fun fileFoundOnlyInDetailedResponseIsNotDropped() {
        val original = listOf(LessonMaterialUrlDTO("", "file_link"))
        val details = listOf(LessonMaterialUrlDTO("https://example.test/a.pdf", "file_link"))
        assertEquals("https://example.test/a.pdf", lessonFileUrl(original, details))
    }
}
