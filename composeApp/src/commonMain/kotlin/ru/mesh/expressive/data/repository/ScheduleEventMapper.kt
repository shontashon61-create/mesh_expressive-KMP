package ru.mesh.expressive.data.repository

import kotlinx.datetime.LocalDate
import ru.mesh.expressive.data.model.AttendanceType
import ru.mesh.expressive.data.model.EventCalendarItemDTO
import ru.mesh.expressive.data.model.LessonScheduleItem
import ru.mesh.expressive.data.model.MarkItem
import ru.mesh.expressive.data.model.MarkScale

/** Full sync and manual week requests must agree on lesson IDs and ordering. */
internal fun mapScheduleEvents(
    eventsList: List<EventCalendarItemDTO>,
    onHomework: ((EventCalendarItemDTO, LessonScheduleItem) -> Unit)? = null
): Map<String, List<LessonScheduleItem>> {
    val eventMap = mutableMapOf<String, MutableList<LessonScheduleItem>>()
    eventsList.sortedBy { it.startAt }.forEach { ev ->
        val startIso = ev.startAt ?: ""
        val dateKey = startIso.take(10).takeIf { runCatching { LocalDate.parse(it) }.isSuccess } ?: return@forEach
        val startTime = if (startIso.length >= 16) startIso.substring(11, 16) else ""
        val finishIso = ev.finishAt ?: ""
        val endTime = if (finishIso.length >= 16) finishIso.substring(11, 16) else ""

        val roomFormatted = when {
            !ev.roomNumber.isNullOrBlank() -> "Каб. ${ev.roomNumber}"
            !ev.roomName.isNullOrBlank() -> "Каб. ${ev.roomName}"
            ev.lessonType.equals("ELECTRONIC", ignoreCase = true) -> ""
            else -> "Кабинет"
        }

        val teacherObj = ev.teacher ?: ev.author
        val teacherFormatted = if (teacherObj != null) {
            val f = teacherObj.firstName?.firstOrNull()?.let { "$it." } ?: ""
            val m = teacherObj.middleName?.firstOrNull()?.let { "$it." } ?: ""
            "${teacherObj.lastName ?: ""} $f$m".trim()
        } else "Учитель"

        val hwDesc = ev.homework?.descriptions?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct()?.joinToString("; ")?.ifBlank { null }
        val mappedMarks = mapEventMarks(ev, dateKey)
        val firstMark = ev.marks?.firstOrNull()
        val rawMarkStr = firstMark?.value?.trim()
        val isPt = firstMark?.isPoint == true || rawMarkStr?.endsWith(".") == true || rawMarkStr == "."
        val markVal = rawMarkStr?.removeSuffix(".")?.removeSuffix("*")?.trim()?.toIntOrNull()
        val markW = firstMark?.weight ?: 1.0

        val currentDayLessons = eventMap.getOrPut(dateKey) { mutableListOf() }
        val lessonNum = currentDayLessons.size + 1

        val eventMatCount = (ev.homework?.materials?.let { (it.countHomework ?: 0) + (it.countLearn ?: 0) + (it.countExecute ?: 0) } ?: 0) +
            (ev.materials?.let { (it.countHomework ?: 0) + (it.countLearn ?: 0) + (it.countExecute ?: 0) } ?: 0)

        val lessonItem = LessonScheduleItem(
            id = ev.id?.toString() ?: "ev_${lessonNum}_$dateKey",
            subject = ev.subjectName ?: "Урок",
            subjectId = ev.subjectId ?: 0L,
            date = dateKey,
            lessonNumber = lessonNum,
            startTime = startTime,
            endTime = endTime,
            room = roomFormatted,
            teacherName = if (teacherFormatted.isNotBlank()) teacherFormatted else "Учитель",
            isOngoing = false,
            isCanceled = ev.cancelled == true,
            isReplaced = ev.replaced == true || ev.isReplacedField == true || !ev.replacementGroupsIds.isNullOrEmpty(),
            attendanceStatus = if (ev.isMissedLesson == true) AttendanceType.ABSENT_UNEXCUSED else AttendanceType.PRESENT,
            mark = markVal,
            rawMark = rawMarkStr,
            isPoint = isPt,
            pointDate = firstMark?.pointDate,
            markId = firstMark?.id,
            markWeight = markW,
            markComment = firstMark?.comment,
            marks = mappedMarks,
            homework = hwDesc,
            topic = ev.lessonTheme ?: ev.title,
            isControlWork = ev.courseLessonType == "THEMATIC_TEST" ||
                ev.courseLessonType == "MODULE_TEST" ||
                ev.lessonForm?.name?.contains("контрольн", ignoreCase = true) == true,
            lessonFormName = ev.lessonForm?.name,
            materialsCount = eventMatCount,
            source = ev.source,
            lessonType = ev.lessonType
        )
        currentDayLessons.add(lessonItem)
        if (!hwDesc.isNullOrBlank()) onHomework?.invoke(ev, lessonItem)
    }
    return eventMap
}

private fun mapEventMarks(ev: EventCalendarItemDTO, dateKey: String): List<MarkItem> {
    return ev.marks.orEmpty().map { m ->
        val rawStr = m.value?.trim().orEmpty()
        val isPt = m.isPoint == true || rawStr.endsWith(".") || rawStr == "."
        val cleanVal = rawStr.removeSuffix(".").removeSuffix("*").trim().toIntOrNull() ?: 0
        val isCorrected = rawStr.contains("*") || rawStr.endsWith("*")
        MarkItem(
            id = m.id?.toString() ?: "",
            subject = ev.subjectName ?: "Урок",
            subjectId = ev.subjectId ?: 0L,
            value = cleanVal,
            rawValue = rawStr,
            isPoint = isPt,
            pointDate = m.pointDate,
            weight = m.weight ?: 1.0,
            date = dateKey,
            topic = m.comment ?: "",
            isExam = m.isExam == true,
            comment = m.comment,
            isPointCorrected = isCorrected,
            hasCorrection = isCorrected,
            scale = MarkScale.fromValuesJson(m.values)
        )
    }
}
