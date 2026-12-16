package ru.mesh.expressive.data.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class WorkbookWorkType(val apiValue: String, val displayTitle: String) {
    INDEPENDENT_WORK("INDEPENDENT_WORK", "Проверочная работа"),
    CONTROL_WORK("CONTROL_WORK", "Контрольная работа");

    companion object {
        fun fromRaw(raw: String?): WorkbookWorkType {
            return when (raw?.trim()?.uppercase()) {
                "CONTROL_WORK" -> CONTROL_WORK
                else -> INDEPENDENT_WORK
            }
        }
    }
}

@Serializable
data class WorkbookSubjectDto(
    @SerialName("id") val id: Long = 0L,
    @SerialName("name") val name: String = ""
)

@Serializable
data class WorkbookPeriodDto(
    @SerialName("id") val id: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("startDate") val startDate: String = "",
    @SerialName("endDate") val endDate: String = ""
)

@Serializable
data class WorkbookMarkValueDto(
    @SerialName("gradeOrigin") val gradeOrigin: String = "",
    @SerialName("criterionName") val criterionName: String? = null
)

@Serializable
data class WorkbookMarkDto(
    @SerialName("id") val id: Long = 0L,
    @SerialName("gradeSystemType") val gradeSystemType: String = "",
    @SerialName("isPoint") val isPoint: Boolean = false,
    @SerialName("pointDate") val pointDate: String? = null,
    @SerialName("values") val values: List<WorkbookMarkValueDto>? = null
)

@Serializable
data class WorkbookLatestWorkDto(
    @SerialName("studentWorkId") val studentWorkId: Long = 0L,
    @SerialName("lessonScheduleItemId") val lessonScheduleItemId: Long = 0L,
    @SerialName("lessonDate") val lessonDate: String = "",
    @SerialName("subject") val subject: WorkbookSubjectDto? = null,
    @SerialName("workType") val workType: String? = null,
    @SerialName("marks") val marks: List<WorkbookMarkDto>? = null
)

@Serializable
data class WorkbookSubjectWorkDto(
    @SerialName("studentWorkId") val studentWorkId: Long = 0L,
    @SerialName("lessonScheduleItemId") val lessonScheduleItemId: Long = 0L,
    @SerialName("lessonDate") val lessonDate: String = "",
    @SerialName("lessonTopic") val lessonTopic: String? = null,
    @SerialName("workType") val workType: String? = null,
    @SerialName("marks") val marks: List<WorkbookMarkDto>? = null
)

@Serializable
data class WorkbookFileDto(
    @SerialName("fileUuid") val fileUuid: String = "",
    @SerialName("fileName") val fileName: String = "",
    @SerialName("size") val size: Long = 0L,
    @SerialName("extension") val extension: String = "",
    @SerialName("orderNumber") val orderNumber: Int = 0,
    @SerialName("fileLink") val fileLink: String = "",
    @SerialName("createdAt") val createdAt: String = "",
    @SerialName("isArchived") val isArchived: Boolean = false
)

@Serializable
data class WorkbookWorkDetailDto(
    @SerialName("studentWorkId") val studentWorkId: Long = 0L,
    @SerialName("lessonScheduleItemId") val lessonScheduleItemId: Long = 0L,
    @SerialName("lessonDate") val lessonDate: String = "",
    @SerialName("lessonTopic") val lessonTopic: String? = null,
    @SerialName("subjectName") val subjectName: String = "",
    @SerialName("workType") val workType: String? = null,
    @SerialName("marks") val marks: List<WorkbookMarkDto>? = null,
    @SerialName("workFiles") val workFiles: List<WorkbookFileDto>? = null,
    @SerialName("taskFiles") val taskFiles: List<WorkbookFileDto>? = null
)

@Serializable
data class WorkbookMarkValueItem(
    val gradeOrigin: String,
    val criterionName: String? = null
)

@Serializable
data class WorkbookMarkItem(
    val id: Long,
    val gradeSystemType: String,
    val isPoint: Boolean,
    val pointDate: String? = null,
    val values: List<WorkbookMarkValueItem> = emptyList()
)

@Serializable
data class WorkbookLatestWorkItem(
    val studentWorkId: Long,
    val lessonScheduleItemId: Long,
    val lessonDate: String,
    val subjectId: Long,
    val subjectName: String,
    val workType: WorkbookWorkType,
    val marks: List<WorkbookMarkItem> = emptyList()
)

@Serializable
data class WorkbookSubjectItem(
    val id: Long,
    val name: String
)

@Serializable
data class WorkbookPeriodItem(
    val id: String,
    val name: String,
    val startDate: String,
    val endDate: String
)

@Serializable
data class WorkbookSubjectWorkItem(
    val studentWorkId: Long,
    val lessonScheduleItemId: Long,
    val lessonDate: String,
    val lessonTopic: String? = null,
    val workType: WorkbookWorkType,
    val marks: List<WorkbookMarkItem> = emptyList()
)

@Serializable
data class WorkbookFileItem(
    val fileUuid: String,
    val fileName: String,
    val size: Long,
    val extension: String,
    val orderNumber: Int,
    val fileLink: String,
    val createdAt: String,
    val isArchived: Boolean
) {
    val isImage: Boolean
        get() = extension.lowercase() in WorkbookTimeUtils.IMAGE_EXTENSIONS ||
            fileName.substringAfterLast('.', "").lowercase() in WorkbookTimeUtils.IMAGE_EXTENSIONS
}

@Serializable
enum class WorkbookTimerStatus {
    IN_PROGRESS,
    GRACE_PERIOD,
    EXPIRED
}

@Serializable
data class WorkbookActiveLessonItem(
    val lessonScheduleItemId: Long,
    val subjectName: String,
    val date: String,
    val startTime: String,
    val endTime: String,
    val beginMs: Long,
    val endMs: Long,
    val deadlineMs: Long,
    val room: String = "",
    val teacherName: String = "",
    val studentWorkId: Long? = null,
    val variant: Int? = null,
    val files: List<StudentWorkAttachmentInfo> = emptyList()
) {
    val removableFilesCount: Int get() = files.count { it.isRemovable }

    fun timerStatus(nowMs: Long): WorkbookTimerStatus = when {
        nowMs >= deadlineMs -> WorkbookTimerStatus.EXPIRED
        nowMs >= endMs -> WorkbookTimerStatus.GRACE_PERIOD
        else -> WorkbookTimerStatus.IN_PROGRESS
    }

    fun remainingMs(nowMs: Long): Long = (deadlineMs - nowMs).coerceAtLeast(0L)

    fun remainingProgress(nowMs: Long): Float {
        val total = (deadlineMs - beginMs).coerceAtLeast(1L)
        return ((deadlineMs - nowMs).toFloat() / total.toFloat()).coerceIn(0f, 1f)
    }
}

@Serializable
data class WorkbookWorkDetail(
    val studentWorkId: Long,
    val lessonScheduleItemId: Long,
    val lessonDate: String,
    val lessonTopic: String? = null,
    val subjectName: String,
    val workType: WorkbookWorkType,
    val isArchived: Boolean,
    val marks: List<WorkbookMarkItem> = emptyList(),
    val workFiles: List<WorkbookFileItem> = emptyList(),
    val taskFiles: List<WorkbookFileItem> = emptyList()
)

@Serializable
data class WorkbookUiState(
    val isLoading: Boolean = false,
    val isLoadingActiveLessons: Boolean = false,
    val isLoadingWorks: Boolean = false,
    val isLoadingDetail: Boolean = false,
    val isUnsupportedRegion: Boolean = false,
    val error: String? = null,
    val uploadError: String? = null,
    val uploadingLessonId: Long? = null,
    val activeLessons: List<WorkbookActiveLessonItem> = emptyList(),
    val periods: List<WorkbookPeriodItem> = emptyList(),
    val subjects: List<WorkbookSubjectItem> = emptyList(),
    val latestWorks: List<WorkbookLatestWorkItem> = emptyList(),
    val subjectWorks: List<WorkbookSubjectWorkItem> = emptyList(),
    val selectedWorkDetail: WorkbookWorkDetail? = null,
    val isWorkNotFound: Boolean = false
)

object WorkbookTimeUtils {
    const val ACTIVE_EDIT_AFTER_LESSON_END_MS: Long = 5L * 60L * 1000L
    const val MAX_IMAGES_AMOUNT: Int = 10
    const val MAX_FILE_SIZE_BYTES: Long = 5L * 1024L * 1024L
    const val VARIANTS_COUNT: Int = 10
    const val MAX_VARIANT_NUMBER: Int = 99
    val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif")

    fun parseScheduleLessonId(rawId: String): Long? {
        // A missing event ID is represented as ev_<lesson number>_<date>.
        // Its number is a position, not a server ID. Keep legacy ev_<id> only.
        return rawId.trim().removePrefix("ev_").toLongOrNull()?.takeIf { it > 0L }
    }

    fun resolveLessonWindowMs(
        lesson: LessonScheduleItem,
        timeZone: TimeZone = TimeZone.currentSystemDefault()
    ): Pair<Long, Long>? {
        val utcBegin = lesson.beginUtcMs
        val utcEnd = lesson.endUtcMs
        if (utcBegin != null && utcEnd != null && utcBegin > 0L && utcEnd > utcBegin) {
            return utcBegin to utcEnd
        }
        if (lesson.date.isBlank() || lesson.startTime.isBlank() || lesson.endTime.isBlank()) return null
        return try {
            val date = LocalDate.parse(lesson.date.take(10))
            val startParts = lesson.startTime.take(5).split(":")
            val endParts = lesson.endTime.take(5).split(":")
            if (startParts.size < 2 || endParts.size < 2) return null
            val startTime = LocalTime(startParts[0].toInt(), startParts[1].toInt())
            val endTime = LocalTime(endParts[0].toInt(), endParts[1].toInt())
            val start = LocalDateTime(date, startTime).toInstant(timeZone).toEpochMilliseconds()
            val end = LocalDateTime(date, endTime).toInstant(timeZone).toEpochMilliseconds()
            if (end <= start) return null
            start to end
        } catch (_: Exception) {
            null
        }
    }

    /** Parse today's windows once, including future lessons, without querying details. */
    internal fun lessonWindows(
        lessons: List<LessonScheduleItem>,
        timeZone: TimeZone = TimeZone.currentSystemDefault()
    ): List<WorkbookActiveLessonItem> {
        return lessons.mapNotNull { lesson ->
            if (lesson.isCanceled || lesson.isExtraActivity) return@mapNotNull null
            val lessonId = parseScheduleLessonId(lesson.id) ?: return@mapNotNull null
            val (beginMs, endMs) = resolveLessonWindowMs(lesson, timeZone) ?: return@mapNotNull null
            val deadlineMs = endMs + ACTIVE_EDIT_AFTER_LESSON_END_MS

            val sw = lesson.studentWork
            WorkbookActiveLessonItem(
                lessonScheduleItemId = lessonId,
                subjectName = lesson.subject,
                date = lesson.date,
                startTime = lesson.startTime,
                endTime = lesson.endTime,
                beginMs = beginMs,
                endMs = endMs,
                deadlineMs = deadlineMs,
                room = lesson.room,
                teacherName = lesson.teacherName,
                studentWorkId = sw?.studentWorkId,
                variant = sw?.variant,
                files = sw?.files.orEmpty()
            )
        }
    }

    internal fun activeWindows(
        windows: List<WorkbookActiveLessonItem>,
        nowMs: Long
    ) = windows.filter { nowMs >= it.beginMs && nowMs < it.deadlineMs }

    fun selectActiveLessons(
        lessons: List<LessonScheduleItem>,
        nowMs: Long,
        timeZone: TimeZone = TimeZone.currentSystemDefault()
    ): List<WorkbookActiveLessonItem> {
        return activeWindows(lessonWindows(lessons, timeZone), nowMs).sortedWith(
            compareBy<WorkbookActiveLessonItem> { it.timerStatus(nowMs) != WorkbookTimerStatus.IN_PROGRESS }
                .thenByDescending { it.endMs }
        )
    }

    fun formatRemainingTimer(remainingMs: Long): String {
        val totalSec = (remainingMs.coerceAtLeast(0L) + 999L) / 1000L
        val hours = totalSec / 3600L
        val minutes = (totalSec % 3600L) / 60L
        val seconds = totalSec % 60L
        val minStr = minutes.toString().padStart(2, '0')
        val secStr = seconds.toString().padStart(2, '0')
        return if (hours > 0L) {
            "$hours:$minStr:$secStr"
        } else {
            "$minStr:$secStr"
        }
    }
}

object WorkbookDataMapper {

    fun mapMarks(dtos: List<WorkbookMarkDto>?): List<WorkbookMarkItem> {
        if (dtos.isNullOrEmpty()) return emptyList()
        return dtos.map { dto ->
            WorkbookMarkItem(
                id = dto.id,
                gradeSystemType = dto.gradeSystemType,
                isPoint = dto.isPoint,
                pointDate = dto.pointDate?.takeIf { it.isNotBlank() },
                values = dto.values.orEmpty()
                    .filter { it.gradeOrigin.isNotBlank() }
                    .map { WorkbookMarkValueItem(it.gradeOrigin, it.criterionName?.takeIf { c -> c.isNotBlank() }) }
            )
        }
    }

    fun mapLatestWorks(dtos: List<WorkbookLatestWorkDto>?): List<WorkbookLatestWorkItem> {
        if (dtos.isNullOrEmpty()) return emptyList()
        return dtos.mapNotNull { dto ->
            val subjectDto = dto.subject ?: return@mapNotNull null
            WorkbookLatestWorkItem(
                studentWorkId = dto.studentWorkId,
                lessonScheduleItemId = dto.lessonScheduleItemId,
                lessonDate = dto.lessonDate,
                subjectId = subjectDto.id,
                subjectName = subjectDto.name.trim(),
                workType = WorkbookWorkType.fromRaw(dto.workType),
                marks = mapMarks(dto.marks)
            )
        }.sortedByDescending { it.lessonDate }
    }

    fun mapSubjects(dtos: List<WorkbookSubjectDto>?): List<WorkbookSubjectItem> {
        if (dtos.isNullOrEmpty()) return emptyList()
        return dtos
            .filter { it.id > 0L && it.name.isNotBlank() }
            .map { WorkbookSubjectItem(id = it.id, name = it.name.trim()) }
    }

    fun mapPeriods(dtos: List<WorkbookPeriodDto>?): List<WorkbookPeriodItem> {
        if (dtos.isNullOrEmpty()) return emptyList()
        return dtos
            .filter { it.id.isNotBlank() }
            .map {
                WorkbookPeriodItem(
                    id = it.id,
                    name = it.name.trim(),
                    startDate = it.startDate,
                    endDate = it.endDate
                )
            }
    }

    fun mapSubjectWorks(dtos: List<WorkbookSubjectWorkDto>?): List<WorkbookSubjectWorkItem> {
        if (dtos.isNullOrEmpty()) return emptyList()
        return dtos.map { dto ->
            WorkbookSubjectWorkItem(
                studentWorkId = dto.studentWorkId,
                lessonScheduleItemId = dto.lessonScheduleItemId,
                lessonDate = dto.lessonDate,
                lessonTopic = dto.lessonTopic?.trim()?.takeIf { it.isNotEmpty() },
                workType = WorkbookWorkType.fromRaw(dto.workType),
                marks = mapMarks(dto.marks)
            )
        }.sortedByDescending { it.lessonDate }
    }

    private fun mapFiles(dtos: List<WorkbookFileDto>?): List<WorkbookFileItem> {
        if (dtos.isNullOrEmpty()) return emptyList()
        return dtos
            .sortedBy { it.orderNumber }
            .map {
                WorkbookFileItem(
                    fileUuid = it.fileUuid,
                    fileName = it.fileName,
                    size = it.size,
                    extension = it.extension,
                    orderNumber = it.orderNumber,
                    fileLink = it.fileLink,
                    createdAt = it.createdAt,
                    isArchived = it.isArchived
                )
            }
    }

    fun mapWorkDetail(dto: WorkbookWorkDetailDto): WorkbookWorkDetail {
        val rawTaskFiles = dto.taskFiles.orEmpty()
        val rawWorkFiles = dto.workFiles.orEmpty()
        val activeTasks = rawTaskFiles.filterNot { it.isArchived }
        val activeWorks = rawWorkFiles.filterNot { it.isArchived }
        val isArchived = (rawTaskFiles.isNotEmpty() || rawWorkFiles.isNotEmpty()) &&
            activeTasks.isEmpty() && activeWorks.isEmpty()

        return WorkbookWorkDetail(
            studentWorkId = dto.studentWorkId,
            lessonScheduleItemId = dto.lessonScheduleItemId,
            lessonDate = dto.lessonDate,
            lessonTopic = dto.lessonTopic?.trim()?.takeIf { it.isNotEmpty() },
            subjectName = dto.subjectName.trim(),
            workType = WorkbookWorkType.fromRaw(dto.workType),
            isArchived = isArchived,
            marks = mapMarks(dto.marks),
            workFiles = mapFiles(activeWorks),
            taskFiles = mapFiles(activeTasks)
        )
    }
}
