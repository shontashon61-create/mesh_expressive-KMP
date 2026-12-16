package ru.mesh.expressive.ui.platform

import java.io.ByteArrayInputStream
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import ru.mesh.expressive.data.model.WorkbookTimeUtils
import kotlin.test.*

class SelectedFileReaderTest {
    private val workbookLimit = WorkbookTimeUtils.MAX_FILE_SIZE_BYTES

    @Test
    fun knownOversizeFailsBeforeReadingAnything() {
        val error = assertFailsWith<FileSelectionError> {
            runBlocking { readSelectedBytes(Long.MAX_VALUE, workbookLimit) { _, _, _ -> error("unexpected read") } }
        }
        assertContains(error.message.orEmpty(), "5 МБ")
    }

    @Test
    fun unknownOrInaccurateLengthNeverTruncatesOrReadsMoreThanOneExtraByte() {
        for (hint in listOf(null, 0L, -1L, 3L, workbookLimit)) {
            var requested = 0L
            assertFailsWith<FileSelectionError> {
                runBlocking {
                    readSelectedBytes(hint, workbookLimit) { _, _, n ->
                        requested += n
                        n
                    }
                }
            }
            assertEquals(workbookLimit + 1L, requested)
        }
    }

    @Test
    fun readInSmallChunksThroughTheExactBoundary() {
        val expected = ByteArray(150_003) { (it % 211).toByte() }
        for (hint in listOf(null, 3L, expected.size.toLong())) {
            val stream = ByteArrayInputStream(expected)
            val actual = runBlocking {
                readSelectedBytes(hint, expected.size.toLong()) { b, offset, n ->
                    stream.read(b, offset, minOf(n, 113))
                }
            }
            assertContentEquals(expected, actual)
        }
    }

    @Test
    fun allocationGuardIsSeparateFromUploadLimits() {
        assertTrue(DOCUMENT_READ_LIMIT > 64L * 1024 * 1024)
        val declared = assertFailsWith<FileSelectionError> {
            runBlocking { readSelectedBytes(11L, DOCUMENT_READ_LIMIT, 10L) { _, _, _ -> error("unexpected read") } }
        }
        assertContains(declared.message.orEmpty(), "памяти")
        var consumed = 0
        val streamed = assertFailsWith<FileSelectionError> {
            runBlocking {
                readSelectedBytes(null, DOCUMENT_READ_LIMIT, 10L) { _, _, n ->
                    consumed += n
                    n
                }
            }
        }
        assertContains(streamed.message.orEmpty(), "памяти")
        assertEquals(11, consumed)
    }

    @Test
    fun rejectsEmptyStalledAndPrematurelyEndedStreams() {
        assertFailsWith<FileSelectionError> { runBlocking { readSelectedBytes(null, workbookLimit) { _,_,_ -> -1 } } }
        assertFailsWith<FileSelectionError> { runBlocking { readSelectedBytes(null, workbookLimit) { _,_,_ -> 0 } } }
        val truncated = ByteArrayInputStream(byteArrayOf(1, 2))
        assertFailsWith<FileSelectionError> { runBlocking { readSelectedBytes(3L, workbookLimit, read = truncated::read) } }
    }

    @Test
    fun workbookAndGeneralPickerHaveDifferentLimitsOnTheActualReadPath() {
        val file = Files.createTempFile("mesh-workbook-test-", ".jpg").toFile()
        try {
            file.writeBytes(ByteArray(workbookLimit.toInt() + 1))
            val url = file.toURI().toString()
            val error = assertFailsWith<FileSelectionError> {
                runBlocking { platformReadBytesFromUriOrPath(url, workbookLimit) }
            }
            assertContains(error.message.orEmpty(), "5 МБ")
            val picked = assertNotNull(runBlocking { platformReadBytesFromUriOrPath(url) })
            assertEquals(file.length(), picked.second.second.size.toLong())
        } finally {
            file.delete()
        }
    }

    @Test
    fun readsOffCallerThreadAndCancelsStaleDelivery() = runBlocking {
        withTimeout(10_000) {
            val caller = Thread.currentThread()
            val reader = DocumentReader(this)
            val started = CompletableDeferred<Unit>()
            val delivered = CompletableDeferred<PickedFile?>()
            val file = PickedFile("doc.txt", byteArrayOf(1), "text/plain")
            reader.load({ fail("stale callback") }) {
                started.complete(Unit)
                awaitCancellation()
            }
            started.await()
            reader.load({
                assertSame(caller, Thread.currentThread())
                delivered.complete(it)
            }) {
                assertNotSame(caller, Thread.currentThread())
                file
            }
            assertSame(file, delivered.await())
        }
    }
}
