package com.patronhubdevs.mobilecleaner.duplicates

import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Returns the SHA-256 of a file's content, or null when it cannot be read. */
fun interface ContentHasher {
    suspend fun sha256(item: FileItem): String?
}

data class DuplicateGroup(
    val key: String,
    val sizeBytes: Long,
    val sha256: String,
    val files: List<FileItem>,
) {
    /** Space freed if every copy but one is removed. */
    val reclaimableBytes: Long get() = sizeBytes * (files.size - 1)
}

sealed interface DuplicateEvent {
    data class Progress(val hashed: Int, val total: Int) : DuplicateEvent
    data class Completed(
        val groups: List<DuplicateGroup>,
        val unreadableCount: Int,
        val hashedCount: Int,
        /** Files excluded because they changed since the scan or while being hashed. */
        val modifiedCount: Int = 0,
    ) : DuplicateEvent
}

/**
 * Size is the cheap pre-filter: only files that share a size with at least one other file are
 * ever read. Those are hashed with SHA-256 in bounded parallelism and grouped by (size, hash).
 */
class DuplicateDetector(
    private val hasher: ContentHasher,
    private val concurrency: Int = 4,
) {
    init {
        require(concurrency >= 1) { "concurrency must be >= 1" }
    }

    fun find(items: Collection<FileItem>, categories: Set<FileCategory> = emptySet()): Flow<DuplicateEvent> = channelFlow {
        val candidates = items.asSequence()
            .filter { !it.isDirectory && it.sizeBytes > 0 && (categories.isEmpty() || it.category in categories) }
            .distinctBy { it.dedupeKey }
            .toList()
        val sizeGroups = candidates.groupBy { it.sizeBytes }.values.filter { it.size > 1 }
        val toHash = sizeGroups.flatten()
        val total = toHash.size

        if (total == 0) {
            send(DuplicateEvent.Completed(emptyList(), 0, 0))
            return@channelFlow
        }

        val semaphore = Semaphore(concurrency)
        val done = AtomicInteger(0)
        val unreadable = AtomicInteger(0)
        val modified = AtomicInteger(0)
        val hashes = ConcurrentHashMap<String, String>()

        coroutineScope {
            for (item in toHash) {
                launch {
                    semaphore.withPermit {
                        val hash = try {
                            hasher.sha256(item)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: FileModifiedException) {
                            modified.incrementAndGet()
                            return@withPermit
                        } catch (_: Exception) {
                            null
                        }
                        if (hash == null) unreadable.incrementAndGet() else hashes[item.id] = hash
                    }
                    val n = done.incrementAndGet()
                    if (n % PROGRESS_STEP == 0 || n == total) send(DuplicateEvent.Progress(n, total))
                }
            }
        }

        val groups = sizeGroups.flatMap { sameSize ->
            sameSize
                .filter { hashes.containsKey(it.id) }
                .groupBy { hashes.getValue(it.id) }
                .filter { it.value.size > 1 }
                .map { (hash, files) ->
                    DuplicateGroup(
                        key = "${files.first().sizeBytes}:$hash",
                        sizeBytes = files.first().sizeBytes,
                        sha256 = hash,
                        files = files.sortedBy { it.relativePath.lowercase() },
                    )
                }
        }.sortedWith(compareByDescending<DuplicateGroup> { it.reclaimableBytes }.thenBy { it.key })

        send(DuplicateEvent.Completed(groups, unreadable.get(), total - unreadable.get() - modified.get(), modified.get()))
    }.flowOn(Dispatchers.Default)

    private companion object {
        const val PROGRESS_STEP = 5
    }
}
