package ru.mesh.expressive.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier

@Stable
class PlatformTestWebViewController(
    val supportsAiExtraction: Boolean = false
) {
    internal var onReload: (() -> Unit)? = null
    internal var onExtractAiTasks: (() -> Unit)? = null
    internal var onExtractAiTasksForSolve: (() -> Unit)? = null

    fun reload() {
        onReload?.invoke()
    }

    internal var onCloseRequested: (() -> Unit)? = null

    /** Asks the host screen to close the test (used by the native iOS web screen). */
    fun requestClose() {
        onCloseRequested?.invoke()
    }

    fun extractAiTasks() {
        onExtractAiTasks?.invoke()
    }

    fun extractAiTasksForSolve() {
        onExtractAiTasksForSolve?.invoke()
    }
}

@Composable
expect fun rememberPlatformTestWebViewController(): PlatformTestWebViewController

@Composable
expect fun PlatformTestWebView(
    url: String,
    title: String,
    authToken: String,
    contingentGuid: String,
    isCollege: Boolean,
    apiSchoolUrl: String,
    apiBaseUrl: String,
    isGosuslugiProvider: Boolean = false,
    epguSessionId: String = "",
    epguAccessToken: String = "",
    epguUserId: String = "",
    isDarkTheme: Boolean = false,
    controller: PlatformTestWebViewController,
    onProgressChanged: (Int) -> Unit,
    onLoadingChanged: (Boolean) -> Unit,
    onErrorChanged: (String?) -> Unit,
    onAiPromptExtracted: (String) -> Unit = {},
    modifier: Modifier = Modifier
)
