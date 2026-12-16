package ru.mesh.expressive.data.local

import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Account lifetime, not child profile or overlay lifetime. Never hold writes during network I/O. */
internal class SessionRefreshGate {
    private val writes = Mutex()
    private val transitions = Mutex()
    private val automatic = MutableStateFlow<Job?>(null)
    @Volatile private var generation: Any? = Any()
    val accepting: Boolean get() = generation != null

    fun begin(): Attempt = Attempt(generation ?: throw CancellationException("Session changing"))

    /** A dismissed progress overlay must not allow a second automatic refresh to start. */
    fun launchOnce(scope: CoroutineScope, run: suspend (Attempt) -> Unit) {
        val attempt = Attempt(generation ?: return)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            attempt.ensureCurrent()
            run(attempt)
        }
        if (!automatic.compareAndSet(null, job)) {
            job.cancel()
            return
        }
        job.invokeOnCompletion { automatic.compareAndSet(job, null) }
        job.start()
    }

    suspend fun reset(clear: suspend () -> Unit) = withContext(NonCancellable) {
        transitions.withLock {
            // Drain a write already in progress, then reject late results even if cancellation
            // was swallowed. Profile cleanup can wait for its own readers without holding writes.
            writes.withLock { generation = null }
            try {
                automatic.value?.let { if (automatic.compareAndSet(it, null)) it.cancel() }
                clear()
            } finally {
                generation = Any()
            }
        }
    }

    inner class Attempt internal constructor(private val owner: Any) {
        suspend fun ensureCurrent() {
            currentCoroutineContext().ensureActive()
            if (owner !== generation) throw CancellationException("Session changed")
        }

        suspend fun publish(write: () -> Unit) = writes.withLock {
            ensureCurrent()
            write()
        }
    }
}
