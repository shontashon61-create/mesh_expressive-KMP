package ru.mesh.expressive.data.local

import com.russhwolf.settings.Settings

internal actual fun platformSessionKeychain(): Settings? = null

private val sessionLock = Any()
internal actual fun <T> withSessionStorageLock(block: () -> T): T =
    synchronized(sessionLock, block)
