package ru.mesh.expressive.ui.viewmodel

import ru.mesh.expressive.data.model.HomeworkItem
import ru.mesh.expressive.data.model.LessonScheduleItem
import ru.mesh.expressive.data.model.WorkbookTimeUtils
import ru.mesh.expressive.ui.platform.PickedFile

/** No request if the selection changed while the system picker was open. */
internal suspend fun uploadPickedHomeworkFile(
    current: HomeworkItem?,
    entryId: Long,
    file: PickedFile,
    upload: suspend (Long, ByteArray, String, String) -> Boolean
): Boolean {
    if (entryId <= 0L || current?.homeworkEntryStudentId != entryId ||
        file.name.isBlank() || file.bytes.isEmpty()
    ) return false
    return upload(entryId, file.bytes, file.name, file.mimeType.ifBlank { "application/octet-stream" })
}

/** Only merge attachments. Keep any lesson and test links fetched while the file was in flight. */
internal fun mergeHomeworkAttachments(
    current: HomeworkItem?,
    updated: List<HomeworkItem>
): HomeworkItem? {
    val entryId = current?.homeworkEntryStudentId?.takeIf { it > 0 } ?: return current
    val match = updated.firstOrNull { it.homeworkEntryStudentId == entryId } ?: return current
    return current.copy(attachments = match.attachments)
}

// With two lessons of the same subject, never use the first lesson's files by accident.
internal fun matchHomeworkLessonId(
    homework: HomeworkItem,
    lessons: List<LessonScheduleItem>,
    dateKnown: Boolean
): Long? {
    val candidates = lessons.filter { lesson ->
        if (lesson.subjectId > 0 && homework.subjectId > 0) lesson.subjectId == homework.subjectId
        else homework.subject.isNotBlank() && lesson.subject.equals(homework.subject, ignoreCase = true)
    }
    val exact = candidates.filter { lesson ->
        !lesson.homework.isNullOrBlank() && lesson.homework.trim() == homework.description.trim()
    }
    val match = exact.singleOrNull() ?: candidates.singleOrNull()?.takeIf { dateKnown }
    return match?.let { WorkbookTimeUtils.parseScheduleLessonId(it.id) }
}
