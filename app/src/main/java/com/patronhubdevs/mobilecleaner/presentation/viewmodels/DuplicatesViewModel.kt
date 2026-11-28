package com.patronhubdevs.mobilecleaner.presentation.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.patronhubdevs.mobilecleaner.AppContainer
import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.duplicates.DuplicateEvent
import com.patronhubdevs.mobilecleaner.duplicates.DuplicateGroup
import com.patronhubdevs.mobilecleaner.duplicates.DuplicateSelection
import com.patronhubdevs.mobilecleaner.presentation.common.DeletionController
import com.patronhubdevs.mobilecleaner.storage.IndexState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DuplicatePhase { IDLE, INDEXING, HASHING, DONE }

data class DuplicatesUiState(
    val phase: DuplicatePhase = DuplicatePhase.IDLE,
    val hashed: Int = 0,
    val total: Int = 0,
    val groups: List<DuplicateGroup> = emptyList(),
    val unreadable: Int = 0,
    val modified: Int = 0,
    val revalidating: Boolean = false,
    val selection: DuplicateSelection = DuplicateSelection(),
    val categories: Set<FileCategory> = emptySet(),
    val preview: FileItem? = null,
    val error: String? = null,
) {
    val selectedBytes: Long get() = selection.selectedBytes(groups)
    val selectedCount: Int get() = selection.selectedItems(groups).size
    val reclaimableBytes: Long get() = groups.sumOf { it.reclaimableBytes }
}

class DuplicatesViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(DuplicatesUiState())
    val state: StateFlow<DuplicatesUiState> = _state.asStateFlow()
    private var job: Job? = null

    val deletion = DeletionController(
        scope = viewModelScope,
        planner = c.deletionPlanner,
        executor = c.cleanupExecutor,
        audit = c.auditHistory,
        operation = "duplicates",
        pendingStore = c.pendingDeletionStore("duplicates"),
        onItemsRemoved = { ids ->
            c.fileIndexer.remove(ids)
            _state.update { s ->
                // Groups that fall below two copies are no longer duplicates.
                val groups = s.groups
                    .map { g -> g.copy(files = g.files.filterNot { it.id in ids }) }
                    .filter { it.files.size > 1 }
                s.copy(groups = groups, selection = s.selection.retainOnly(groups))
            }
        },
    )

    /** After a process death mid-operation: re-validate what was in flight and offer it again only via a new preview. */
    init { deletion.restorePending() }

    fun toggleCategory(category: FileCategory) = _state.update {
        it.copy(categories = if (category in it.categories) it.categories - category else it.categories + category)
    }

    fun scan() {
        if (_state.value.phase == DuplicatePhase.INDEXING || _state.value.phase == DuplicatePhase.HASHING) return
        val categories = _state.value.categories
        _state.update { DuplicatesUiState(phase = DuplicatePhase.INDEXING, categories = categories) }
        job = viewModelScope.launch {
            try {
                c.fileIndexer.refresh()
                runCatching { c.hashCache.prune(System.currentTimeMillis() - HASH_CACHE_MAX_AGE_MS) }
                val index = c.fileIndexer.state.value as? IndexState.Ready
                    ?: run { _state.update { it.copy(phase = DuplicatePhase.IDLE, error = "Could not read files.") }; return@launch }
                _state.update { it.copy(phase = DuplicatePhase.HASHING) }
                c.duplicateDetector.find(index.items, categories).collect { event ->
                    when (event) {
                        is DuplicateEvent.Progress -> _state.update { it.copy(hashed = event.hashed, total = event.total) }
                        is DuplicateEvent.Completed -> _state.update {
                            it.copy(
                                phase = DuplicatePhase.DONE, groups = event.groups,
                                unreadable = event.unreadableCount, modified = event.modifiedCount,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(phase = DuplicatePhase.IDLE) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(phase = DuplicatePhase.IDLE, error = "Duplicate scan failed: ${e.javaClass.simpleName}") }
            }
        }
    }

    fun cancel() { job?.cancel() }

    fun toggleFile(group: DuplicateGroup, fileId: String) = _state.update { it.copy(selection = it.selection.toggle(group, fileId)) }
    fun setKeeper(group: DuplicateGroup, fileId: String) = _state.update { it.copy(selection = it.selection.setKeeper(group, fileId)) }
    fun selectAllExceptKeeper(group: DuplicateGroup) = _state.update { it.copy(selection = it.selection.selectAllExceptKeeper(group)) }
    fun clearGroup(group: DuplicateGroup) = _state.update { it.copy(selection = it.selection.clearGroup(group)) }
    fun selectAllGroups() = _state.update { s -> s.copy(selection = s.groups.fold(s.selection) { acc, g -> acc.selectAllExceptKeeper(g) }) }
    fun clearSelection() = _state.update { it.copy(selection = it.selection.clear()) }

    fun showPreview(item: FileItem?) = _state.update { it.copy(preview = item) }
    fun dismissError() = _state.update { it.copy(error = null) }

    /**
     * Every selected copy AND the preserved copy are re-hashed (uncached) before the preview opens.
     * Files that changed, vanished or no longer match are moved to the preview's "protected" list.
     */
    fun requestDeletion() {
        val s = _state.value
        if (s.revalidating) return
        val selected = s.selection.selectedItems(s.groups)
        if (selected.isEmpty()) return
        _state.update { it.copy(revalidating = true) }
        viewModelScope.launch {
            try {
                val result = c.duplicateRevalidator.revalidate(s.groups, s.selection)
                _state.update { it.copy(revalidating = false) }
                deletion.preview(result.validated, alsoBlocked = result.rejected)
            } catch (e: CancellationException) {
                _state.update { it.copy(revalidating = false) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(revalidating = false, error = "Could not verify the files: ${e.javaClass.simpleName}") }
            }
        }
    }
}

private const val HASH_CACHE_MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000
