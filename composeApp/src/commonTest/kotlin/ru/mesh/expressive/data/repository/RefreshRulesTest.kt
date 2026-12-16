package ru.mesh.expressive.data.repository

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ru.mesh.expressive.data.remote.EpguDatamartResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RefreshRulesTest {
    @Test
    fun onlyOneOwnerRunsAndForcedRequestsAreNotLost() {
        val gate = ProfileRefreshGate()
        assertTrue(gate.tryStart(false))
        assertFalse(gate.tryStart(false))
        assertFalse(gate.tryStart(true))
        assertFalse(gate.tryStart(true))
        assertTrue(gate.finishAndRepeat())
        assertTrue(gate.running)
        assertFalse(gate.finishAndRepeat())
        assertFalse(gate.running)
        assertTrue(gate.tryStart(true))
        gate.abort()
        assertTrue(gate.tryStart(false))
    }

    @Test
    fun emptyDaysReplaceCacheOnlyWhenEveryWeekWasConfirmed() {
        val first = EpguDatamartResponse("lessons", "42", "012027", data = emptyList())
        val second = first.copy(intervalId = "022027")
        fun complete(vararg responses: EpguDatamartResponse) =
            hasFullLessonSnapshot(responses.toList(), "lessons", "42", listOf("012027", "022027"), 0)
        assertTrue(complete(first, second))
        assertFalse(complete(first))
        assertFalse(complete(first, first))
        assertFalse(complete(first, second.copy(data = null)))
        assertFalse(complete(first, second.copy(dataStatus = "error")))
        assertFalse(complete(first, second.copy(prevHash = "delta")))
        assertFalse(complete(first, second.copy(studentId = "99")))
    }

    @Test
    fun fullSyncRequiresEveryIntervalForEachSourceButAcceptsExplicitEmpty() {
        val weeks = listOf("012027", "022027")
        for (type in listOf("student_marks", "student_marks_college", "student_homeworks_materials",
            "student_homeworks_materials_college", "student_lessons", "student_lessons_college")) {
            val first = EpguDatamartResponse(type, "42", weeks.first(), data = emptyList())
            val second = first.copy(intervalId = weeks.last())
            val unrelated = first.copy(objType = "student_statsubject")
            fun complete(rows: List<EpguDatamartResponse>, count: Int = 0) =
                hasFullEpguSnapshot(rows + unrelated, type, "42", weeks, count)
            assertTrue(complete(listOf(second, first)))
            assertFalse(complete(listOf(first)))
            assertFalse(complete(listOf(first, first)))
            for (bad in listOf(second.copy(data = null), second.copy(studentId = "99"),
                second.copy(prevHash = "partial"), second.copy(dataStatus = "pending"),
                second.copy(dataStatus = "error"))) {
                assertFalse(complete(listOf(first, bad)))
            }
            val row = buildJsonObject { put("student_id", "42") }
            val withData = first.copy(data = listOf(row))
            assertTrue(complete(listOf(withData, second), 1))
            assertFalse(complete(listOf(withData, second), 0))
            assertFalse(complete(listOf(withData), 1))
            for (bad in listOf(buildJsonObject { put("obj_action", "delete") },
                buildJsonObject { put("student_id", "99") })) {
                assertFalse(complete(listOf(first.copy(data = listOf(bad)), second), 1))
            }
        }
    }

    @Test
    fun buffetPriceAndTransactionDatePreserveUnitsAndDayOrder() {
        assertEquals("35,05 ₽", formatBuffetPrice(3505))
        assertEquals("35 ₽", formatBuffetPrice(3500))
        assertEquals("15.12", formatMealOrderDate("2026-12-15T10:00:00"))
    }
}
