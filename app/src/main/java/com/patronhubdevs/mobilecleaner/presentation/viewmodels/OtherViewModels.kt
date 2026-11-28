package com.patronhubdevs.mobilecleaner.presentation.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.patronhubdevs.mobilecleaner.AppContainer
import com.patronhubdevs.mobilecleaner.domain.model.AppFilter
import com.patronhubdevs.mobilecleaner.domain.model.AppListOps
import com.patronhubdevs.mobilecleaner.domain.model.AppLoadResult
import com.patronhubdevs.mobilecleaner.domain.model.AppQuery
import com.patronhubdevs.mobilecleaner.cleaner.AuditEntry
import com.patronhubdevs.mobilecleaner.domain.model.AppSettings
import com.patronhubdevs.mobilecleaner.domain.model.AppSort
import com.patronhubdevs.mobilecleaner.domain.model.AuthorizedFolder
import com.patronhubdevs.mobilecleaner.domain.model.CacheClearResult
import com.patronhubdevs.mobilecleaner.domain.model.CacheInfo
import com.patronhubdevs.mobilecleaner.domain.model.DeviceSnapshot
import com.patronhubdevs.mobilecleaner.domain.model.ScanSummary
import com.patronhubdevs.mobilecleaner.monitor.MonitorPoller
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// ---------------------------------------------------------------- Dashboard

data class DashboardUiState(
    val snapshot: DeviceSnapshot? = null,
    val lastScan: ScanSummary? = null,
    val loading: Boolean = true,
    val error: String? = null,
)

class DashboardViewModel(private val c: AppContainer) : ViewModel() {
    private val snapshot = MutableStateFlow<DeviceSnapshot?>(null)
    private val loading = MutableStateFlow(true)
    private val error = MutableStateFlow<String?>(null)

    val state: StateFlow<DashboardUiState> = combine(snapshot, c.scanHistory.observeLatest(), loading, error) { s, h, l, e ->
        DashboardUiState(s, h, l, e)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardUiState())

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            loading.value = true
            try {
                snapshot.value = c.deviceRepository.snapshot()
                error.value = null
            } catch (e: Exception) {
                error.value = "Could not read device information."
            } finally {
                loading.value = false
            }
        }
    }
}

// ---------------------------------------------------------------- Device monitor

data class MonitorUiState(val snapshot: DeviceSnapshot? = null, val autoRefresh: Boolean = false, val error: String? = null)

class MonitorViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(MonitorUiState())
    val state: StateFlow<MonitorUiState> = _state.asStateFlow()

    /** Polls only while auto-refresh is on AND the screen is STARTED (see MonitorScreen); never in the background. */
    private val poller = MonitorPoller(viewModelScope, POLL_MILLIS) { readSnapshot() }

    init { refresh() }

    private suspend fun readSnapshot() {
        try {
            val snap = c.deviceRepository.snapshot()
            _state.update { it.copy(snapshot = snap, error = null) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(error = "Could not read device information.") }
        }
    }

    fun refresh() {
        viewModelScope.launch { readSnapshot() }
    }

    fun setAutoRefresh(enabled: Boolean) {
        _state.update { it.copy(autoRefresh = enabled) }
        poller.setAutoRefresh(enabled)
    }

    /** Screen reached Lifecycle.State.STARTED: resume polling if auto-refresh is on. */
    fun onScreenStarted() = poller.setForeground(true)

    /** Screen left STARTED (app backgrounded or tab left): stop polling; the switch keeps its setting. */
    fun onScreenStopped() = poller.setForeground(false)

    private companion object { const val POLL_MILLIS = 3_000L }
}

// ---------------------------------------------------------------- Apps

data class AppsUiState(
    val loading: Boolean = true,
    val result: AppLoadResult? = null,
    val query: AppQuery = AppQuery(),
    val unusedDays: Int = 60,
    val error: String? = null,
) {
    val visible get() = result?.let { AppListOps.apply(it.apps, query) }.orEmpty()
}

class AppsViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(AppsUiState())
    val state: StateFlow<AppsUiState> = _state.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            try {
                val settings = c.settingsRepository.settings.first()
                val result = c.appRepository.loadApps(usageWindowDays = settings.unusedAppDays)
                _state.update { it.copy(loading = false, result = result, unusedDays = settings.unusedAppDays, error = null) }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = "Could not load applications.") }
            }
        }
    }

    fun setText(text: String) = _state.update { it.copy(query = it.query.copy(text = text)) }
    fun setFilter(filter: AppFilter) = _state.update { it.copy(query = it.query.copy(filter = filter)) }
    fun setSort(sort: AppSort) = _state.update { it.copy(query = it.query.copy(sort = sort)) }
}

// ---------------------------------------------------------------- Settings + cache

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val folders: List<AuthorizedFolder> = emptyList(),
    val cache: CacheInfo? = null,
    val cacheResult: CacheClearResult? = null,
    val message: String? = null,
    val deletionHistory: List<AuditEntry> = emptyList(),
)

class SettingsViewModel(private val c: AppContainer) : ViewModel() {
    private val cache = MutableStateFlow<CacheInfo?>(null)
    private val cacheResult = MutableStateFlow<CacheClearResult?>(null)
    private val message = MutableStateFlow<String?>(null)

    val state: StateFlow<SettingsUiState> = combine(
        c.settingsRepository.settings, c.folderRepository.folders, cache, cacheResult, message,
        c.auditHistory.observeRecent(HISTORY_SHOWN),
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        SettingsUiState(
            values[0] as AppSettings, values[1] as List<AuthorizedFolder>, values[2] as CacheInfo?,
            values[3] as CacheClearResult?, values[4] as String?, values[5] as List<AuditEntry>,
        )
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    init { refreshCache() }

    fun update(transform: (AppSettings) -> AppSettings) { viewModelScope.launch { c.settingsRepository.update(transform) } }

    fun addFolder(uri: String) {
        viewModelScope.launch {
            val added = c.folderRepository.add(uri, cleanupTarget = false)
            message.value = if (added == null) "That folder cannot be used. Pick a folder on device storage (not the storage root)." else null
        }
    }

    fun removeFolder(id: String) { viewModelScope.launch { c.folderRepository.remove(id) } }
    fun setCleanupTarget(id: String, enabled: Boolean) { viewModelScope.launch { c.folderRepository.setCleanupTarget(id, enabled) } }

    fun clearHistory() { viewModelScope.launch { c.scanHistory.clear(); message.value = "Scan history cleared." } }

    fun clearDeletionHistory() { viewModelScope.launch { c.auditHistory.clear(); message.value = "Deletion history cleared." } }

    fun refreshCache() { viewModelScope.launch { cache.value = runCatching { c.cacheRepository.ownCache() }.getOrNull() } }

    fun clearOwnCache() {
        viewModelScope.launch {
            val result = runCatching { c.cacheRepository.clearOwnCache() }.getOrNull()
            cacheResult.value = result
            cache.value = runCatching { c.cacheRepository.ownCache() }.getOrNull()
        }
    }

    fun dismissMessage() { message.value = null }
}

// ---------------------------------------------------------------- Factory

private const val HISTORY_SHOWN = 20

class ViewModelFactory(private val c: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when (modelClass) {
        DashboardViewModel::class.java -> DashboardViewModel(c)
        CleanerViewModel::class.java -> CleanerViewModel(c)
        StorageViewModel::class.java -> StorageViewModel(c)
        DuplicatesViewModel::class.java -> DuplicatesViewModel(c)
        AppsViewModel::class.java -> AppsViewModel(c)
        MonitorViewModel::class.java -> MonitorViewModel(c)
        SettingsViewModel::class.java -> SettingsViewModel(c)
        else -> throw IllegalArgumentException("Unknown ViewModel ${modelClass.name}")
    } as T
}
