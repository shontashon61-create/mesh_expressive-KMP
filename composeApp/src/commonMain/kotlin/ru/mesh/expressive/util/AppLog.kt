package ru.mesh.expressive.util

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * Small in-memory log for errors that used to be swallowed by empty catch blocks.
 *
 * Keeps only the last [MAX_ENTRIES] lines: timestamp, fixed call-site tag and error type.
 * Exception messages, causes, request URLs and response bodies are never stored.
 * Cancellation is rethrown so coroutines keep stopping correctly.
 */
object AppLog {
    const val MAX_ENTRIES = 200
    private const val MAX_MESSAGE_LENGTH = 300

    private val snapshot = MutableStateFlow<List<String>>(emptyList())

    val entries: List<String> get() = snapshot.value

    fun w(tag: String, error: Throwable) {
        if (error is CancellationException) throw error
        val type = error::class.simpleName ?: "Throwable"
        record(tag, type)
    }

    fun clear() {
        snapshot.value = emptyList()
    }

    internal fun record(tag: String, message: String, time: String = currentTime()) {
        try {
            val line = "[$time][W][${redact(tag)}] ${redact(message).take(MAX_MESSAGE_LENGTH)}"
            snapshot.update { current ->
                if (current.size >= MAX_ENTRIES) current.drop(1) + line else current + line
            }
        } catch (failure: Exception) {
            // Do not call the logger recursively if formatting fails.
            if (failure is CancellationException) throw failure
        }
    }

    private val bearerRegex = Regex("""(?i)(bearer\s+)[^\s"',;]+""")
    private val keyValueRegex = Regex(
        """(?i)((?:[a-z_]*token|code_verifier|session[_-]?id|sessionid|session|cookie|set-cookie|password|passwd|secret|api[_-]?key|authorization)"?\s*[:=]\s*"?)[^\s"&;,}]+"""
    )
    private val oauthCodeRegex = Regex("""(?i)([?&](?:code|state)=)[^\s&"]+""")
    private val jwtRegex = Regex("""eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]*)?""")
    private val opaqueRegex = Regex("""[A-Za-z0-9_-]{32,}""")

    /** Removes secrets from [text]; public for tests and for other diagnostics. */
    fun redact(text: String): String {
        var result = text.replace('\n', ' ').replace('\r', ' ')
        result = bearerRegex.replace(result, "$1***")
        result = jwtRegex.replace(result, "***")
        result = keyValueRegex.replace(result, "$1***")
        result = oauthCodeRegex.replace(result, "$1***")
        result = opaqueRegex.replace(result, "***")
        return result
    }

    private fun currentTime(): String = try {
        val dt = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val hh = dt.hour.toString().padStart(2, '0')
        val mm = dt.minute.toString().padStart(2, '0')
        val ss = dt.second.toString().padStart(2, '0')
        "$hh:$mm:$ss"
    } catch (failure: Exception) {
        if (failure is CancellationException) throw failure
        "--:--:--"
    }
}
