package com.patronhubdevs.mobilecleaner.duplicates

import com.patronhubdevs.mobilecleaner.fileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue

class Sha256Test {
    @Test fun matchesPublishedVectors() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256.hash(ByteArray(0)))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hash("abc".toByteArray()))
    }

    @Test fun streamingMatchesJdkDigestAcrossBufferBoundaries() = runBlocking {
        val data = ByteArray(64 * 1024 * 3 + 17) { (it * 31).toByte() }
        val expected = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        assertEquals(expected, Sha256.hash(ByteArrayInputStream(data)))
    }

    @Test fun differentContentGivesDifferentHash() = runBlocking {
        val a = Sha256.hash(ByteArrayInputStream(byteArrayOf(1, 2, 3)))
        val b = Sha256.hash(ByteArrayInputStream(byteArrayOf(1, 2, 4)))
        assertFalse(a == b)
    }
}

class DuplicateDetectorTest {
    /** Hashes by a content table so tests control which files are "identical". */
    private class TableHasher(private val content: Map<String, String?>) : ContentHasher {
        val hashedIds = ConcurrentLinkedQueue<String>()
        override suspend fun sha256(item: FileItem): String? {
            hashedIds.add(item.id)
            if (content[item.id] == "!throw") throw java.io.IOException("unreadable")
            return content[item.id]
        }
    }

    private fun find(items: List<FileItem>, hasher: ContentHasher, categories: Set<FileCategory> = emptySet()) = runBlocking {
        DuplicateDetector(hasher).find(items, categories).toList()
    }

    private fun groups(events: List<DuplicateEvent>) = (events.last() as DuplicateEvent.Completed).groups

    @Test fun groupsBySizeThenHash() {
        val a = fileItem("DCIM/a.jpg", 100)
        val b = fileItem("Download/a copy.jpg", 100)
        val c = fileItem("Pictures/other.jpg", 100) // same size, different content
        val d = fileItem("Pictures/d.jpg", 200)
        val hasher = TableHasher(mapOf(a.id to "H1", b.id to "H1", c.id to "H2", d.id to "H3"))
        val g = groups(find(listOf(a, b, c, d), hasher))
        assertEquals(1, g.size)
        assertEquals(setOf(a.id, b.id), g.single().files.map { it.id }.toSet())
        assertEquals(100, g.single().reclaimableBytes)
    }

    @Test fun sizeIsAPrefilterUniqueSizesAreNeverRead() {
        val a = fileItem("a.bin", 100)
        val b = fileItem("b.bin", 100)
        val unique = fileItem("unique.bin", 999)
        val hasher = TableHasher(mapOf(a.id to "H", b.id to "H", unique.id to "U"))
        find(listOf(a, b, unique), hasher)
        assertFalse(unique.id in hasher.hashedIds)
        assertEquals(2, hasher.hashedIds.size)
    }

    @Test fun noCandidatesCompletesImmediately() {
        val events = find(listOf(fileItem("a.bin", 1), fileItem("b.bin", 2)), TableHasher(emptyMap()))
        assertTrue(groups(events).isEmpty())
    }

    @Test fun unreadableFilesAreCountedAndExcluded() {
        val a = fileItem("a.bin", 50)
        val b = fileItem("b.bin", 50)
        val c = fileItem("c.bin", 50)
        val hasher = TableHasher(mapOf(a.id to "H", b.id to "H", c.id to "!throw"))
        val done = find(listOf(a, b, c), hasher).last() as DuplicateEvent.Completed
        assertEquals(1, done.unreadableCount)
        assertEquals(1, done.groups.size)
        assertEquals(2, done.groups.single().files.size)
    }

    @Test fun nullHashMeansUnreadableToo() {
        val a = fileItem("a.bin", 50)
        val b = fileItem("b.bin", 50)
        val done = find(listOf(a, b), TableHasher(mapOf(a.id to null, b.id to "H"))).last() as DuplicateEvent.Completed
        assertEquals(1, done.unreadableCount)
        assertTrue(done.groups.isEmpty())
    }

    @Test fun ignoresEmptyFilesAndFolders() {
        val items = listOf(fileItem("e1", 0), fileItem("e2", 0), fileItem("d1", isDir = true), fileItem("d2", isDir = true))
        assertTrue(groups(find(items, TableHasher(emptyMap()))).isEmpty())
    }

    @Test fun sameFileSeenTwiceIsNotItsOwnDuplicate() {
        val viaMedia = fileItem("DCIM/a.jpg", 100, id = "ms:1")
        val viaSaf = fileItem("DCIM/a.jpg", 100, id = "saf:1")
        val hasher = TableHasher(mapOf("ms:1" to "H", "saf:1" to "H"))
        assertTrue(groups(find(listOf(viaMedia, viaSaf), hasher)).isEmpty())
    }

    @Test fun categoryFilterRestrictsCandidates() {
        val img1 = fileItem("a.jpg", 10)
        val img2 = fileItem("b.jpg", 10)
        val doc1 = fileItem("a.pdf", 20)
        val doc2 = fileItem("b.pdf", 20)
        val hasher = TableHasher(mapOf(img1.id to "I", img2.id to "I", doc1.id to "D", doc2.id to "D"))
        val g = groups(find(listOf(img1, img2, doc1, doc2), hasher, setOf(FileCategory.DOCUMENT)))
        assertEquals(1, g.size)
        assertEquals(FileCategory.DOCUMENT, g.single().files.first().category)
    }

    @Test fun groupsAreOrderedByReclaimableSpace() {
        val small = listOf(fileItem("s1", 10), fileItem("s2", 10))
        val big = listOf(fileItem("b1", 1000), fileItem("b2", 1000))
        val hasher = TableHasher((small.map { it.id to "S" } + big.map { it.id to "B" }).toMap())
        val g = groups(find(small + big, hasher))
        assertEquals(listOf(1000L, 10L), g.map { it.sizeBytes })
    }
}

class DuplicateSelectionTest {
    private fun group(vararg files: FileItem) = DuplicateGroup("k", files.first().sizeBytes, "h", files.toList())

    private val old = fileItem("DCIM/orig.jpg", 10, modified = 1_000, id = "old")
    private val mid = fileItem("Download/copy.jpg", 10, modified = 2_000, id = "mid")
    private val new = fileItem("Pictures/copy2.jpg", 10, modified = 3_000, id = "new")

    @Test fun oldestFileIsDefaultKeeperAndCannotBeSelected() {
        val g = group(new, mid, old)
        val s = DuplicateSelection()
        assertEquals("old", s.keeperId(g))
        assertEquals(s, s.toggle(g, "old"))
    }

    @Test fun selectAllExceptKeeperAlwaysLeavesOneCopy() {
        val g = group(old, mid, new)
        val s = DuplicateSelection().selectAllExceptKeeper(g)
        assertEquals(setOf("mid", "new"), s.selectedIds)
        assertEquals(listOf("mid", "new"), s.selectedItems(listOf(g)).map { it.id })
    }

    @Test fun changingKeeperDeselectsItAndFreesPreviousKeeper() {
        val g = group(old, mid, new)
        val s = DuplicateSelection().selectAllExceptKeeper(g).setKeeper(g, "mid")
        assertEquals("mid", s.keeperId(g))
        assertFalse("mid" in s.selectedIds)
        val s2 = s.toggle(g, "old")
        assertTrue("old" in s2.selectedIds)
        assertEquals(2, s2.selectedItems(listOf(g)).size)
    }

    @Test fun invariantNeverAllCopiesSelected() {
        val g = group(old, mid, new)
        var s = DuplicateSelection()
        for (f in g.files) s = s.toggle(g, f.id)
        assertTrue(s.selectedItems(listOf(g)).size < g.files.size)
        assertFalse(g.files.all { it.id in s.selectedIds })
    }

    @Test fun togglingUnknownFileIsIgnoredAndBytesAreSummed() {
        val g = group(old, mid, new)
        val s = DuplicateSelection().toggle(g, "nope")
        assertTrue(s.selectedIds.isEmpty())
        assertEquals(20, DuplicateSelection().selectAllExceptKeeper(g).selectedBytes(listOf(g)))
    }

    @Test fun retainOnlyDropsRemovedFiles() {
        val g = group(old, mid, new)
        val s = DuplicateSelection().selectAllExceptKeeper(g)
        val shrunk = DuplicateGroup("k", 10, "h", listOf(old, mid))
        assertEquals(setOf("mid"), s.retainOnly(listOf(shrunk)).selectedIds)
    }
}
