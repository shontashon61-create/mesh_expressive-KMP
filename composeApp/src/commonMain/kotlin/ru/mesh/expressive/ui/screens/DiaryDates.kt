package ru.mesh.expressive.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import ru.mesh.expressive.data.model.LessonScheduleItem
import ru.mesh.expressive.util.CollegeScheduleUtils

internal fun List<LessonScheduleItem>.forDiaryDate(date: String) =
    filter { it.date.isBlank() || it.date.substringBefore("T") == date }

// Week offset + zero-based day index. Sunday is shown only when it has activities.
internal fun schedulePosition(
    today: LocalDate, tomorrow: Boolean, hasSundayActivities: Boolean = false
): Pair<Int, Int>? {
    val index = today.dayOfWeek.ordinal + if (tomorrow) 1 else 0
    return if (index == 6 && !hasSundayActivities) null else (index / 7) to (index % 7)
}

internal fun openFollowingWeek(today: LocalDate, todayEmpty: Boolean, tomorrowEmpty: Boolean) =
    todayEmpty && when (today.dayOfWeek) {
        DayOfWeek.SUNDAY -> true
        DayOfWeek.SATURDAY -> tomorrowEmpty
        else -> false
    }

internal fun defaultScheduleDay(
    today: LocalDate, tomorrow: Boolean, hasSundayActivities: Boolean, todayEmpty: Boolean
): Int {
    if (today.dayOfWeek == DayOfWeek.SUNDAY) return if (hasSundayActivities) DayOfWeek.SUNDAY.ordinal else 0
    if (today.dayOfWeek == DayOfWeek.SATURDAY && hasSundayActivities && todayEmpty) return DayOfWeek.SUNDAY.ordinal
    return schedulePosition(today, tomorrow, hasSundayActivities)?.second ?: today.dayOfWeek.ordinal
}

internal fun isLessonCurrentlyOngoing(
    lesson: LessonScheduleItem,
    now: Instant = Clock.System.now(),
    zone: TimeZone = TimeZone.currentSystemDefault()
): Boolean {
    if (lesson.isCanceled) return false
    val beginMs = lesson.beginUtcMs
    val endMs = lesson.endUtcMs
    if (beginMs != null && endMs != null && beginMs > 0 && endMs > beginMs) {
        return now.toEpochMilliseconds() in beginMs until endMs
    }
    val local = now.toLocalDateTime(zone)
    if (lesson.date.isNotBlank() && lesson.date.substringBefore("T") != local.date.toString()) return false
    val start = CollegeScheduleUtils.parseTimeMinutes(lesson.startTime) ?: return lesson.isOngoing
    val end = CollegeScheduleUtils.parseTimeMinutes(lesson.endTime) ?: return lesson.isOngoing
    return (local.hour * 60 + local.minute) in start until end
}

@Composable
internal fun rememberLessonOngoing(lesson: LessonScheduleItem): Boolean = key(lesson) {
    produceState(initialValue = isLessonCurrentlyOngoing(lesson)) {
        while (!lesson.isCanceled) {
            delay(10_000L)
            value = isLessonCurrentlyOngoing(lesson)
        }
    }.value
}
