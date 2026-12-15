package ru.mesh.expressive.data.repository

import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.fromHttpToGmtDate
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException

/** Только реальный HTTP-статус до чтения ответа, никогда не текст ошибки внутри SSE. */
private class AiHttpFailure(val status: Int, val retryAfter: String?) : Exception()

internal fun checkAiStatus(status: Int, retryAfter: String?) {
    if (status !in 200..299) throw AiHttpFailure(status, retryAfter)
}

/** Длинный или непонятный Retry-After не сокращаем: оставляем повтор пользователю. */
internal fun aiRetryDelayMillis(retryAfter: String?, nowMillis: Long = GMTDate().timestamp): Long? {
    val value = retryAfter?.trim() ?: return 1_000L
    val millis = if (value.isNotEmpty() && value.all { it in '0'..'9' }) {
        val seconds = value.toLongOrNull()?.takeIf { it <= 5 } ?: return null
        seconds * 1_000
    } else {
        val timestamp = runCatching { value.fromHttpToGmtDate().timestamp }.getOrNull() ?: return null
        timestamp - nowMillis
    }
    return millis.coerceAtLeast(1_000L).takeIf { it <= 5_000L }
}

private suspend fun <T> withSingleRetry(readOnly: Boolean, request: suspend () -> T): T {
    try {
        return request()
    } catch (failure: AiHttpFailure) {
        // При таймауте или ошибке шлюза генерация уже могла начаться.
        // 502/504 повторяем только для чтения списка моделей, не для POST.
        val retry = when (failure.status) {
            503 -> true
            429 -> failure.retryAfter != null
            502, 504 -> readOnly
            else -> false
        }
        if (!retry) throw failure
        val wait = aiRetryDelayMillis(failure.retryAfter) ?: throw failure
        delay(wait)
        return request()
    }
}

/** Не переносим адрес, ключ, сырой ответ сервера или текст задания в интерфейс. */
private fun aiHttpMessage(status: Int): String = when (status) {
    400 -> "Сервис отклонил запрос (400). Проверьте модель и формат запроса."
    401 -> "Сервис не принял авторизацию (401). Проверьте ключ в настройках ИИ."
    403 -> "Нет доступа к сервису или модели (403). Проверьте настройки ИИ."
    404 -> "Сервис или модель не найдены (404). Проверьте адрес и модель."
    408, 504 -> "Сервис не ответил вовремя ($status). Повторите позже."
    413 -> "Слишком большой запрос (413). Попробуйте отправить меньше заданий."
    429 -> "Достигнут лимит запросов (429). Повторите позже или проверьте квоту."
    502 -> "Сбой шлюза ИИ (502). Повторите позже."
    503 -> "Сервис временно недоступен (503). Попробуйте позже или смените модель в настройках ИИ."
    in 500..599 -> "Ошибка сервиса ИИ ($status). Повторите позже."
    else -> "Сервис ИИ отклонил запрос (HTTP $status). Проверьте настройки ИИ."
}

internal suspend fun <T> aiRequest(
    readOnly: Boolean = false,
    request: suspend () -> T,
): Result<T> = withContext(Dispatchers.IO) {
    try {
        Result.success(withSingleRetry(readOnly, request))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        val message = when (failure) {
            is AiRequestException -> return@withContext Result.failure(failure)
            is AiHttpFailure -> aiHttpMessage(failure.status)
            is HttpRequestTimeoutException, is ConnectTimeoutException, is SocketTimeoutException ->
                "Время ожидания истекло. Проверьте соединение и повторите позже."
            is IOException -> "Ошибка соединения с сервисом ИИ. Проверьте сеть и повторите позже."
            is SerializationException -> "Неверный формат ответа. Проверьте настройки ИИ."
            else -> "Не удалось получить ответ. Проверьте настройки ИИ и повторите позже."
        }
        Result.failure(AiRequestException(message))
    }
}
