package com.patronhubdevs.mobilecleaner.domain.repository

import com.patronhubdevs.mobilecleaner.domain.model.AppLoadResult
import com.patronhubdevs.mobilecleaner.domain.model.AppSettings
import com.patronhubdevs.mobilecleaner.domain.model.AuthorizedFolder
import com.patronhubdevs.mobilecleaner.domain.model.CacheClearResult
import com.patronhubdevs.mobilecleaner.domain.model.CacheInfo
import com.patronhubdevs.mobilecleaner.domain.model.DeviceSnapshot
import com.patronhubdevs.mobilecleaner.domain.model.FileEnumerator
import com.patronhubdevs.mobilecleaner.domain.model.ScanSummary
import com.patronhubdevs.mobilecleaner.permissions.MediaAccessLevel
import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun update(transform: (AppSettings) -> AppSettings)
}

interface FolderRepository {
    val folders: Flow<List<AuthorizedFolder>>

    /**
     * Persists the SAF grant. Returns null when the folder is unsupported (not on shared device
     * storage, or the storage root) or Android refused to persist the permission.
     */
    suspend fun add(uri: String, cleanupTarget: Boolean): AuthorizedFolder?
    suspend fun remove(id: String)
    suspend fun setCleanupTarget(id: String, enabled: Boolean)
    suspend fun current(): List<AuthorizedFolder>
}

interface FileSourceProvider {
    /** Enumerators for everything this app may currently read (MediaStore + accessible folders). */
    suspend fun enumerators(): List<FileEnumerator>
}

interface ScanHistoryRepository {
    fun observeLatest(): Flow<ScanSummary?>
    suspend fun record(summary: ScanSummary)
    suspend fun clear()
}

interface DeviceRepository {
    suspend fun snapshot(): DeviceSnapshot
}

interface AppRepository {
    suspend fun loadApps(usageWindowDays: Int): AppLoadResult
    fun isUsageAccessGranted(): Boolean
}

interface CacheRepository {
    suspend fun ownCache(): CacheInfo
    suspend fun clearOwnCache(): CacheClearResult
}

interface PermissionStateProvider {
    fun mediaAccess(): MediaAccessLevel

    /** Runtime storage/media permissions currently granted (re-read on every call, so revocation is seen). */
    fun granted(): Set<String>
}
