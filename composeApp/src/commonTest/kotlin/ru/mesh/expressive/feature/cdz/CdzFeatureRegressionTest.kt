package ru.mesh.expressive.feature.cdz

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CdzFeatureRegressionTest {
    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun atomicFormulaIsNotAnEmptyMediaBlock() {
        val atomic = obj("""{"type":"content/atomic","atomic_type":"math","content":"H_2O"}""")
        assertEquals("H₂O", cdzQuestionMath(atomic))
        assertEquals("x²", cdzQuestionMath(obj("""{"type":"content/math","text":"x^2"}""")))
        assertNull(cdzQuestionMath(obj("""{"type":"content/text","text":"H_2O"}""")))
    }

    @Test
    fun mathCommandsDoNotConsumeLongerNames() {
        assertEquals("← ≤ ≥ ≠", parseMathContent("""\leftarrow \leq \geq \neq"""))
        assertEquals("→ ≤ ≥ ≠", parseMathContent("""\rightarrow \le \ge \ne"""))
        assertEquals("π × 2", parseMathContent("""\pi \times 2"""))
    }

    @Test
    fun imageFileAndUrlFallbacksWorkForQuestionsOptionsAndGrid() {
        val file = """{"type":"content/image","file_url":"/assets/q.png"}"""
        val url = "https://uchebnik.mos.ru/assets/q.png"
        assertEquals(url, cdzImageUrl(obj(file)))
        assertEquals(url, cdzImageUrl(obj("""{"url":"/assets/q.png"}""")))
        val option = obj("""{"options":[{"id":"a","content":[$file]}]}""")
        assertEquals(url, parseOptions(option).single().imageUrl)
        val grid = obj("""{"cells":[{"row":0,"column":3,"content":[$file]}]}""")
        assertEquals(url, parseGrid(grid)?.cell(0, 3)?.imageUrl)
    }

    @Test
    fun videoThumbnailIsNotTheVideo() {
        val video = obj("""{"type":"content/atomic","atomic_type":"video","preview_url":"still.jpg","video_url":"/clip.m4v"}""")
        assertEquals("video", cdzAtomicMediaType(video))
        assertEquals("https://uchebnik.mos.ru/clip.m4v", cdzDirectVideoUrl(video))
        assertEquals("video", cdzAtomicMediaType(obj("""{"file_url":"/clip.m4v"}""")))
    }

    @Test
    fun lateSaveDoesNotMarkNewDraftAsSubmitted() {
        val sent = obj("""{"@answer_type":"answer/free","string":"draft"}""")
        val edited = obj("""{"@answer_type":"answer/free","string":"changed"}""")
        assertTrue(isCdzSaveCurrent(1L, 1L, sent, sent))
        assertFalse(isCdzSaveCurrent(1L, 1L, sent, edited))
        assertFalse(isCdzSaveCurrent(1L, 1L, sent, null))
        assertFalse(isCdzSaveCurrent(1L, 2L, sent, sent))
    }

    @Test
    fun newerServerCopyWinsOnlyOverPreviouslySyncedDraft() {
        val remote = obj("""{"@answer_type":"answer/free","string":"server"}""")
        val local = obj("""{"7":{"@answer_type":"answer/free","string":"local"}}""")
        val task = CdzTask(7L, 1, 0, "answer/free", emptyJsonArray(), emptyJsonObject(), remote)
        val synced = restoreCdzDraft(listOf(task), local, setOf(7L))
        assertEquals(remote, synced.answers[7L])
        assertEquals(setOf(7L), synced.saved)
        val edited = restoreCdzDraft(listOf(task), local, emptySet())
        assertEquals(local["7"], edited.answers[7L])
        assertTrue(edited.saved.isEmpty())
        val offline = restoreCdzDraft(listOf(task.copy(serverAnswer = null)), local, setOf(7L))
        assertEquals(local["7"], offline.answers[7L])
        assertEquals(setOf(7L), offline.saved)
    }

    @Test
    fun finalPanelKeepsFractionalAndMissingScoresDistinct() {
        assertEquals(CdzSolveResult(2.5, 3.0), cdzAttemptScore(obj("""{"got_score":"2.5","max_score":3.0}""")))
        assertEquals(CdzSolveResult(0.0, 3.0), cdzAttemptScore(obj("""{"got_score":0,"max_score":3}""")))
        assertEquals(CdzSolveResult(-1.0, -1.0), cdzAttemptScore(null))
    }

    @Test
    fun timePickerSuggestionCrossesHourAndMidnight() {
        val value = suggestedCdzTime(Instant.parse("2026-03-01T23:58:00Z"), TimeZone.UTC)
        assertEquals(2, value.dayOfMonth)
        assertEquals(0, value.hour)
        assertEquals(3, value.minute)
    }

    @Test
    fun filteredAiPromptAndReapplyUseOriginalTaskNumbers() {
        val tasks = listOf(10L, 20L, 30L).map { id ->
            val withImage = obj("""{"question":[{"type":"content/image","file_url":"/assets/q$id.png"}]}""")
            CdzTask(id, 1, 0, "answer/free", withImage.optJSONArray("question")!!, emptyJsonObject(), null)
        }
        val filtered = listOf(tasks[1], tasks[2])
        val numbers = tasks.cdzAiTaskNumbers()
        val imageData = collectCdzImages(filtered, numbers)
        assertEquals(setOf(2, 3), imageData.imageTagsByTask.keys)
        assertTrue(imageData.imageTagsByTask.getValue(2).single().contains("/assets/q20.png"))
        val prompt = buildCdzPromptText(
            "ЦДЗ", filtered, CdzPromptMode.SCRIPT, 0, emptyList(), imageData.imageTagsByTask, numbers,
        )
        assertFalse(prompt.contains("Задание 1 ["))
        assertTrue(prompt.contains("Задание 2 ["))
        assertTrue(prompt.contains("Задание 3 ["))
        val script = """{"answers":[{"task":2,"answer":"первый"},{"task":3,"answer":"второй"}]}"""
        val original = parseAiScriptResponse(script, filtered, numbers)
        val reapplied = parseAiScriptResponse(script, tasks, numbers)
        assertEquals(setOf(20L, 30L), original.answersByTaskId.keys)
        assertEquals(original.answersByTaskId, reapplied.answersByTaskId)
        val guessed = parseAiScriptResponse("""[{"answer":"мимо"},{"task":1,"answer":"мимо"}]""", filtered, numbers)
        assertTrue(guessed.answersByTaskId.isEmpty())
        assertEquals(2, guessed.warnings.size)
    }

    @Test
    fun clearedLocalAnswerSurvivesRestoreWithoutResurrectingServerText() {
        val remote = obj("""{"@answer_type":"answer/free","string":"server"}""")
        val task = CdzTask(7L, 1, 0, "answer/free", emptyJsonArray(), emptyJsonObject(), remote)
        val clear = updateCdzDraft(CdzDraftState(mapOf(7L to remote), setOf(7L)), 7L, emptyJsonObject())
        assertEquals(emptyJsonObject(), clear.answers[7L])
        assertTrue(clear.saved.isEmpty())
        val restored = restoreCdzDraft(listOf(task), JsonObject(clear.answers.mapKeys { it.key.toString() }), clear.saved)
        assertEquals(clear, restored)
    }

    @Test
    fun autoFinishWaitsBeforeDecidingAndDoesNotDiscardLocalEdits() {
        assertEquals(CdzAutoFinishDecision.Wait, cdzAutoFinishDecision(true, true, true))
        assertEquals(CdzAutoFinishDecision.Wait, cdzAutoFinishDecision(true, true, false))
        assertEquals(CdzAutoFinishDecision.Confirm, cdzAutoFinishDecision(true, false, true))
        assertEquals(CdzAutoFinishDecision.Complete, cdzAutoFinishDecision(true, false, false))
        assertEquals(CdzAutoFinishDecision.Stop, cdzAutoFinishDecision(false, true, false))
    }

    @Test
    fun olderGapInputFormatIsVisibleInResults() {
        val answer = obj("""{"text_input_answer":[{"position_id":"a","string":"one"},{"position_id":"b","input_strings":["two","two","second"]}]}""")
        val result = gapAnswers(answer, null)
        assertEquals(listOf("one"), result[0].values)
        assertEquals(listOf("two", "second"), result[1].values)
    }
}
