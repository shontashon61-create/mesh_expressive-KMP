package ru.mesh.expressive.ui.platform

import ru.mesh.expressive.data.local.SessionManager

sealed interface PlatformDownloadResult {
    data object OpenedExternally : PlatformDownloadResult
    data class Success(val fileName: String, val localPath: String) : PlatformDownloadResult
    data class Error(val message: String) : PlatformDownloadResult
}

expect suspend fun platformDownloadFile(
    url: String,
    suggestedFileName: String,
    sessionManager: SessionManager?,
    openAfterDownload: Boolean
): PlatformDownloadResult

expect fun platformOpenAttachment(url: String, fileName: String)

expect fun platformGetDownloadedFileNames(): Set<String>

expect suspend fun platformReadBytesFromUriOrPath(
    uriOrPath: String,
    maxBytes: Long = DOCUMENT_READ_LIMIT
): Pair<String, Pair<String, ByteArray>>?

expect fun platformClearWebCookies()
