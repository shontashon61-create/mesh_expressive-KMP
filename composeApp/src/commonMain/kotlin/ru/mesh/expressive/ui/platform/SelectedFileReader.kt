package ru.mesh.expressive.ui.platform

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// PickedFile and the multipart client require one contiguous ByteArray.
// This is an array representation bound, not a server-side file limit.
internal const val DOCUMENT_READ_LIMIT = Int.MAX_VALUE - 8L
private const val READ_CHUNK = 64 * 1024

internal class FileSelectionError(message: String) : IllegalStateException(message)

/** Known lengths avoid a second full copy. Unknown or stale provider metadata
 * cannot bypass the ceiling: probe one byte at the boundary, never truncate.
 * The reader returns -1 at EOF and otherwise makes positive progress. */
internal suspend fun readSelectedBytes(
    sizeHint: Long?,
    maxBytes: Long,
    allocationBudget: Long = DOCUMENT_READ_LIMIT,
    read: (ByteArray, Int, Int) -> Int
): ByteArray {
    require(maxBytes in 1..Int.MAX_VALUE.toLong())
    val limit = minOf(maxBytes, allocationBudget.coerceAtLeast(0)).toInt()
    fun tooBig(): Nothing {
        val message = if (limit < maxBytes || maxBytes == DOCUMENT_READ_LIMIT) {
            "Для такого файла может не хватить памяти. Выберите файл поменьше"
        } else {
            "Размер файла превышает ${maxBytes / (1024 * 1024)} МБ"
        }
        throw FileSelectionError(message)
    }
    val known = sizeHint?.takeIf { it > 0 }
    if (limit == 0 || (known != null && known > limit)) tooBig()
    val context = currentCoroutineContext()
    context.ensureActive()
    var bytes = ByteArray(known?.toInt() ?: minOf(limit, READ_CHUNK))
    var used = 0
    while (true) {
        context.ensureActive()
        val full = used == bytes.size
        val target = if (full) ByteArray(1) else bytes
        val request = if (full) 1 else minOf(READ_CHUNK, bytes.size - used)
        val count = read(target, if (full) 0 else used, request)
        if (count == -1) break
        if (count !in 1..request) throw FileSelectionError("Не удалось прочитать файл")
        if (full) {
            if (used == limit) tooBig()
            bytes = bytes.copyOf(minOf(limit.toLong(), maxOf(READ_CHUNK.toLong(), used * 2L)).toInt())
            bytes[used] = target[0]
        }
        used += count
    }
    if (used == 0) throw FileSelectionError("Выбран пустой файл")
    if (known != null && used < known) throw FileSelectionError("Не удалось прочитать файл целиком")
    return if (used == bytes.size) bytes else bytes.copyOf(used)
}

// Owned by rememberCoroutineScope: leaving the screen cancels delivery.
// If another selection starts while a cloud provider is reading, ignore the old result.
internal class DocumentReader(private val scope: CoroutineScope) {
    private var active: Job? = null

    fun cancel() {
        active?.cancel()
    }

    fun load(onPicked: (PickedFile?) -> Unit, read: suspend () -> PickedFile) {
        cancel()
        active = scope.launch {
            val result = try {
                withContext(Dispatchers.IO) { read() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                showPlatformToast((e as? FileSelectionError)?.message ?: "Не удалось прочитать файл")
                null
            }
            onPicked(result)
        }
    }
}
