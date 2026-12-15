package ru.mesh.expressive.data.repository

import ru.mesh.expressive.data.model.HomeworkItem
import ru.mesh.expressive.data.model.HomeworksShortItemDTO
import ru.mesh.expressive.data.model.LessonMaterialItem
import ru.mesh.expressive.data.model.LessonMaterialUrlDTO

private fun String.normalizedHomework(): String = trim().lowercase().replace(Regex("\\s+"), " ")

internal fun matchHomeworkEntry(target: HomeworkItem, candidates: List<HomeworksShortItemDTO>): HomeworksShortItemDTO? {
    val subjectMatches = candidates.filter {
        it.subjectName.equals(target.subject, ignoreCase = true) &&
            (target.lessonId == null || it.lessonId == null || target.lessonId == it.lessonId)
    }
    val exact = subjectMatches.filter { it.description.orEmpty().normalizedHomework() == target.description.normalizedHomework() }
    if (exact.isNotEmpty()) return exact.singleOrNull()
    return subjectMatches.singleOrNull()?.takeIf { target.lessonId != null && target.lessonId == it.lessonId }
}

internal fun matchLaunchMaterial(
    items: List<LessonMaterialItem>,
    uuid: String?,
    entryId: Long?,
    url: String,
): LessonMaterialItem? {
    val candidates = if (uuid == null) items else items.filter { it.materialUuid.equals(uuid, ignoreCase = true) }
    return candidates.singleOrNull { entryId != null && it.homeworkEntryId == entryId }
        ?: candidates.singleOrNull { url.isNotBlank() && it.url == url }
        ?: candidates.singleOrNull()?.takeIf { uuid != null || entryId == null || it.homeworkEntryId == entryId }
}

internal fun lessonFileUrl(
    original: List<LessonMaterialUrlDTO>?,
    details: List<LessonMaterialUrlDTO>?,
): String? {
    val links = (original.orEmpty() + details.orEmpty()).filterNot { it.url.isNullOrBlank() }
    return links.firstOrNull { it.type == "file_link" }?.url
        ?: links.firstOrNull { it.url?.contains("/attachments/files/") == true }?.url
        ?: links.firstOrNull { it.type == "download" }?.url
        ?: links.firstOrNull()?.url
}
