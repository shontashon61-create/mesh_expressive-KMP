package ru.mesh.expressive.ui.viewmodel

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import ru.mesh.expressive.data.model.MarkScale
import ru.mesh.expressive.data.model.SubjectSummary

internal fun rolling30DayGpa(subjects: List<SubjectSummary>, weighted: Boolean, today: LocalDate): Double {
    val first = today.minus(29, DateTimeUnit.DAY)
    val averages = subjects.mapNotNull { subject ->
        val recent = subject.marks.filter { mark ->
            val day = runCatching { LocalDate.parse(mark.date.take(10)) }.getOrNull()
            day != null && day in first..today
        }
        MarkScale.average(recent, weighted).takeIf { it.hasValue }?.value
    }
    return if (averages.isEmpty()) 0.0 else averages.average()
}

internal fun serverGpaForMarks(
    subjects: List<SubjectSummary>,
    wholeYear: Boolean,
    profileGpa: Double
): Double {
    val averages = subjects.mapNotNull { it.serverAverage?.takeIf { value -> value > 0.0 } }
    return when {
        averages.isNotEmpty() -> averages.average()
        wholeYear && profileGpa > 0.0 -> profileGpa
        else -> 0.0
    }
}
