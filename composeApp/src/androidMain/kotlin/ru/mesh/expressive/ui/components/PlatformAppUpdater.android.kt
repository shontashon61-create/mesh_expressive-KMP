package ru.mesh.expressive.ui.components

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

private class AndroidPlatformAppUpdater(
    private val context: Context,
    private val onLaunchPermissionSettings: (Intent) -> Unit
) : PlatformAppUpdater {

    private var downloadedApk: File? = null

    // Fall back to the release page if this build has no installer permission.
    override val supportsInAppInstall: Boolean = runCatching {
        context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.contains(android.Manifest.permission.REQUEST_INSTALL_PACKAGES) == true
    }.getOrDefault(false)

    override fun hasDownloadedUpdate(): Boolean =
        downloadedApk?.exists() == true

    override fun canRequestInstall(): Boolean =
        supportsInAppInstall && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls())

    override fun requestInstallPermission() {
        if (supportsInAppInstall && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            )
            onLaunchPermissionSettings(permIntent)
        }
    }

    override suspend fun downloadAndInstall(
        downloadUrl: String?,
        tagName: String,
        onProgress: (Float) -> Unit
    ): UpdateActionResult {
        if (!supportsInAppInstall || downloadUrl.isNullOrBlank()) return UpdateActionResult.FallbackBrowser

        val existing = downloadedApk
        if (existing != null && existing.exists()) {
            if (!verifyDownloadedApkSignature(context, existing)) {
                existing.delete()
                downloadedApk = null
                return UpdateActionResult.Error("Подпись скачанного APK не совпадает с текущим приложением")
            }
            return if (installApkFile(context, existing)) {
                UpdateActionResult.Installed
            } else {
                UpdateActionResult.Error("Не удалось открыть установщик")
            }
        }

        return withContext(Dispatchers.IO) {
            try {
                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                val safeTag = tagName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                val outFile = File(updatesDir, "mesh_expressive_$safeTag.apk")
                val conn = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                }
                conn.connect()
                val total = conn.contentLengthLong.coerceAtLeast(1L)
                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var copied = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            if (total > 0L) {
                                onProgress((copied.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                conn.disconnect()

                if (!verifyDownloadedApkSignature(context, outFile)) {
                    outFile.delete()
                    downloadedApk = null
                    return@withContext UpdateActionResult.Error("Подпись скачанного APK не совпадает с текущим приложением")
                }
                downloadedApk = outFile
                if (!canRequestInstall()) {
                    UpdateActionResult.NeedsPermission
                } else if (installApkFile(context, outFile)) {
                    UpdateActionResult.Installed
                } else {
                    UpdateActionResult.Error("Не удалось запустить установку APK")
                }
            } catch (e: Exception) {
                UpdateActionResult.Error("Ошибка скачивания: ${e.localizedMessage ?: "неизвестная ошибка"}")
            }
        }
    }

    private fun signatureDigests(signatures: Array<Signature>?): Set<String> {
        if (signatures.isNullOrEmpty()) return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return signatures.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    @Suppress("DEPRECATION")
    private fun extractPackageSignatureDigests(packageInfo: PackageInfo): Set<String> {
        val result = mutableSetOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = packageInfo.signingInfo
            if (signingInfo != null) {
                result += signatureDigests(signingInfo.apkContentsSigners)
                result += signatureDigests(signingInfo.signingCertificateHistory)
            }
        }
        result += signatureDigests(packageInfo.signatures)
        return result
    }

    @Suppress("DEPRECATION")
    private fun verifyDownloadedApkSignature(context: Context, apkFile: File): Boolean {
        return try {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val currentInfo = pm.getPackageInfo(context.packageName, flags)
            val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return false
            if (archiveInfo.packageName != context.packageName) return false

            val currentDigests = extractPackageSignatureDigests(currentInfo)
            val archiveDigests = extractPackageSignatureDigests(archiveInfo)
            if (currentDigests.isEmpty() || archiveDigests.isEmpty()) {
                false
            } else {
                archiveDigests.any { it in currentDigests }
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun installApkFile(context: Context, apkFile: File): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}

@Composable
actual fun rememberPlatformAppUpdater(onPermissionResult: (Boolean) -> Unit): PlatformAppUpdater {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()
        onPermissionResult(canInstall)
    }
    return remember(context, launcher) {
        AndroidPlatformAppUpdater(context) { intent ->
            launcher.launch(intent)
        }
    }
}
