package ru.mesh.expressive.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.mesh.expressive.data.remote.GitHubUpdateManager
import java.io.File
import kotlin.system.exitProcess

private class DesktopPlatformAppUpdater : PlatformAppUpdater {
    private val isWindows: Boolean =
        System.getProperty("os.name").orEmpty().lowercase().startsWith("windows")

    override val supportsInAppInstall: Boolean = isWindows
    override fun hasDownloadedUpdate(): Boolean = false
    override fun canRequestInstall(): Boolean = true
    override fun requestInstallPermission() {}

    override suspend fun downloadAndInstall(
        downloadUrl: String?,
        tagName: String,
        onProgress: (Float) -> Unit
    ): UpdateActionResult {
        if (!isWindows || downloadUrl.isNullOrBlank()) {
            return UpdateActionResult.FallbackBrowser
        }

        val manager = GitHubUpdateManager()
        val downloadResult = manager.downloadUpdate(downloadUrl, tagName, onProgress)
        val filePath = downloadResult.getOrElse { err ->
            return UpdateActionResult.Error(err.message ?: "Ошибка загрузки обновления")
        }

        val file = File(filePath)
        if (!file.exists()) {
            return UpdateActionResult.Error("Файл обновления не найден")
        }

        return withContext(Dispatchers.IO) {
            runCatching {
                val absPath = file.absolutePath
                val lower = absPath.lowercase()
                when {
                    lower.endsWith(".msi") -> {
                        val relaunchExe = resolveInstalledExePath()
                        val script = if (relaunchExe != null) {
                            "timeout /t 2 /nobreak >nul & msiexec /i \"$absPath\" /passive /norestart & start \"\" \"$relaunchExe\""
                        } else {
                            "timeout /t 2 /nobreak >nul & msiexec /i \"$absPath\" /passive /norestart"
                        }
                        ProcessBuilder("cmd", "/c", script).start()
                        exitProcess(0)
                    }
                    lower.endsWith(".exe") -> {
                        val script = "timeout /t 2 /nobreak >nul & start \"\" \"$absPath\""
                        ProcessBuilder("cmd", "/c", script).start()
                        exitProcess(0)
                    }
                    else -> {
                        ProcessBuilder("explorer.exe", "/select,$absPath").start()
                    }
                }
                UpdateActionResult.Installed
            }.getOrElse { err ->
                UpdateActionResult.Error(err.message ?: "Не удалось запустить установщик")
            }
        }
    }

    private fun resolveInstalledExePath(): String? {
        val candidates = listOfNotNull(
            System.getProperty("user.dir")?.let { File(it, "MeshExpressive.exe") },
            System.getenv("LOCALAPPDATA")?.let { File(it, "MeshExpressive\\MeshExpressive.exe") }
        )
        return candidates.firstOrNull { it.exists() }?.absolutePath
    }
}

@Composable
actual fun rememberPlatformAppUpdater(onPermissionResult: (Boolean) -> Unit): PlatformAppUpdater {
    return remember { DesktopPlatformAppUpdater() }
}
