package com.patronhubdevs.mobilecleaner.duplicates

import com.patronhubdevs.mobilecleaner.cleaner.ChangeDetector
import com.patronhubdevs.mobilecleaner.cleaner.CleanupFailure
import com.patronhubdevs.mobilecleaner.cleaner.FileStatProvider
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.InputStream

/** The file was modified (or deleted) while / since it was being examined, so its hash cannot be trusted. */
class FileModifiedException(message: String) : Exception(message)

/**
 * Streams a file through SHA-256 in 64 KiB blocks (constant memory, cancellable) and refuses to
 * return a hash when the file changed since the scan or while it was being read.
 */
class StreamHasher(
    private val open: suspend (FileItem) -> InputStream?,
    private val stats: FileStatProvider? = null,
) : ContentHasher {
    override suspend fun sha256(item: FileItem): String? {
        val before = stats?.stat(item)
        if (before != null) {
            if (!before.exists) return null
            if (ChangeDetector.changedSinceScan(item, before)) throw FileModifiedException("changed since scan")
        }
        val stream = open(item) ?: return null
        val hash = stream.use { Sha256.hash(BufferedInputStream(it, BLOCK)) }
        currentCoroutineContext().ensureActive()
        val after = stats?.stat(item)
        if (before != null && after != null && ChangeDetector.changedBetween(before, after)) {
            throw FileModifiedException("changed while hashing")
        }
        return hash
    }

    private companion object { const val BLOCK = 64 * 1024 }
}

/** Persistent hash cache keyed by file identity plus size and modification time. */
interface HashCache {
    suspend fun get(uri: String, sizeBytes: Long, lastModifiedMillis: Long): String?
    suspend fun put(uri: String, sizeBytes: Long, lastModifiedMillis: Long, sha256: String)
    suspend fun prune(olderThanMillis: Long)
}

/**
 * Reuses a stored hash only when size AND modification time still match what the scan saw.
 * Files without a reliable modification time are never cached, because nothing could prove
 * the cached hash still describes the content.
 */
class CachingContentHasher(
    private val delegate: ContentHasher,
    private val cache: HashCache,
) : ContentHasher {
    override suspend fun sha256(item: FileItem): String? {
        val cacheable = item.sizeKnown && item.lastModifiedMillis > 0
        if (cacheable) {
            val hit = try { cache.get(item.uri, item.sizeBytes, item.lastModifiedMillis) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (hit != null) return hit
        }
        val hash = delegate.sha256(item) ?: return null
        if (cacheable) {
            try { cache.put(item.uri, item.sizeBytes, item.lastModifiedMillis, hash) } catch (e: CancellationException) { throw e } catch (_: Exception) { /* cache is best-effort */ }
        }
        return hash
    }
}

data class RevalidationResult(val validated: List<FileItem>, val rejected: List<CleanupFailure>)

/**
 * Last check before duplicate files are deleted. Uses an UNCACHED hasher: every selected copy and the
 * preserved copy are hashed again and must still match the group's SHA-256. Anything missing, unreadable,
 * modified or different is rejected; if the preserved copy fails, the whole group is rejected so the
 * last good copy is never put at risk.
 */
class DuplicateRevalidator(private val freshHasher: ContentHasher) {
    suspend fun revalidate(groups: List<DuplicateGroup>, selection: DuplicateSelection): RevalidationResult {
        val validated = ArrayList<FileItem>()
        val rejected = ArrayList<CleanupFailure>()
        for (group in groups) {
            val selected = selection.selectedItems(listOf(group))
            if (selected.isEmpty()) continue
            currentCoroutineContext().ensureActive()

            val keeperId = selection.keeperId(group)
            val keeper = group.files.first { it.id == keeperId }
            val keeperProblem = problem(keeper, group.sha256)
            if (keeperProblem != null) {
                selected.forEach { rejected.add(CleanupFailure(it, "Preserved copy could not be verified ($keeperProblem)")) }
                continue
            }
            for (file in selected) {
                currentCoroutineContext().ensureActive()
                val p = problem(file, group.sha256)
                if (p == null) validated.add(file) else rejected.add(CleanupFailure(file, p.replaceFirstChar { it.uppercase() }))
            }
        }
        return RevalidationResult(validated, rejected)
    }

    private suspend fun problem(file: FileItem, expected: String): String? = try {
        when (freshHasher.sha256(file)) {
            null -> "file cannot be read"
            expected -> null
            else -> "content differs from the scanned copy"
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: FileModifiedException) {
        "file was modified"
    } catch (_: Exception) {
        "file cannot be read"
    }
}
