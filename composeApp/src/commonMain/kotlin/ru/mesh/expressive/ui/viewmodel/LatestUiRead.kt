package ru.mesh.expressive.ui.viewmodel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * One read at a time for a replaceable UI selection. Access on the UI thread.
 * Some repositories turn cancellation into a fallback result, so check the job
 * after the suspending read. An old request must not clear the new one's spinner.
 * Never use for uploads or other actions with side effects.
 */
internal class LatestUiRead {
    private var current: Job? = null
    val loading = MutableStateFlow(false)

    fun clear() {
        val old = current
        current = null
        old?.cancel()
        loading.value = false
    }

    fun <T> load(
        scope: CoroutineScope,
        read: suspend () -> T,
        onFailure: (Exception) -> Unit = {},
        publish: (T) -> Unit
    ) {
        clear()
        loading.value = true
        val request = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val value = try {
                    read()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    ensureActive()
                    onFailure(failure)
                    return@launch
                }
                ensureActive()
                publish(value)
            } finally {
                if (current === coroutineContext[Job]) {
                    current = null
                    loading.value = false
                }
            }
        }
        current = request
        request.start()
    }
}
