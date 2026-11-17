package com.patronhubdevs.mobilecleaner.domain.model

/** Immutable multi-select state keyed by [FileItem.id]. */
data class ItemSelection(val ids: Set<String> = emptySet()) {
    val size: Int get() = ids.size

    fun contains(id: String): Boolean = id in ids
    fun toggle(id: String): ItemSelection = if (id in ids) copy(ids = ids - id) else copy(ids = ids + id)
    fun selectAll(all: Collection<String>): ItemSelection = copy(ids = ids + all)
    fun deselect(all: Collection<String>): ItemSelection = copy(ids = ids - all.toSet())
    fun clear(): ItemSelection = ItemSelection()
    fun retainOnly(valid: Set<String>): ItemSelection = copy(ids = ids intersect valid)

    fun selectedItems(items: Collection<FileItem>): List<FileItem> = items.filter { it.id in ids }
    fun selectedBytes(items: Collection<FileItem>): Long = items.sumOf { if (it.id in ids) it.effectiveSize else 0L }
}
