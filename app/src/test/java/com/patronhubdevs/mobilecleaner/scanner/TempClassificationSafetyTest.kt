package com.patronhubdevs.mobilecleaner.scanner

import com.patronhubdevs.mobilecleaner.DAY
import com.patronhubdevs.mobilecleaner.NOW
import com.patronhubdevs.mobilecleaner.cleaner.DeletionPlanner
import com.patronhubdevs.mobilecleaner.domain.model.CleanerCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileEnumerator
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.ItemSelection
import com.patronhubdevs.mobilecleaner.domain.model.ScanConfig
import com.patronhubdevs.mobilecleaner.domain.model.ScanDiagnostics
import com.patronhubdevs.mobilecleaner.domain.model.ScanEvent
import com.patronhubdevs.mobilecleaner.fileItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** F-05: folder names alone never make a file "junk". Generic temp-named folders are REVIEW only. */
class TempClassificationSafetyTest {
    private val classifier = CleanerClassifier()
    private val config = ScanConfig(largeFileThresholdBytes = 1_000_000)

    private fun category(path: String, size: Long = 100) = classifier.classify(fileItem(path, size = size), NOW, config)
    private fun reason(path: String) = classifier.classifyWithReason(fileItem(path, size = 100), NOW, config)?.reason

    private data class Case(val path: String, val expected: CleanerCategory?, val note: String)

    private val cases = listOf(
        // The cases from the audit (F-05)
        Case("Documents/Temp/Tax-2025.pdf", CleanerCategory.TEMP_REVIEW, "user document in a Temp folder"),
        Case("Projects/cache/exports/data.zip", CleanerCategory.TEMP_REVIEW, "project export under a cache folder"),
        Case("DCIM/.thumbnails/image.jpg", CleanerCategory.TEMP_FILE, "known thumbnail cache"),
        // More generic names, any depth, any case
        Case("Documents/tmp/contract.docx", CleanerCategory.TEMP_REVIEW, "tmp"),
        Case("Backups/TEMP/phone-2024.tar", CleanerCategory.TEMP_REVIEW, "upper case"),
        Case("Work/a/b/c/Cache/report.xlsx", CleanerCategory.TEMP_REVIEW, "deep path"),
        Case("Pictures/.cache/photo.jpg", CleanerCategory.TEMP_REVIEW, "hidden cache is still only review"),
        Case("Documents/caches/keep.pdf", CleanerCategory.TEMP_REVIEW, "caches"),
        Case("Documents/temporary/thesis.pdf", CleanerCategory.TEMP_REVIEW, "temporary"),
        // File-level indicators stay eligible
        Case("Download/movie.mp4.crdownload", CleanerCategory.TEMP_FILE, "partial download"),
        Case("Documents/notes.txt~", CleanerCategory.TEMP_FILE, "editor backup"),
        // Look-alikes and unknown locations are not suggested at all
        Case("Documents/cached-notes/a.pdf", null, "substring match is not a match"),
        Case("Documents/Template/a.pdf", null, "temp prefix is not a match"),
        Case("Documents/Taxes/Tax-2025.pdf", null, "ordinary location"),
        Case("Unknown/place/file.bin", null, "unknown location, nothing suggests it is junk"),
        // The file name is not a folder
        Case("Documents/cache", null, "a file called cache"),
    )

    @Test fun tableDriven() {
        for (c in cases) assertEquals("${c.path} (${c.note})", c.expected, category(c.path))
    }

    @Test fun reviewIsNeverTheSameCategoryAsJunk() {
        assertTrue(CleanerCategory.TEMP_REVIEW.needsReview)
        assertFalse(CleanerCategory.TEMP_FILE.needsReview)
    }

    @Test fun everySuggestionCarriesAReason() {
        for (c in cases.filter { it.expected != null }) {
            val r = reason(c.path)
            assertTrue("${c.path} has reason", !r.isNullOrBlank())
        }
        assertTrue(reason("Documents/Temp/Tax-2025.pdf")!!.contains("Temp"))
        assertTrue(reason("DCIM/.thumbnails/image.jpg")!!.contains("Thumbnail"))
    }

    @Test fun androidDataStaysProtectedWhateverItsName() {
        assertNull(category("Android/data/com.x/cache/a.pdf"))
    }

    // ------------------------------------------------------------------ selection / totals

    private class ListEnumerator(override val label: String, private val items: List<FileItem>) : FileEnumerator {
        override fun enumerate(diagnostics: ScanDiagnostics): Flow<FileItem> = flowOf(*items.toTypedArray())
    }

    private fun scan(vararg items: FileItem) = runBlocking {
        ScanEngine(clock = { NOW }).scan(listOf(ListEnumerator("t", items.toList())), config)
            .toList().filterIsInstance<ScanEvent.Completed>().single().report
    }

    @Test fun reviewItemsAreNotReclaimableAndNeverBulkSelected() {
        val junk = fileItem("DCIM/.thumbnails/1", size = 40, modified = NOW - 200 * DAY)
        val review = fileItem("Documents/Temp/Tax-2025.pdf", size = 5_000, modified = NOW - 200 * DAY)
        val r = scan(junk, review)

        assertEquals(setOf(CleanerCategory.TEMP_FILE, CleanerCategory.TEMP_REVIEW), r.categories.keys)
        assertEquals("review bytes are not claimed", 40, r.reclaimableBytes)
        assertEquals(listOf(junk.id), r.bulkSelectableItems.map { it.id })
        assertTrue(r.bulkSelectableIds(CleanerCategory.TEMP_REVIEW).isEmpty())
        assertEquals(listOf(junk.id), r.bulkSelectableIds(CleanerCategory.TEMP_FILE))

        // Nothing is preselected, and "select all" semantics (bulkSelectableItems) skip review items
        assertEquals(0, ItemSelection().size)
        val all = ItemSelection().selectAll(r.bulkSelectableItems.map { it.id })
        assertFalse(all.contains(review.id))
        assertTrue(all.contains(junk.id))
    }

    @Test fun reviewItemCanStillBeSelectedIndividuallyAndIsPlannedForPreview() {
        val review = fileItem("Documents/Temp/Tax-2025.pdf", size = 5_000)
        val r = scan(review)
        val selected = ItemSelection().toggle(review.id).selectedItems(r.allItems)
        assertEquals(listOf(review), selected)
        assertEquals(listOf(review), DeletionPlanner().plan(selected).allowed)
        assertTrue(r.reasons.getValue(review.id).isNotBlank())
    }
}
