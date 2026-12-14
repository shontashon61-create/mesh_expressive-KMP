package ru.mesh.expressive.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarkDynamicsTest {
    private fun mark(id: String, value: Int, date: String, scale: GradeScale = GradeScale.FIVE) = MarkItem(
        id = id,
        value = value,
        rawValue = value.toString(),
        date = date,
        createdAt = date + "T10:00:00Z",
        scale = scale
    )

    @Test
    fun pointsAreOldestFirstWithRunningAverage() {
        val marks = listOf(
            mark("3", 4, "2026-12-03"),
            mark("1", 3, "2026-12-01"),
            mark("2", 5, "2026-12-02")
        )
        val dynamics = MarkDynamicsBuilder.build(marks, weighted = false)
        assertEquals(listOf(3, 5, 4), dynamics.points.map { it.value })
        assertEquals(listOf(3.0, 4.0, 4.0), dynamics.points.map { it.runningAverage })
        assertEquals(GradeScale.FIVE, dynamics.scale)
        assertEquals(2, dynamics.minLevel)
        assertEquals(5, dynamics.maxLevel)
        assertEquals(1.0, dynamics.averageTrend)
    }

    @Test
    fun tenPointScaleUsesOneToTenLevels() {
        val marks = listOf(
            mark("1", 6, "2026-12-01", GradeScale.TEN),
            mark("2", 10, "2026-12-02", GradeScale.TEN)
        )
        val dynamics = MarkDynamicsBuilder.build(marks, weighted = false)
        assertEquals(1, dynamics.minLevel)
        assertEquals(10, dynamics.maxLevel)
        assertEquals(8.0, dynamics.points.last().runningAverage)
    }

    @Test
    fun uncountedMarksAreSkippedNotGuessed() {
        val pending = MarkItem(id = "9", value = 0, rawValue = ".", isPoint = true, date = "2026-12-04", createdAt = "2026-12-04T10:00:00Z")
        val dynamics = MarkDynamicsBuilder.build(listOf(mark("1", 4, "2026-12-01"), pending), weighted = false)
        assertEquals(1, dynamics.points.size)
        assertNull(dynamics.averageTrend)
    }

    @Test
    fun emptyInputGivesEmptyDynamics() {
        val dynamics = MarkDynamicsBuilder.build(emptyList(), weighted = true)
        assertTrue(dynamics.isEmpty)
    }
}
