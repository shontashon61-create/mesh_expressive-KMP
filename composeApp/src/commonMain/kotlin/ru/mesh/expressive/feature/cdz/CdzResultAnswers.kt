package ru.mesh.expressive.feature.cdz

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Чистый разбор ответов для экрана результата ЦДЗ.
 */

/** Все значения `answer/number`, `answer/string` и `answer/free`. */
fun textAnswers(answer: JsonObject?): List<String> {
    val result = linkedSetOf<String>()
    answer?.optJSONArray("string")?.let { array ->
        for (index in 0 until array.size) {
            array.optString(index).trim().takeIf { it.isNotBlank() }?.let(result::add)
        }
    }
    answer?.optJSONArray("number")?.let { array ->
        for (index in 0 until array.size) {
            array.optString(index).trim().takeIf { it.isNotBlank() }?.let(result::add)
        }
    }
    if (result.isEmpty()) {
        answer?.optString("number").orEmpty().trim()
            .takeIf { it.isNotBlank() }?.let(result::add)
        answer?.optString("string").orEmpty().trim()
            .takeIf { it.isNotBlank() }?.let(result::add)
    }
    return result.toList()
}

data class CdzGapPosition(
    val id: String,
    val textId: String,
    val position: Int,
)

data class CdzGapAnswer(
    val index: Int,
    val values: List<String>,
    val positionId: String = "",
    val textId: String = "",
    val position: Int = -1,
)

fun gapPositions(positions: JsonArray?): List<CdzGapPosition> {
    if (positions == null) return emptyList()
    return (0 until positions.size).mapNotNull { index ->
        val position = positions.optJSONObject(index) ?: return@mapNotNull null
        val id = position.optString("position_id").trim()
        if (id.isBlank()) {
            null
        } else {
            CdzGapPosition(
                id = id,
                textId = position.optString("text_id").trim(),
                position = position.optInt("position", -1),
            )
        }
    }
}

fun gapPositions(answer: JsonObject?): List<CdzGapPosition> =
    gapPositions(answer?.optJSONArray("text_position"))

/** Ответы `answer/gap/text/input` в порядке пропусков из `answer.text_position`. */
fun gapAnswers(answer: JsonObject?, positions: JsonArray?): List<CdzGapAnswer> {
    val items = answer?.optJSONArray("text_input_answer") ?: return emptyList()
    val ordered = gapPositions(positions)
    val order = ordered.withIndex().associate { (index, position) -> position.id to index }

    val grouped = linkedMapOf<String, LinkedHashSet<String>>()
    val extra = linkedMapOf<String, LinkedHashSet<String>>()
    for (index in 0 until items.size) {
        val item = items.optJSONObject(index) ?: continue
        val positionId = item.optString("position_id").trim()
        val strings = item.optJSONArray("input_strings")
        val key = positionId.ifBlank { "item-$index" }
        val target = if (order.isEmpty() || order.containsKey(positionId)) grouped else extra
        val values = strings?.mapNotNull { it.asCdzString().trim().takeIf(String::isNotBlank) }.orEmpty()
        if (values.isNotEmpty()) {
            target.getOrPut(key) { linkedSetOf() }.addAll(values)
        } else {
            // Older payloads use a scalar string, as in gapTextInputSelections.
            val scalar = item.optString("string").trim()
            if (scalar.isNotEmpty()) target.getOrPut(key) { linkedSetOf() }.add(scalar)
        }
    }

    if (order.isEmpty()) {
        return grouped.values.mapIndexed { index, values ->
            CdzGapAnswer(index = index, values = values.toList())
        }
    }

    val result = mutableListOf<CdzGapAnswer>()
    order.forEach { (positionId, index) ->
        val position = ordered[index]
        result += CdzGapAnswer(
            index = index,
            values = grouped[positionId]?.toList().orEmpty(),
            positionId = positionId,
            textId = position.textId,
            position = position.position,
        )
    }
    var nextIndex = order.size
    extra.values.forEach { values ->
        result += CdzGapAnswer(index = nextIndex++, values = values.toList())
    }
    return result
}

data class CdzImagePosition(
    val id: String,
    val number: Int,
)

fun imageGapPositions(answer: JsonObject): List<CdzImagePosition> {
    val positions = answer.optJSONArray("image_gaps_positions") ?: return emptyList()
    return (0 until positions.size).mapNotNull { index ->
        val position = positions.optJSONObject(index) ?: return@mapNotNull null
        val id = position.optString("position_id").trim()
        if (id.isBlank()) null else CdzImagePosition(id = id, number = index + 1)
    }
}

fun imageGapSelection(
    answer: JsonObject?,
    positions: List<CdzImagePosition>,
): List<Int> {
    val ids = answer?.optJSONArray("position_ids") ?: return emptyList()
    val byId = positions.associate { it.id to it.number }
    return (0 until ids.size)
        .mapNotNull { index -> byId[ids.optString(index).trim()] }
        .distinct()
        .sorted()
}

/** Правильный ответ из фидбека или из `answer`. */
fun visibleCorrectAnswer(answer: JsonObject, feedback: JsonObject?): JsonObject? {
    if (feedback?.optBoolean("hideCorrectAnswer", false) == true ||
        feedback?.optBoolean("hide_correct_answer", false) == true
    ) {
        return null
    }
    val candidates = listOf(
        feedback?.optJSONObject("correct_answer"),
        feedback?.optJSONObject("correctAnswer"),
        feedback?.optJSONObject("right_answer"),
        feedback?.optJSONObject("answer"),
        answer.optJSONObject("reference_right_answer"),
        answer.optJSONObject("right_answer"),
        answer.optJSONObject("correct_answer"),
        answer.optJSONObject("correctAnswer"),
    )
    return candidates.firstOrNull { hasVisibleAnswer(it) }
}

/** Строковые значения для неизвестного типа ответа. */
fun resultTextValues(answer: JsonObject?): List<String> {
    if (answer == null) return emptyList()
    val result = linkedSetOf<String>()

    fun walk(value: JsonElement?, emit: Boolean) {
        when (value) {
            null, is JsonNull -> Unit
            is JsonPrimitive -> if (emit) {
                value.contentOrNull?.trim()?.takeIf { it.isNotBlank() }?.let(result::add)
            }
            is JsonArray -> value.forEach { walk(it, emit) }
            is JsonObject -> value.forEach { (key, element) ->
                if (key == "id" || key.endsWith("_id") || key.endsWith("_ids") ||
                    key == "ids" || key == "ids_order" || key == "@answer_type"
                ) {
                    return@forEach
                }
                walk(element, emit || key in resultTextKeys)
            }
        }
    }

    walk(answer, emit = false)
    return result.sorted()
}

private val resultTextKeys = setOf("text", "string", "number", "value", "answer", "description", "caption")
