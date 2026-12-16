package ru.mesh.expressive.feature.cdz

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonObject
import kotlin.time.Duration.Companion.minutes

/** Keep an unsubmitted local edit. A previously synced copy is only a fallback
 * if this provider did not return a newer server snapshot. */
internal data class CdzDraftState(
    val answers: Map<Long, JsonObject>,
    val saved: Set<Long>,
)

internal fun restoreCdzDraft(
    tasks: List<CdzTask>,
    local: JsonObject,
    localSaved: Set<Long>,
): CdzDraftState {
    val answers = linkedMapOf<Long, JsonObject>()
    val saved = linkedSetOf<Long>()
    for (task in tasks) {
        val cached = local.optJSONObject(task.id.toString())
        val edited = cached != null && (cached.isEmpty() || task.id !in localSaved)
        val answer = if (edited) cached else task.serverAnswer?.takeIf { it.isNotEmpty() } ?: cached
        if (answer != null) {
            answers[task.id] = answer
            if (!edited) saved += task.id
        }
    }
    return CdzDraftState(answers, saved)
}

/** A response only acknowledges the exact draft that the user sent. */
internal fun isCdzSaveCurrent(
    requestedAttempt: Long,
    currentAttempt: Long,
    submitted: JsonObject,
    currentDraft: JsonObject?,
): Boolean = requestedAttempt == currentAttempt && submitted == currentDraft

internal fun updateCdzDraft(
    state: CdzDraftState,
    taskId: Long,
    answer: JsonObject,
): CdzDraftState {
    // An empty entry represents an explicit clear, not a missing local answer.
    val next = if (hasAnswer(answer)) answer else emptyJsonObject()
    if (state.answers[taskId] == next) return state
    return CdzDraftState(state.answers + (taskId to next), state.saved - taskId)
}

internal enum class CdzAutoFinishDecision { Stop, Wait, Confirm, Complete }

internal fun cdzAutoFinishDecision(
    sameActiveAttempt: Boolean,
    busy: Boolean,
    hasUnsaved: Boolean,
): CdzAutoFinishDecision = when {
    !sameActiveAttempt -> CdzAutoFinishDecision.Stop
    busy -> CdzAutoFinishDecision.Wait
    hasUnsaved -> CdzAutoFinishDecision.Confirm
    else -> CdzAutoFinishDecision.Complete
}

data class CdzSolveResult(val score: Double, val max: Double)

internal fun cdzAttemptScore(info: JsonObject?): CdzSolveResult = CdzSolveResult(
    score = info?.optDouble("got_score", -1.0)?.takeIf { it.isFinite() } ?: -1.0,
    max = info?.optDouble("max_score", -1.0)?.takeIf { it.isFinite() } ?: -1.0,
)

internal fun suggestedCdzTime(now: Instant, zone: TimeZone): LocalDateTime =
    (now + 5.minutes).toLocalDateTime(zone)
