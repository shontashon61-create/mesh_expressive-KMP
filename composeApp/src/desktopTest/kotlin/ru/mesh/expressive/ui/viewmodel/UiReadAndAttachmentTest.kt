package ru.mesh.expressive.ui.viewmodel

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.test.*
import ru.mesh.expressive.data.model.HomeworkAttachmentItem
import ru.mesh.expressive.data.model.HomeworkItem
import ru.mesh.expressive.ui.platform.PickedFile

class UiReadAndAttachmentTest {
    @Test fun dismissKeepsSheetClosedEvenWhenBackendIgnoresCancellation() = runBlocking {
        val request = LatestUiRead()
        val result = CompletableDeferred<String>()
        val visible = mutableListOf<String>()
        request.load(this, read = { withContext(NonCancellable) { result.await() } }) { visible += it }
        yield()
        assertTrue(request.loading.value)
        request.clear()
        result.complete("old")
        yield()
        assertTrue(visible.isEmpty())
        assertFalse(request.loading.value)
    }

    @Test fun firstResponseDoesNotClearSecondSpinner() = runBlocking {
        val request = LatestUiRead()
        val first = CompletableDeferred<String>()
        val second = CompletableDeferred<String>()
        val visible = mutableListOf<String>()
        request.load(this, read = { withContext(NonCancellable) { first.await() } }) { visible += it }
        yield()
        request.load(this, read = { second.await() }) { visible += it }
        first.complete("old")
        yield()
        assertTrue(request.loading.value)
        assertTrue(visible.isEmpty())
        second.complete("new")
        yield()
        assertFalse(request.loading.value)
        assertEquals(listOf("new"), visible)
    }

    @Test fun oldReadCannotReplaceCurrentDetail() = runBlocking {
        val request = LatestUiRead()
        val first = CompletableDeferred<String>()
        var shown = ""
        request.load(this, read = { withContext(NonCancellable) { first.await() } }) { shown = it }
        yield()
        request.load(this, read = { "new" }) { shown = it }
        yield()
        first.complete("old")
        yield()
        assertEquals("new", shown)
    }

    @Test fun failureClearsSpinner() = runBlocking {
        val request = LatestUiRead()
        var failed = false
        request.load<String>(this, read = { error("offline") }, onFailure = { failed = true }) { fail() }
        yield()
        assertTrue(failed)
        assertFalse(request.loading.value)
    }

    @Test fun pickerOnlyUploadsTheConfirmedFileToItsOwnHomeworkOnce() = runBlocking {
        val homework = HomeworkItem(id = "hw1", homeworkEntryStudentId = 32)
        val file = PickedFile("ответ.pdf", byteArrayOf(1, 2), "application/pdf")
        var count = 0
        assertTrue(uploadPickedHomeworkFile(homework, 32, file) { id, bytes, name, mime ->
            count++
            assertEquals(32L, id)
            assertContentEquals(file.bytes, bytes)
            assertEquals(file.name, name)
            assertEquals(file.mimeType, mime)
            true
        })
        assertEquals(1, count)
        assertFalse(uploadPickedHomeworkFile(homework, 33, file) { _, _, _, _ -> fail() })
        assertFalse(uploadPickedHomeworkFile(null, 32, file) { _, _, _, _ -> fail() })
        assertFalse(uploadPickedHomeworkFile(homework, 32, file.copy(bytes = byteArrayOf())) { _, _, _, _ -> fail() })
    }

    @Test fun failedUploadIsNotRetriedOrMarkedSuccessful() = runBlocking {
        val homework = HomeworkItem(homeworkEntryStudentId = 32)
        var requests = 0
        assertFalse(uploadPickedHomeworkFile(homework, 32, PickedFile("file.bin", byteArrayOf(1), "")) { _, _, _, mime ->
            assertEquals("application/octet-stream", mime)
            requests++
            false
        })
        assertEquals(1, requests)
    }

    @Test fun returnedFilesDoNotReopenDismissedOrDifferentHomework() {
        val current = HomeworkItem(homeworkEntryStudentId = 12, digitalTestUrl = "test")
        val fresh = listOf(HomeworkItem(homeworkEntryStudentId = 12, attachments = listOf(HomeworkAttachmentItem(id = 3))))
        val other = current.copy(homeworkEntryStudentId = 13)
        assertNull(mergeHomeworkAttachments(null, fresh))
        assertEquals(other, mergeHomeworkAttachments(other, fresh))
        assertEquals(current.copy(attachments = fresh.single().attachments), mergeHomeworkAttachments(current, fresh))
    }
}
