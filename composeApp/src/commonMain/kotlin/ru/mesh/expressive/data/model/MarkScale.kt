package ru.mesh.expressive.data.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Grade scale of a single mark.
 *
 * The scale is taken only from an explicit API field that belongs to the mark itself
 * (`values[].grade_system_type`). It is never guessed from mark values or averages:
 * a "1", a "6..10" or an average above 5 says nothing reliable about the scale.
 */
@Serializable
enum class GradeScale { FIVE, TEN, UNKNOWN }

enum class AverageSource { SERVER, LOCAL, NONE }

/** How a single mark takes part in a local average. */
sealed interface MarkCount {
    data class Counted(val value: Int) : MarkCount
    /** Active point (not expired): never counted, not an error. */
    data object PendingPoint : MarkCount
    /** A mark that should count but has no confirmed numeric value for its scale. */
    data object Dropped : MarkCount
    /** Text marks ("зач", "осв", ...): not part of numeric averages. */
    data object NotNumeric : MarkCount
}

data class MarkAverage(
    val value: Double,
    val countedMarks: Int,
    val droppedMarks: Int,
    val pendingPoints: Int,
    val scale: GradeScale,
    val mixedScales: Boolean = false
) {
    val hasValue: Boolean get() = countedMarks > 0 && value > 0.0
    /** Some marks were left out: the value is not an average over all marks. */
    val isPartial: Boolean get() = droppedMarks > 0

    companion object {
        val EMPTY = MarkAverage(0.0, 0, 0, 0, GradeScale.UNKNOWN)
    }
}

data class DisplayedAverage(
    val value: Double,
    val source: AverageSource,
    val isPartial: Boolean = false,
    val countedMarks: Int = 0,
    val droppedMarks: Int = 0,
    val scale: GradeScale = GradeScale.UNKNOWN
) {
    val hasValue: Boolean get() = source != AverageSource.NONE && value > 0.0

    /** Five-point thresholds require a confirmed API scale or explicit Settings choice. */
    val allowsFivePointForecast: Boolean
        get() = hasValue && scale == GradeScale.FIVE && value <= 5.0

    companion object {
        val NONE = DisplayedAverage(0.0, AverageSource.NONE)
    }
}

object MarkScale {
    private val FIVE_RANGE = 2..5
    private val TEN_RANGE = 1..10

    /**
     * The grading system the user picked in Settings. UNKNOWN means "Auto": use only the scale the
     * API confirmed for each mark. FIVE / TEN is an explicit user decision and overrides the API
     * field for every mark (the user knows which system their school uses).
     * Compose state, so screens that read it recompute when the setting changes.
     */
    var userScale: GradeScale by mutableStateOf(GradeScale.UNKNOWN)

    fun effective(apiScale: GradeScale): GradeScale =
        if (userScale != GradeScale.UNKNOWN) userScale else apiScale

    fun fromPreference(value: String?): GradeScale = when (value?.trim()?.uppercase()) {
        "FIVE" -> GradeScale.FIVE
        "TEN" -> GradeScale.TEN
        else -> GradeScale.UNKNOWN
    }

    /** Maps an explicit `grade_system_type` value. Anything else stays UNKNOWN. */
    fun fromGradeSystemType(type: String?): GradeScale =
        when (type?.trim()?.lowercase()) {
            "five", "five_point" -> GradeScale.FIVE
            "ten", "ten_point" -> GradeScale.TEN
            else -> GradeScale.UNKNOWN
        }

    /**
     * Reads the scale from a mark's `values` array
     * (`[{"grade_system_type": "five", "grade": {...}}]`).
     * Missing, malformed or conflicting data gives UNKNOWN.
     */
    fun fromValuesJson(values: JsonElement?): GradeScale {
        val array = values as? JsonArray ?: return GradeScale.UNKNOWN
        val scales = array.mapNotNull { item ->
            val type = ((item as? JsonObject)?.get("grade_system_type") as? JsonPrimitive)
                ?.takeIf { it.isString }
                ?.content
            fromGradeSystemType(type).takeIf { it != GradeScale.UNKNOWN }
        }.distinct()
        return if (scales.size == 1) scales.first() else GradeScale.UNKNOWN
    }

    /** First explicit scale wins; conflicting explicit scales give UNKNOWN. */
    fun merge(vararg scales: GradeScale): GradeScale {
        val explicit = scales.filter { it != GradeScale.UNKNOWN }.distinct()
        return if (explicit.size == 1) explicit.first() else GradeScale.UNKNOWN
    }

    fun isInRange(value: Int, scale: GradeScale): Boolean = when (scale) {
        GradeScale.FIVE -> value in FIVE_RANGE
        GradeScale.TEN -> value in TEN_RANGE
        GradeScale.UNKNOWN -> false
    }

    private fun looksNumeric(raw: String): Boolean = raw.any { it.isDigit() }

    /**
     * Rules:
     * - active point: pending, not counted;
     * - expired point without a value: 2 only on a confirmed five-point scale, otherwise dropped;
     * - plain integer: counted when it fits the confirmed scale (FIVE 2..5, TEN 1..10),
     *   otherwise retain the raw mark for display only;
     * - "4-", "5+", "4/5" and similar: no confirmed numeric value, dropped;
     * - text marks: not numeric.
     */
    fun classify(mark: MarkItem, overrideValue: Int? = null): MarkCount {
        val scale = effective(mark.scale)
        if (overrideValue != null) {
            return if (isInRange(overrideValue, scale)) MarkCount.Counted(overrideValue) else MarkCount.Dropped
        }
        if (mark.isPointLike && !mark.isPointExpired) return MarkCount.PendingPoint
        val v = mark.value
        if (v <= 0) {
            if (mark.isPointLike) {
                return if (scale == GradeScale.FIVE) MarkCount.Counted(2) else MarkCount.Dropped
            }
            return if (looksNumeric(mark.rawValue)) MarkCount.Dropped else MarkCount.NotNumeric
        }
        return if (isInRange(v, scale)) MarkCount.Counted(v) else MarkCount.Dropped
    }

    fun countedValue(mark: MarkItem): Int? = (classify(mark) as? MarkCount.Counted)?.value

    fun validMarks(marks: List<MarkItem>): List<MarkItem> =
        marks.filter { classify(it) is MarkCount.Counted }

    /** Common explicit scale of the marks, UNKNOWN when absent or conflicting. */
    fun scaleOf(marks: Iterable<MarkItem>): GradeScale {
        val explicit = marks.map { effective(it.scale) }.filter { it != GradeScale.UNKNOWN }.distinct()
        return if (explicit.size == 1) explicit.first() else GradeScale.UNKNOWN
    }

    fun average(marks: List<MarkItem>, weighted: Boolean): MarkAverage {
        val explicit = marks.map { effective(it.scale) }.filter { it != GradeScale.UNKNOWN }.distinct()
        var sum = 0.0
        var totalWeight = 0.0
        var counted = 0
        var dropped = 0
        var pending = 0
        for (mark in marks) {
            when (val c = classify(mark)) {
                is MarkCount.Counted -> {
                    val w = if (weighted) mark.weight else 1.0
                    if (w.isFinite() && w > 0.0) {
                        sum += c.value * w
                        totalWeight += w
                        counted++
                    } else {
                        dropped++
                    }
                }
                MarkCount.PendingPoint -> pending++
                MarkCount.Dropped -> dropped++
                MarkCount.NotNumeric -> Unit
            }
        }
        if (explicit.size > 1) {
            // Five- and ten-point marks in one set: there is no honest single average.
            return MarkAverage(0.0, 0, counted + dropped, pending, GradeScale.UNKNOWN, mixedScales = true)
        }
        val scale = explicit.firstOrNull() ?: GradeScale.UNKNOWN
        val value = if (totalWeight > 0.0) sum / totalWeight else 0.0
        return MarkAverage(
            value = value,
            countedMarks = if (totalWeight > 0.0) counted else 0,
            droppedMarks = dropped,
            pendingPoints = pending,
            scale = scale
        )
    }
}
