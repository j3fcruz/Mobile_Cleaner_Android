package com.patronhubdevs.mobilecleaner.presentation.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.patronhubdevs.mobilecleaner.AppContainer
import com.patronhubdevs.mobilecleaner.domain.model.CategoryTotal
import com.patronhubdevs.mobilecleaner.domain.model.DeviceSnapshot
import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.ItemSelection
import com.patronhubdevs.mobilecleaner.presentation.common.DeletionController
import com.patronhubdevs.mobilecleaner.storage.FileListOps
import com.patronhubdevs.mobilecleaner.storage.FileQuery
import com.patronhubdevs.mobilecleaner.storage.FolderAggregator
import com.patronhubdevs.mobilecleaner.storage.FolderEntry
import com.patronhubdevs.mobilecleaner.storage.IndexState
import com.patronhubdevs.mobilecleaner.storage.SortKey
import com.patronhubdevs.mobilecleaner.storage.StorageCalculator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class StorageUiState(
    val loading: Boolean = false,
    val device: DeviceSnapshot? = null,
    val indexedCount: Int = 0,
    val breakdown: Map<FileCategory, CategoryTotal> = emptyMap(),
    val largest: List<FileItem> = emptyList(),
    val files: List<FileItem> = emptyList(),
    val folderPath: String = "",
    val folderEntries: List<FolderEntry> = emptyList(),
    val query: FileQuery = FileQuery(),
    val selection: ItemSelection = ItemSelection(),
    val notIndexed: Boolean = true,
    val inaccessibleCount: Int = 0,
    val failedSources: List<String> = emptyList(),
)

class StorageViewModel(private val c: AppContainer) : ViewModel() {
    private val query = MutableStateFlow(FileQuery())
    private val folderPath = MutableStateFlow("")
    private val selection = MutableStateFlow(ItemSelection())
    private val device = MutableStateFlow<DeviceSnapshot?>(null)

    val deletion = DeletionController(
        scope = viewModelScope,
        planner = c.deletionPlanner,
        executor = c.cleanupExecutor,
        audit = c.auditHistory,
        operation = "storage",
        pendingStore = c.pendingDeletionStore("storage"),
        onItemsRemoved = { ids ->
            c.fileIndexer.remove(ids)
            selection.update { it.retainOnly(it.ids - ids) }
        },
    )

    /** After a process death mid-operation: re-validate what was in flight and offer it again only via a new preview. */
    init { deletion.restorePending() }

    val state: StateFlow<StorageUiState> = combine(c.fileIndexer.state, query, folderPath, selection, device) { index, q, path, sel, dev ->
        when (index) {
            is IndexState.Ready -> StorageUiState(
                device = dev,
                indexedCount = index.items.size,
                breakdown = StorageCalculator.breakdown(index.items),
                largest = StorageCalculator.largest(index.items, 20),
                files = FileListOps.apply(index.items, q),
                folderPath = path,
                folderEntries = FolderAggregator.childrenOf(index.items, path),
                query = q,
                selection = sel,
                notIndexed = false,
                inaccessibleCount = index.inaccessibleCount,
                failedSources = index.failedSources,
            )
            is IndexState.Loading -> StorageUiState(loading = true, device = dev, indexedCount = index.count, query = q)
            IndexState.Idle -> StorageUiState(device = dev, query = q)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StorageUiState())

    init { refreshDevice() }

    fun refreshDevice() { viewModelScope.launch { device.value = runCatching { c.deviceRepository.snapshot() }.getOrNull() } }
    fun rescan() { viewModelScope.launch { c.fileIndexer.refresh(); refreshDevice() } }

    fun setText(text: String) = query.update { it.copy(text = text) }
    fun setSort(key: SortKey) = query.update { if (it.sortKey == key) it.copy(ascending = !it.ascending) else it.copy(sortKey = key, ascending = key == SortKey.NAME) }
    fun toggleCategory(category: FileCategory) = query.update {
        it.copy(categories = if (category in it.categories) it.categories - category else it.categories + category)
    }
    fun setMinSize(bytes: Long) = query.update { it.copy(minSizeBytes = bytes) }

    fun openFolder(path: String) { folderPath.value = path }
    fun folderUp() { folderPath.update { it.substringBeforeLast('/', "") } }

    fun toggle(item: FileItem) = selection.update { it.toggle(item.id) }
    fun clearSelection() { selection.value = ItemSelection() }

    fun requestDeletion() {
        val s = state.value
        deletion.preview(selection.value.selectedItems(s.files))
    }
}
