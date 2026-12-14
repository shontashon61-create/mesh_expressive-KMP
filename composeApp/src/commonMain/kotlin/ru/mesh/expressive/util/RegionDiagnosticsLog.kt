package ru.mesh.expressive.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** No free text: request bodies, private URLs, identifiers and exceptions never enter the log. */
enum class DiagnosticEvent {
    COOKIE_REFRESH_BEGIN, COOKIE_NO_ENTRY, COOKIE_NO_CALLBACK,
    COOKIE_UNCHANGED, COOKIE_RENEWED, COOKIE_REFRESH_FAILED,
    REFRESH_SUPPRESSED, REGISTER_FAILED, LOGIN_URL_FAILED,
    LOGIN_CALLBACK, LOGIN_STATE_MISMATCH, LOGIN_CODE_MISSING,
    REGION_LOGIN_FAILED, REGION_LOGIN_INCOMPLETE, LOGIN_VERIFIER_MISSING,
    CODE_EXCHANGE_FAILED, CODE_EXCHANGED, LOGIN_FAILED,
    LOGIN_INCOMPLETE, LOGIN_OK, REFRESH_FAILED,
    MESH_HTTP_FAILED, EPGU_HTTP_FAILED, REQUEST,
    HTTP_FAILED, EPGU_DATA_FAILED, EPGU_PARSE_FAILED,
    REFRESH_DATA_FAILED, COLLEGE_SELECTED, PROFILE,
    PROFILE_FAILED, ACADEMIC_YEARS, ACADEMIC_YEARS_FAILED,
    PERIODS, PERIODS_FAILED, PROFILE_FALLBACK,
    CALENDAR, CALENDAR_FAILED, HOMEWORK,
    MEALS_FAILED, RATING_READY, HOMEWORK_SAVE_FAILED,
    HOMEWORK_UNRESOLVED, HOMEWORK_SAVE, TASK_LAUNCH_FAILED,
    EPGU_STUDENTS, EPGU_STUDENTS_FAILED, EPGU_INACTIVE,
    EPGU_WELCOME_FAILED, EPGU_DATA_TIMEOUT, EPGU_OPTIONAL_FAILED,
    EPGU_OPTIONAL_TIMEOUT, EPGU_MARKS_MAPPED, EPGU_SYNC_FAILED,
    WORK_PHOTO, EXAMS, EXAMS_FAILED,
    EXAMS_READY, PORTFOLIO,
}

/** In memory only. A copy reads one immutable snapshot, even during parallel requests. */
object RegionDiagnosticsLog {
    private const val MAX_ENTRIES = 120
    private data class Entry(val event: DiagnosticEvent, val httpStatus: Int?)
    private val entries = MutableStateFlow<List<Entry>>(emptyList())

    fun log(event: DiagnosticEvent, httpStatus: Int? = null) {
        val item = Entry(event, httpStatus?.takeIf { it in 100..599 })
        entries.update { previous ->
            if (previous.size < MAX_ENTRIES) previous + item else previous.drop(1) + item
        }
    }

    fun clear() {
        entries.value = emptyList()
    }

    fun dump(): String = buildString {
        val snapshot = entries.value
        appendLine("=== MESH Expressive Diagnostics ===")
        appendLine("Events: ${snapshot.size}")
        for (entry in snapshot) {
            append(entry.event.name)
            entry.httpStatus?.let { append(" HTTP ").append(it) }
            appendLine()
        }
    }
}
