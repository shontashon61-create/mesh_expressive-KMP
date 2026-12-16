package ru.mesh.expressive.data.repository

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serialize only publication and profile changes. Network calls never hold this lock. */
internal class ProfileReadGate {
    private val mutex = Mutex()
    private var generation = Any()

    suspend fun begin(): Read = mutex.withLock { Read(generation) }

    suspend fun reset(clear: () -> Unit) = mutex.withLock {
        // A -> B -> A must also invalidate work started during the first visit to A.
        generation = Any()
        clear()
    }

    inner class Read internal constructor(private val owner: Any) {
        suspend fun publish(write: () -> Unit): Boolean = mutex.withLock {
            currentCoroutineContext().ensureActive()
            if (owner !== generation) return@withLock false
            write()
            true
        }
    }
}
