package ru.mesh.expressive.data.repository

import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import ru.mesh.expressive.data.model.AttendanceSummary
import ru.mesh.expressive.data.model.EmiasRecord
import ru.mesh.expressive.data.remote.AttendanceLessonItemDTO
import ru.mesh.expressive.data.remote.EmiasMedicalRecommendationDTO

/** ЕМИАС отдаёт тип и дату рекомендации, но не диагноз, клинику и статус справки. */
internal fun recommendationRecords(
    entries: List<EmiasMedicalRecommendationDTO>,
    today: LocalDate,
    studentId: Long,
): List<EmiasRecord> = entries
    .filter { it.type == "SICK" || it.type == "EXEMPT" }
    .filter { it.studentProfileId <= 0L || studentId == it.studentProfileId }
    .groupBy { it.type }
    .flatMap { (type, group) ->
        val dates = group.mapNotNull { item ->
            runCatching { LocalDate.parse(item.date.take(10)) }.getOrNull()
        }.distinct().sorted()
        buildList {
            var start = dates.firstOrNull() ?: return@buildList
            dates.forEachIndexed { index, date ->
                val next = dates.getOrNull(index + 1)
                if (next == null || date.daysUntil(next) > 1) {
                    add(EmiasRecord(
                        id = "recommendation_${type}_$start",
                        certificateNumber = if (type == "SICK") "По болезни" else "Освобождение",
                        startDate = start.toString(),
                        endDate = date.toString(),
                        status = when {
                            date < today -> "В прошлом"
                            start > today -> "Предстоит"
                            else -> "Сегодня"
                        }
                    ))
                    if (next != null) start = next
                }
            }
        }
    }.sortedByDescending { it.startDate }

/** Older app versions cached generated details as though they came from the service. */
internal fun AttendanceSummary.withoutSyntheticCertificates(): AttendanceSummary =
    copy(emiasCertificates = emiasCertificates.filterNot { it.id.startsWith("emias_") })

internal fun AttendanceLessonItemDTO.isIllness(): Boolean =
    healthStatus == "SICK" || healthStatus == "SICK_WITH_INFECTION" || reasonId == 1 || reasonId == 5
