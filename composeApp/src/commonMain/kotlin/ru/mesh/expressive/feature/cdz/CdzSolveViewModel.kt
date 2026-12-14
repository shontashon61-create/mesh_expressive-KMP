package ru.mesh.expressive.feature.cdz

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ru.mesh.expressive.data.ai.AiEndpointStore
import ru.mesh.expressive.data.local.SessionManager
import ru.mesh.expressive.data.remote.meshJson
import ru.mesh.expressive.data.repository.CdzFizikonClient
import ru.mesh.expressive.data.repository.CdzSolveClient
import ru.mesh.expressive.data.repository.CdzSolveException
import ru.mesh.expressive.ui.platform.PlatformDownloadResult
import ru.mesh.expressive.ui.platform.platformDownloadFile

enum class CdzPhase { Loading, Choice, Game }

data class CdzSolveResult(val score: Int, val max: Int)

/** Завершённая попытка для списка истории. */
data class CdzHistoryEntry(
    val attemptId: Long,
    val number: Int,
    val startedAt: String,
    val completedAt: String,
    val score: Double,
    val maxScore: Double,
)

/**
 * Состояние нативного прохождения ЦДЗ.
 */
class CdzSolveViewModel(
    private val sessionManager: SessionManager,
    private val startUrl: String,
) : ViewModel() {

    var phase by mutableStateOf(CdzPhase.Loading)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    var attemptCount by mutableIntStateOf(0)
        private set
    var lastAttemptId by mutableStateOf<String?>(null)
        private set

    var historyVisible by mutableStateOf(false)
        private set
    var historyLoading by mutableStateOf(false)
        private set
    var historyAttempts by mutableStateOf<List<CdzHistoryEntry>>(emptyList())
        private set
    var historyError by mutableStateOf<String?>(null)
        private set

    var tasks by mutableStateOf<List<CdzTask>>(emptyList())
        private set
    var attemptId by mutableLongStateOf(0L)
        private set
    var current by mutableIntStateOf(0)
        private set

    var saved by mutableStateOf<Set<Long>>(emptySet())
        private set
    var draft by mutableStateOf<Map<Long, JsonObject>>(emptyMap())
        private set

    var result by mutableStateOf<CdzSolveResult?>(null)
        private set

    /** Активного получателя проверяем при открытии и перед отправкой вопроса. */
    val aiEndpoints = AiEndpointStore(sessionManager)

    private var client: CdzSolveClient? = null
    private var fizikonClient: CdzFizikonClient? = null
    private var challenge = ""
    private var attemptStartedAt = ""

    val total: Int get() = tasks.size
    val challengeCode: String get() = challenge
    val pageUrl: String get() = client?.pageUrl.orEmpty()
    val currentTask: CdzTask? get() = tasks.getOrNull(current)
    val currentAnswer: JsonObject get() = currentTask?.let { answerOf(it.id) } ?: emptyJsonObject()
    val solvedCount: Int get() = tasks.count { isDone(it.id) }
    val hasUnsaved: Boolean get() = tasks.any { isAnswered(it.id) && it.id !in saved }

    var reminderElapsed by mutableStateOf(false)
        private set
    var autoFinishRemainingSec by mutableLongStateOf(0L)
        private set
    var autoFinishActive by mutableStateOf(false)
        private set
    private var autoFinishJob: Job? = null

    init {
        openChallenge()
    }

    fun answerOf(taskId: Long): JsonObject = draft[taskId] ?: emptyJsonObject()
    fun isAnswered(taskId: Long): Boolean = hasAnswer(answerOf(taskId))
    fun isSaved(taskId: Long): Boolean = taskId in saved
    fun isDone(taskId: Long): Boolean = isSaved(taskId) && isAnswered(taskId)

    fun openChallenge() {
        if (busy) return
        cancelAutoFinish()
        phase = CdzPhase.Loading
        error = null
        viewModelScope.launch {
            busy = true
            try {
                val derivedPage = CdzSolveClient.derivePageUrl(startUrl)
                if (CdzFizikonClient.isFizikonUrl(derivedPage ?: startUrl)) {
                    throw CdzSolveException("Откройте это задание в окне сервиса «Облако знаний».")
                }
                val created = CdzSolveClient.create(sessionManager, startUrl)
                val id = CdzSolveClient.challengeOf(created.pageUrl)
                    ?: throw CdzSolveException("В ссылке запуска нет задания ЦДЗ.")
                fizikonClient = null
                challenge = id
                client = created
                created.ensureSession()
                loadAttempts()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "Не удалось открыть ЦДЗ нативно."
            } finally {
                busy = false
            }
        }
    }

    /** Скачивает видео из условия ЦДЗ. */
    fun downloadTaskMedia(block: JsonObject) {
        viewModelScope.launch {
            message = null
            try {
                val direct = cdzDirectVideoUrl(block)
                val resolved = direct.ifBlank {
                    val api = client
                    cdzMediaIdCandidates(block).firstNotNullOfOrNull { id ->
                        api?.materialMetadata(id)?.let(::cdzVideoUrlFromMetadata)
                    }.orEmpty()
                }
                if (resolved.isBlank()) {
                    message = "Не удалось получить ссылку на видео."
                    return@launch
                }
                message = when (
                    val dlResult = platformDownloadFile(
                        url = resolved,
                        suggestedFileName = cdzVideoDownloadName(block, resolved),
                        sessionManager = sessionManager,
                        openAfterDownload = false,
                    )
                ) {
                    PlatformDownloadResult.HandedOff -> "Ссылка передана системе"
                    is PlatformDownloadResult.Success -> "Видео сохранено: ${dlResult.fileName}"
                    is PlatformDownloadResult.Error -> "Не удалось скачать видео: ${dlResult.message}"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = "Не удалось скачать видео: ${failure.message ?: "ошибка сети"}"
            }
        }
    }

    private suspend fun loadAttempts() {
        val api = client ?: return
        val info = api.challengeInfo(challenge)
        attemptCount = maxOf(info.optInt("number_of_attempt", 0), readLocalAttempts().size)
        lastAttemptId = info.optString("last_attempt_id")
            .takeIf { it.isNotBlank() && it != "null" }
        phase = CdzPhase.Choice
    }

    /** Старт и продолжение — один серверный вызов, только по кнопке. */
    fun beginAttempt() {
        if (busy) return
        val api = client ?: return
        error = null
        viewModelScope.launch {
            busy = true
            try {
                cancelAutoFinish()
                val attempt = api.startAttempt(challenge)
                attemptId = attempt.optLong("challenge_attempt_id")
                if (attemptId <= 0L) throw CdzSolveException("Сервер не подтвердил номер попытки.")
                attemptStartedAt = attempt.optString("challenge_attempt_started_at")
                val parsed = parseTasks(attempt)
                if (parsed.isEmpty()) throw CdzSolveException("В попытке нет заданий.")
                tasks = parsed
                current = 0
                restoreDraft()
                phase = CdzPhase.Game
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "Не удалось начать попытку."
            } finally {
                busy = false
            }
        }
    }

    fun selectTask(index: Int) {
        if (index in tasks.indices) current = index
    }

    fun updateAnswer(taskId: Long, answer: JsonObject) {
        draft = if (!hasAnswer(answer)) {
            draft - taskId
        } else {
            draft + (taskId to answer)
        }
        if (taskId in saved) saved = saved - taskId
        persistDraft()
    }

    fun saveCurrent() {
        val task = currentTask ?: return
        val api = client
        val fiz = fizikonClient
        if (busy || phase != CdzPhase.Game || result != null || attemptId <= 0L ||
            task.id <= 0L || (api == null && fiz == null)
        ) {
            message = "Ответ не отправлен. Проверьте, что попытка открыта."
            return
        }
        if (!isAnswered(task.id)) {
            val materializedOrder = when (task.type) {
                "answer/order" -> {
                    val ids = orderIds(answerOf(task.id), parseOptions(task.answer))
                    if (ids.isEmpty()) null else buildJsonObject {
                        put("@answer_type", task.type)
                        put("ids_order", JsonArray(ids.map { JsonPrimitive(it) }))
                    }
                }
                "answer/order/multiple" -> {
                    val groups = parseOrderMultiple(task.answer)
                    if (groups.isEmpty()) null else orderMultipleAnswer(orderMultipleSelections(answerOf(task.id), groups))
                }
                else -> null
            }
            if (materializedOrder != null && hasAnswer(materializedOrder)) {
                updateAnswer(task.id, materializedOrder)
            } else {
                message = "Выберите ответ или введите текст"
                return
            }
        }
        val answer = answerOf(task.id)
        viewModelScope.launch {
            busy = true
            try {
                if (fiz != null) {
                    fiz.sendAnswer(task.id, answer)
                } else {
                    api!!.sendAnswer(task.id, attemptId, answer)
                }
                if (answer == answerOf(task.id)) {
                    saved = saved + task.id
                    persistDraft()
                    message = "Ответ сохранён на сервере"
                } else {
                    message = "Отправлена предыдущая версия. Новые правки остались в черновике."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = "Сервер не подтвердил сохранение. Ответ остался в черновике."
            } finally {
                busy = false
            }
        }
    }

    // Время срабатывания фиксируется в диалоге. Таймер не вызывает сетевых методов.
    fun startReminder(target: Instant) {
        val seconds = cdzSecondsRemaining(target, Clock.System.now())
        if (phase != CdzPhase.Game || attemptId <= 0L || result != null) {
            message = "Напоминание недоступно вне активной попытки."
            return
        }
        if (seconds == 0L) {
            message = "Это время уже прошло. Выберите другое."
            return
        }
        cancelAutoFinish()
        autoFinishRemainingSec = seconds
        autoFinishActive = true
        autoFinishJob = viewModelScope.launch {
            while (true) {
                val now = Clock.System.now()
                autoFinishRemainingSec = cdzSecondsRemaining(target, now)
                if (autoFinishRemainingSec == 0L) break
                delay((target - now).inWholeMilliseconds.coerceIn(1L, 1_000L))
            }
            autoFinishActive = false
            reminderElapsed = true
        }
    }

    // Имя вызова сохранено для DisposableEffect в CdzSolveOverlay.
    fun cancelAutoFinish() {
        autoFinishJob?.cancel()
        autoFinishJob = null
        autoFinishRemainingSec = 0L
        autoFinishActive = false
        reminderElapsed = false
    }

    override fun onCleared() {
        autoFinishJob?.cancel()
        super.onCleared()
    }

    fun showHistory() {
        historyVisible = true
        if (historyLoading) return
        val api = client ?: return
        historyLoading = true
        historyError = null
        historyAttempts = historyEntriesFor(readLocalAttempts())
        viewModelScope.launch {
            try {
                val history = api.attemptHistory(challenge)
                val apiAttempts = history.optJSONArray("attempts")
                val remote = mutableListOf<JsonObject>()
                if (apiAttempts != null) {
                    for (i in 0 until apiAttempts.size) {
                        apiAttempts.optJSONObject(i)?.let { remote += it }
                    }
                }
                val merged = mergeAttempts(remote)
                writeLocalAttempts(merged)
                historyAttempts = historyEntriesFor(merged)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val local = readLocalAttempts()
                if (local.isEmpty()) {
                    historyError = failure.message ?: "Не удалось загрузить историю."
                } else {
                    historyAttempts = historyEntriesFor(local)
                }
            } finally {
                historyLoading = false
            }
        }
    }

    fun dismissHistory() {
        historyVisible = false
    }

    fun finishAttempt() {
        val api = client
        val fiz = fizikonClient
        val blocked = cdzFinishBlock(busy, phase == CdzPhase.Game && result == null,
            attemptId, api != null || fiz != null)
        if (blocked != null) {
            message = blocked
            return
        }
        cancelAutoFinish()
        viewModelScope.launch {
            busy = true
            try {
                if (fiz != null) {
                    val summary = cdzConfirmedFinish { fiz.completeAttempt() }
                    if (summary == null) {
                        message = CDZ_FINISH_UNCONFIRMED
                        return@launch
                    }
                    result = CdzSolveResult(
                        score = summary.optInt("raw", -1),
                        max = summary.optInt("max", -1),
                    )
                    return@launch
                }
                if (api == null || cdzConfirmedFinish { api.completeAttempt(challenge) } == null) {
                    message = CDZ_FINISH_UNCONFIRMED
                    return@launch
                }
                storeLocalAttempt(
                    buildJsonObject {
                        put("attempt_id", attemptId)
                        put("attempt_num", readLocalAttempts().size + 1)
                        put("start_attempt", attemptStartedAt)
                        put("complete_attempt", "")
                        put("got_score", -1)
                        put("max_score", -1)
                    }
                )
                attemptCount = maxOf(attemptCount, readLocalAttempts().size)
                lastAttemptId = null
                val raw = try {
                    api.attemptResult(challenge, attemptId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyJsonObject()
                }
                val info = raw.optJSONObject("attempt_info")
                if (info != null) storeLocalAttempt(info)
                val score = info?.optInt("got_score", -1) ?: -1
                val max = info?.optInt("max_score", -1) ?: -1
                result = CdzSolveResult(score = score, max = max)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = "Не удалось загрузить результат. Проверьте историю попыток."
            } finally {
                busy = false
            }
        }
    }

    fun dismissResult() {
        result = null
    }

    fun consumeMessage() {
        message = null
    }

    private fun scopeKey(): String = sessionManager.personId.toString()

    private fun historyKey(): String = "cdz_history_${scopeKey()}_$challenge"

    private fun attemptIdOf(item: JsonObject): Long = item.optLong("attempt_id", 0L)

    private fun readLocalAttempts(): List<JsonObject> {
        val raw = sessionManager.getCdzRaw(historyKey()).orEmpty()
        if (raw.isBlank()) return emptyList()
        val array = runCatching { meshJson.parseToJsonElement(raw) as? JsonArray }.getOrNull()
            ?: return emptyList()
        return (0 until array.size).mapNotNull { array.optJSONObject(it) }
    }

    private fun writeLocalAttempts(attempts: List<JsonObject>) {
        val array = buildJsonArray { attempts.forEach { add(it) } }
        sessionManager.putCdzRaw(historyKey(), meshJson.encodeToString(array))
    }

    private fun storeLocalAttempt(info: JsonObject) {
        val id = attemptIdOf(info)
        if (id <= 0L) return
        val attempts = readLocalAttempts().toMutableList()
        val index = attempts.indexOfFirst { attemptIdOf(it) == id }
        if (index >= 0) attempts[index] = info else attempts += info
        writeLocalAttempts(attempts)
    }

    private fun mergeAttempts(remote: List<JsonObject>): List<JsonObject> {
        val merged = mutableListOf<JsonObject>()
        val seen = mutableSetOf<Long>()
        remote.forEach { item ->
            val id = attemptIdOf(item)
            if (id == 0L || seen.add(id)) merged += item
        }
        readLocalAttempts().forEach { item ->
            val id = attemptIdOf(item)
            if (id == 0L || seen.add(id)) merged += item
        }
        return merged
    }

    private fun historyEntriesFor(attempts: List<JsonObject>): List<CdzHistoryEntry> =
        attempts.mapNotNull { item ->
            val id = attemptIdOf(item)
            if (id <= 0L) return@mapNotNull null
            CdzHistoryEntry(
                attemptId = id,
                number = item.optInt("attempt_num", 0),
                startedAt = item.optString("start_attempt"),
                completedAt = item.optString("complete_attempt"),
                score = item.optDouble("got_score", -1.0),
                maxScore = item.optDouble("max_score", -1.0),
            )
        }

    private fun draftKey(): String =
        "cdz_draft_${scopeKey()}_${challenge}_$attemptId"

    private fun restoreDraft() {
        val raw = sessionManager.getCdzRaw(draftKey()).orEmpty()
        val local = if (raw.isBlank()) {
            emptyJsonObject()
        } else {
            runCatching { meshJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: emptyJsonObject()
        }
        val localSaved = sessionManager.getCdzRaw("${draftKey()}_saved")
            .orEmpty()
            .split(',')
            .mapNotNull { it.toLongOrNull() }
            .toSet()

        val answers = LinkedHashMap<Long, JsonObject>()
        val savedIds = linkedSetOf<Long>()
        tasks.forEach { task ->
            val localAnswer = local.optJSONObject(task.id.toString())
            when {
                localAnswer != null -> {
                    answers[task.id] = localAnswer
                    if (task.id in localSaved) savedIds += task.id
                }
                task.serverAnswer != null -> {
                    answers[task.id] = task.serverAnswer
                    savedIds += task.id
                }
            }
        }
        draft = answers
        saved = savedIds
    }

    private fun persistDraft() {
        val json = buildJsonObject {
            draft.forEach { (taskId, answer) -> put(taskId.toString(), answer) }
        }
        sessionManager.putCdzRaw(draftKey(), meshJson.encodeToString(json))
        sessionManager.putCdzRaw("${draftKey()}_saved", saved.joinToString(","))
    }
}

internal const val CDZ_FINISH_UNCONFIRMED =
    "Сдача не подтверждена. Перед повтором проверьте историю попыток."

internal fun cdzFinishBlock(busy: Boolean, active: Boolean, attemptId: Long, connected: Boolean): String? =
    when {
        busy -> "Сдача не начата. Дождитесь завершения текущего действия."
        !active || attemptId <= 0L || !connected -> "Сдача не начата. Нет активной попытки."
        else -> null
    }

// После сетевого сбоя нельзя считать попытку ни принятой, ни гарантированно отклонённой.
internal suspend fun <T : Any> cdzConfirmedFinish(submit: suspend () -> T): T? = try {
    submit()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

internal fun cdzSecondsRemaining(target: Instant, now: Instant): Long {
    if (target <= now) return 0L
    val whole = target.epochSeconds - now.epochSeconds
    return if (target.nanosecondsOfSecond > now.nanosecondsOfSecond) whole + 1L else whole
}

internal fun cdzReminderTarget(
    anchor: Instant,
    zone: TimeZone,
    exact: Boolean,
    hours: Int,
    minutes: Int,
    seconds: Int,
): Instant? {
    if (minutes !in 0..59 || seconds !in 0..59) return null
    if (!exact) {
        if (hours !in 0..99) return null
        val offset = hours * 3600L + minutes * 60L + seconds
        if (offset == 0L) return null
        return Instant.fromEpochMilliseconds(anchor.toEpochMilliseconds() + offset * 1_000L)
    }
    if (hours !in 0..23) return null
    val time = LocalTime(hours, minutes, seconds)
    val local = anchor.toLocalDateTime(zone)
    val date = if (time <= local.time) local.date.plus(1, DateTimeUnit.DAY) else local.date
    val requested = LocalDateTime(date, time)
    val target = requested.toInstant(zone)
    // Не подменяем несуществующее местное время при переводе часов.
    return target.takeIf { it > anchor && it.toLocalDateTime(zone) == requested }
}

internal fun cdzLocalStamp(target: Instant, zone: TimeZone): String {
    val local = target.toLocalDateTime(zone)
    fun n(i: Int) = i.toString().padStart(2, '0')
    return "${n(local.dayOfMonth)}.${n(local.monthNumber)}.${local.year}  " +
        "${n(local.hour)}:${n(local.minute)}:${n(local.second)} · ${zone.id}"
}
