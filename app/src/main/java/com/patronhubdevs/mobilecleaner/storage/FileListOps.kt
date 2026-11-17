package com.patronhubdevs.mobilecleaner.storage

import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import java.util.Locale

enum class SortKey { SIZE, NAME, DATE }

data class FileQuery(
    val text: String = "",
    val categories: Set<FileCategory> = emptySet(),
    val minSizeBytes: Long = 0L,
    val sortKey: SortKey = SortKey.SIZE,
    val ascending: Boolean = false,
)

object FileListOps {
    fun apply(items: Collection<FileItem>, query: FileQuery): List<FileItem> {
        val needle = query.text.trim().lowercase(Locale.ROOT)
        val filtered = items.filter { item ->
            !item.isDirectory &&
                (query.categories.isEmpty() || item.category in query.categories) &&
                item.effectiveSize >= query.minSizeBytes &&
                (needle.isEmpty() ||
                    item.name.lowercase(Locale.ROOT).contains(needle) ||
                    item.parentPath.lowercase(Locale.ROOT).contains(needle))
        }
        val byName = compareBy<FileItem> { it.name.lowercase(Locale.ROOT) }.thenBy { it.relativePath }
        val comparator: Comparator<FileItem> = when (query.sortKey) {
            SortKey.SIZE -> compareBy<FileItem> { it.effectiveSize }.then(byName)
            SortKey.NAME -> byName
            SortKey.DATE -> compareBy<FileItem> { it.lastModifiedMillis }.then(byName)
        }
        return filtered.sortedWith(if (query.ascending) comparator else comparator.reversed())
    }
}

data class FolderEntry(
    val name: String,
    val path: String,
    val isFolder: Boolean,
    val bytes: Long,
    val fileCount: Int,
)

object FolderAggregator {
    /**
     * Lists the immediate children of [basePath] ("" = storage root) with recursive totals,
     * computed purely from already-enumerated files. Largest first.
     */
    fun childrenOf(items: Collection<FileItem>, basePath: String = ""): List<FolderEntry> {
        val prefix = if (basePath.isEmpty()) "" else "$basePath/"
        val folderBytes = LinkedHashMap<String, Long>()
        val folderCounts = HashMap<String, Int>()
        val files = ArrayList<FolderEntry>()
        for (item in items) {
            if (item.isDirectory) continue
            val rel = item.relativePath
            if (!rel.startsWith(prefix)) continue
            val rest = rel.substring(prefix.length)
            if (rest.isEmpty()) continue
            val slash = rest.indexOf('/')
            if (slash < 0) {
                files.add(FolderEntry(rest, rel, false, item.effectiveSize, 1))
            } else {
                val folder = rest.substring(0, slash)
                folderBytes[folder] = (folderBytes[folder] ?: 0L) + item.effectiveSize
                folderCounts[folder] = (folderCounts[folder] ?: 0) + 1
            }
        }
        val folders = folderBytes.map { (name, bytes) ->
            FolderEntry(name, prefix + name, true, bytes, folderCounts.getValue(name))
        }
        return (folders + files).sortedWith(compareByDescending<FolderEntry> { it.bytes }.thenBy { it.name.lowercase(Locale.ROOT) })
    }
}
