package ru.mesh.expressive.data.repository

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import ru.mesh.expressive.data.model.EventCalendarResponse
import ru.mesh.expressive.data.remote.EpguDatamartResponse

/** null: invalid range. Omitted days in a *confirmed complete* response are empty. */
internal fun <T> scheduleSnapshot(
    days: Map<String, List<T>>,
    beginDate: String,
    endDate: String
): Map<String, List<T>>? {
    val from = runCatching { LocalDate.parse(beginDate) }.getOrNull() ?: return null
    val to = runCatching { LocalDate.parse(endDate) }.getOrNull() ?: return null
    val count = from.daysUntil(to)
    if (count !in 0..366) return null
    return (0..count).associate { index ->
        val date = from.plus(index, DateTimeUnit.DAY).toString()
        date to days[date].orEmpty()
    }
}

internal fun EventCalendarResponse.isCompleteCalendar(begin: String, end: String): Boolean {
    val rows = response ?: return false
    if (totalCount != rows.size) return false
    return rows.all { row ->
        val raw = row.startAt?.take(10) ?: return@all false
        raw in begin..end && runCatching { LocalDate.parse(raw) }.isSuccess
    }
}

/** All requested intervals must be complete and belong to the active student. */
internal fun coversLessonWeeks(
    responses: List<EpguDatamartResponse>,
    type: String,
    studentId: String,
    intervals: List<String>
): Boolean {
    if (intervals.isEmpty() || studentId.isBlank()) return false
    val lessons = responses.filter { it.objType == type }
    if (lessons.any { it.studentId != studentId || it.intervalId !in intervals }) return false
    return intervals.all { interval ->
        val row = lessons.singleOrNull { it.intervalId == interval } ?: return@all false
        row.data != null && row.prevHash.isNullOrBlank() &&
            row.dataStatus?.lowercase() !in setOf("error", "partial", "pending", "loading", "processing", "failed")
    }
}
