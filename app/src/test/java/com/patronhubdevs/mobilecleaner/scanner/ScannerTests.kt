package com.patronhubdevs.mobilecleaner.scanner

import com.patronhubdevs.mobilecleaner.DAY
import com.patronhubdevs.mobilecleaner.NOW
import com.patronhubdevs.mobilecleaner.fileItem
import com.patronhubdevs.mobilecleaner.domain.model.CleanerCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileEnumerator
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import com.patronhubdevs.mobilecleaner.domain.model.ScanConfig
import com.patronhubdevs.mobilecleaner.domain.model.ScanDiagnostics
import com.patronhubdevs.mobilecleaner.domain.model.ScanEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanerClassifierTest {
    private val classifier = CleanerClassifier()
    private val config = ScanConfig(largeFileThresholdBytes = 1_000, oldApkAgeDays = 14, oldDownloadAgeDays = 90)

    private fun classify(item: FileItem, cfg: ScanConfig = config) = classifier.classify(item, NOW, cfg)

    @Test fun emptyFilesAndFolders() {
        assertEquals(CleanerCategory.EMPTY_FILE, classify(fileItem("Documents/blank.txt", size = 0)))
        assertEquals(CleanerCategory.EMPTY_DIRECTORY, classify(fileItem("Download/old", isDir = true, children = 0)))
        assertNull(classify(fileItem("Download/full", isDir = true, children = 2)))
    }

    @Test fun unknownSizeIsNeverTreatedAsEmpty() {
        assertNull(classify(fileItem("Documents/mystery.txt", size = -1)))
    }

    @Test fun hiddenZeroByteMarkersAreNotEmptyFiles() {
        assertNull(classify(fileItem("Pictures/.keep", size = 0)))
        assertNull(classify(fileItem("Pictures/.nomedia", size = 0)))
    }

    @Test fun oldApkRespectsAge() {
        assertEquals(CleanerCategory.OLD_APK, classify(fileItem("Download/app.apk", modified = NOW - 30 * DAY)))
        assertNull(classify(fileItem("Documents/new.apk", modified = NOW - 2 * DAY)))
        assertNull("unknown date is not 'old'", classify(fileItem("Documents/unknown.apk", modified = 0)))
    }

    @Test fun temporaryFilesByExtensionSuffixAndFolder() {
        assertEquals(CleanerCategory.TEMP_FILE, classify(fileItem("Download/movie.mp4.crdownload", size = 10)))
        assertEquals(CleanerCategory.TEMP_FILE, classify(fileItem("Documents/draft.tmp", size = 10)))
        assertEquals(CleanerCategory.TEMP_FILE, classify(fileItem("Documents/notes.txt~", size = 10)))
        assertEquals(CleanerCategory.TEMP_FILE, classify(fileItem("DCIM/.thumbnails/1234", size = 10)))
    }

    @Test fun oldDownloadsOnlyInDownloadFolder() {
        assertEquals(CleanerCategory.OLD_DOWNLOAD, classify(fileItem("Download/report.pdf", modified = NOW - 120 * DAY)))
        assertNull(classify(fileItem("Download/report.pdf", modified = NOW - 10 * DAY)))
        assertNull(classify(fileItem("Documents/report.pdf", modified = NOW - 400 * DAY)))
    }

    @Test fun largeFilesAndUserFolders() {
        assertEquals(CleanerCategory.LARGE_FILE, classify(fileItem("Movies/big.mkv", size = 5_000)))
        val inRoot = fileItem("Backups/a.dat", size = 10, source = FileSource.SAF, root = "r1")
        assertNull(classify(inRoot))
        assertEquals(CleanerCategory.USER_FOLDER, classify(inRoot, config.copy(cleanupRootIds = setOf("r1"))))
    }

    @Test fun oneCategoryPerFileWithPriority() {
        // An old, large APK is reported once, as OLD_APK.
        val item = fileItem("Download/huge.apk", size = 50_000, modified = NOW - 60 * DAY)
        assertEquals(CleanerCategory.OLD_APK, classify(item))
    }

    @Test fun protectedPathsAreNeverSuggested() {
        assertNull(classify(fileItem("Android/data/com.x/cache/a.tmp", size = 10)))
        assertNull(classify(fileItem("Android/data/com.x/empty", isDir = true, children = 0)))
        assertNull(classify(fileItem("DCIM", isDir = true, children = 0)))
    }
}

class ScanEngineTest {
    private class ListEnumerator(override val label: String, private val items: List<FileItem>) : FileEnumerator {
        override fun enumerate(diagnostics: ScanDiagnostics): Flow<FileItem> = flowOf(*items.toTypedArray())
    }

    private class FailingEnumerator(override val label: String) : FileEnumerator {
        override fun enumerate(diagnostics: ScanDiagnostics): Flow<FileItem> = flow {
            emit(fileItem("Download/partial.tmp", size = 5))
            throw SecurityException("permission revoked")
        }
    }

    private class CountingEnumerator(override val label: String) : FileEnumerator {
        override fun enumerate(diagnostics: ScanDiagnostics): Flow<FileItem> = flow {
            repeat(2) { diagnostics.recordInaccessible() }
        }
    }

    private val engine = ScanEngine(clock = { NOW })
    private val config = ScanConfig(largeFileThresholdBytes = 1_000)

    private fun report(vararg sources: FileEnumerator) = runBlocking {
        engine.scan(sources.toList(), config).toList().filterIsInstance<ScanEvent.Completed>().single().report
    }

    @Test fun categorizesAndSumsOnlyListedFiles() {
        val r = report(
            ListEnumerator(
                "media",
                listOf(
                    fileItem("Documents/blank.txt", size = 0),
                    fileItem("Download/a.tmp", size = 40),
                    fileItem("Movies/big.mkv", size = 4_000),
                    fileItem("Pictures/ok.jpg", size = 500),
                ),
            ),
        )
        assertEquals(4, r.scannedCount)
        assertEquals(3, r.itemCount)
        assertEquals(4_040, r.reclaimableBytes)
        assertEquals(4_000, r.bytesIn(CleanerCategory.LARGE_FILE))
    }

    @Test fun sameFileFromTwoSourcesIsCountedOnce() {
        val viaMedia = fileItem("Download/a.tmp", size = 40, id = "ms:1")
        val viaSaf = fileItem("Download/a.tmp", size = 40, id = "saf:1", source = FileSource.SAF)
        val r = report(ListEnumerator("media", listOf(viaMedia)), ListEnumerator("saf", listOf(viaSaf)))
        assertEquals(1, r.scannedCount)
        assertEquals(40, r.reclaimableBytes)
    }

    @Test fun failingSourceIsRecordedAndOthersContinue() {
        val r = report(FailingEnumerator("broken"), ListEnumerator("ok", listOf(fileItem("Download/b.tmp", size = 7))))
        assertEquals(listOf("broken"), r.failedSources)
        assertEquals(2, r.scannedCount) // partial item from the failing source + one from the good one
        assertEquals(12, r.reclaimableBytes) // 5 bytes from the partial read + 7 from the healthy source
    }

    @Test fun inaccessibleCounterIsReported() {
        assertEquals(2, report(CountingEnumerator("x")).inaccessibleCount)
    }

    @Test fun emitsProgressForLargeScans() {
        val many = (1..60).map { fileItem("Documents/f$it.txt", size = 10) }
        val events = runBlocking { engine.scan(listOf(ListEnumerator("m", many)), config).toList() }
        assertTrue(events.any { it is ScanEvent.Progress })
        assertTrue(events.last() is ScanEvent.Completed)
    }

    @Test fun reportWithoutRemovesDeletedItemsAndEmptyCategories() {
        val a = fileItem("Download/a.tmp", size = 40)
        val r = report(ListEnumerator("m", listOf(a)))
        val after = r.without(setOf(a.id))
        assertEquals(0, after.itemCount)
        assertTrue(after.categories.isEmpty())
    }
}
