package ru.mesh.expressive.data.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.LocalDate
import ru.mesh.expressive.data.remote.EpguDatamartResponse

/** Single owner; multiple explicit refreshes coalesce into one follow-up pass. */
internal class ProfileRefreshGate {
    private enum class State { IDLE, RUNNING, PENDING }
    private val state = MutableStateFlow(State.IDLE)
    val running: Boolean get() = state.value != State.IDLE

    fun tryStart(force: Boolean): Boolean {
        while (true) {
            when (state.value) {
                State.IDLE -> if (state.compareAndSet(State.IDLE, State.RUNNING)) return true
                State.RUNNING -> if (!force || state.compareAndSet(State.RUNNING, State.PENDING)) return false
                State.PENDING -> return false
            }
        }
    }

    /** Only the owner calls this. Once false is returned, a new owner can begin. */
    fun finishAndRepeat(): Boolean {
        if (state.compareAndSet(State.RUNNING, State.IDLE)) return false
        return state.compareAndSet(State.PENDING, State.RUNNING)
    }

    fun abort() { state.value = State.IDLE }
}

/** Empty days are authoritative only if every requested week was returned as a full snapshot. */
internal fun hasFullLessonSnapshot(
    responses: List<EpguDatamartResponse>,
    type: String,
    studentId: String,
    weeks: List<String>,
    decodedCount: Int,
): Boolean {
    val lessons = responses.filter { it.objType == type }
    if (weeks.isEmpty() || lessons.size != weeks.size ||
        lessons.map { it.intervalId }.toSet() != weeks.toSet()) return false
    if (lessons.sumOf { it.data.orEmpty().size } != decodedCount) return false
    return lessons.all { item ->
        (item.studentId.isBlank() || item.studentId == studentId) &&
            item.prevHash.isNullOrBlank() &&
            item.dataStatus.orEmpty().lowercase() in setOf("", "success", "ok") &&
            item.data != null && item.data.all { row ->
                row.str("obj_action").isNullOrBlank() &&
                    runCatching { LocalDate.parse(row.str("start_datetime").orEmpty().take(10)) }.isSuccess
            }
    }
}

internal fun formatBuffetPrice(kopecks: Long): String {
    val whole = kopecks / 100
    val part = kopecks % 100
    return if (part == 0L) "$whole ₽" else "$whole,${part.toString().padStart(2, '0')} ₽"
}

internal fun formatMealOrderDate(timestamp: String): String {
    val date = runCatching { LocalDate.parse(timestamp.take(10)) }.getOrNull() ?: return timestamp
    return "${date.dayOfMonth.toString().padStart(2, '0')}.${date.monthNumber.toString().padStart(2, '0')}"
}
