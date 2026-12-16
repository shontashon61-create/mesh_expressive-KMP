package ru.mesh.expressive.ui.screens

import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ru.mesh.expressive.ui.platform.QrCodeEncoder

class QrLinkPollTest {
    private fun event(command: String, link: String? = null) = buildJsonObject {
        put("command", command)
        if (link != null) put("link", link)
    }

    private class Panel {
        var clock = 0L
        val links = mutableListOf<String?>()
        val statuses = mutableListOf<String>()
        suspend fun run(
            timeout: Long = 60_000L,
            refresh: suspend () -> JsonObject? = { null },
            pull: suspend () -> JsonObject?
        ) = awaitQrConfirmation(timeout, pull, refresh, links::add, statuses::add, { clock += it }, { clock })
    }

    @Test fun expiredCodeDisappearsBeforeRefreshAndNewCodeIsDisplayed() = runBlocking {
        val ui = Panel()
        val events = listOf(
            event("showQRCode", "first"), event("needRefresh"),
            event("showQRCode", "first"), event("askForConfirm"),
            event("showQRCode", "second"), event("needComplete")
        ).iterator()
        val ok = ui.run(refresh = {
            assertEquals(listOf("first", null), ui.links)
            event("showQRCode", "second")
        }) { events.next() }
        assertTrue(ok)
        assertEquals(listOf("first", null, "second", null), ui.links)
        assertTrue(ui.statuses.last().contains("подтверждён"))
    }

    @Test fun refreshAloneDoesNotCompleteAndFrequencyIsBounded() = runBlocking {
        val ui = Panel()
        val refreshAt = mutableListOf<Long>()
        val ok = ui.run(timeout = 8_000, refresh = {
            refreshAt.add(ui.clock)
            event("needComplete")
        }) { event("needRefresh") }
        assertFalse(ok)
        assertEquals(listOf(0L, 3_000L, 6_000L), refreshAt)
        assertTrue(ui.links.isEmpty())
    }

    @Test fun latePollCannotFinishOrDisplayExpiredCode() = runBlocking {
        val ui = Panel()
        val ok = ui.run(timeout = 5_000) {
            if (ui.clock == 0L) event("showQRCode", "first")
            else {
                ui.clock = 5_001L
                event("needComplete")
            }
        }
        assertFalse(ok)
        assertEquals(listOf("first", null), ui.links)
    }

    @Test fun failedRefreshCanRecoverOnNextNormalPoll() = runBlocking {
        val ui = Panel()
        val events = listOf(
            event("showQRCode", "first"), event("askForConfirm"), event("needRefresh"),
            event("showQRCode", "first"), event("showQRCode", "new"), event("needComplete")
        ).iterator()
        val ok = ui.run(refresh = { error("Offline") }) { events.next() }
        assertTrue(ok)
        assertEquals(listOf("first", null, "new", null), ui.links)
    }

    @Test fun pollingFailureCannotLeaveAnOldCodeUpForever() = runBlocking {
        for (invalidResponse in listOf(null, event("showQRCode", ""), event("unavailable"))) {
            val ui = Panel()
            val error = assertFailsWith<QrLoginException> {
                ui.run { if (ui.clock == 0L) event("showQRCode", "first") else invalidResponse }
            }
            assertTrue(ui.clock in 5_000L..15_000L)
            assertFalse(error.message.orEmpty().contains("unavailable"))
            assertEquals(listOf("first", null), ui.links)
        }
    }

    @Test fun leavingWhileRefreshIsRunningCancelsWork() = runBlocking {
        val ui = Panel()
        val refreshing = CompletableDeferred<Unit>()
        val job = launch {
            ui.run(refresh = {
                refreshing.complete(Unit)
                awaitCancellation()
            }) {
                if (ui.clock == 0L) event("showQRCode", "first") else event("needRefresh")
            }
        }
        withTimeout(3_000) { refreshing.await() }
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(listOf("first", null), ui.links)
    }

    @Test fun onlyNewLinksArePublishedAndTimeoutClearsTheDisplay() = runBlocking {
        val ui = Panel()
        assertFalse(ui.run(timeout = 12_000) { event("showQRCode", "same") })
        assertEquals(listOf("same", null), ui.links)
    }

    @Test fun longCodeMatchesByteModeReferenceMatrices() {
        // SHA-256 of row-major matrix digits from an independent byte-mode encoder, ECC-L mask 0.
        val expected = mapOf(
            367 to "468b282a49bc82a60712b6131480a2a931f446eaa9d434b596fadbe4218f4ea5",
            368 to "e36aa17c5e5a08472bb61c83e7185a5c6ae24fdeb3dfacdf14d00b28d917c451",
            512 to "295a7813b7ab01cb065e05f87c62a16ef574b67975d96e40dc76608236bdab19",
            1841 to "762400cd2f936f3a77919d782a53c93dfbb9df35dd5a16c470a48d6c45426e7d",
            2953 to "26ab6b9a9dce6209c2e2f30e158bc9907bd2131177155e29fad20ec492012f79"
        )
        for ((bytes, hash) in expected) {
            val matrix = checkNotNull(QrCodeEncoder.encode("x".repeat(bytes)))
            val digest = MessageDigest.getInstance("SHA-256")
            matrix.forEach { row -> row.forEach { digest.update((if (it) 49 else 48).toByte()) } }
            assertEquals(hash, digest.digest().joinToString("") { "%02x".format(it) })
        }
        assertTrue(QrCodeEncoder.fits("я".repeat(1476) + "a"))
        assertFalse(QrCodeEncoder.fits("я".repeat(1477)))
        assertNull(QrCodeEncoder.encode("я".repeat(1477)))
    }
}
