@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    com.russhwolf.settings.ExperimentalSettingsApi::class,
    com.russhwolf.settings.ExperimentalSettingsImplementation::class
)

package ru.mesh.expressive.data.local

import com.russhwolf.settings.KeychainSettings
import com.russhwolf.settings.Settings
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSRecursiveLock
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleWhenUnlockedThisDeviceOnly
import platform.Security.kSecAttrService

// The custom KeychainSettings constructor borrows its CF values. Retain the single constant
// service name for the lifetime of this process-wide store. No credential is retained here.
private val sessionKeychain: Settings by lazy {
    val service = checkNotNull(CFBridgingRetain("ru.mesh.expressive.session.v1"))
    KeychainSettings(
        kSecAttrService to service,
        kSecAttrAccessible to kSecAttrAccessibleWhenUnlockedThisDeviceOnly
    )
}

internal actual fun platformSessionKeychain(): Settings? = sessionKeychain

private val sessionLock = NSRecursiveLock()
internal actual fun <T> withSessionStorageLock(block: () -> T): T {
    sessionLock.lock()
    return try {
        block()
    } finally {
        sessionLock.unlock()
    }
}
