package ru.mesh.expressive.feature.cdz

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.*
import kotlin.test.*

class CdzReviewTest {
    @Test fun reminderCrossesYearAndNeverTriggersEarly() {
        val start = Instant.parse("2026-12-31T23:58:00Z")
        val target = Instant.parse("2027-01-01T00:03:00Z")
        assertEquals(target, cdzReminderTarget(start, TimeZone.UTC, true, 0, 3, 0))
        assertEquals(target, cdzReminderTarget(start, TimeZone.UTC, false, 0, 5, 0))
        assertEquals(1L, cdzSecondsRemaining(target, Instant.parse("2027-01-01T00:02:59.999Z")))
        assertEquals(0L, cdzSecondsRemaining(target, target))
        assertNull(cdzReminderTarget(start, TimeZone.UTC, true, 24, 0, 0))
    }

    @Test fun manualFinishDoesNotRetryFailureOrReportItAsSuccess() = runBlocking {
        var calls = 0
        assertNotNull(cdzFinishBlock(busy = true, active = true, attemptId = 10, connected = true))
        val failed = cdzConfirmedFinish<Unit> { calls++; error("offline") }
        assertNull(failed)
        assertEquals(1, calls)
        assertFailsWith<CancellationException> { cdzConfirmedFinish<Unit> { throw CancellationException() } }
        Unit
    }

    @Test fun previewIncludesVisibleQuestionOnly() {
        val blocks = buildJsonArray {
            add(buildJsonObject { put("type", "content/text"); put("text", "Вопрос"); put("answer", "скрыто") })
            add(buildJsonObject { put("type", "content/atomic"); put("text", "не включать") })
        }
        assertEquals("Вопрос", cdzQuestionPreview(blocks))
        val recipient = cdzRecipient("https://ai.school.ux/v1")
        assertEquals("ai.school.ux", recipient)
        assertNull(cdzReviewedQuestion("Вопрос", recipient, "https://different.school.ux/v1", true))
        assertNull(cdzReviewedQuestion("Вопрос", recipient, "https://ai.school.ux/v1", false))
        assertEquals("Отредактировано", cdzReviewedQuestion("Отредактировано", recipient, "https://ai.school.ux/v1", true))
    }

    @Test fun providerFailureDoesNotEchoRawMessages() = runBlocking {
        assertNull(cdzRequestHint { Result.failure(IllegalStateException("not for display")) })
        assertEquals("Подсказка", cdzRequestHint { Result.success("Подсказка") })
    }
}
