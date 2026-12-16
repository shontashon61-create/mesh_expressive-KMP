package ru.mesh.expressive.data.repository

import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import ru.mesh.expressive.data.model.LessonScheduleItem

internal object KmpDateHelpers {
    private val ruMonthsGenitive = listOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря"
    )
    private val ruMonthsShort = listOf(
        "янв", "фев", "мар", "апр", "мая", "июн",
        "июл", "авг", "сен", "окт", "ноя", "дек"
    )
    private val ruDaysOfWeek = mapOf(
        DayOfWeek.MONDAY to "понедельник",
        DayOfWeek.TUESDAY to "вторник",
        DayOfWeek.WEDNESDAY to "среда",
        DayOfWeek.THURSDAY to "четверг",
        DayOfWeek.FRIDAY to "пятница",
        DayOfWeek.SATURDAY to "суббота",
        DayOfWeek.SUNDAY to "воскресенье"
    )

    fun today(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

    fun todayIso(): String = today().toString()

    fun nowIsoUtc(): String = Clock.System.now().toString()

    fun nowEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()

    fun mondayOfCurrentWeek(): LocalDate {
        val t = today()
        val offset = t.dayOfWeek.isoDayNumber - DayOfWeek.MONDAY.isoDayNumber
        return t.minus(offset, DateTimeUnit.DAY)
    }

    fun currentAcademicStartYear(): Int {
        val t = today()
        return if (t.monthNumber >= 8) t.year else t.year - 1
    }

    fun monthStartEndIso(): Pair<String, String> {
        val t = today()
        val start = LocalDate(t.year, t.monthNumber, 1)
        val nextMonth = start.plus(1, DateTimeUnit.MONTH)
        val end = nextMonth.minus(1, DateTimeUnit.DAY)
        return start.toString() to end.toString()
    }

    fun formatDayMonthRu(isoDate: String): String {
        val d = runCatching { LocalDate.parse(isoDate.take(10)) }.getOrNull() ?: return isoDate
        return "${d.dayOfMonth} ${ruMonthsGenitive[d.monthNumber - 1]}"
    }

    fun formatDayMonthShortRu(isoDate: String): String {
        val d = runCatching { LocalDate.parse(isoDate.take(10)) }.getOrNull() ?: return isoDate
        return "${d.dayOfMonth} ${ruMonthsShort[d.monthNumber - 1]}"
    }

    fun dayOfWeekNameRu(isoDate: String): String {
        val d = runCatching { LocalDate.parse(isoDate.take(10)) }.getOrNull() ?: return isoDate
        return ruDaysOfWeek[d.dayOfWeek] ?: ""
    }

    fun daysBetween(fromIso: String, toIso: String): Int? {
        val d1 = runCatching { LocalDate.parse(fromIso.take(10)) }.getOrNull() ?: return null
        val d2 = runCatching { LocalDate.parse(toIso.take(10)) }.getOrNull() ?: return null
        return d1.daysUntil(d2)
    }

    fun formatOneDecimal(value: Double): String {
        val tenths = kotlin.math.round(value * 10.0).toLong()
        val whole = tenths / 10
        val frac = kotlin.math.abs(tenths % 10)
        return "$whole.$frac"
    }
}

/** A successful range response is authoritative, including days with no lessons. */
internal fun replaceScheduleRange(
    cached: Map<String, List<LessonScheduleItem>>,
    fetched: Map<String, List<LessonScheduleItem>>,
    range: ClosedRange<LocalDate>,
): Map<String, List<LessonScheduleItem>> {
    val result = cached.toMutableMap()
    var day = range.start
    while (day <= range.endInclusive) {
        val key = day.toString()
        result[key] = fetched[key].orEmpty()
        if (day == range.endInclusive) break
        day = day.plus(1, DateTimeUnit.DAY)
    }
    return result
}

/** Prune old dates only on disk. A background refresh must not erase a visible week. */
internal fun scheduleForDisk(
    schedule: Map<String, List<LessonScheduleItem>>,
    today: String
): Map<String, List<LessonScheduleItem>> {
    val cutoff = LocalDate.parse(today).minus(21, DateTimeUnit.DAY).toString()
    return schedule.filterKeys { it >= cutoff }
}
