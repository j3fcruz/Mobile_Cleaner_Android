package com.patronhubdevs.mobilecleaner.storage

import com.patronhubdevs.mobilecleaner.DAY
import com.patronhubdevs.mobilecleaner.NOW
import com.patronhubdevs.mobilecleaner.domain.model.CleanerCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileEnumerator
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import com.patronhubdevs.mobilecleaner.domain.model.ScanConfig
import com.patronhubdevs.mobilecleaner.domain.model.ScanDiagnostics
import com.patronhubdevs.mobilecleaner.domain.model.ScanEvent
import com.patronhubdevs.mobilecleaner.domain.model.UNKNOWN_SIZE
import com.patronhubdevs.mobilecleaner.scanner.ScanEngine
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeDoc(
    override val id: String,
    override val name: String?,
    override val isDirectory: Boolean,
    override val mimeType: String? = null,
    override val sizeBytes: Long = 0L,
    override val lastModifiedMillis: Long = 1_000L,
    var kids: List<DocNode>? = emptyList(),
    var throwOnList: Exception? = null,
    var onList: () -> Unit = {},
) : DocNode {
    var listCalls = 0
    override fun children(): List<DocNode>? {
        listCalls++
        onList()
        throwOnList?.let { throw it }
        return kids
    }
}

fun fdir(id: String, name: String, vararg kids: DocNode) = FakeDoc(id, name, true, "vnd.android.document/directory", kids = kids.toList())
fun ffile(id: String, name: String, size: Long, mime: String? = null, modified: Long = 1_000L) =
    FakeDoc(id, name, false, mime, size, modified, kids = null)

class SafTreeWalkerTest {
    private val label = "Folder: Test"
    private fun walk(root: DocNode, rel: String, d: ScanDiagnostics, walker: SafTreeWalker = SafTreeWalker(), access: () -> Boolean = { true }) =
        runBlocking { walker.walk(root, rel, d, label, access).toList() }

    @Test fun enumeratesRecursivelyWithMetadataAndPaths() {
        val root = fdir("r", "Download", ffile("1", "a.txt", 5, "text/plain", 42), fdir("2", "Sub", ffile("3", "b.jpg", 9, "image/jpeg")))
        val d = ScanDiagnostics()
        val entries = walk(root, "Download", d)
        assertEquals(setOf("Download/a.txt", "Download/Sub", "Download/Sub/b.jpg"), entries.map { it.relativePath }.toSet())
        val a = entries.first { it.relativePath == "Download/a.txt" }
        assertEquals(5, a.node.sizeBytes)
        assertEquals(42, a.node.lastModifiedMillis)
        assertEquals("text/plain", a.node.mimeType)
        assertEquals(0, d.inaccessibleCount)
        assertTrue(d.failedSources.isEmpty())
    }

    @Test fun childCountOfFolderIsRawCountSoSkippedChildrenNeverMakeItLookEmpty() {
        val root = fdir("r", "Docs", fdir("2", "Sub", ffile("3", "../evil", 1)))
        val d = ScanDiagnostics()
        val sub = walk(root, "Docs", d).first { it.isDirectory }
        assertEquals(1, sub.childCount) // the unsafe child is skipped but still counted
        assertEquals(1, d.inaccessibleCount)
    }

    @Test fun emptyDirectoryIsReportedWithZeroChildren() {
        val root = fdir("r", "Backups", fdir("2", "Empty"))
        val e = walk(root, "Backups", ScanDiagnostics()).single()
        assertTrue(e.isDirectory)
        assertEquals(0, e.childCount)
    }

    @Test fun unlistableFolderIsInaccessibleAndNeverReported() {
        val broken = FakeDoc("2", "Broken", true, kids = null)
        val denied = FakeDoc("3", "Denied", true, throwOnList = SecurityException("revoked"))
        val flaky = FakeDoc("4", "Flaky", true, throwOnList = IllegalStateException("provider died"))
        val d = ScanDiagnostics()
        val entries = walk(fdir("r", "X", broken, denied, flaky), "X", d)
        assertTrue("an unlistable folder must not appear (it could look empty)", entries.isEmpty())
        assertEquals(3, d.inaccessibleCount)
    }

    @Test fun permissionRevokedDuringScanStopsAndFlagsSourceFailed() {
        val inner = fdir("2", "Inner", ffile("3", "c.bin", 1))
        val root = fdir("r", "Pics", ffile("1", "a.jpg", 1), inner)
        var calls = 0
        val d = ScanDiagnostics()
        val entries = walk(root, "Pics", d, access = { calls++ < 1 }) // fine for the root, revoked afterwards
        assertEquals(listOf("Pics/a.jpg"), entries.map { it.relativePath })
        assertEquals(listOf("$label (access revoked)"), d.failedSources)
    }

    @Test fun loopsAreDetectedByDirectoryIdentity() {
        val root = fdir("r", "Loop")
        val a = FakeDoc("a", "A", true, kids = emptyList())
        a.kids = listOf(FakeDoc("r", "BackToRoot", true), FakeDoc("a", "SelfAgain", true), ffile("f", "ok.txt", 1))
        root.kids = listOf(a)
        val d = ScanDiagnostics()
        val entries = walk(root, "Loop", d)
        assertEquals(setOf("Loop/A", "Loop/A/ok.txt"), entries.map { it.relativePath }.toSet())
        assertEquals(2, d.inaccessibleCount)
    }

    @Test fun traversalAndSeparatorNamesAreRejected() {
        val bad = listOf("..", ".", "a/b", "a\\b", "x\u0000y", "")
        val kids = bad.mapIndexed { i, n -> ffile("b$i", n, 1) } + FakeDoc("n", null, false) + ffile("ok", "fine.txt", 1)
        val d = ScanDiagnostics()
        val entries = walk(fdir("r", "Root", *kids.toTypedArray()), "Root", d)
        assertEquals(listOf("Root/fine.txt"), entries.map { it.relativePath })
        assertEquals(bad.size + 1, d.inaccessibleCount)
    }

    @Test fun rootRelativePathWithTraversalIsDropped() {
        val entries = walk(fdir("r", "Root", ffile("1", "a.txt", 1)), "../../etc", ScanDiagnostics())
        assertEquals(listOf("a.txt"), entries.map { it.relativePath })
    }

    @Test fun depthLimitIsReportedAsNotScanned() {
        val deep = fdir("1", "L1", fdir("2", "L2", fdir("3", "L3", ffile("4", "deep.txt", 1))))
        val d = ScanDiagnostics()
        val entries = walk(fdir("r", "R", deep), "R", d, SafTreeWalker(maxDepth = 2))
        assertFalse(entries.any { it.relativePath.endsWith("deep.txt") })
        assertEquals(1, d.inaccessibleCount)
    }

    @Test fun entryLimitFlagsSourceFailure() {
        val files = (1..10).map { ffile("f$it", "f$it.txt", 1) }
        val d = ScanDiagnostics()
        val entries = walk(fdir("r", "R", *files.toTypedArray()), "R", d, SafTreeWalker(maxEntries = 3))
        assertTrue(entries.size <= 10)
        assertEquals(listOf("$label (entry limit reached)"), d.failedSources)
    }

    @Test fun cancellationStopsTheWalk() {
        val dirs = (1..50).map { fdir("d$it", "d$it", ffile("f$it", "f$it.txt", 1)) }
        val root = fdir("r", "R", *dirs.toTypedArray())
        val seen = mutableListOf<String>()
        runBlocking {
            val job = launch {
                SafTreeWalker().walk(root, "R", ScanDiagnostics(), label).collect {
                    seen.add(it.relativePath)
                    if (seen.size == 2) currentCoroutineContext().cancel()
                }
            }
            job.join()
            assertTrue(job.isCancelled)
        }
        assertEquals(2, seen.size)
        assertTrue("walk must stop listing folders after cancellation", dirs.sumOf { it.listCalls } < 50)
    }

    @Test fun firstItemOnlyDoesNotListEverything() = runBlocking {
        val dirs = (1..20).map { fdir("d$it", "d$it", ffile("f$it", "f.txt", 1)) }
        SafTreeWalker().walk(fdir("r", "R", *dirs.toTypedArray()), "R", ScanDiagnostics(), label).first()
        assertTrue(dirs.sumOf { it.listCalls } < 20)
    }

    @Test fun mapsToFileItemWithAuthorizationAndUnknownSize() {
        val root = fdir("r", "Docs", ffile("content://x/1", "n.txt", UNKNOWN_SIZE, "text/plain"))
        val entry = walk(root, "Docs", ScanDiagnostics()).single()
        val item = entry.toFileItem("root-1", "content://tree/t")
        assertEquals(FileSource.SAF, item.source)
        assertEquals("saf:content://x/1", item.id)
        assertEquals("root-1", item.rootId)
        assertEquals("content://tree/t", item.treeUri)
        assertEquals("Docs", item.parentPath)
        assertFalse("unknown size must stay unknown", item.sizeKnown)
    }

    // -------- end to end: walker -> FileItem -> ScanEngine classification --------

    private class WalkerEnumerator(private val root: DocNode, private val rel: String) : FileEnumerator {
        override val label = "Folder: Test"
        override fun enumerate(diagnostics: ScanDiagnostics): Flow<FileItem> =
            SafTreeWalker().walk(root, rel, diagnostics, label).map { it.toFileItem("root-1", "content://tree/t") }
    }

    private fun scan(root: DocNode, rel: String) = runBlocking {
        ScanEngine(clock = { NOW }).scan(
            listOf(WalkerEnumerator(root, rel)),
            ScanConfig(largeFileThresholdBytes = 1_000, cleanupRootIds = emptySet()),
        ).toList().filterIsInstance<ScanEvent.Completed>().single().report
    }

    @Test fun scanFindsEmptyDirectoriesEmptyFilesAndLargeFiles() {
        val root = fdir(
            "r", "Backups",
            fdir("1", "EmptyDir"),
            fdir("2", "NotEmpty", ffile("3", "tiny.dat", 5, modified = NOW - DAY)),
            ffile("4", "zero.txt", 0, "text/plain", NOW - DAY),
            ffile("5", "huge.bin", 5_000, modified = NOW - DAY),
        )
        val r = scan(root, "Backups")
        assertEquals(listOf("EmptyDir"), r.categories.getValue(CleanerCategory.EMPTY_DIRECTORY).map { it.name })
        assertEquals(listOf("zero.txt"), r.categories.getValue(CleanerCategory.EMPTY_FILE).map { it.name })
        assertEquals(listOf("huge.bin"), r.categories.getValue(CleanerCategory.LARGE_FILE).map { it.name })
        assertEquals(5_000, r.reclaimableBytes)
    }

    @Test fun unlistableFolderIsNeverSuggestedAsEmptyAndIsCounted() {
        val r = scan(fdir("r", "Backups", FakeDoc("1", "Unreadable", true, kids = null)), "Backups")
        assertFalse(r.categories.containsKey(CleanerCategory.EMPTY_DIRECTORY))
        assertEquals(1, r.inaccessibleCount)
    }

    @Test fun unknownSizeFilesAreNotSuggestedAsEmpty() {
        val r = scan(fdir("r", "Backups", ffile("1", "mystery.txt", UNKNOWN_SIZE, "text/plain", NOW - DAY)), "Backups")
        assertFalse(r.categories.containsKey(CleanerCategory.EMPTY_FILE))
    }

    @Test fun protectedAndroidFolderInsideAuthorizedTreeIsNeverSuggested() {
        val root = fdir("r", "Android", fdir("1", "data", fdir("2", "com.x")))
        val r = scan(root, "Android")
        assertTrue(r.categories.isEmpty())
    }
}
