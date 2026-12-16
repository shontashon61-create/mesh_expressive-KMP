package ru.mesh.expressive.ui.screens

import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ru.mesh.expressive.data.remote.meshJson
import kotlin.time.TimeSource

internal const val QR_START_TIMEOUT_MS = 45_000L

// Only locally generated messages may reach the panel. Never show a response body or URL.
internal class QrLoginException(message: String, val retryable: Boolean = false) : Exception(message)

internal fun checkQrStartPage(status: Int) {
    if (status !in 200..299) throw QrLoginException("Не удалось открыть страницу входа (HTTP $status).")
}

internal fun parseQrEvent(status: Int, body: String): JsonObject {
    if (status !in 200..299) {
        if (status == 429) throw QrLoginException("Слишком много запросов (HTTP 429). Попробуйте позже.")
        throw QrLoginException("Ошибка запроса QR-ссылки (HTTP $status).", retryable = status == 408 || status in 500..599)
    }
    val text = body.trim().removePrefix("\uFEFF")
    if (text.isBlank()) throw QrLoginException("Получен пустой ответ на запрос QR-ссылки.", retryable = true)
    val parsed = try {
        meshJson.parseToJsonElement(text) as? JsonObject
    } catch (_: IllegalArgumentException) {
        null
    }
    return parsed ?: throw QrLoginException("Не удалось прочитать ответ на запрос QR-ссылки.", retryable = true)
}

private fun JsonObject?.text(key: String) =
    (this?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

/** A refresh may supply a new image. Only the normal confirmation poll can finish this step. */
internal suspend fun awaitQrConfirmation(
    timeoutMs: Long,
    pull: suspend () -> JsonObject?,
    refresh: suspend () -> JsonObject?,
    onLink: (String?) -> Unit,
    onStatus: (String) -> Unit,
    pause: suspend (Long) -> Unit = { delay(it) },
    nowMs: () -> Long = TimeSource.Monotonic.markNow().let { origin ->
        { origin.elapsedNow().inWholeMilliseconds }
    }
): Boolean {
    var visible: String? = null
    var previousLink: String? = null
    var expired: String? = null
    var lastRefresh: Long? = null
    var missed = 0
    var unexpected = 0
    var waitingForConfirmation = false
    var lastIssue: String? = null
    val start = nowMs()

    suspend fun readQrEvent(request: suspend () -> JsonObject?): JsonObject? {
        // Allow the full confirmation window once the user has a code, not five
        // minutes on the initial spinner if a connection or refresh stalls.
        val starting = previousLink == null && !waitingForConfirmation
        lastIssue = null
        return try {
            if (starting) {
                val remaining = QR_START_TIMEOUT_MS - (nowMs() - start)
                val reply = withTimeout(remaining) { request() }
                if (nowMs() - start >= QR_START_TIMEOUT_MS) {
                    throw QrLoginException("Истекло время ожидания QR-ссылки.")
                }
                reply
            } else request()
        } catch (e: QrLoginException) {
            if (!e.retryable) throw e
            lastIssue = e.message
            null
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            if (starting) throw QrLoginException("Истекло время ожидания QR-ссылки.")
            lastIssue = "Истекло время ожидания ответа при QR-входе."
            null
        } catch (_: HttpRequestTimeoutException) {
            currentCoroutineContext().ensureActive()
            lastIssue = "Истекло время ожидания ответа при QR-входе."
            null
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            lastIssue = "Не удалось получить ответ при QR-входе. Проверьте соединение."
            null
        }
    }

    fun hide() {
        if (visible != null) onLink(null)
        visible = null
    }

    fun show(data: JsonObject?): Boolean {
        if (data.text("command") != "showQRCode") return false
        val link = data.text("link")
        if (link.isBlank() || link == expired) return false
        if (waitingForConfirmation && link == previousLink) return true
        if (link != visible) {
            previousLink = link
            visible = link
            waitingForConfirmation = false
            onLink(link)
            onStatus("Отсканируйте QR или откройте ссылку и подтвердите вход в МЭШ")
        }
        missed = 0
        return true
    }

    try {
        return withTimeoutOrNull(timeoutMs) {
            while (nowMs() - start < timeoutMs) {
                val tick = nowMs()
                val event = readQrEvent(pull)
                currentCoroutineContext().ensureActive()
                if (nowMs() - start >= timeoutMs) break
                val command = event.text("command")
                if (command == "askForConfirm" || command == "needRefresh") unexpected = 0
                when (command) {
                    "needComplete" -> {
                        hide()
                        onStatus("Вход подтверждён, завершаем…")
                        return@withTimeoutOrNull true
                    }
                    "askForConfirm" -> {
                        if (!waitingForConfirmation) {
                            hide()
                            waitingForConfirmation = true
                            onStatus("Код отсканирован. Подтвердите вход в приложении МЭШ")
                        }
                        missed = 0
                    }
                    "needRefresh" -> {
                        expired = previousLink
                        hide()
                        waitingForConfirmation = false
                        onStatus(if (previousLink == null) "Запрашиваем QR-ссылку…" else "Ссылка устарела, запрашиваем новую…")
                        val previous = lastRefresh
                        if (previous == null || tick - previous >= 3_000) {
                            lastRefresh = tick
                            val fresh = readQrEvent(refresh)
                            currentCoroutineContext().ensureActive()
                            if (nowMs() - start >= timeoutMs) break
                            if (!show(fresh)) missed++
                        }
                    }
                    else -> {
                        if (show(event)) {
                            unexpected = 0
                            missed = 0
                        } else {
                            missed++
                            if (event != null && command != "showQRCode") unexpected++
                        }
                    }
                }
                if (unexpected >= 5) throw QrLoginException("Неизвестный формат ответа при QR-входе.")
                if (missed >= 15) {
                    throw QrLoginException(lastIssue ?: "В ответе нет новой QR-ссылки.")
                }
                val remaining = 1_000 - (nowMs() - tick)
                if (remaining > 0) pause(remaining)
            }
            false
        } ?: false
    } finally {
        hide()
    }
}
