package com.patronhubdevs.mobilecleaner.scanner

import com.patronhubdevs.mobilecleaner.domain.model.CleanerCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileEnumerator
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.ScanConfig
import com.patronhubdevs.mobilecleaner.domain.model.ScanDiagnostics
import com.patronhubdevs.mobilecleaner.domain.model.ScanEvent
import com.patronhubdevs.mobilecleaner.domain.model.ScanReport
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow

/**
 * Streams every enumerator, classifies files and emits progress. A failing source is recorded
 * and skipped; it never aborts the whole scan.
 */
class ScanEngine(
    private val classifier: CleanerClassifier = CleanerClassifier(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    fun scan(enumerators: List<FileEnumerator>, config: ScanConfig): Flow<ScanEvent> = flow {
        val started = clock()
        val diagnostics = ScanDiagnostics()
        val buckets = LinkedHashMap<CleanerCategory, MutableList<FileItem>>()
        val seen = HashSet<String>()
        val reasons = HashMap<String, String>()
        var scanned = 0

        for (enumerator in enumerators) {
            currentCoroutineContext().ensureActive()
            enumerator.enumerate(diagnostics)
                .catch { diagnostics.recordSourceFailure(enumerator.label) }
                .collect { item ->
                    if (!seen.add(item.dedupeKey)) return@collect
                    scanned++
                    classifier.classifyWithReason(item, started, config)?.let { c ->
                        buckets.getOrPut(c.category) { mutableListOf() }.add(item)
                        reasons[item.id] = c.reason
                    }
                    if (scanned % PROGRESS_STEP == 0) emit(ScanEvent.Progress(scanned, item.name))
                }
        }

        val sorted = CleanerCategory.entries
            .filter { buckets.containsKey(it) }
            .associateWith { category ->
                val list = buckets.getValue(category)
                if (category == CleanerCategory.EMPTY_DIRECTORY) list.sortedBy { it.relativePath.lowercase() }
                else list.sortedWith(compareByDescending<FileItem> { it.effectiveSize }.thenBy { it.name.lowercase() })
            }

        emit(
            ScanEvent.Completed(
                ScanReport(
                    categories = sorted,
                    scannedCount = scanned,
                    inaccessibleCount = diagnostics.inaccessibleCount,
                    failedSources = diagnostics.failedSources,
                    startedAtMillis = started,
                    finishedAtMillis = clock(),
                    reasons = reasons,
                ),
            ),
        )
    }

    private companion object {
        const val PROGRESS_STEP = 25
    }
}
