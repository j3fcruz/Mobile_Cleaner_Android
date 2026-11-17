package com.patronhubdevs.mobilecleaner

import com.patronhubdevs.mobilecleaner.cleaner.DeleteOutcome
import com.patronhubdevs.mobilecleaner.cleaner.FailureReason
import com.patronhubdevs.mobilecleaner.cleaner.FileDeleter
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import com.patronhubdevs.mobilecleaner.storage.FileCategorizer

const val DAY = 24L * 60 * 60 * 1000
const val NOW = 1_800_000_000_000L

fun fileItem(
    path: String,
    size: Long = 100L,
    modified: Long = NOW - 200 * DAY,
    isDir: Boolean = false,
    children: Int? = null,
    source: FileSource = FileSource.MEDIA_STORE,
    mime: String? = null,
    root: String? = null,
    tree: String? = if (source == FileSource.SAF) "content://tree/test" else null,
    id: String = "id:$path",
): FileItem {
    val name = path.substringAfterLast('/')
    return FileItem(
        id = id,
        uri = "content://test/$path",
        name = name,
        parentPath = path.substringBeforeLast('/', ""),
        relativePath = path,
        sizeBytes = if (isDir) 0L else size,
        lastModifiedMillis = modified,
        mimeType = mime,
        isDirectory = isDir,
        childCount = if (isDir) (children ?: 0) else null,
        source = source,
        category = FileCategorizer.categorize(name, mime),
        rootId = root,
        treeUri = tree,
    )
}

/** In-memory deleter. [lies] simulates a provider that reports success but keeps the file. */
class FakeDeleter(
    private val outcomes: Map<String, DeleteOutcome> = emptyMap(),
    private val lies: Set<String> = emptySet(),
    private val throwing: Set<String> = emptySet(),
    existing: Collection<FileItem> = emptyList(),
) : FileDeleter {
    val existingIds: MutableSet<String> = existing.mapTo(HashSet()) { it.id }
    val deleteCalls = mutableListOf<String>()

    override suspend fun delete(item: FileItem): DeleteOutcome {
        deleteCalls.add(item.id)
        if (item.id in throwing) throw IllegalStateException("boom")
        val outcome = outcomes[item.id] ?: DeleteOutcome.Deleted
        if (outcome == DeleteOutcome.Deleted) {
            if (item.id !in existingIds) return DeleteOutcome.Failed(FailureReason.NOT_FOUND)
            if (item.id !in lies) existingIds.remove(item.id)
        }
        return outcome
    }

    override suspend fun exists(item: FileItem): Boolean = item.id in existingIds
}
