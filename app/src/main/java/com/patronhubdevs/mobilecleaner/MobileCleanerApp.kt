package com.patronhubdevs.mobilecleaner

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.patronhubdevs.mobilecleaner.appmanager.AppRepositoryImpl
import com.patronhubdevs.mobilecleaner.cleaner.AndroidDeletion
import com.patronhubdevs.mobilecleaner.cleaner.AuditHistoryRepository
import com.patronhubdevs.mobilecleaner.cleaner.DeletionConsentSource
import com.patronhubdevs.mobilecleaner.data.RoomAuditHistoryRepository
import com.patronhubdevs.mobilecleaner.data.RoomHashCache
import com.patronhubdevs.mobilecleaner.data.db.MIGRATION_1_2
import com.patronhubdevs.mobilecleaner.duplicates.CachingContentHasher
import com.patronhubdevs.mobilecleaner.duplicates.DuplicateRevalidator
import com.patronhubdevs.mobilecleaner.duplicates.HashCache
import com.patronhubdevs.mobilecleaner.cleaner.CacheRepositoryImpl
import com.patronhubdevs.mobilecleaner.cleaner.CleanupExecutor
import com.patronhubdevs.mobilecleaner.cleaner.DeletionPlanner
import com.patronhubdevs.mobilecleaner.cleaner.FilePendingDeletionStore
import com.patronhubdevs.mobilecleaner.cleaner.IoPendingDeletionStore
import com.patronhubdevs.mobilecleaner.cleaner.PendingDeletionStore
import com.patronhubdevs.mobilecleaner.data.RoomFolderRepository
import com.patronhubdevs.mobilecleaner.data.RoomScanHistoryRepository
import com.patronhubdevs.mobilecleaner.data.SystemPermissionState
import com.patronhubdevs.mobilecleaner.data.db.AppDatabase
import com.patronhubdevs.mobilecleaner.domain.repository.AppRepository
import com.patronhubdevs.mobilecleaner.domain.repository.CacheRepository
import com.patronhubdevs.mobilecleaner.domain.repository.DeviceRepository
import com.patronhubdevs.mobilecleaner.domain.repository.FileSourceProvider
import com.patronhubdevs.mobilecleaner.domain.repository.FolderRepository
import com.patronhubdevs.mobilecleaner.domain.repository.PermissionStateProvider
import com.patronhubdevs.mobilecleaner.domain.repository.ScanHistoryRepository
import com.patronhubdevs.mobilecleaner.domain.repository.SettingsRepository
import com.patronhubdevs.mobilecleaner.duplicates.ContentHasherImpl
import com.patronhubdevs.mobilecleaner.duplicates.DuplicateDetector
import com.patronhubdevs.mobilecleaner.monitor.DeviceRepositoryImpl
import com.patronhubdevs.mobilecleaner.scanner.ScanEngine
import com.patronhubdevs.mobilecleaner.settings.SharedPrefsSettingsRepository
import com.patronhubdevs.mobilecleaner.storage.FileIndexer
import com.patronhubdevs.mobilecleaner.storage.FileSourceProviderImpl

class MobileCleanerApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Manual dependency injection: small graph, no framework, trivially testable. */
class AppContainer(context: Context) {
    private val app = context.applicationContext

    private val database: AppDatabase by lazy {
        Room.databaseBuilder(app, AppDatabase::class.java, "mobile_cleaner.db")
            .addMigrations(MIGRATION_1_2)
            .build()
    }

    val settingsRepository: SettingsRepository by lazy { SharedPrefsSettingsRepository(app) }
    val folderRepository: FolderRepository by lazy { RoomFolderRepository(app, database.folderDao()) }
    val scanHistory: ScanHistoryRepository by lazy { RoomScanHistoryRepository(database.scanSummaryDao()) }
    val permissionState: PermissionStateProvider by lazy { SystemPermissionState(app) }
    val fileSources: FileSourceProvider by lazy { FileSourceProviderImpl(app, folderRepository, permissionState) }
    val fileIndexer: FileIndexer by lazy { FileIndexer(fileSources) }
    val deviceRepository: DeviceRepository by lazy { DeviceRepositoryImpl(app) }
    val appRepository: AppRepository by lazy { AppRepositoryImpl(app) }
    val cacheRepository: CacheRepository by lazy { CacheRepositoryImpl(app) }

    val scanEngine: ScanEngine by lazy { ScanEngine() }
    val deletionPlanner: DeletionPlanner by lazy { DeletionPlanner() }
    private val androidDeletion: AndroidDeletion by lazy { AndroidDeletion(app) }

    val auditHistory: AuditHistoryRepository by lazy { RoomAuditHistoryRepository(database.auditDao()) }
    val hashCache: HashCache by lazy { RoomHashCache(database.hashCacheDao()) }
    val deletionConsent: DeletionConsentSource get() = androidDeletion.consent

    /** In-flight deletions per screen; private app storage, never backed up, never uploaded. */
    fun pendingDeletionStore(operation: String): PendingDeletionStore =
        IoPendingDeletionStore(FilePendingDeletionStore(java.io.File(app.noBackupFilesDir, "pending-deletion-$operation.txt")))

    /** Re-checks size / modification time immediately before every delete. */
    val cleanupExecutor: CleanupExecutor by lazy { CleanupExecutor(androidDeletion.deleter, stats = androidDeletion.stats) }

    /** Scan-time hashing may reuse cached hashes; deletion-time revalidation never does. */
    val duplicateDetector: DuplicateDetector by lazy {
        DuplicateDetector(CachingContentHasher(ContentHasherImpl(app, androidDeletion.stats), hashCache))
    }
    val duplicateRevalidator: DuplicateRevalidator by lazy { DuplicateRevalidator(ContentHasherImpl(app, androidDeletion.stats)) }
}
