package com.patronhubdevs.mobilecleaner.monitor

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Periodic device reads that run ONLY while the user wants auto-refresh AND the UI is in the foreground
 * (Lifecycle STARTED). Leaving the foreground cancels the loop, so nothing reads the repository while stopped;
 * returning resumes it with an immediate read if auto-refresh is still on.
 *
 * Pure JVM: the caller maps `ON_START`/`ON_STOP` to [setForeground]. [pause] is injectable so tests can step time.
 */
class MonitorPoller(
    private val scope: CoroutineScope,
    private val intervalMillis: Long,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val readOnce: suspend () -> Unit,
) {
    private var job: Job? = null
    private var wantsAutoRefresh = false
    private var foreground = false

    val isPolling: Boolean get() = job?.isActive == true

    fun setAutoRefresh(enabled: Boolean) {
        wantsAutoRefresh = enabled
        reconcile()
    }

    fun setForeground(isForeground: Boolean) {
        foreground = isForeground
        reconcile()
    }

    private fun reconcile() {
        val shouldRun = wantsAutoRefresh && foreground
        if (shouldRun) {
            if (job?.isActive != true) job = scope.launch { loop() }
        } else {
            job?.cancel()
            job = null
        }
    }

    private suspend fun loop() {
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                readOnce()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // One failed read must not end monitoring; the caller reports errors through its own state.
            }
            pause(intervalMillis)
        }
    }
}
