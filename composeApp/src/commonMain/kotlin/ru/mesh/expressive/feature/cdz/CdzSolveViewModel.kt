package ru.mesh.expressive.feature.cdz

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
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
import ru.mesh.expressive.data.repository.renewedCdzLaunch
import ru.mesh.expressive.ui.platform.PlatformDownloadResult
import ru.mesh.expressive.ui.platform.platformDownloadFile
import kotlin.random.Random
import kotlin.time.TimeSource

enum class CdzPhase { Loading, Choice, Game }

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
    startUrl: String,
    private val renewLaunch: (suspend () -> String?)? = null,
) : ViewModel() {

    var launchUrl by mutableStateOf(startUrl)
        private set
    var needsFreshLink by mutableStateOf(false)
        private set

    var phase by mutableStateOf(CdzPhase.Loading)
        private set
    var busy by mutableStateOf(false)
        private set
    // Ordinary answer saves must still allow concurrent edits. Only final submission locks the form.
    var finishing by mutableStateOf(false)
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

    /** Настройки ИИ читаются экраном ЦДЗ для кнопки молнии. */
    val aiEndpoints = AiEndpointStore(sessionManager)

    private val ownerPersonId = sessionManager.personId
    private var client: CdzSolveClient? = null
    private var fizikonClient: CdzFizikonClient? = null
    private var challenge = ""
    private var attemptStartedAt = ""
    private val maxPrefillAttempts = 10

    val supportsAttemptHistory: Boolean get() = client != null
    val total: Int get() = tasks.size
    val challengeCode: String get() = challenge
    val pageUrl: String get() = client?.pageUrl.orEmpty()
    val currentTask: CdzTask? get() = tasks.getOrNull(current)
    val currentAnswer: JsonObject get() = currentTask?.let { answerOf(it.id) } ?: emptyJsonObject()
    val solvedCount: Int get() = tasks.count { isDone(it.id) }
    val hasUnsaved: Boolean get() = draft.keys.any { it !in saved }

    private val draftEditVersions = mutableMapOf<Long, Long>()
    private var draftWriteJob: Job? = null
    private var draftDirty = false
    private var aiGenerating by mutableStateOf(false)

    var delayedSendStatus by mutableStateOf<String?>(null)
        private set
    var autoSolveDurationMinutes by mutableIntStateOf(0)
        private set
    var autoFinishRemainingSec by mutableLongStateOf(0L)
        private set
    var autoFinishActive by mutableStateOf(false)
        private set
    var autoFinishNeedsConfirmation by mutableStateOf(false)
        private set
    private var autoFinishJob: Job? = null

    init {
        autoSolveDurationMinutes = sessionManager.getCdzRaw(KEY_AUTO_SOLVE_DURATION_MIN)
            ?.toIntOrNull()?.coerceIn(0, 60) ?: 0
        openChallenge()
    }

    fun setAutoSolveDuration(minutes: Int) {
        val clamped = minutes.coerceIn(0, 60)
        autoSolveDurationMinutes = clamped
        sessionManager.putCdzRaw(KEY_AUTO_SOLVE_DURATION_MIN, clamped.toString())
    }

    fun answerOf(taskId: Long): JsonObject = draft[taskId] ?: emptyJsonObject()
    fun isAnswered(taskId: Long): Boolean = hasAnswer(answerOf(taskId))
    fun isSaved(taskId: Long): Boolean = taskId in saved
    fun isDone(taskId: Long): Boolean = isSaved(taskId) && isAnswered(taskId)

    fun openChallenge() {
        if (busy || aiGenerating) return
        flushDraft()
        cancelAutoFinish()
        phase = CdzPhase.Loading
        error = null
        viewModelScope.launch {
            busy = true
            try {
                if (needsFreshLink) {
                    refreshRejectedLaunch()
                    return@launch
                }
                val startUrl = launchUrl
                val derivedPage = CdzSolveClient.derivePageUrl(startUrl)
                val derivedChallenge = CdzSolveClient.challengeOf(startUrl)
                    ?: derivedPage?.let { CdzSolveClient.challengeOf(it) }
                val fizikonTarget = derivedPage ?: startUrl
                if (derivedChallenge == null && CdzFizikonClient.isFizikonUrl(fizikonTarget)) {
                    val fiz = CdzFizikonClient.open(sessionManager, fizikonTarget)
                    fizikonClient = fiz
                    client = null
                    challenge = "fizikon_${fiz.sessionId}"
                    attemptId = fiz.sessionId
                    tasks = fiz.tasks
                    current = 0
                    restoreDraft()
                    phase = CdzPhase.Game
                    return@launch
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
                    is PlatformDownloadResult.Success -> "Видео сохранено: ${dlResult.fileName}"
                    PlatformDownloadResult.OpenedExternally -> "Ссылка на видео открыта. Сохраните его в открывшемся приложении."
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
        showAttempts(api.challengeInfo(challenge))
    }

    private fun showAttempts(info: JsonObject) {
        attemptCount = maxOf(info.optInt("number_of_attempt", 0), readLocalAttempts().size)
        lastAttemptId = info.optString("last_attempt_id")
            .takeIf { it.isNotBlank() && it != "null" }
        phase = CdzPhase.Choice
    }

    // A replacement link is only checked with a read. No start, answer or finish is
    // submitted here, even if the server provided a different attempt in the meantime.
    private suspend fun refreshRejectedLaunch() {
        needsFreshLink = true
        phase = CdzPhase.Choice
        error = null
        try {
            if (!canWriteLocalData()) return
            val url = renewedCdzLaunch(launchUrl, renewLaunch?.invoke()) ?: return
            if (!canWriteLocalData()) return
            val replacement = CdzSolveClient.create(sessionManager, url)
            val info = replacement.challengeInfo(challenge)
            if (!canWriteLocalData()) return
            client = replacement
            launchUrl = url
            showAttempts(info)
            needsFreshLink = false
            error = null
            message = "МЭШ отклонила ссылку (422). Ссылка обновлена. Проверьте историю и запустите попытку ещё раз."
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep the original refusal and the manual refresh action; don't expose the URL.
        } finally {
            if (needsFreshLink) {
                error = "МЭШ отклонила ссылку (HTTP 422). Проверьте срок выполнения. Если обновление не поможет, откройте задание заново из дневника."
            }
        }
    }

    /** Старт и продолжение — один серверный вызов, только по кнопке. */
    fun beginAttempt() {
        if (busy || phase != CdzPhase.Choice || !canWriteLocalData()) return
        val api = client ?: return
        flushDraft()
        cancelAutoFinish()
        error = null
        message = null
        busy = true
        viewModelScope.launch {
            try {
                if (needsFreshLink) {
                    refreshRejectedLaunch()
                    return@launch
                }
                val attempt = api.startAttempt(challenge)
                attemptId = attempt.optLong("challenge_attempt_id")
                attemptStartedAt = attempt.optString("challenge_attempt_started_at")
                val parsed = parseTasks(attempt)
                if (parsed.isEmpty()) throw CdzSolveException("В попытке нет заданий.")
                tasks = parsed
                current = 0
                restoreDraft()
                phase = CdzPhase.Game
                val startedAttemptId = attemptId
                viewModelScope.launch { prefillFromPreviousAttempts(parsed, startedAttemptId) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: CdzSolveException) {
                if (failure.launchLinkRejected && renewLaunch != null) {
                    refreshRejectedLaunch()
                } else {
                    error = failure.message
                }
            } catch (_: Exception) {
                error = "Не удалось подтвердить начало попытки. Перед повтором проверьте историю попыток."
            } finally {
                busy = false
            }
        }
    }

    fun selectTask(index: Int) {
        if (index in tasks.indices) current = index
    }

    fun updateAnswer(taskId: Long, answer: JsonObject) {
        if (phase != CdzPhase.Game || finishing || result != null) return
        val before = CdzDraftState(draft, saved)
        val after = updateCdzDraft(before, taskId, answer)
        if (after === before) return
        draft = after.answers
        saved = after.saved
        draftEditVersions[taskId] = editVersion(taskId) + 1
        scheduleDraftWrite()
    }

    private fun editVersion(taskId: Long): Long = draftEditVersions[taskId] ?: 0L
    internal fun answerVersions(): Map<Long, Long> = draftEditVersions.toMap()

    private fun acknowledgeAnswer(taskId: Long) {
        saved = saved + taskId
        draftDirty = true
        flushDraft()
    }

    fun saveCurrent() {
        if (busy || result != null) return
        val task = currentTask ?: return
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
        val api = client
        val fiz = fizikonClient
        if (api == null && fiz == null) return
        val answer = answerOf(task.id)
        val requestedAttempt = attemptId
        val submittedVersion = editVersion(task.id)
        busy = true
        viewModelScope.launch {
            try {
                if (fiz != null) {
                    fiz.sendAnswer(task.id, answer)
                } else {
                    api!!.sendAnswer(task.id, requestedAttempt, answer)
                }
                if (submittedVersion != editVersion(task.id) ||
                    !isCdzSaveCurrent(requestedAttempt, attemptId, answer, draft[task.id])
                ) {
                    if (requestedAttempt == attemptId) {
                        message = "Ответ изменён после отправки. Новая версия не сохранена."
                    }
                    return@launch
                }
                acknowledgeAnswer(task.id)
                message = "Ответ сохранён на сервере"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "Не удалось сохранить ответ."
            } finally {
                busy = false
            }
        }
    }

    suspend fun applyAndSaveAiScriptAnswers(
        rawScript: String,
        targetTasks: List<CdzTask> = tasks,
        delayPerTaskSec: Int = 0,
        versionsAtStart: Map<Long, Long> = answerVersions(),
    ): CdzAiBatchSaveReport {
        val api = client
        val fiz = fizikonClient
        if (api == null && fiz == null) {
            return CdzAiBatchSaveReport(
                savedCount = 0,
                totalAttempted = 0,
                warnings = emptyList(),
                fatalError = "Клиент ЦДЗ ещё не инициализирован.",
            )
        }
        if (phase != CdzPhase.Game || result != null || attemptId <= 0L || tasks.isEmpty()) {
            return CdzAiBatchSaveReport(
                savedCount = 0,
                totalAttempted = 0,
                warnings = emptyList(),
                fatalError = "Сначала начните или откройте попытку.",
            )
        }
        if (busy) {
            return CdzAiBatchSaveReport(
                savedCount = 0,
                totalAttempted = 0,
                warnings = emptyList(),
                fatalError = "Дождитесь завершения текущего запроса.",
            )
        }

        val taskNumberById = tasks.cdzAiTaskNumbers()
        val parsed = parseAiScriptResponse(rawScript, targetTasks, taskNumberById)
        if (parsed.error != null) {
            return CdzAiBatchSaveReport(
                savedCount = 0,
                totalAttempted = parsed.totalInScript,
                warnings = parsed.warnings,
                fatalError = parsed.error,
            )
        }

        val warnings = parsed.warnings.toMutableList()
        val requestedAttempt = attemptId
        var savedCount = 0

        busy = true
        try {
            val entries = parsed.answersByTaskId.entries.toList()
            val totalToSend = entries.size
            entries.forEachIndexed { idx, (taskId, answerJson) ->
                if (delayPerTaskSec > 0) {
                    val baseSec = if (idx == 0) (delayPerTaskSec / 2).coerceIn(4, 10) else delayPerTaskSec
                    val jitter = (baseSec * 0.25).toInt().coerceAtLeast(1)
                    val waitSec = (baseSec + Random.nextInt(-jitter, jitter + 1)).coerceAtLeast(3)
                    for (rem in waitSec downTo 1) {
                        delayedSendStatus = "Задание ${idx + 1} из $totalToSend · отправка через ${rem}с"
                        delay(1000L)
                    }
                    delayedSendStatus = "Сохранение ${idx + 1} из $totalToSend..."
                }
                val num = taskNumberById[taskId] ?: taskId
                if (requestedAttempt != attemptId || (versionsAtStart[taskId] ?: 0L) != editVersion(taskId)) {
                    warnings += "Задание $num: ответ изменён вручную, скрипт его не заменил"
                    return@forEachIndexed
                }
                updateAnswer(taskId, answerJson)
                val submittedVersion = editVersion(taskId)
                try {
                    if (fiz != null) {
                        fiz.sendAnswer(taskId, answerJson)
                    } else {
                        api!!.sendAnswer(taskId, requestedAttempt, answerJson)
                    }
                    if (submittedVersion == editVersion(taskId) &&
                        isCdzSaveCurrent(requestedAttempt, attemptId, answerJson, draft[taskId])
                    ) {
                        acknowledgeAnswer(taskId)
                        savedCount++
                    } else {
                        warnings += "Задание $num: ответ изменён после отправки, новая версия не сохранена"
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    warnings += "Задание $num: не удалось сохранить (${failure.message ?: "ошибка сети"})"
                }
            }
        } finally {
            flushDraft()
            delayedSendStatus = null
            busy = false
        }

        return CdzAiBatchSaveReport(
            savedCount = savedCount,
            totalAttempted = parsed.answersByTaskId.size,
            warnings = warnings,
        )
    }

    fun startAutoFinishIn(hours: Int, minutes: Int, seconds: Int) {
        val totalSec = (hours.coerceAtLeast(0) * 3600L) +
            (minutes.coerceAtLeast(0) * 60L) +
            seconds.coerceAtLeast(0).toLong()
        if (totalSec <= 0L) {
            message = "Укажите время больше 0 секунд"
            return
        }
        launchAutoFinishCountdown(totalSec)
    }

    fun startAutoFinishAtTime(hourOfDay: Int, minute: Int, second: Int) {
        val tz = TimeZone.currentSystemDefault()
        val nowInstant = Clock.System.now()
        val nowLocal = nowInstant.toLocalDateTime(tz)
        var targetDate = nowLocal.date
        var targetLocal = LocalDateTime(
            year = targetDate.year,
            monthNumber = targetDate.monthNumber,
            dayOfMonth = targetDate.dayOfMonth,
            hour = hourOfDay.coerceIn(0, 23),
            minute = minute.coerceIn(0, 59),
            second = second.coerceIn(0, 59),
            nanosecond = 0,
        )
        var targetInstant = targetLocal.toInstant(tz)
        if (targetInstant <= nowInstant) {
            targetDate = targetDate.plus(1, DateTimeUnit.DAY)
            targetLocal = LocalDateTime(
                year = targetDate.year,
                monthNumber = targetDate.monthNumber,
                dayOfMonth = targetDate.dayOfMonth,
                hour = hourOfDay.coerceIn(0, 23),
                minute = minute.coerceIn(0, 59),
                second = second.coerceIn(0, 59),
                nanosecond = 0,
            )
            targetInstant = targetLocal.toInstant(tz)
        }
        val diffSec = (targetInstant - nowInstant).inWholeSeconds.coerceAtLeast(1L)
        launchAutoFinishCountdown(diffSec)
    }

    private fun launchAutoFinishCountdown(totalSec: Long) {
        cancelAutoFinish()
        val initialAttempt = attemptId
        val started = TimeSource.Monotonic.markNow()
        autoFinishRemainingSec = totalSec
        autoFinishActive = true
        autoFinishJob = viewModelScope.launch {
            while (autoFinishRemainingSec > 0L) {
                delay(1000L)
                autoFinishRemainingSec = (totalSec - started.elapsedNow().inWholeSeconds).coerceAtLeast(0L)
            }
            val decision = snapshotFlow {
                cdzAutoFinishDecision(
                    sameActiveAttempt = phase == CdzPhase.Game && attemptId == initialAttempt && result == null,
                    busy = busy || aiGenerating,
                    hasUnsaved = hasUnsaved,
                )
            }.first { it != CdzAutoFinishDecision.Wait }
            autoFinishJob = null
            autoFinishActive = false
            when (decision) {
                CdzAutoFinishDecision.Complete -> finishAttempt()
                CdzAutoFinishDecision.Confirm -> autoFinishNeedsConfirmation = true
                else -> Unit
            }
        }
    }

    fun setAiStreamActive(generating: Boolean) {
        aiGenerating = generating
    }

    fun cancelAutoFinish() {
        autoFinishJob?.cancel()
        autoFinishJob = null
        autoFinishRemainingSec = 0L
        autoFinishActive = false
        autoFinishNeedsConfirmation = false
    }

    override fun onCleared() {
        flushDraft()
        cancelAutoFinish()
        super.onCleared()
    }

    fun showHistory() {
        val api = client ?: return
        historyVisible = true
        if (historyLoading) return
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
        if (busy || aiGenerating || phase != CdzPhase.Game || result != null) return
        val api = client
        val fiz = fizikonClient
        if (api == null && fiz == null) return
        autoFinishNeedsConfirmation = false
        flushDraft()
        finishing = true
        busy = true
        viewModelScope.launch {
            try {
                if (fiz != null) {
                    val summary = fiz.completeAttempt()
                    cancelAutoFinish()
                    result = CdzSolveResult(
                        score = summary.optDouble("raw", -1.0),
                        max = summary.optDouble("max", -1.0),
                    )
                    return@launch
                }
                api!!.completeAttempt(challenge)
                cancelAutoFinish()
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
                result = cdzAttemptScore(info)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                message = failure.message ?: "Не удалось завершить попытку."
            } finally {
                finishing = false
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

    private suspend fun prefillFromPreviousAttempts(parsed: List<CdzTask>, targetAttemptId: Long) {
        val api = client ?: return
        if (attemptId != targetAttemptId) return
        if (lastAttemptId == targetAttemptId.toString()) return
        if (attemptCount <= 0 && readLocalAttempts().isEmpty()) return

        val ids = linkedSetOf<Long>()
        readLocalAttempts().asReversed().forEach { item ->
            attemptIdOf(item).takeIf { it > 0L }?.let(ids::add)
        }
        lastAttemptId?.toLongOrNull()?.takeIf { it > 0L }?.let(ids::add)
        val history = try {
            api.attemptHistory(challenge)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        history?.optJSONArray("attempts")?.let { attempts ->
            for (index in 0 until attempts.size) {
                attempts.optJSONObject(index)?.let { item ->
                    attemptIdOf(item).takeIf { it > 0L }?.let(ids::add)
                }
            }
        }
        ids.remove(targetAttemptId)
        if (ids.isEmpty()) return

        val previous = mutableListOf<CdzResultTask>()
        for (id in ids.sortedDescending().take(maxPrefillAttempts)) {
            val raw = try {
                api.attemptResult(challenge, id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                continue
            }
            previous += parseResultTasks(raw)
            val pending = parsed.count { task ->
                task.serverAnswer == null && task.id !in saved && task.id !in draft
            }
            if (pending == 0) break
            if (prefillAnswers(parsed, previous, draft, saved).size >= pending) break
        }

        // Don't overlap an explicit save or another operation that is already using the API.
        snapshotFlow { busy }.first { !it }
        if (attemptId != targetAttemptId || phase != CdzPhase.Game || result != null || client !== api) return
        val prefills = prefillAnswers(parsed, previous, draft, saved)
        if (prefills.isEmpty()) return

        var applied = 0
        var failed = 0
        busy = true
        try {
            prefills.forEach { (taskId, answer) ->
                if (attemptId != targetAttemptId) return@forEach
                if (taskId in saved || taskId in draft) {
                    return@forEach
                }
                try {
                    api.sendAnswer(taskId, targetAttemptId, answer)
                    if (taskId !in draft) {
                        draft = draft + (taskId to answer)
                        acknowledgeAnswer(taskId)
                        applied++
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed++
                }
            }
        } finally {
            busy = false
        }

        message = when {
            applied > 0 && failed > 0 ->
                "Ответы из прошлой попытки сохранены на сервере: $applied. Не удалось: $failed."
            applied > 0 ->
                "Ответы из прошлой попытки сохранены на сервере: $applied."
            failed > 0 ->
                "Не удалось сохранить ответы из прошлой попытки: $failed."
            else -> null
        }
    }

    private fun scopeKey(): String = ownerPersonId.toString()

    private fun canWriteLocalData(): Boolean =
        viewModelScope.isActive && ownerPersonId == sessionManager.personId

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
        if (!canWriteLocalData()) return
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

        val restored = restoreCdzDraft(tasks, local, localSaved)
        draft = restored.answers
        saved = restored.saved
        draftEditVersions.clear()
        draftDirty = false
    }

    private fun scheduleDraftWrite() {
        draftDirty = true
        draftWriteJob?.cancel()
        draftWriteJob = viewModelScope.launch {
            delay(350L)
            draftWriteJob = null
            flushDraft()
        }
    }

    internal fun flushDraft() {
        draftWriteJob?.cancel()
        draftWriteJob = null
        if (!draftDirty || ownerPersonId != sessionManager.personId) return
        val json = buildJsonObject {
            draft.forEach { (taskId, answer) -> put(taskId.toString(), answer) }
        }
        sessionManager.putCdzRaw(draftKey(), meshJson.encodeToString(json))
        sessionManager.putCdzRaw("${draftKey()}_saved", saved.joinToString(","))
        draftDirty = false
    }

    companion object {
        private const val KEY_AUTO_SOLVE_DURATION_MIN = "cdz_auto_solve_duration_min"
    }
}

data class CdzAiBatchSaveReport(
    val savedCount: Int,
    val totalAttempted: Int,
    val warnings: List<String>,
    val fatalError: String? = null,
)
