package ru.mesh.expressive.data.model

import kotlin.test.Test
import kotlin.test.assertEquals

class MarkGoalTest {
    private fun mark(value: Int, scale: GradeScale = GradeScale.FIVE, weight: Double = 1.0) = MarkItem(
        id = value.toString(),
        value = value,
        rawValue = value.toString(),
        weight = weight,
        date = "2026-12-01",
        scale = scale
    )

    @Test
    fun fivesNeededForGoalOnFivePointScale() {
        val result = MarkGoalPlanner.plan(listOf(mark(3), mark(4)), weighted = false, goal = 4.5)
        assertEquals(MarkGoalResult.Options(3.5, listOf(MarkGoalOption(5, 4, 1.0))), result)
    }

    @Test
    fun goalAlreadyReached() {
        val result = MarkGoalPlanner.plan(listOf(mark(5), mark(5)), weighted = false, goal = 4.5)
        assertEquals(MarkGoalResult.Reached(5.0), result)
    }

    @Test
    fun weightsAreRespected() {
        val marks = listOf(mark(3, weight = 2.0), mark(5, weight = 1.0))
        val result = MarkGoalPlanner.plan(marks, weighted = true, goal = 4.0)
        val options = (result as MarkGoalResult.Options).options
        assertEquals(listOf(MarkGoalOption(5, 1, 1.0)), options)
    }

    @Test
    fun tenPointScaleUsesTenPointMarks() {
        val marks = listOf(mark(6, GradeScale.TEN), mark(8, GradeScale.TEN))
        val options = (MarkGoalPlanner.plan(marks, weighted = false, goal = 9.0) as MarkGoalResult.Options).options
        assertEquals(MarkGoalOption(10, 4, 1.0), options.first())
    }

    @Test
    fun unknownScaleShowsNothing() {
        val oldScale = MarkScale.userScale
        try {
            MarkScale.userScale = GradeScale.UNKNOWN
            val marks = listOf(mark(4, GradeScale.UNKNOWN), mark(4, GradeScale.UNKNOWN))
            assertEquals(MarkGoalResult.UnknownScale, MarkGoalPlanner.plan(marks, weighted = false, goal = 4.5))
        } finally {
            MarkScale.userScale = oldScale
        }
    }

    @Test
    fun explicitFiveFromSettingsIsUsed() {
        val oldScale = MarkScale.userScale
        try {
            MarkScale.userScale = GradeScale.FIVE
            val marks = listOf(mark(4, GradeScale.UNKNOWN), mark(4, GradeScale.UNKNOWN))
            val options = (MarkGoalPlanner.plan(marks, weighted = false, goal = 4.5) as MarkGoalResult.Options).options
            assertEquals(listOf(MarkGoalOption(5, 2, 1.0)), options)
        } finally {
            MarkScale.userScale = oldScale
        }
    }

    @Test
    fun tooManyMarksIsUnreachable() {
        val marks = listOf(mark(2), mark(2), mark(2))
        assertEquals(MarkGoalResult.Unreachable, MarkGoalPlanner.plan(marks, weighted = false, goal = 4.9, maxCount = 5))
    }

    @Test
    fun firstMarkCanReachTheMaximum() {
        val oldScale = MarkScale.userScale
        try {
            MarkScale.userScale = GradeScale.FIVE
            assertEquals(
                MarkGoalResult.Options(0.0, listOf(MarkGoalOption(5, 1, 1.0))),
                MarkGoalPlanner.plan(emptyList(), weighted = true, goal = 5.0)
            )
        } finally {
            MarkScale.userScale = oldScale
        }
    }

    @Test
    fun minimumGoalIsValidAndNaNIsNot() {
        val marks = listOf(mark(3))
        assertEquals(MarkGoalResult.Reached(3.0), MarkGoalPlanner.plan(marks, false, 2.0))
        assertEquals(MarkGoalResult.InvalidGoal, MarkGoalPlanner.plan(marks, false, Double.NaN))
    }

    @Test
    fun goalOutsideScaleIsInvalid() {
        assertEquals(MarkGoalResult.InvalidGoal, MarkGoalPlanner.plan(listOf(mark(4)), weighted = false, goal = 6.0))
    }
}
