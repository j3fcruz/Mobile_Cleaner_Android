package com.patronhubdevs.mobilecleaner.domain.model

import kotlinx.coroutines.flow.Flow
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

data class ScanConfig(
    val largeFileThresholdBytes: Long = 100L * 1024 * 1024,
    val oldApkAgeDays: Int = 14,
    val oldDownloadAgeDays: Int = 90,
    val cleanupRootIds: Set<String> = emptySet(),
)

sealed interface ScanEvent {
    data class Progress(val scannedCount: Int, val currentName: String) : ScanEvent
    data class Completed(val report: ScanReport) : ScanEvent
}

data class ScanReport(
    val categories: Map<CleanerCategory, List<FileItem>>,
    val scannedCount: Int,
    val inaccessibleCount: Int,
    val failedSources: List<String>,
    val startedAtMillis: Long,
    val finishedAtMillis: Long,
    /** Why each listed item was suggested (item id -> short reason), shown next to its full path. */
    val reasons: Map<String, String> = emptyMap(),
) {
    val itemCount: Int get() = categories.values.sumOf { it.size }

    /**
     * Sum of sizes of the listed files (folders count as zero). Categories that need review are excluded:
     * they are not claimed as reclaimable space until the user selects individual files.
     */
    val reclaimableBytes: Long
        get() = categories.entries.sumOf { (category, list) -> if (category.needsReview) 0L else list.sumOf { it.effectiveSize } }

    /** Items that may be bulk-selected ("Select all"); review-only items are never included. */
    val bulkSelectableItems: List<FileItem>
        get() = categories.entries.filterNot { it.key.needsReview }.flatMap { it.value }

    val allItems: List<FileItem> get() = categories.values.flatten()

    /** Ids a category checkbox may select in bulk. Review-only categories yield nothing. */
    fun bulkSelectableIds(category: CleanerCategory): List<String> =
        if (category.needsReview) emptyList() else categories[category].orEmpty().map { it.id }

    fun bytesIn(category: CleanerCategory): Long = categories[category].orEmpty().sumOf { it.effectiveSize }

    fun without(removedIds: Set<String>): ScanReport =
        copy(
            categories = categories
                .mapValues { (_, items) -> items.filterNot { it.id in removedIds } }
                .filterValues { it.isNotEmpty() },
        )
}

/** Thread-safe collector for problems met while enumerating. Never stores file names. */
class ScanDiagnostics {
    private val inaccessible = AtomicInteger(0)
    private val failedSourceLabels = CopyOnWriteArrayList<String>()

    val inaccessibleCount: Int get() = inaccessible.get()
    val failedSources: List<String> get() = failedSourceLabels.toList()

    fun recordInaccessible() {
        inaccessible.incrementAndGet()
    }

    fun recordSourceFailure(label: String) {
        failedSourceLabels.add(label)
    }
}

/** A source of files (MediaStore, an authorized SAF tree, ...). */
interface FileEnumerator {
    val label: String
    fun enumerate(diagnostics: ScanDiagnostics): Flow<FileItem>
}
