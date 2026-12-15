package ru.mesh.expressive.util

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant
import ru.mesh.expressive.data.model.MarkItem

/** Keeps a subject's mark history in reverse chronological order without promoting point marks. */
object MarkHistoryOrdering {
    private val compactOffset = Regex("""([+-]\d{2})(\d{2})$""")

    fun newestFirst(marks: List<MarkItem>): List<MarkItem> {
        val zone = TimeZone.currentSystemDefault()
        // Parse each timestamp once: comparing the strings misorders offsets and fractions.
        return marks.map { mark ->
            mark to (parseTime(mark.createdAt, zone) ?: parseTime(mark.date, zone))
        }.sortedWith(
            compareByDescending<Pair<MarkItem, Instant?>> { it.second }
                .thenByDescending { it.first.id.toLongOrNull() ?: 0L }
                .thenByDescending { it.first.id }
        ).map { it.first }
    }

    private fun parseTime(value: String?, zone: TimeZone): Instant? {
        val raw = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
        if (raw.length == 10) return runCatching { LocalDate.parse(raw).atStartOfDayIn(zone) }.getOrNull()
        val normalized = raw.replace(' ', 'T').replace(compactOffset, "$1:$2")
        return runCatching { Instant.parse(normalized) }.getOrNull()
            ?: runCatching { LocalDateTime.parse(normalized).toInstant(zone) }.getOrNull()
    }
}
