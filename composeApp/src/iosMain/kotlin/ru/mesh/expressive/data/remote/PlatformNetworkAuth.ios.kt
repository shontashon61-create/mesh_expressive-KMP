@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package ru.mesh.expressive.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.refTo
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSUUID
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.closeFile
import platform.Foundation.create
import platform.Foundation.fileHandleForWritingAtPath
import platform.Foundation.seekToEndOfFile
import platform.Foundation.writeData
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault
import platform.UIKit.UIDevice
import kotlin.coroutines.resume

actual fun createPlatformHttpClient(followRedirects: Boolean): HttpClient {
    return HttpClient(Darwin) {
        this.followRedirects = followRedirects
        install(IosOriginGuard)
        engine {
            configureSession {
                // App headers are explicit; never attach cookies from a previous/shared URLSession.
                setHTTPCookieStorage(null)
            }
            configureRequest {
                setTimeoutInterval(30.0)
                setAllowsCellularAccess(true)
            }
        }
    }
}

actual fun getDeviceTypeForOAuth(): String = "android_phone"

actual fun getDeviceModelName(): String = UIDevice.currentDevice.model.ifBlank { "iPhone" }

actual fun getOsTypeName(): String = "ios"

actual fun getOsVersionName(): String = UIDevice.currentDevice.systemVersion.ifBlank { "17.0" }

actual fun getCurrentAppVersion(): String {
    val version = NSBundle.mainBundle.infoDictionary?.get("CFBundleShortVersionString") as? String
    return version?.takeIf { it.isNotBlank() } ?: "2.9.7"
}

actual fun sha256(bytes: ByteArray): ByteArray {
    val digest = UByteArray(CC_SHA256_DIGEST_LENGTH)
    bytes.usePinned { inputPinned ->
        digest.usePinned { outputPinned ->
            val ptr = if (bytes.isEmpty()) null else inputPinned.addressOf(0)
            CC_SHA256(ptr, bytes.size.convert(), outputPinned.addressOf(0))
        }
    }
    return digest.toByteArray()
}

actual fun secureRandomBytes(size: Int): ByteArray {
    val bytes = ByteArray(size)
    val status = bytes.usePinned { pinned ->
        SecRandomCopyBytes(kSecRandomDefault, size.convert(), pinned.addressOf(0))
    }
    check(status == errSecSuccess) { "Не удалось подготовить безопасный вход" }
    return bytes
}

public interface IOSOAuthPresenter {
    fun start(url: String, attemptId: String, completion: IOSOAuthCompletion)
    fun cancel(attemptId: String)
}

public interface IOSOAuthCompletion {
    fun complete(redirectUrl: String?, errorMessage: String?)
}

internal var iosOAuthPresenter: IOSOAuthPresenter? = null

internal suspend fun openOAuthSession(url: String): Result<String> = withContext(Dispatchers.Main) {
    val region = RegionRegistry.currentRegion
    val host = IosOriginPolicy.host(url)
    if (host == null || host != IosOriginPolicy.loginHost(region)) {
        return@withContext Result.failure(IllegalArgumentException("Для входа выберите регион из списка"))
    }
    val presenter = iosOAuthPresenter
        ?: return@withContext Result.failure(IllegalStateException("Окно входа недоступно"))
    suspendCancellableCoroutine { continuation ->
        val attemptId = NSUUID().UUIDString
        presenter.start(url, attemptId, object : IOSOAuthCompletion {
            override fun complete(redirectUrl: String?, errorMessage: String?) {
                val result = if (redirectUrl != null) {
                    Result.success(redirectUrl)
                } else if (errorMessage == "cancelled") {
                    Result.failure(SystemWindowCancelled())
                } else {
                    Result.failure(IllegalStateException("Не удалось открыть окно входа"))
                }
                if (continuation.isActive) continuation.resume(result)
            }
        })
        continuation.invokeOnCancellation { presenter.cancel(attemptId) }
    }
}

// Legacy external-browser deep links are not part of the iOS login contract.
actual suspend fun openBrowserUrl(url: String): Result<Unit> =
    Result.failure(UnsupportedOperationException("Используйте системное окно iOS"))

actual fun getPlatformCacheDir(): String {
    return NSTemporaryDirectory().trimEnd('/')
}

actual fun writeFileBytes(path: String, bytes: ByteArray, append: Boolean) {
    val nsData = bytes.usePinned { pinned ->
        val ptr = if (bytes.isEmpty()) null else pinned.addressOf(0)
        NSData.create(bytes = ptr, length = bytes.size.convert())
    }
    val fm = NSFileManager.defaultManager
    if (append && fm.fileExistsAtPath(path)) {
        val handle = NSFileHandle.fileHandleForWritingAtPath(path)
        if (handle != null) {
            handle.seekToEndOfFile()
            handle.writeData(nsData)
            handle.closeFile()
            return
        }
    }
    fm.createFileAtPath(path, contents = nsData, attributes = null)
}

actual fun deleteFileIfExists(path: String) {
    NSFileManager.defaultManager.removeItemAtPath(path, error = null)
}

actual fun renameFile(fromPath: String, toPath: String): Boolean {
    val fm = NSFileManager.defaultManager
    if (fm.fileExistsAtPath(toPath)) {
        fm.removeItemAtPath(toPath, error = null)
    }
    return fm.moveItemAtPath(fromPath, toPath, error = null)
}

actual fun startDesktopOAuthCallbackServer(
    onCallbackReceived: (String) -> Unit
): DesktopOAuthServerHandle? = null
