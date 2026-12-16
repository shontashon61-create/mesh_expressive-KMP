package ru.mesh.expressive.feature.cdz

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CdzScriptValidationTest {
    private val choices = """{"options":[{"id":"b","text":"b"},{"id":"a","text":"a"}]}"""
    private val matching = """{"options":[
        {"id":"src1","text":"b","type":"option_type/match/source"},
        {"id":"src2","text":"a","type":"option_type/match/source"},
        {"id":"trg1","text":"2"},{"id":"trg2","text":"1"}
    ]}"""
    private val chains = """{"group_options":[
        {"order_group_id":"one","options":[{"id":"first"},{"id":"last"}]},
        {"order_group_id":"two","options":[{"id":"x"},{"id":"y"}]}
    ]}"""

    private fun task(type: String, definition: String = choices, id: Long = 9L) =
        CdzTask(id, 1, 0, "answer/$type", emptyJsonArray(), Json.parseToJsonElement(definition).jsonObject, null)

    private fun parse(task: CdzTask, answer: String) =
        parseAiScriptResponse("""[{"task":1,"answer":$answer}]""", listOf(task))

    private fun accept(task: CdzTask, answer: String): JsonObject {
        val parsed = parse(task, answer)
        assertTrue(parsed.warnings.isEmpty(), "$answer: ${parsed.warnings}")
        return parsed.answersByTaskId.getValue(task.id)
    }

    private fun reject(task: CdzTask, vararg answers: String) {
        for (answer in answers) {
            val parsed = parse(task, answer)
            assertTrue(parsed.answersByTaskId.isEmpty(), answer)
            assertEquals(1, parsed.warnings.size, answer)
        }
    }

    @Test
    fun numbersMustDescribeOneFiniteValue() {
        val number = task("number", "{}")
        reject(number, """"2+3=5"""", """"1/0"""", """"3/0,0"""", """"1 2"""",
            """"5 или 6"""", """"1e999"""", """"1e-999"""", """"NaN"""", """"Infinity"""", """[2,3]""")
        assertEquals("[-1.5]", accept(number, """"x = −1,5"""")["number"].toString())
        assertEquals("[0.25]", accept(number, """"1 / 4"""")["number"].toString())
        assertEquals("[1000]", accept(number, """"1 000"""")["number"].toString())
        assertEquals("[200]", accept(number, "2e2")["number"].toString())
        assertEquals("[9007199254740993]", accept(number, "9007199254740993")["number"].toString())
    }

    @Test
    fun letterMeansDisplayedPositionEvenWhenIdsAndLabelsAreReversed() {
        val single = task("single")
        assertEquals("a", accept(single, """"b"""").optString("id"))
        assertEquals("b", accept(single, """"A)"""").optString("id"))
        assertEquals("a", accept(single, """["b"]""").optString("id"))
        reject(single, """["a","b"]""", """"a) a"""")
    }

    @Test
    fun multipleChoiceNeverDropsUnknownOrRepeatedValues() {
        val multiple = task("multiple")
        reject(multiple, """["a","z"]""", """["a",null]""", """["a","A"]""", """{"a":true,"b":"?"}""",
            """{"a":true,"A":false}""", """"a,,b"""")
        assertEquals(setOf("a"), selectedOptionIds(accept(multiple, """["b"]""")))
        assertEquals(setOf("b"), selectedOptionIds(accept(multiple, """{"a":true,"b":false}""")))
    }

    @Test
    fun orderingRequiresExactPermutationAndAllChains() {
        val order = task("order")
        reject(order, """["a"]""", """["a","a"]""", """["a","b","z"]""", """{"a":true,"b":true}""")
        assertEquals("""["a","b"]""", accept(order, """["b","a"]""")["ids_order"].toString())
        val grouped = task("order/multiple", chains)
        reject(grouped, """{"G1":["a","b"]}""", """{"G1":["a","b"],"G2":["a"]}""",
            """{"G1":["a","b"],"G2":["a","b"],"G3":["a"]}""")
        val saved = accept(grouped, """{"G1":["b","a"],"G2":["a","b"]}""")
        val selected = orderMultipleSelections(saved, parseOrderMultiple(grouped.answer))
        assertEquals(listOf("last", "first"), selected["one"])
        assertEquals(listOf("x", "y"), selected["two"])
    }

    @Test
    fun matchesUsePositionsAndRequireEveryEndpointOnce() {
        val match = task("match", matching)
        reject(match, """{"a":"1"}""", """{"a":"1","b":"z"}""", """{"a":"1","b":"1"}""",
            """{"a":"1","A":"2"}""", """[["a",1],["b",2],["a",2]]""",
            """[["a",1],["b",2,3]]""", """"a:1,wrong,b:2"""")
        val expected = mapOf("src1" to "trg2", "src2" to "trg1")
        for (answer in listOf("""{"a":"2","b":1}""", """[2,1]""", """{"a":[2],"b":[1]}""", """[["a",2],["b",1]]""", """"a:2,b:1"""")) {
            assertEquals(expected, parseMatch(accept(match, answer)), answer)
        }
    }

    @Test
    fun oneInvalidTaskDoesNotAffectOtherValidAnswers() {
        val script = """[{"task":1,"answer":"1/0"},{"task":2,"answer":5}]"""
        val parsed = parseAiScriptResponse(script, listOf(task("number"), task("number", id = 30L)))
        assertEquals(setOf(30L), parsed.answersByTaskId.keys)
        assertEquals(1, parsed.warnings.size)
    }
}
