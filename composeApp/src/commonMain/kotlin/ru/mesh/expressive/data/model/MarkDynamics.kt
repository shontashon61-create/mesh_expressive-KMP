package ru.mesh.expressive.data.model

import ru.mesh.expressive.util.MarkHistoryOrdering

/** One counted mark on the dynamics chart plus the running average right after it. */
data class MarkDynamicsPoint(
    val mark: MarkItem,
    val value: Int,
    /** Running average after this mark; null when it cannot be computed (mixed scales). */
    val runningAverage: Double?
)

data class MarkDynamics(
    val points: List<MarkDynamicsPoint>,
    val scale: GradeScale,
    val minLevel: Int,
    val maxLevel: Int
) {
    val isEmpty: Boolean get() = points.isEmpty()

    /** Change of the running average from the first to the last mark; null with fewer than two values. */
    val averageTrend: Double?
        get() {
            val first = points.firstOrNull()?.runningAverage ?: return null
            val last = points.lastOrNull()?.runningAverage ?: return null
            return if (points.size >= 2) last - first else null
        }
}

object MarkDynamicsBuilder {
    /**
     * Oldest to newest. Only marks that the scale rules really count are drawn: point marks that are
     * still pending, marks outside the scale and the like are skipped, never guessed.
     */
    fun build(marks: List<MarkItem>, weighted: Boolean): MarkDynamics {
        val ordered = MarkHistoryOrdering.newestFirst(marks).asReversed()
        val counted = ordered.filter { MarkScale.countedValue(it) != null }
        val scale = MarkScale.scaleOf(counted)
        val points = counted.mapIndexed { index, mark ->
            val average = MarkScale.average(counted.subList(0, index + 1), weighted)
            MarkDynamicsPoint(
                mark = mark,
                value = MarkScale.countedValue(mark) ?: 0,
                runningAverage = average.value.takeIf { average.hasValue && !average.mixedScales }
            )
        }
        val values = points.map { it.value }
        val (minLevel, maxLevel) = when (scale) {
            GradeScale.FIVE -> 2 to 5
            GradeScale.TEN -> 1 to 10
            GradeScale.UNKNOWN -> {
                val lo = values.minOrNull() ?: 0
                val hi = values.maxOrNull() ?: 1
                lo to (if (hi > lo) hi else lo + 1)
            }
        }
        return MarkDynamics(points, scale, minLevel, maxLevel)
    }
}
