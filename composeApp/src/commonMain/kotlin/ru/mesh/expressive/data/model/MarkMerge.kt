package ru.mesh.expressive.data.model

/**
 * Merge different views of *one* subject. The first source wins by ID. With
 * no ID, match occurrences across sources, never within one source: two
 * real, identical grades on the same day must still count twice.
 */
internal fun mergeMarkSources(vararg sources: List<MarkItem>): List<MarkItem> {
    val result = mutableListOf<MarkItem>()
    val seenIds = mutableSetOf<String>()
    val maxAnonymousCount = mutableMapOf<MarkItem, Int>()
    for (source in sources) {
        val occurrences = mutableMapOf<MarkItem, Int>()
        for (mark in source) {
            if (mark.id.isNotBlank()) {
                if (seenIds.add(mark.id)) result.add(mark)
                continue
            }
            // createdAt is absent on some endpoints, even for the same mark.
            val key = mark.copy(id = "", createdAt = null)
            val index = (occurrences[key] ?: 0) + 1
            occurrences[key] = index
            if (index > (maxAnonymousCount[key] ?: 0)) {
                result.add(mark)
                maxAnonymousCount[key] = index
            }
        }
    }
    return result.sortedWith(
        compareByDescending<MarkItem> { it.createdAt ?: it.date }
            .thenByDescending { it.id.toLongOrNull() ?: 0L }
    )
}

/** A date correction may move an existing ID *out* of a period. */
internal fun marksForPeriod(
    all: List<MarkItem>,
    periodMarks: List<MarkItem>,
    start: String,
    end: String
): List<MarkItem> {
    val bounded = start.isNotBlank() && end.isNotBlank()
    val byId = all.filter { it.id.isNotBlank() }.associateBy { it.id }
    val fromPeriod = periodMarks.mapNotNull { old ->
        val mark = byId[old.id] ?: old
        val day = mark.date.substringBefore("T").trim()
        mark.takeIf { !bounded || day.isBlank() || day in start..end }
    }
    val byDate = if (!bounded) emptyList() else all.filter {
        it.date.substringBefore("T").trim() in start..end
    }
    return mergeMarkSources(byDate, fromPeriod)
}

/** The short endpoint only returns the latest window, not a whole year. */
internal fun mergeRecentMarks(previous: List<MarkItem>, recent: List<MarkItem>): List<MarkItem> {
    if (recent.isEmpty()) return previous
    val previousById = previous.filter { it.id.isNotBlank() }.associateBy { it.id }
    val refreshed = recent.map { mark ->
        val old = previousById[mark.id] ?: return@map mark
        mark.copy(
            date = mark.date.ifBlank { old.date },
            createdAt = old.createdAt ?: mark.createdAt,
            scale = mark.scale.takeUnless { it == GradeScale.UNKNOWN } ?: old.scale
        )
    }
    val firstDay = refreshed.mapNotNull { it.date.substringBefore("T").trim().ifBlank { null } }.minOrNull()
    val older = previous.filter {
        val day = it.date.substringBefore("T").trim()
        firstDay == null || day.isBlank() || day < firstDay
    }
    return mergeMarkSources(refreshed, older)
}

/** Keep all marks, period marks and the source of the displayed average consistent. */
internal fun SubjectPeriodInfo.afterShortRefresh(
    all: List<MarkItem>,
    short: SubjectMarksShortItemDTO
): SubjectPeriodInfo {
    // A bounded period can be rebuilt from the merged year. Reusing the
    // old dated entries would restore removed grades or both values of
    // a corrected anonymous grade. Keep membership when no date is known.
    val retained = if (startDate.isBlank() || endDate.isBlank()) marks else marks.filter { it.date.isBlank() }
    val refreshed = marksForPeriod(all, retained, startDate, endDate)
    val fromServer = short.periods?.firstOrNull {
        title.isNotBlank() && it.title?.trim().equals(title.trim(), ignoreCase = true)
    }
    val rawAverage = fromServer?.value ?: short.average?.takeIf {
        title.isNotBlank() && short.period?.trim().equals(title.trim(), ignoreCase = true)
    }
    val freshAverage = rawAverage?.replace(",", ".")?.toDoubleOrNull()?.takeIf { it > 0.0 }
    // A cached server average must not override a newly corrected mark.
    val unchanged = refreshed == marks
    val reported = freshAverage ?: serverAverage?.takeIf { unchanged }
    return copy(
        marks = refreshed,
        count = maxOf(fromServer?.count ?: (count + refreshed.size - marks.size), refreshed.size),
        serverAverage = reported,
        average = reported ?: if (unchanged) average else MarkScale.average(refreshed, weighted = true).value
    )
}
