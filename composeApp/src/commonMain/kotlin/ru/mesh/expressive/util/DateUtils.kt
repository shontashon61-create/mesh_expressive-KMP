package ru.mesh.expressive.util

import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import ru.mesh.expressive.data.model.CorePeriodItemDTO
import ru.mesh.expressive.data.model.MarkScale
import ru.mesh.expressive.data.model.PeriodScheduleItemDTO
import ru.mesh.expressive.data.model.StudyPeriodOption
import ru.mesh.expressive.data.model.SubjectSummary
import kotlin.math.abs

object DateUtils {

    private val RUSSIAN_MONTHS_GENITIVE = arrayOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря"
    )

    private fun todayLocalDate(): LocalDate =
        Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

    private fun formatDayMonthRu(date: LocalDate): String =
        "${date.dayOfMonth} ${RUSSIAN_MONTHS_GENITIVE[date.monthNumber - 1]}"

    private fun formatDayMonthYearRu(date: LocalDate): String =
        "${date.dayOfMonth} ${RUSSIAN_MONTHS_GENITIVE[date.monthNumber - 1]} ${date.year}"

    private fun russianShortDayOfWeek(dayOfWeek: DayOfWeek): String = when (dayOfWeek) {
        DayOfWeek.MONDAY -> "Пн"
        DayOfWeek.TUESDAY -> "Вт"
        DayOfWeek.WEDNESDAY -> "Ср"
        DayOfWeek.THURSDAY -> "Чт"
        DayOfWeek.FRIDAY -> "Пт"
        DayOfWeek.SATURDAY -> "Сб"
        DayOfWeek.SUNDAY -> "Вс"
        else -> ""
    }

    /**
     * Преобразует дату в относительный формат:
     * 0 дней -> "Сегодня, 3 сентября"
     * 1 день -> "Вчера, 2 сентября"
     * 2 дня -> "Позавчера, 1 сентября"
     * > 2 дней -> "Пн, 31 августа 2026"
     */
    fun formatRelativeDate(isoDateOrDateStr: String?): String {
        if (isoDateOrDateStr.isNullOrBlank()) return ""
        val input = isoDateOrDateStr.trim()
        val date = parseCalendarDate(input.substringBefore("T").substringBefore(" ")) ?: return isoDateOrDateStr
        return relativeDateLabel(date, todayLocalDate())
    }

    private fun relativeDateLabel(date: LocalDate, today: LocalDate): String = when (date.daysUntil(today)) {
        0 -> "Сегодня, ${formatDayMonthRu(date)}"
        1 -> "Вчера, ${formatDayMonthRu(date)}"
        2 -> "Позавчера, ${formatDayMonthRu(date)}"
        -1 -> "Завтра, ${formatDayMonthRu(date)}"
        -2 -> "Послезавтра, ${formatDayMonthRu(date)}"
        else -> "${russianShortDayOfWeek(date.dayOfWeek)}, ${formatDayMonthYearRu(date)}"
    }

    /**
     * Явное смещение относится к моменту времени, а не к часовому поясу телефона.
     * Даты без смещения сохраняют время, полученное от сервера.
     */
    fun formatRelativeDateTime(isoDateTimeStr: String?): String =
        formatRelativeDateTime(isoDateTimeStr, TimeZone.currentSystemDefault(), Clock.System.now())

    internal fun formatRelativeDateTime(raw: String?, zone: TimeZone, now: Instant): String {
        if (raw.isNullOrBlank()) return ""
        val today = now.toLocalDateTime(zone).date
        val normalized = raw.trim().replace(' ', 'T')
            .replace(Regex("([+-]\\d{2})(\\d{2})$"), "$1:$2")
        val dateTime = runCatching { Instant.parse(normalized).toLocalDateTime(zone) }.getOrNull()
            ?: runCatching {
                val local = if (normalized.length == 16) "$normalized:00" else normalized
                LocalDateTime.parse(local)
            }.getOrNull()
        if (dateTime == null) {
            return parseCalendarDate(normalized)?.let { relativeDateLabel(it, today) } ?: raw
        }
        val hour = dateTime.hour.toString().padStart(2, '0')
        val minute = dateTime.minute.toString().padStart(2, '0')
        return "${relativeDateLabel(dateTime.date, today)} в $hour:$minute"
    }

    /** Форматирует дату фиксации оценки с точкой. */
    fun formatPointDate(isoDateStr: String?): String {
        if (isoDateStr.isNullOrBlank()) return ""
        val date = parseCalendarDate(isoDateStr.trim().substringBefore("T").substringBefore(" ")) ?: return isoDateStr
        return if (date.year == todayLocalDate().year) formatDayMonthRu(date) else formatDayMonthYearRu(date)
    }

    fun getAcademicStartYear(now: LocalDate = todayLocalDate()): Int =
        if (now.monthNumber >= 8) now.year else now.year - 1

    private fun parseCalendarDate(value: String): LocalDate? =
        runCatching { LocalDate.parse(value) }.getOrNull()

    private val paWordRegex = Regex("(^|\\s|\\()па(\\)|\\s|$)", RegexOption.IGNORE_CASE)
    private val isoDateRegex = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val ruFullDateRegex = Regex("^\\d{2}\\.\\d{2}\\.\\d{4}$")
    private val ruShortDateRegex = Regex("^\\d{1,2}\\.\\d{1,2}$")

    fun shortenPeriodTitle(title: String): String {
        val trimmed = title.trim()
        if (trimmed.equals("Промежуточная аттестация", ignoreCase = true) ||
            trimmed.equals("Промежуточная аттестация (ПА)", ignoreCase = true) ||
            trimmed.equals("ПА", ignoreCase = true)
        ) {
            return "ПА"
        }
        return trimmed
            .replace(" промежуточная аттестация", " ПА", ignoreCase = true)
            .replace("Промежуточная аттестация", "ПА", ignoreCase = true)
            .replace(" аттестационный период", " АП", ignoreCase = true)
            .replace("Аттестационный период", "АП", ignoreCase = true)
            .replace(" четверть", " четв.", ignoreCase = true)
            .replace(" полугодие", " полуг.", ignoreCase = true)
            .replace(" семестр", " сем.", ignoreCase = true)
            .replace(" триместр", " трим.", ignoreCase = true)
            .replace(" модуль", " мод.", ignoreCase = true)
            .replace(" период", " пер.", ignoreCase = true)
    }

    private fun isNonStudyScheduleTitle(title: String): Boolean {
        return title.contains("каникул", ignoreCase = true) ||
            title.contains("праздн", ignoreCase = true) ||
            title.contains("выходн", ignoreCase = true)
    }

    internal fun isRecognizedPeriodTitle(title: String): Boolean {
        if (title.isBlank() || isNonStudyScheduleTitle(title)) return false
        return title.contains("четверть", ignoreCase = true) ||
            title.contains("полугодие", ignoreCase = true) ||
            title.contains("семестр", ignoreCase = true) ||
            title.contains("триместр", ignoreCase = true) ||
            title.contains("модуль", ignoreCase = true) ||
            title.contains("промежуточн", ignoreCase = true) ||
            title.contains("аттестац", ignoreCase = true) ||
            title.contains("период", ignoreCase = true) ||
            paWordRegex.containsMatchIn(title)
    }

    internal fun normalizePeriodDate(rawDate: String?, academicStartYear: Int): String {
        val clean = rawDate?.substringBefore("T")?.substringBefore(" ")?.trim().orEmpty()
        if (clean.isBlank()) return ""
        val iso = when {
            isoDateRegex.matches(clean) -> clean
            ruFullDateRegex.matches(clean) -> {
                val parts = clean.split(".")
                "${parts[2]}-${parts[1]}-${parts[0]}"
            }
            ruShortDateRegex.matches(clean) -> {
                val parts = clean.split(".")
                val day = parts[0].padStart(2, '0')
                val rawMonth = parts[1]
                // При числовой сериализации на бэкенде "28.10" превращается в "28.1"
                val month = if (rawMonth == "1") "10" else rawMonth.padStart(2, '0')
                val monthInt = month.toIntOrNull() ?: 9
                val year = if (monthInt >= 8) academicStartYear else academicStartYear + 1
                "$year-$month-$day"
            }
            else -> ""
        }
        return parseCalendarDate(iso)?.toString().orEmpty()
    }

    private fun buildFallbackPeriods(mode: String, startYear: Int, today: String): List<StudyPeriodOption> {
        val nextYear = startYear + 1
        val raw = when (mode) {
            "SEMESTERS" -> listOf(
                StudyPeriodOption("sem_1", "1 полугодие", "1 полуг.", "$startYear-09-01", "$startYear-12-30", false),
                StudyPeriodOption("sem_2", "2 полугодие", "2 полуг.", "$nextYear-01-11", "$nextYear-05-31", false)
            )
            "TRIMESTERS" -> {
                val isLeap = (nextYear % 4 == 0 && nextYear % 100 != 0) || (nextYear % 400 == 0)
                val febEndDay = if (isLeap) 29 else 28
                listOf(
                    StudyPeriodOption("trim_1", "1 триместр", "1 трим.", "$startYear-09-01", "$startYear-11-30", false),
                    StudyPeriodOption("trim_2", "2 триместр", "2 трим.", "$startYear-12-01", "$nextYear-02-$febEndDay", false),
                    StudyPeriodOption("trim_3", "3 триместр", "3 трим.", "$nextYear-03-01", "$nextYear-05-31", false)
                )
            }
            "MODULES" -> listOf(
                StudyPeriodOption("mod_1", "1 модуль", "1 мод.", "$startYear-09-01", "$startYear-10-04", false),
                StudyPeriodOption("mod_2", "2 модуль", "2 мод.", "$startYear-10-12", "$startYear-11-15", false),
                StudyPeriodOption("mod_3", "3 модуль", "3 мод.", "$startYear-11-23", "$startYear-12-30", false),
                StudyPeriodOption("mod_4", "4 модуль", "4 мод.", "$nextYear-01-11", "$nextYear-02-21", false),
                StudyPeriodOption("mod_5", "5 модуль", "5 мод.", "$nextYear-03-01", "$nextYear-04-11", false),
                StudyPeriodOption("mod_6", "6 модуль", "6 мод.", "$nextYear-04-19", "$nextYear-05-31", false)
            )
            else -> listOf(
                StudyPeriodOption("q_1", "1 четверть", "1 четв.", "$startYear-09-01", "$startYear-10-23", false),
                StudyPeriodOption("q_2", "2 четверть", "2 четв.", "$startYear-11-04", "$startYear-12-30", false),
                StudyPeriodOption("q_3", "3 четверть", "3 четв.", "$nextYear-01-11", "$nextYear-03-12", false),
                StudyPeriodOption("q_4", "4 четверть", "4 четв.", "$nextYear-03-22", "$nextYear-05-31", false)
            )
        }
        return markCurrentPeriod(raw, today)
    }

    private fun markCurrentPeriod(periods: List<StudyPeriodOption>, today: String): List<StudyPeriodOption> {
        if (periods.isEmpty()) return emptyList()
        val withCurrent = periods.map { p ->
            val isCur = isoDateRegex.matches(p.startDate) &&
                isoDateRegex.matches(p.endDate) &&
                today in p.startDate..p.endDate
            p.copy(isCurrent = isCur)
        }
        if (withCurrent.any { it.isCurrent }) return withCurrent

        // Логика getClosestLearningPeriod из официального клиента МЭШ:
        // на каникулах/между периодами выбираем период с минимальной |end_date - today|
        val todayDate = runCatching { LocalDate.parse(today) }.getOrNull()
        val closest = if (todayDate != null) {
            withCurrent
                .filter { isoDateRegex.matches(it.endDate) }
                .minByOrNull { p ->
                    val endDate = runCatching { LocalDate.parse(p.endDate) }.getOrNull()
                    if (endDate != null) abs(todayDate.daysUntil(endDate)) else Int.MAX_VALUE
                }
        } else null

        val chosen = closest
            ?: withCurrent.firstOrNull { isoDateRegex.matches(it.startDate) && it.startDate > today }
            ?: withCurrent.lastOrNull { isoDateRegex.matches(it.startDate) }
            ?: withCurrent.last()
        return withCurrent.map { if (it.id == chosen.id) it.copy(isCurrent = true) else it }
    }

    /**
     * Вычисляет список учебных периодов (четверти / триместры / полугодия / модули / ПА).
     * В режиме AUTO:
     *  1) приоритетно берет реальные учебные периоды школы из /core/family/v1/periods_schedules (!is_vacation);
     *  2) если их нет — берет аттестационные периоды из subjectSummaries.periods (/subject_marks/short);
     *  3) затем календарь periodsSchedules (/periods_schedules);
     *  4) fallback по номеру класса (10-11 классы -> полугодия, остальные -> четверти).
     */
    fun resolveStudyPeriods(
        periodsSchedules: List<PeriodScheduleItemDTO>,
        subjectSummaries: List<SubjectSummary>,
        periodMode: String = "AUTO",
        className: String = "",
        todayOverride: String? = null,
        corePeriods: List<CorePeriodItemDTO> = emptyList()
    ): List<StudyPeriodOption> {
        val todayDate = todayOverride?.let(::parseCalendarDate) ?: todayLocalDate()
        val today = todayDate.toString()
        val startYear = getAcademicStartYear(todayDate)

        // 0. Реальные периоды школы из core/family/v1/periods_schedules (исключая каникулы)
        val coreOptions = corePeriods
            .filter { it.isVacation != true }
            .mapNotNull { p ->
                val title = p.name?.trim().orEmpty()
                if (title.isBlank() || isNonStudyScheduleTitle(title)) return@mapNotNull null
                val start = normalizePeriodDate(p.beginDate, startYear)
                val end = normalizePeriodDate(p.endDate, startYear)
                StudyPeriodOption(
                    id = p.id?.toString() ?: title,
                    title = title,
                    shortTitle = shortenPeriodTitle(title),
                    startDate = start,
                    endDate = end,
                    isCurrent = false
                )
            }
            .distinctBy { it.title }
            .sortedBy { it.startDate.ifBlank { "9999-12-31" } }

        // 1. Аттестационные периоды напрямую из /subject_marks/short
        val fromSubjects = linkedMapOf<String, Pair<String, String>>()
        val periodSubjectCounts = linkedMapOf<String, Int>()
        subjectSummaries.forEach { subj ->
            val seenTitlesForSubj = hashSetOf<String>()
            subj.periods.forEach { p ->
                val title = p.title.trim()
                val start = normalizePeriodDate(p.startDate, startYear)
                val end = normalizePeriodDate(p.endDate, startYear)
                val isValidPeriod = title.isNotBlank() &&
                    !isNonStudyScheduleTitle(title) &&
                    isRecognizedPeriodTitle(title)
                if (isValidPeriod) {
                    if (seenTitlesForSubj.add(title)) {
                        periodSubjectCounts[title] = (periodSubjectCounts[title] ?: 0) + 1
                    }
                    val existing = fromSubjects[title]
                    if (existing == null) {
                        fromSubjects[title] = start to end
                    } else {
                        val minStart = when {
                            existing.first.isBlank() -> start
                            start.isBlank() -> existing.first
                            else -> minOf(existing.first, start)
                        }
                        val maxEnd = when {
                            existing.second.isBlank() -> end
                            end.isBlank() -> existing.second
                            else -> maxOf(existing.second, end)
                        }
                        fromSubjects[title] = minStart to maxEnd
                    }
                }
            }
        }

        if (periodMode != "AUTO") {
            val modeKeyword = when (periodMode) {
                "QUARTERS" -> "четверт"
                "TRIMESTERS" -> "триместр"
                "SEMESTERS" -> "полугод"
                "MODULES" -> "модул"
                else -> null
            }
            val matchingCore = if (modeKeyword != null) {
                coreOptions.filter { it.title.lowercase().contains(modeKeyword) }
            } else emptyList()
            val matchingReal = if (modeKeyword != null) {
                fromSubjects.filterKeys { it.lowercase().contains(modeKeyword) }
            } else emptyMap()
            if (matchingReal.isNotEmpty()) {
                val coreByTitle = matchingCore.associateBy { it.title.lowercase() }
                val sorted = matchingReal.map { (title, range) ->
                    val coreMatch = coreByTitle[title.lowercase()]
                    StudyPeriodOption(
                        id = coreMatch?.id ?: title,
                        title = title,
                        shortTitle = shortenPeriodTitle(title),
                        startDate = range.first.ifBlank { coreMatch?.startDate.orEmpty() },
                        endDate = range.second.ifBlank { coreMatch?.endDate.orEmpty() },
                        isCurrent = false
                    )
                }.sortedBy { it.startDate.ifBlank { "9999-12-31" } }
                return markCurrentPeriod(sorted, today)
            }
            if (matchingCore.isNotEmpty()) {
                return markCurrentPeriod(matchingCore, today)
            }
            return buildFallbackPeriods(periodMode, startYear, today)
        }

        if (fromSubjects.isNotEmpty()) {
            // Если школа отдаёт смешанные типы периодов (напр. часть предметов по четвертям/триместрам/полугодиям),
            // оставляем доминирующую систему (плюс ПА), чтобы в селекторе не слипались разные шкалы.
            val systemKeywords = listOf("четверт", "триместр", "полугод", "модул")
            val presentSystems = systemKeywords.filter { kw ->
                fromSubjects.keys.any { it.lowercase().contains(kw) }
            }
            val filteredSubjects = if (presentSystems.size > 1) {
                val dominantKeyword = presentSystems.maxByOrNull { kw ->
                    fromSubjects.keys
                        .filter { it.lowercase().contains(kw) }
                        .maxOf { periodSubjectCounts[it] ?: 1 }
                }
                val droppedKeywords = presentSystems.filter { it != dominantKeyword }
                fromSubjects.filterKeys { key ->
                    val low = key.lowercase()
                    droppedKeywords.none { kw -> low.contains(kw) }
                }
            } else {
                fromSubjects
            }

            val coreByTitle = coreOptions.associateBy { it.title.lowercase() }
            val sorted = filteredSubjects.map { (title, range) ->
                val coreMatch = coreByTitle[title.lowercase()]
                StudyPeriodOption(
                    id = coreMatch?.id ?: title,
                    title = title,
                    shortTitle = shortenPeriodTitle(title),
                    startDate = range.first.ifBlank { coreMatch?.startDate.orEmpty() },
                    endDate = range.second.ifBlank { coreMatch?.endDate.orEmpty() },
                    isCurrent = false
                )
            }.sortedBy { it.startDate.ifBlank { "9999-12-31" } }
            return markCurrentPeriod(sorted, today)
        }

        if (coreOptions.isNotEmpty()) {
            return markCurrentPeriod(coreOptions, today)
        }

        // 2. Периоды из /periods_schedules (включая полугодия и модули)
        val groups = mutableMapOf<String, MutableList<String>>()
        periodsSchedules.forEach { item ->
            val t = item.title.trim()
            val d = normalizePeriodDate(item.date, startYear)
            if (isRecognizedPeriodTitle(t) && d.isNotBlank()) {
                groups.getOrPut(t) { mutableListOf() }.add(d)
            }
        }
        if (groups.isNotEmpty()) {
            val sorted = groups.map { (title, dates) ->
                val start = dates.minOrNull() ?: ""
                val end = dates.maxOrNull() ?: ""
                StudyPeriodOption(
                    id = title,
                    title = title,
                    shortTitle = shortenPeriodTitle(title),
                    startDate = start,
                    endDate = end,
                    isCurrent = false
                )
            }.sortedBy { it.startDate.ifBlank { "9999-12-31" } }
            return markCurrentPeriod(sorted, today)
        }

        // 3. Умный fallback по классу (10-11 классы в МЭШ обычно на полугодиях)
        val gradeNum = Regex("^(\\d+)").find(className.trim())?.groupValues?.getOrNull(1)?.toIntOrNull()
        val fallbackMode = if (gradeNum != null && gradeNum >= 10) "SEMESTERS" else "QUARTERS"
        return buildFallbackPeriods(fallbackMode, startYear, today)
    }

    /**
     * Фильтрует оценки предмета и пересчитывает средний балл / итоговую оценку под выбранный период.
     */
    fun scopeSubjectToPeriod(
        subj: SubjectSummary,
        period: StudyPeriodOption,
        showWeighted: Boolean,
        latestCompletedPeriod: StudyPeriodOption?,
        today: String
    ): SubjectSummary {
        if (period.id == "all") {
            val expectedCount = subj.periods.sumOf { it.count }.takeIf { it > 0 } ?: subj.marks.size
            val hasIncompleteMarks = subj.averageMark > 0.0 && subj.marks.size < expectedCount
            val yearAvg = if (!hasIncompleteMarks && subj.marks.isNotEmpty()) {
                subj.getEffectiveAverage(showWeighted).takeIf { it > 0.0 } ?: subj.averageMark
            } else {
                subj.averageMark
            }
            return subj.copy(averageMark = yearAvg)
        }

        val matchingPeriod = subj.periods.firstOrNull { p ->
            p.title.isNotBlank() && period.title.isNotBlank() && (
                p.title.contains(period.title, ignoreCase = true) ||
                    period.title.contains(p.title, ignoreCase = true)
                )
        }

        val periodMarksByDate = if (period.startDate.isNotBlank() && period.endDate.isNotBlank()) {
            subj.marks.filter { m ->
                val mDate = m.date.substringBefore("T").trim()
                mDate.isNotBlank() && mDate in period.startDate..period.endDate
            }
        } else {
            emptyList()
        }
        val rawBasePeriodMarks = matchingPeriod?.marks.orEmpty()
        val basePeriodMarks = if (period.startDate.isNotBlank() && period.endDate.isNotBlank()) {
            rawBasePeriodMarks.filter { m ->
                val mDate = m.date.substringBefore("T").trim()
                mDate.isBlank() || mDate in period.startDate..period.endDate
            }
        } else {
            rawBasePeriodMarks
        }
        val periodMarks = if (basePeriodMarks.isNotEmpty() && periodMarksByDate.isNotEmpty()) {
            val baseIds = basePeriodMarks.mapNotNull { it.id.takeIf(String::isNotBlank) }.toHashSet()
            val extraFromAll = periodMarksByDate.filter { it.id.isBlank() || it.id !in baseIds }
            (extraFromAll + basePeriodMarks).sortedWith(
                compareByDescending<ru.mesh.expressive.data.model.MarkItem> { it.createdAt ?: it.date }
                    .thenByDescending { it.id.toLongOrNull() ?: 0L }
            )
        } else if (basePeriodMarks.isNotEmpty()) {
            basePeriodMarks
        } else {
            periodMarksByDate
        }

        val periodServerAvg = matchingPeriod?.serverAverage?.takeIf { it > 0.0 }
        val periodAvg = periodServerAvg ?: MarkScale.average(periodMarks, showWeighted).value

        val isCompletedPeriod = period.endDate.isNotBlank() && period.endDate < today
        val periodFinalMark = matchingPeriod?.fixedValue
            ?: if (isCompletedPeriod && (latestCompletedPeriod == null || period.id == latestCompletedPeriod.id)) {
                subj.finalMark
            } else null

        return subj.copy(
            averageMark = periodAvg,
            serverAverage = periodServerAvg,
            finalMark = periodFinalMark,
            marks = periodMarks
        )
    }

    /**
     * Возвращает начальную дату учебного года в формате YYYY-08-01
     */
    fun getAcademicYearStart(): String {
        val today = todayLocalDate()
        val year = today.year
        val month = today.monthNumber
        return if (month >= 8) "$year-08-01" else "${year - 1}-08-01"
    }

    /**
     * Возвращает конечную дату учебного года в формате YYYY-06-30
     */
    fun getAcademicYearEnd(): String {
        val today = todayLocalDate()
        val year = today.year
        val month = today.monthNumber
        return if (month >= 8) "${year + 1}-06-30" else "$year-06-30"
    }

    /**
     * Возвращает строковую метку учебного года, например "2026 / 2027"
     */
    fun getAcademicYearLabel(): String {
        val today = todayLocalDate()
        val year = today.year
        val month = today.monthNumber
        return if (month >= 8) "$year / ${year + 1}" else "${year - 1} / $year"
    }
}
