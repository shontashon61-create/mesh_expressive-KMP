package ru.mesh.expressive.ui.components

import androidx.compose.runtime.Composable

sealed interface UpdateActionResult {
    data object Installed : UpdateActionResult
    data object ExportSheetOpened : UpdateActionResult
    data object NeedsPermission : UpdateActionResult
    data object FallbackBrowser : UpdateActionResult
    data class Error(val message: String) : UpdateActionResult
}

interface PlatformAppUpdater {
    val supportsInAppInstall: Boolean
    fun hasDownloadedUpdate(): Boolean
    fun canRequestInstall(): Boolean
    fun requestInstallPermission()
    suspend fun downloadAndInstall(
        downloadUrl: String?,
        tagName: String,
        onProgress: (Float) -> Unit
    ): UpdateActionResult
}

@Composable
expect fun rememberPlatformAppUpdater(onPermissionResult: (Boolean) -> Unit): PlatformAppUpdater
