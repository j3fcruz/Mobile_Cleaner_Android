package com.patronhubdevs.mobilecleaner.storage

import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.ScanDiagnostics
import com.patronhubdevs.mobilecleaner.domain.repository.FileSourceProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface IndexState {
    data object Idle : IndexState
    data class Loading(val count: Int) : IndexState
    data class Ready(
        val items: List<FileItem>,
        val inaccessibleCount: Int,
        val failedSources: List<String>,
        val finishedAtMillis: Long,
    ) : IndexState
}

/**
 * In-memory snapshot of every file this app may currently read. Shared by the Storage Analyzer and
 * the Duplicate Finder. Lives only in RAM - nothing about it is persisted or transmitted.
 */
class FileIndexer(
    private val provider: FileSourceProvider,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val _state = MutableStateFlow<IndexState>(IndexState.Idle)
    val state: StateFlow<IndexState> = _state.asStateFlow()
    private val mutex = Mutex()

    suspend fun refresh() = mutex.withLock {
        val previous = _state.value
        _state.value = IndexState.Loading(0)
        try {
            val diagnostics = ScanDiagnostics()
            val seen = HashSet<String>()
            val items = ArrayList<FileItem>()
            for (enumerator in provider.enumerators()) {
                currentCoroutineContext().ensureActive()
                enumerator.enumerate(diagnostics)
                    .catch { diagnostics.recordSourceFailure(enumerator.label) }
                    .collect { item ->
                        if (seen.add(item.dedupeKey)) {
                            items.add(item)
                            if (items.size % PROGRESS_STEP == 0) _state.value = IndexState.Loading(items.size)
                        }
                    }
            }
            _state.value = IndexState.Ready(items, diagnostics.inaccessibleCount, diagnostics.failedSources, clock())
        } catch (e: CancellationException) {
            _state.value = previous
            throw e
        } catch (e: Exception) {
            _state.value = IndexState.Ready(emptyList(), 0, listOf("index"), clock())
        }
    }

    /** Drops items that were deleted so lists update without a rescan. */
    fun remove(ids: Set<String>) {
        if (ids.isEmpty()) return
        _state.update { s ->
            if (s is IndexState.Ready) s.copy(items = s.items.filterNot { it.id in ids }) else s
        }
    }

    private companion object {
        const val PROGRESS_STEP = 200
    }
}
