package ru.mesh.expressive.data.repository

import kotlinx.datetime.LocalDate
import ru.mesh.expressive.data.model.LessonScheduleItem
import ru.mesh.expressive.data.model.SubjectSummary
import ru.mesh.expressive.data.remote.*

/** The short refresh does not request lessons, food, homework, events, avatars or achievements. */
internal class EpguMarksQuery(
    private val studentId: String,
    private val college: Boolean,
    today: LocalDate,
    currentYear: Int?,
) {
    private val marksType = if (college) "student_marks_college" else "student_marks"
    val requests = buildList {
        val start = LocalDate(if (today.monthNumber >= 9) today.year else today.year - 1, 9, 1)
        if (!college) {
            val year = (currentYear ?: start.year).toString()
            add(EpguDatamartRequest("student_pmarks", studentId, year))
            add(EpguDatamartRequest("student_ymarks", studentId, year))
            add(EpguDatamartRequest("student_statsubject", studentId, GosuslugiIntervalHelper.intervalIdForDate(today)))
        }
        for (week in GosuslugiIntervalHelper.intervalIdsForRange(start, today)) {
            add(EpguDatamartRequest(marksType, studentId, week))
        }
    }

    // Never replace an annual snapshot with part of a response, a delta, or a different pupil's data.
    fun summaries(
        responses: List<EpguDatamartResponse>,
        schedule: Map<String, List<LessonScheduleItem>>,
        previous: List<SubjectSummary>,
    ): List<SubjectSummary>? {
        if (responses.size != requests.size) return null
        val expected = requests.map { it.objType to it.intervalId }.toMutableSet()
        for (row in responses) {
            if (!expected.remove(row.objType to row.intervalId) ||
                (row.studentId.isNotBlank() && row.studentId != studentId) ||
                !row.prevHash.isNullOrBlank() ||
                row.dataStatus.orEmpty().lowercase() !in setOf("", "success", "ok") ||
                row.data == null || row.data.any { !it.str("obj_action").isNullOrBlank() }
            ) return null
        }

        val marks = if (college) {
            GosuslugiMapper.convertCollegeMarks(GosuslugiMapper.extractItems<EpguCollegeMarkDto>(responses, marksType))
        } else GosuslugiMapper.extractItems<EpguMarkDto>(responses, marksType)
        val periods = GosuslugiMapper.extractItems<EpguPeriodMarkDto>(responses, "student_pmarks")
        val years = GosuslugiMapper.extractItems<EpguYearMarkDto>(responses, "student_ymarks")
        val stats = GosuslugiMapper.extractItems<EpguStatSubjectDto>(responses, "student_statsubject")
        if (responses.sumOf { it.data.orEmpty().size } != marks.size + periods.size + years.size + stats.size ||
            marks.any { !it.studentId.isNullOrBlank() && it.studentId != studentId }
        ) return null

        // Reuse the full sync's subject and teacher context rather than fetching it again.
        val lessons = schedule.values.flatten().map { lesson ->
            EpguLessonDto(
                lessonId = lesson.id,
                subjectId = lesson.subjectId.takeIf { it > 0 }?.toString(),
                subjectName = lesson.subject
            )
        }
        val old = previous.associateBy { it.subject }
        val summaries = GosuslugiMapper.mapSubjectSummaries(
            marks = marks, periodMarks = periods, yearMarks = years, lessons = lessons,
            staffTeachers = old.mapValues { it.value.teacher }, statSubjects = stats, targetStudentId = studentId
        )
        if (summaries.isEmpty() && previous.isNotEmpty()) return null
        return summaries.map { summary ->
            val previousSummary = old[summary.subject] ?: return@map summary
            summary.copy(
                targetMark = previousSummary.targetMark,
                subjectId = summary.subjectId.takeIf { it > 0L } ?: previousSummary.subjectId
            )
        }
    }
}
