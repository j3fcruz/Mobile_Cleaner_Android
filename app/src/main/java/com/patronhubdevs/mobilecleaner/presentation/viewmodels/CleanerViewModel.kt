package com.patronhubdevs.mobilecleaner.presentation.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.patronhubdevs.mobilecleaner.AppContainer
import com.patronhubdevs.mobilecleaner.domain.model.AuthorizedFolder
import com.patronhubdevs.mobilecleaner.domain.model.CleanerCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.ItemSelection
import com.patronhubdevs.mobilecleaner.domain.model.ScanEvent
import com.patronhubdevs.mobilecleaner.domain.model.ScanReport
import com.patronhubdevs.mobilecleaner.domain.model.ScanSummary
import com.patronhubdevs.mobilecleaner.presentation.common.DeletionController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ScanPhase { IDLE, SCANNING, DONE }

data class CleanerUiState(
    val phase: ScanPhase = ScanPhase.IDLE,
    val scannedCount: Int = 0,
    val currentName: String = "",
    val report: ScanReport? = null,
    val selection: ItemSelection = ItemSelection(),
    val error: String? = null,
    val folderMessage: String? = null,
) {
    val selectedBytes: Long get() = report?.let { selection.selectedBytes(it.allItems) } ?: 0L
}

class CleanerViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(CleanerUiState())
    val state: StateFlow<CleanerUiState> = _state.asStateFlow()

    val folders: StateFlow<List<AuthorizedFolder>> =
        c.folderRepository.folders.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val deletion = DeletionController(
        scope = viewModelScope,
        planner = c.deletionPlanner,
        executor = c.cleanupExecutor,
        audit = c.auditHistory,
        operation = "cleaner",
        onItemsRemoved = { ids ->
            c.fileIndexer.remove(ids)
            _state.update { s ->
                val report = s.report?.without(ids)
                s.copy(report = report, selection = s.selection.retainOnly(report?.allItems?.map { it.id }?.toSet().orEmpty()))
            }
        },
    )

    private var scanJob: Job? = null

    fun startScan() {
        if (_state.value.phase == ScanPhase.SCANNING) return
        _state.update { CleanerUiState(phase = ScanPhase.SCANNING) }
        scanJob = viewModelScope.launch {
            try {
                val settings = c.settingsRepository.settings.first()
                val cleanupIds = c.folderRepository.current().filter { it.isCleanupTarget && it.accessible }.map { it.id }.toSet()
                val sources = c.fileSources.enumerators()
                c.scanEngine.scan(sources, settings.toScanConfig(cleanupIds)).flowOn(Dispatchers.Default).collect { event ->
                    when (event) {
                        is ScanEvent.Progress -> _state.update { it.copy(scannedCount = event.scannedCount, currentName = event.currentName) }
                        is ScanEvent.Completed -> {
                            runCatching { c.scanHistory.record(ScanSummary.from(event.report)) }
                            _state.update { it.copy(phase = ScanPhase.DONE, report = event.report, scannedCount = event.report.scannedCount) }
                        }
                    }
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(phase = if (it.report != null) ScanPhase.DONE else ScanPhase.IDLE) }
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(phase = ScanPhase.IDLE, error = "Scan failed: ${e.javaClass.simpleName}") }
            }
        }
    }

    fun cancelScan() { scanJob?.cancel() }

    fun toggle(item: FileItem) = _state.update { it.copy(selection = it.selection.toggle(item.id)) }

    fun setCategorySelected(category: CleanerCategory, selected: Boolean) = _state.update { s ->
        val ids = s.report?.categories?.get(category).orEmpty().map { it.id }
        s.copy(selection = if (selected) s.selection.selectAll(ids) else s.selection.deselect(ids))
    }

    fun selectAll() = _state.update { s -> s.copy(selection = s.selection.selectAll(s.report?.allItems.orEmpty().map { it.id })) }
    fun clearSelection() = _state.update { it.copy(selection = it.selection.clear()) }

    fun requestDeletion() {
        val s = _state.value
        val report = s.report ?: return
        deletion.preview(s.selection.selectedItems(report.allItems))
    }

    fun addFolder(uri: String) {
        viewModelScope.launch {
            val added = c.folderRepository.add(uri, cleanupTarget = true)
            _state.update {
                it.copy(folderMessage = if (added == null) "That folder cannot be used. Pick a folder on device storage (not the storage root)." else "Added ${added.displayName}. Run a scan to include it.")
            }
        }
    }

    fun dismissMessages() = _state.update { it.copy(error = null, folderMessage = null) }
}
