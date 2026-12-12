@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ru.mesh.expressive.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import ru.mesh.expressive.data.remote.GitHubUpdateManager

private class IosPlatformAppUpdater : PlatformAppUpdater {
    override val supportsInAppInstall: Boolean = true
    override fun hasDownloadedUpdate(): Boolean = false
    override fun canRequestInstall(): Boolean = true
    override fun requestInstallPermission() {}

    override suspend fun downloadAndInstall(
        downloadUrl: String?,
        tagName: String,
        onProgress: (Float) -> Unit
    ): UpdateActionResult {
        if (downloadUrl.isNullOrBlank()) {
            return UpdateActionResult.FallbackBrowser
        }

        val filePath = GitHubUpdateManager()
            .downloadUpdate(downloadUrl, tagName, onProgress)
            .getOrElse { err ->
                return UpdateActionResult.Error(err.message ?: "Ошибка загрузки IPA")
            }

        if (!NSFileManager.defaultManager.fileExistsAtPath(filePath)) {
            return UpdateActionResult.Error("Файл обновления не найден")
        }

        val presented = withContext(Dispatchers.Main) {
            presentShareSheet(filePath)
        }
        return if (presented) {
            UpdateActionResult.ExportSheetOpened
        } else {
            UpdateActionResult.FallbackBrowser
        }
    }

    private fun presentShareSheet(filePath: String): Boolean {
        val rootVc = findTopViewController() ?: return false
        val fileUrl = NSURL.fileURLWithPath(filePath)
        val activityVc = UIActivityViewController(
            activityItems = listOf(fileUrl),
            applicationActivities = null
        )
        activityVc.popoverPresentationController?.let { popover ->
            popover.sourceView = rootVc.view
            val bounds = rootVc.view.bounds
            bounds.useContents {
                popover.sourceRect = CGRectMake(size.width / 2.0, size.height / 2.0, 1.0, 1.0)
            }
        }
        rootVc.presentViewController(activityVc, animated = true, completion = null)
        return true
    }

    private fun findTopViewController(): UIViewController? {
        val app = UIApplication.sharedApplication
        val window = app.connectedScenes
            .mapNotNull { it as? UIWindowScene }
            .flatMap { it.windows.mapNotNull { w -> w as? UIWindow } }
            .firstOrNull { it.isKeyWindow() }
            ?: app.keyWindow
        var top = window?.rootViewController
        while (top?.presentedViewController != null) {
            top = top.presentedViewController
        }
        return top
    }
}

@Composable
actual fun rememberPlatformAppUpdater(onPermissionResult: (Boolean) -> Unit): PlatformAppUpdater {
    return remember { IosPlatformAppUpdater() }
}
