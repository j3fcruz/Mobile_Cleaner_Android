package com.patronhubdevs.mobilecleaner.storage

import com.patronhubdevs.mobilecleaner.fileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileCategorizerTest {
    @Test fun usesMimeTypeFirst() {
        assertEquals(FileCategory.IMAGE, FileCategorizer.categorize("noext", "image/png"))
        assertEquals(FileCategory.VIDEO, FileCategorizer.categorize("clip", "video/mp4"))
        assertEquals(FileCategory.AUDIO, FileCategorizer.categorize("song", "audio/mpeg"))
        assertEquals(FileCategory.APK, FileCategorizer.categorize("x", "application/vnd.android.package-archive"))
    }

    @Test fun fallsBackToExtension() {
        assertEquals(FileCategory.IMAGE, FileCategorizer.categorize("IMG_1.JPG", "application/octet-stream"))
        assertEquals(FileCategory.DOCUMENT, FileCategorizer.categorize("report.PDF", null))
        assertEquals(FileCategory.ARCHIVE, FileCategorizer.categorize("backup.7z", null))
        assertEquals(FileCategory.APK, FileCategorizer.categorize("app.apk", null))
        assertEquals(FileCategory.OTHER, FileCategorizer.categorize("data.bin", null))
        assertEquals(FileCategory.OTHER, FileCategorizer.categorize("README", null))
    }

    @Test fun zipMimeIsArchiveButTextIsDocument() {
        assertEquals(FileCategory.ARCHIVE, FileCategorizer.categorize("a", "application/zip"))
        assertEquals(FileCategory.DOCUMENT, FileCategorizer.categorize("a", "text/plain"))
        assertEquals(FileCategory.DOCUMENT, FileCategorizer.categorize("a", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
    }

    @Test fun extensionEdgeCases() {
        assertEquals("", FileCategorizer.extension("file."))
        assertEquals("nomedia", FileCategorizer.extension(".nomedia"))
        assertEquals("gz", FileCategorizer.extension("a.tar.gz"))
    }
}

class StorageCalculatorTest {
    @Test fun usageComputesUsedAndFraction() {
        val u = StorageCalculator.usage(1000, 250)
        assertEquals(750, u.usedBytes)
        assertEquals(0.75f, u.usedFraction, 0.0001f)
    }

    @Test fun usageClampsInconsistentValues() {
        val u = StorageCalculator.usage(100, 500)
        assertEquals(0, u.usedBytes)
        assertEquals(0f, u.usedFraction, 0f)
        assertEquals(0f, StorageCalculator.usage(0, 0).usedFraction, 0f)
        assertEquals(100, StorageCalculator.usage(100, -5).usedBytes)
    }

    @Test fun memoryComputation() {
        val m = StorageCalculator.memory(8_000, 2_000, lowMemory = false, thresholdBytes = 500)
        assertEquals(6_000, m.usedBytes)
        assertEquals(0.75f, m.usedFraction, 0.0001f)
    }

    @Test fun breakdownCountsFilesOnlyAndTreatsUnknownSizeAsZero() {
        val items = listOf(
            fileItem("DCIM/a.jpg", 10), fileItem("DCIM/b.png", 30),
            fileItem("Movies/c.mp4", 1000), fileItem("Download", isDir = true),
            fileItem("Documents/d.pdf", -1),
        )
        val b = StorageCalculator.breakdown(items)
        assertEquals(2, b.getValue(FileCategory.IMAGE).count)
        assertEquals(40, b.getValue(FileCategory.IMAGE).bytes)
        assertEquals(1000, b.getValue(FileCategory.VIDEO).bytes)
        assertEquals(0, b.getValue(FileCategory.DOCUMENT).bytes)
        assertEquals(1040, StorageCalculator.totalBytes(items))
    }

    @Test fun largestRespectsLimitAndMinimum() {
        val items = (1..10).map { fileItem("f/$it.bin", it * 100L) }
        val top = StorageCalculator.largest(items, limit = 3, minBytes = 500)
        assertEquals(listOf(1000L, 900L, 800L), top.map { it.sizeBytes })
    }

    @Test fun byteFormatter() {
        assertEquals("0 B", ByteFormatter.format(0))
        assertEquals("0 B", ByteFormatter.format(-4))
        assertEquals("512 B", ByteFormatter.format(512))
        assertEquals("1.0 KB", ByteFormatter.format(1024))
        assertEquals("1.5 MB", ByteFormatter.format(1_572_864))
        assertEquals("2.0 GB", ByteFormatter.format(2L * 1024 * 1024 * 1024))
    }
}

class FileListOpsTest {
    private val items = listOf(
        fileItem("DCIM/Camera/b.jpg", 300, modified = 3_000),
        fileItem("DCIM/Camera/a.jpg", 100, modified = 1_000),
        fileItem("Movies/trip.mp4", 900, modified = 2_000),
        fileItem("Documents/Report.pdf", 50, modified = 4_000),
        fileItem("Download", isDir = true),
    )

    @Test fun sortsBySizeNameAndDate() {
        assertEquals(listOf("trip.mp4", "b.jpg", "a.jpg", "Report.pdf"), FileListOps.apply(items, FileQuery(sortKey = SortKey.SIZE)).map { it.name })
        assertEquals(listOf("a.jpg", "b.jpg", "Report.pdf", "trip.mp4"), FileListOps.apply(items, FileQuery(sortKey = SortKey.NAME, ascending = true)).map { it.name })
        assertEquals(listOf("Report.pdf", "b.jpg", "trip.mp4", "a.jpg"), FileListOps.apply(items, FileQuery(sortKey = SortKey.DATE)).map { it.name })
    }

    @Test fun searchMatchesNameOrFolderCaseInsensitively() {
        assertEquals(listOf("Report.pdf"), FileListOps.apply(items, FileQuery(text = "report")).map { it.name })
        assertEquals(2, FileListOps.apply(items, FileQuery(text = "camera")).size)
    }

    @Test fun filtersByCategoryAndMinSizeAndHidesFolders() {
        assertEquals(2, FileListOps.apply(items, FileQuery(categories = setOf(FileCategory.IMAGE))).size)
        assertEquals(listOf("trip.mp4"), FileListOps.apply(items, FileQuery(minSizeBytes = 500)).map { it.name })
        assertTrue(FileListOps.apply(items, FileQuery()).none { it.isDirectory })
    }
}

class FolderAggregatorTest {
    private val items = listOf(
        fileItem("DCIM/Camera/a.jpg", 100), fileItem("DCIM/Camera/b.jpg", 200),
        fileItem("DCIM/c.jpg", 50), fileItem("Movies/m.mp4", 1000), fileItem("root.txt", 5),
    )

    @Test fun aggregatesTopLevel() {
        val top = FolderAggregator.childrenOf(items)
        assertEquals(listOf("Movies", "DCIM", "root.txt"), top.map { it.name })
        val dcim = top.first { it.name == "DCIM" }
        assertEquals(350, dcim.bytes)
        assertEquals(3, dcim.fileCount)
        assertTrue(dcim.isFolder)
    }

    @Test fun drillsDownAndDoesNotMatchSiblingPrefixes() {
        val dcim = FolderAggregator.childrenOf(items, "DCIM")
        assertEquals(listOf("Camera", "c.jpg"), dcim.map { it.name })
        assertEquals("DCIM/Camera", dcim.first().path)
        assertTrue(FolderAggregator.childrenOf(items, "DC").isEmpty())
    }
}
