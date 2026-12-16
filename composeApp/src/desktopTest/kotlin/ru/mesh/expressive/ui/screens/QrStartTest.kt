package ru.mesh.expressive.ui.screens

import io.ktor.http.HttpMessage
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject

class QrStartTest {
    private class Attempt {
        var clock = 0L
        val links = mutableListOf<String?>()
        val statuses = mutableListOf<String>()
        suspend fun start(
            refresh: suspend () -> JsonObject? = { null },
            pull: suspend () -> JsonObject?
        ) = awaitQrConfirmation(300_000, pull, refresh, links::add, statuses::add, { clock += it }, { clock })
    }

    @Test fun repeatedFieldsAlsoWorkWhenCombinedWithAnExpiresDate() {
        val entries = listOf("language=ru; Expires=Wed, 21 Oct 2037 07:28:00 GMT; Path=/", "theme=dark; Path=/")
        fun fields(values: List<String>) = qrCookieFields(object : HttpMessage {
            override val headers = headersOf("Set-Cookie", values)
        }).map { it.substringBefore(';').trim() }
        assertEquals(listOf("language=ru", "theme=dark"), fields(entries))
        assertEquals(fields(entries), fields(listOf(entries.joinToString(", "))))
    }

    @Test fun malformedOptionalDateDoesNotDropAnOtherwiseReadableField() {
        val fields = listOf("theme=dark; Expires=Wed, not-a-date; Path=/")
        assertEquals(fields, qrCookieFields(object : HttpMessage {
            override val headers = headersOf("Set-Cookie", fields)
        }))
    }

    @Test fun failedLandingPageDoesNotReachThePoller() {
        checkQrStartPage(200)
        for (status in listOf(302, 403, 503)) {
            val failure = assertFailsWith<QrLoginException> { checkQrStartPage(status) }
            assertTrue("HTTP $status" in failure.message.orEmpty())
        }
    }

    @Test fun successfulResponseWithUtf8BomPublishesOnlyTheExpectedField() = runBlocking {
        val ui = Attempt()
        val show = """{"command":"showQRCode","link":"fixture","extra":"ignored"}"""
        val replies = listOf("\uFEFF$show", """{"command":"needComplete"}""").iterator()
        assertTrue(ui.start { parseQrEvent(200, replies.next()) })
        assertEquals(listOf("fixture", null), ui.links)
    }

    @Test fun terminalStatusIsNotRetriedOrReadAsConfirmation() = runBlocking {
        for (status in listOf(302, 401, 403, 429)) {
            val ui = Attempt()
            var calls = 0
            val failure = assertFailsWith<QrLoginException> {
                ui.start {
                    calls++
                    parseQrEvent(status, """{"command":"needComplete","detail":"untrusted"}""")
                }
            }
            assertEquals(1, calls)
            assertTrue("HTTP $status" in failure.message.orEmpty())
            assertFalse("untrusted" in failure.message.orEmpty())
            assertTrue(ui.links.isEmpty() && ui.statuses.isEmpty())
        }
    }

    @Test fun failuresBeforeFirstCodeRemainDistinctWithoutServerText() = runBlocking {
        val cases = listOf(
            204 to "" to "пустой ответ",
            200 to "<html>untrusted</html>" to "прочитать",
            200 to """{"command":"untrusted"}""" to "формат",
            200 to """{"command":"showQRCode","link":true}""" to "нет новой QR-ссылки",
            503 to "untrusted" to "HTTP 503"
        )
        for ((input, expected) in cases) {
            val ui = Attempt()
            val failure = assertFailsWith<QrLoginException> { ui.start { parseQrEvent(input.first, input.second) } }
            assertTrue(expected in failure.message.orEmpty(), failure.message)
            assertFalse("untrusted" in failure.message.orEmpty())
            assertTrue(ui.links.isEmpty() && ui.statuses.isEmpty())
            assertTrue(ui.clock in 1_000L..15_000L)
        }
    }

    @Test fun networkFailureIsNotAnEmptyResponseAndDoesNotEchoItsMessage() = runBlocking {
        val ui = Attempt()
        val failure = assertFailsWith<QrLoginException> { ui.start { error("untrusted") } }
        assertTrue("соединение" in failure.message.orEmpty())
        assertFalse("untrusted" in failure.message.orEmpty())
        assertTrue(ui.links.isEmpty())
    }

    @Test fun initialBlankOrTransientResponseCanRecover() = runBlocking {
        val ui = Attempt()
        val replies = listOf(
            204 to "", 503 to "", 200 to """{"command":"showQRCode","link":"fixture"}""",
            200 to """{"command":"needComplete"}"""
        ).iterator()
        assertTrue(ui.start { replies.next().let { parseQrEvent(it.first, it.second) } })
        assertEquals(listOf("fixture", null), ui.links)
    }

    @Test fun preservesToleranceForSlowButValidFirstReply() = runBlocking {
        val ui = Attempt()
        assertTrue(ui.start {
            when (ui.clock) {
                14_000L -> parseQrEvent(200, """{"command":"showQRCode","link":"late"}""")
                15_000L -> parseQrEvent(200, """{"command":"needComplete"}""")
                else -> parseQrEvent(204, "")
            }
        })
        assertEquals(listOf("late", null), ui.links)
    }

    @Test fun initialRefreshDoesNotClaimThatANonexistentCodeHasExpired() = runBlocking {
        val ui = Attempt()
        val replies = listOf("""{"command":"needRefresh"}""", """{"command":"needComplete"}""").iterator()
        assertTrue(ui.start(refresh = { parseQrEvent(200, """{"command":"showQRCode","link":"fixture"}""") }) {
            parseQrEvent(200, replies.next())
        })
        assertFalse(ui.statuses.first().contains("устарела"))
        assertEquals(listOf("fixture", null), ui.links)
    }

    @Test fun aStalledStartUsesTheShorterDeadline() = runBlocking {
        val ui = Attempt()
        val failure = assertFailsWith<QrLoginException> {
            ui.start {
                ui.clock = 46_000L
                parseQrEvent(200, """{"command":"showQRCode","link":"too-late"}""")
            }
        }
        assertTrue("время ожидания QR-ссылки" in failure.message.orEmpty())
        assertTrue(ui.links.isEmpty())
    }

    @Test fun cancellationBeforeAnyReplyAllowsAFreshAttempt() = runBlocking {
        val ui = Attempt()
        val started = CompletableDeferred<Unit>()
        val job = launch {
            ui.start { started.complete(Unit); awaitCancellation() }
        }
        withTimeout(3_000) { started.await() }
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertTrue(ui.links.isEmpty() && ui.statuses.isEmpty())
        val replies = listOf("""{"command":"showQRCode","link":"new"}""", """{"command":"needComplete"}""").iterator()
        assertTrue(ui.start { parseQrEvent(200, replies.next()) })
        assertEquals(listOf("new", null), ui.links)
    }
}
