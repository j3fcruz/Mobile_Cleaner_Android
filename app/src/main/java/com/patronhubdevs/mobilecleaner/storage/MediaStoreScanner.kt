package com.patronhubdevs.mobilecleaner.storage

import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import com.patronhubdevs.mobilecleaner.domain.model.ScanDiagnostics
import com.patronhubdevs.mobilecleaner.domain.model.UNKNOWN_SIZE
import com.patronhubdevs.mobilecleaner.security.PathGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** One raw MediaStore row. Nullable columns stay nullable so "unknown" is never turned into 0. */
data class MediaRow(
    val id: Long,
    val name: String?,
    /** API 29+: RELATIVE_PATH ("DCIM/Camera/"); API 26-28: absolute DATA path. */
    val path: String?,
    val sizeBytes: Long?,
    val modifiedSeconds: Long?,
    val mime: String?,
)

sealed interface MediaPage {
    data class Rows(val rows: List<MediaRow>) : MediaPage
    data class Failed(val reason: String) : MediaPage
}

/** One queryable MediaStore collection (images, video, audio, or non-media files). */
interface MediaCollection {
    val label: String

    /** False when the permission this collection needs is missing: it is then reported as NOT scanned. */
    fun isReadable(): Boolean

    /** Keyset pagination: rows with _id greater than [afterId], ascending, at most [limit]. */
    fun page(afterId: Long, limit: Int): MediaPage

    /** Null when the row is unusable (no name, unsafe path, stale file). */
    fun toItem(row: MediaRow): FileItem?
}

/**
 * Walks collections page by page. Cancellation is honoured between rows and pages.
 * Rows that cannot be turned into a valid item, collections without permission and failed queries
 * are all recorded in [ScanDiagnostics]; none of them is ever reported as successfully scanned.
 */
class MediaStoreScanner(private val pageSize: Int = 500) {
    init {
        require(pageSize >= 1) { "pageSize must be >= 1" }
    }

    fun scan(collections: List<MediaCollection>, diagnostics: ScanDiagnostics): Flow<FileItem> = flow {
        for (collection in collections) {
            currentCoroutineContext().ensureActive()
            if (!collection.isReadable()) {
                diagnostics.recordSourceFailure("${collection.label} (no permission)")
                continue
            }
            var afterId = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val page: MediaPage = try {
                    collection.page(afterId, pageSize)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SecurityException) {
                    MediaPage.Failed("permission denied")
                } catch (e: Exception) {
                    MediaPage.Failed(e.javaClass.simpleName)
                }
                if (page is MediaPage.Failed) {
                    diagnostics.recordSourceFailure("${collection.label} (query failed)")
                    break
                }
                val received = (page as MediaPage.Rows).rows
                if (received.isEmpty()) break
                // Keyset contract: only rows beyond the cursor are new. Anything else is a misbehaving
                // source and must never be emitted twice.
                val rows = received.filter { it.id > afterId }
                if (rows.isEmpty()) {
                    diagnostics.recordSourceFailure("${collection.label} (pagination stalled)")
                    break
                }
                var highest = afterId
                for (row in rows) {
                    currentCoroutineContext().ensureActive()
                    if (row.id > highest) highest = row.id
                    val item = collection.toItem(row)
                    if (item == null) diagnostics.recordInaccessible() else emit(item)
                }
                afterId = highest
                if (received.size < pageSize) break
            }
        }
    }
}

/** API-aware conversion of rows to [FileItem]. Pure so API 26-28 / 29+ differences are unit-tested. */
class MediaRowMapper(
    private val collectionUri: String,
    private val sdkInt: Int,
    private val primaryRootPrefix: String,
    private val forcedCategory: FileCategory? = null,
    /** Only used below API 29, where DATA is a real path: stale rows (file gone) are dropped. */
    private val fileExists: (String) -> Boolean = { true },
) {
    fun map(row: MediaRow): FileItem? {
        val name = row.name
        if (name.isNullOrBlank() || !PathGuard.isSafeFileName(name)) return null
        val raw = row.path ?: return null

        val relative: String = if (sdkInt >= 29) {
            PathGuard.normalizeRelative(raw + name)
        } else {
            if (!fileExists(raw)) return null
            when {
                raw.startsWith(primaryRootPrefix) -> PathGuard.normalizeRelative(raw.removePrefix(primaryRootPrefix))
                raw.startsWith("/storage/") -> PathGuard.normalizeRelative(raw.split('/').drop(3).joinToString("/"))
                else -> null
            }
        } ?: return null
        if (relative.isEmpty()) return null

        val categorized = FileCategorizer.categorize(name, row.mime)
        val category = if (categorized == FileCategory.OTHER && forcedCategory != null) forcedCategory else categorized
        return FileItem(
            id = "ms:${row.id}",
            uri = "${collectionUri.trimEnd('/')}/${row.id}",
            name = name,
            parentPath = relative.substringBeforeLast('/', ""),
            relativePath = relative,
            sizeBytes = row.sizeBytes ?: UNKNOWN_SIZE,
            lastModifiedMillis = (row.modifiedSeconds ?: 0L) * 1000L,
            mimeType = row.mime,
            isDirectory = false,
            childCount = null,
            source = FileSource.MEDIA_STORE,
            category = category,
        )
    }
}
