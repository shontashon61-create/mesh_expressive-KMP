package ru.mesh.expressive.data.repository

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
    fun buffetPriceAndTransactionDatePreserveUnitsAndDayOrder() {
        assertEquals("35,05 ₽", formatBuffetPrice(3505))
        assertEquals("35 ₽", formatBuffetPrice(3500))
        assertEquals("15.12", formatMealOrderDate("2026-12-15T10:00:00"))
    }
}
