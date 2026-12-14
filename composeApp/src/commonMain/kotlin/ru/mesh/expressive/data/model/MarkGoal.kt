package ru.mesh.expressive.data.model

import kotlin.math.ceil

/** One way to reach a goal average: [count] more marks of [mark], each with weight [weight]. */
data class MarkGoalOption(val mark: Int, val count: Int, val weight: Double)

sealed interface MarkGoalResult {
    /** The current average already meets the goal. */
    data class Reached(val current: Double) : MarkGoalResult
    /** Options sorted from the fewest marks needed. */
    data class Options(val current: Double, val options: List<MarkGoalOption>) : MarkGoalResult
    /** No mark of the scale reaches the goal within the limit. */
    data object Unreachable : MarkGoalResult
    /** Scale is not confirmed by the API or chosen in Settings, or the scales are mixed: show nothing. */
    data object UnknownScale : MarkGoalResult
    /** Goal is outside the scale. */
    data object InvalidGoal : MarkGoalResult
}

object MarkGoalPlanner {
    private const val EPS = 1e-9

    /**
     * What marks are needed to bring the subject average to [goal]. Uses the same counting rules as
     * [MarkScale.average] (pending points, dropped and text marks are ignored) and the same weighting
     * switch. Works only on a confirmed or user-selected FIVE / TEN scale; never guesses it.
     */
    fun plan(
        marks: List<MarkItem>,
        weighted: Boolean,
        goal: Double,
        newMarkWeight: Double = 1.0,
        maxCount: Int = 20
    ): MarkGoalResult {
        val average = MarkScale.average(marks, weighted)
        if (average.mixedScales) return MarkGoalResult.UnknownScale
        val scale = MarkScale.effective(average.scale)
        val levels = when (scale) {
            GradeScale.FIVE -> 2..5
            GradeScale.TEN -> 1..10
            GradeScale.UNKNOWN -> return MarkGoalResult.UnknownScale
        }
        if (!goal.isFinite() || goal < levels.first || goal > levels.last) return MarkGoalResult.InvalidGoal
        val w = if (weighted) newMarkWeight else 1.0
        if (!w.isFinite() || w <= 0.0 || maxCount < 1) return MarkGoalResult.InvalidGoal

        var sum = 0.0
        var totalWeight = 0.0
        for (mark in marks) {
            val counted = MarkScale.countedValue(mark) ?: continue
            val mw = if (weighted) mark.weight else 1.0
            if (mw.isFinite() && mw > 0.0) {
                sum += counted * mw
                totalWeight += mw
            }
        }
        val current = if (totalWeight > 0.0) sum / totalWeight else 0.0
        if (totalWeight > 0.0 && current + EPS >= goal) return MarkGoalResult.Reached(current)

        val deficit = goal * totalWeight - sum
        val options = levels.reversed().mapNotNull { value ->
            if (totalWeight == 0.0) {
                return@mapNotNull if (value >= goal) MarkGoalOption(value, 1, w) else null
            }
            val gain = w * (value - goal)
            if (gain <= EPS) return@mapNotNull null
            val count = ceil(deficit / gain - EPS).toInt().coerceAtLeast(1)
            if (count > maxCount) null else MarkGoalOption(value, count, w)
        }.sortedBy { it.count }
        return if (options.isEmpty()) MarkGoalResult.Unreachable else MarkGoalResult.Options(current, options)
    }
}
