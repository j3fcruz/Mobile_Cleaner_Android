package com.patronhubdevs.mobilecleaner.duplicates

import com.patronhubdevs.mobilecleaner.domain.model.FileItem

/**
 * Selection state for duplicate groups. Invariants (enforced here, not only in the UI):
 * - every group keeps one "keeper" that can never be selected for deletion;
 * - therefore at least one copy per group always survives.
 */
data class DuplicateSelection(
    private val keepers: Map<String, String> = emptyMap(),
    val selectedIds: Set<String> = emptySet(),
) {
    fun keeperId(group: DuplicateGroup): String = keepers[group.key]?.takeIf { id -> group.files.any { it.id == id } }
        ?: defaultKeeper(group).id

    fun isSelected(id: String): Boolean = id in selectedIds

    /** Toggles a file. Refuses (returns this) when the file is the keeper. */
    fun toggle(group: DuplicateGroup, fileId: String): DuplicateSelection {
        if (group.files.none { it.id == fileId }) return this
        if (fileId == keeperId(group)) return this
        return if (fileId in selectedIds) copy(selectedIds = selectedIds - fileId) else copy(selectedIds = selectedIds + fileId)
    }

    /** Chooses which copy is preserved; it is removed from the selection if it was selected. */
    fun setKeeper(group: DuplicateGroup, fileId: String): DuplicateSelection {
        if (group.files.none { it.id == fileId }) return this
        return copy(keepers = keepers + (group.key to fileId), selectedIds = selectedIds - fileId)
    }

    fun selectAllExceptKeeper(group: DuplicateGroup): DuplicateSelection {
        val keeper = keeperId(group)
        return copy(selectedIds = selectedIds + group.files.map { it.id }.filter { it != keeper })
    }

    fun clearGroup(group: DuplicateGroup): DuplicateSelection =
        copy(selectedIds = selectedIds - group.files.map { it.id }.toSet())

    fun clear(): DuplicateSelection = copy(selectedIds = emptySet())

    fun selectedItems(groups: List<DuplicateGroup>): List<FileItem> {
        val result = ArrayList<FileItem>()
        for (group in groups) {
            val keeper = keeperId(group)
            for (file in group.files) {
                if (file.id in selectedIds && file.id != keeper) result.add(file)
            }
        }
        return result
    }

    fun selectedBytes(groups: List<DuplicateGroup>): Long = selectedItems(groups).sumOf { it.effectiveSize }

    /** Drops state for files that no longer exist (e.g. after deletion). */
    fun retainOnly(groups: List<DuplicateGroup>): DuplicateSelection {
        val valid = groups.flatMap { g -> g.files.map { it.id } }.toSet()
        return copy(selectedIds = selectedIds intersect valid)
    }

    companion object {
        /** Prefers the oldest known modification time, then the shortest path, then id. */
        fun defaultKeeper(group: DuplicateGroup): FileItem =
            group.files.sortedWith(
                compareBy<FileItem> { if (it.lastModifiedMillis > 0) it.lastModifiedMillis else Long.MAX_VALUE }
                    .thenBy { it.relativePath.length }
                    .thenBy { it.id },
            ).first()
    }
}
