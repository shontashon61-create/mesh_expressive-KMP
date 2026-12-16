package ru.mesh.expressive.data.repository

import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ru.mesh.expressive.data.model.LessonScheduleItem
import ru.mesh.expressive.data.model.SubjectSummary
import ru.mesh.expressive.data.remote.EpguDatamartResponse
import kotlin.test.*

class EpguMarksQueryTest {
    private val today = LocalDate(2026, 9, 15)
    private val query = EpguMarksQuery("42", false, today, 2026)

    @Test fun onlyMarksAndTheirAggregatesAreRequested() {
        assertEquals(setOf("student_marks", "student_pmarks", "student_ymarks", "student_statsubject"),
            query.requests.map { it.objType }.toSet())
        assertEquals(3, query.requests.count { it.objType == "student_marks" })
        assertTrue(query.requests.all { it.studentId == "42" })
        val college = EpguMarksQuery("73", true, today, null)
        assertEquals(3, college.requests.size)
        assertTrue(college.requests.all { it.objType == "student_marks_college" && it.studentId == "73" })
    }

    private val snapshot = query.requests.map { request ->
        EpguDatamartResponse(request.objType, request.studentId, request.intervalId!!, data = emptyList())
    }

    @Test fun partialOrStaleRepliesCannotReplaceCachedMarks() {
        fun read(rows: List<EpguDatamartResponse>) = query.summaries(rows, emptyMap(), emptyList())
        assertNotNull(read(snapshot))
        assertNull(read(snapshot.dropLast(1)))
        val first = snapshot.first()
        for (bad in listOf(first.copy(studentId = "other"), first.copy(prevHash = "delta"),
            first.copy(data = null), first.copy(dataStatus = "error"), snapshot.last())) {
            assertNull(read(listOf(bad) + snapshot.drop(1)))
        }
    }

    @Test fun mapsTheNewMarkWithoutReloadingLessonsOrTeachers() {
        val data = listOf(buildJsonObject {
            put("marks_id", "9")
            put("student_id", "42")
            put("lesson_id", "oldLesson")
            put("mark_value1", "5")
            put("mark_date", today.toString())
        })
        val lessons = mapOf(today.toString() to listOf(LessonScheduleItem(id = "oldLesson", subject = "Физика")))
        val previous = listOf(SubjectSummary(subject = "Физика", teacher = "Школьный учитель", targetMark = 4.7))
        val rows = snapshot.dropLast(1) + snapshot.last().copy(data = data)
        val updated = assertNotNull(query.summaries(rows, lessons, previous)).single()
        assertEquals(5, updated.marks.single().value)
        assertEquals("Физика", updated.subject)
        assertEquals("Школьный учитель", updated.teacher)
        assertEquals(4.7, updated.targetMark)
    }
}
