package com.patronhubdevs.mobilecleaner.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.patronhubdevs.mobilecleaner.cleaner.AuditEntry
import com.patronhubdevs.mobilecleaner.cleaner.AuditHistoryRepository
import com.patronhubdevs.mobilecleaner.cleaner.AuditOutcome
import com.patronhubdevs.mobilecleaner.data.db.DeletionAuditDao
import com.patronhubdevs.mobilecleaner.data.db.DeletionAuditEntity
import com.patronhubdevs.mobilecleaner.data.db.HashCacheDao
import com.patronhubdevs.mobilecleaner.data.db.HashCacheEntity
import com.patronhubdevs.mobilecleaner.duplicates.HashCache
import com.patronhubdevs.mobilecleaner.data.db.FolderDao
import com.patronhubdevs.mobilecleaner.data.db.FolderEntity
import com.patronhubdevs.mobilecleaner.data.db.ScanSummaryDao
import com.patronhubdevs.mobilecleaner.data.db.ScanSummaryEntity
import com.patronhubdevs.mobilecleaner.domain.model.AuthorizedFolder
import com.patronhubdevs.mobilecleaner.domain.model.CategorySummaryCodec
import com.patronhubdevs.mobilecleaner.domain.model.ScanSummary
import com.patronhubdevs.mobilecleaner.domain.repository.FolderRepository
import com.patronhubdevs.mobilecleaner.domain.repository.ScanHistoryRepository
import com.patronhubdevs.mobilecleaner.permissions.MediaAccessLevel
import com.patronhubdevs.mobilecleaner.permissions.PermissionStateProviderImpl
import com.patronhubdevs.mobilecleaner.storage.SafSupport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID

class RoomFolderRepository(
    private val context: Context,
    private val dao: FolderDao,
) : FolderRepository {
    private val resolver get() = context.contentResolver

    override val folders: Flow<List<AuthorizedFolder>> = dao.observeAll().map { list -> list.map(::toModel) }

    override suspend fun current(): List<AuthorizedFolder> = withContext(Dispatchers.IO) { dao.getAll().map(::toModel) }

    override suspend fun add(uri: String, cleanupTarget: Boolean): AuthorizedFolder? = withContext(Dispatchers.IO) {
        val parsed = Uri.parse(uri)
        if (!SafSupport.isSupportedTree(parsed)) return@withContext null
        try {
            resolver.takePersistableUriPermission(
                parsed,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (_: SecurityException) {
            return@withContext null
        }
        val name = runCatching { DocumentFile.fromTreeUri(context, parsed)?.name }.getOrNull()
            ?: SafSupport.relativePathOf(SafSupport.treeDocumentId(parsed)).substringAfterLast('/').ifBlank { "Folder" }
        val entity = FolderEntity(
            id = UUID.nameUUIDFromBytes(uri.toByteArray()).toString(),
            uri = uri,
            displayName = name,
            isCleanupTarget = cleanupTarget,
            addedAtMillis = System.currentTimeMillis(),
        )
        dao.upsert(entity)
        toModel(entity)
    }

    override suspend fun remove(id: String) = withContext(Dispatchers.IO) {
        val entity = dao.getAll().firstOrNull { it.id == id }
        dao.delete(id)
        if (entity != null) {
            // Give the permission back to Android so the system "granted folders" list stays accurate.
            runCatching {
                resolver.releasePersistableUriPermission(
                    Uri.parse(entity.uri),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        Unit
    }

    override suspend fun setCleanupTarget(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        dao.setCleanupTarget(id, enabled)
    }

    private fun toModel(e: FolderEntity): AuthorizedFolder = AuthorizedFolder(
        id = e.id,
        uri = e.uri,
        displayName = e.displayName,
        isCleanupTarget = e.isCleanupTarget,
        addedAtMillis = e.addedAtMillis,
        accessible = SafSupport.hasPersistedAccess(resolver, e.uri, needWrite = false),
    )
}

class RoomScanHistoryRepository(private val dao: ScanSummaryDao) : ScanHistoryRepository {
    override fun observeLatest(): Flow<ScanSummary?> = dao.observeLatest().map { it?.toModel() }

    override suspend fun record(summary: ScanSummary) = withContext(Dispatchers.IO) {
        dao.insert(
            ScanSummaryEntity(
                finishedAtMillis = summary.finishedAtMillis,
                durationMillis = summary.durationMillis,
                scannedCount = summary.scannedCount,
                inaccessibleCount = summary.inaccessibleCount,
                itemCount = summary.itemCount,
                reclaimableBytes = summary.reclaimableBytes,
                categories = CategorySummaryCodec.encode(summary.categories),
            ),
        )
        dao.trim(KEEP)
    }

    override suspend fun clear() = withContext(Dispatchers.IO) { dao.clear() }

    private fun ScanSummaryEntity.toModel() = ScanSummary(
        finishedAtMillis = finishedAtMillis,
        durationMillis = durationMillis,
        scannedCount = scannedCount,
        inaccessibleCount = inaccessibleCount,
        itemCount = itemCount,
        reclaimableBytes = reclaimableBytes,
        categories = CategorySummaryCodec.decode(categories),
    )

    private companion object {
        const val KEEP = 20
    }
}

class SystemPermissionState(context: Context) : com.patronhubdevs.mobilecleaner.domain.repository.PermissionStateProvider {
    private val delegate = PermissionStateProviderImpl(context)
    override fun mediaAccess(): MediaAccessLevel = delegate.mediaAccess()
    override fun granted(): Set<String> = delegate.granted()
}

class RoomAuditHistoryRepository(private val dao: DeletionAuditDao) : AuditHistoryRepository {
    override fun observeRecent(limit: Int): Flow<List<AuditEntry>> =
        dao.observeRecent(limit).map { rows ->
            rows.map {
                AuditEntry(
                    it.timestampMillis, it.operation, it.name, it.relativePath, it.sizeBytes,
                    runCatching { AuditOutcome.valueOf(it.outcome) }.getOrDefault(AuditOutcome.FAILED), it.reason,
                )
            }
        }

    override suspend fun record(entries: List<AuditEntry>) = withContext(Dispatchers.IO) {
        if (entries.isEmpty()) return@withContext
        dao.insertAll(
            entries.map {
                DeletionAuditEntity(
                    timestampMillis = it.timestampMillis, operation = it.operation, name = it.name,
                    relativePath = it.relativePath, sizeBytes = it.sizeBytes, outcome = it.outcome.name, reason = it.reason,
                )
            },
        )
        dao.trim(KEEP)
    }

    override suspend fun clear() = withContext(Dispatchers.IO) { dao.clear() }

    private companion object {
        const val KEEP = 1000
    }
}

class RoomHashCache(private val dao: HashCacheDao, private val clock: () -> Long = { System.currentTimeMillis() }) : HashCache {
    override suspend fun get(uri: String, sizeBytes: Long, lastModifiedMillis: Long): String? = withContext(Dispatchers.IO) {
        dao.get(uri)?.takeIf { it.sizeBytes == sizeBytes && it.lastModifiedMillis == lastModifiedMillis }?.sha256
    }

    override suspend fun put(uri: String, sizeBytes: Long, lastModifiedMillis: Long, sha256: String) = withContext(Dispatchers.IO) {
        dao.put(HashCacheEntity(uri, sizeBytes, lastModifiedMillis, sha256, clock()))
    }

    override suspend fun prune(olderThanMillis: Long) = withContext(Dispatchers.IO) { dao.prune(olderThanMillis) }
}
