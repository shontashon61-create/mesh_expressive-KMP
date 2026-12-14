package ru.mesh.expressive.util

import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serialize profile transitions with readers that publish snapshots in multiple requests. */
internal class ProfileRefresh {
    private val gate = Mutex()
    private val active = MutableStateFlow<Job?>(null)

    suspend fun read(block: suspend () -> Unit) = gate.withLock {
        coroutineScope {
            active.value = coroutineContext.job
            try {
                block()
            } finally {
                active.value = null
            }
        }
    }

    suspend fun change(block: () -> Boolean): Boolean = gate.withLock { block() }

    fun invalidate() {
        active.value?.cancel()
    }
}
