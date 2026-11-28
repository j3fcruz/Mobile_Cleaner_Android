package com.patronhubdevs.mobilecleaner.duplicates

import com.patronhubdevs.mobilecleaner.fileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-10: the scan-time hash cache is keyed by uri + size + mtime. A file rewritten with the same size and the same
 * modification time therefore yields a stale hash at SCAN time (documented limitation). The deletion-time
 * revalidation never uses the cache, so a changed file can never be deleted as a "duplicate".
 */
class StaleHashCacheTest {
    private val content = mutableMapOf<String, String>()
    private var diskReads = 0

    /** The real bytes on "disk": hashed fresh on every call. */
    private val disk = ContentHasher { item -> diskReads++; content[item.id]?.let { Sha256.hash(it.toByteArray()) } }

    private class MemCache : HashCache {
        val map = mutableMapOf<String, Triple<Long, Long, String>>()
        override suspend fun get(uri: String, sizeBytes: Long, lastModifiedMillis: Long) =
            map[uri]?.takeIf { it.first == sizeBytes && it.second == lastModifiedMillis }?.third
        override suspend fun put(uri: String, sizeBytes: Long, lastModifiedMillis: Long, sha256: String) { map[uri] = Triple(sizeBytes, lastModifiedMillis, sha256) }
        override suspend fun prune(olderThanMillis: Long) {}
    }

    private fun file(path: String, text: String): FileItem { content["id:$path"] = text; return fileItem(path, text.length.toLong(), modified = 5_000) }

    @Test fun identicalSizeAndMtimeServesAStaleScanHashButRevalidationRejectsTheChangedFile() = runBlocking {
        val keeper = file("a.txt", "AAAA"); val copy = file("b.txt", "AAAA")
        val cache = MemCache(); val scanHasher = CachingContentHasher(disk, cache)

        val scanned = scanHasher.sha256(copy)
        assertEquals(Sha256.hash("AAAA".toByteArray()), scanned)

        content[copy.id] = "BBBB"             // same size (4), same mtime (5000), different bytes
        val stale = scanHasher.sha256(copy)
        assertEquals("scan-time cache cannot see the change", scanned, stale)

        val group = DuplicateGroup("k", 4, scanned!!, listOf(keeper, copy))
        val selection = DuplicateSelection().selectAllExceptKeeper(group)
        val deletable = selection.selectedItems(listOf(group))
        assertTrue(deletable.isNotEmpty())

        val result = DuplicateRevalidator(disk).revalidate(listOf(group), selection)  // uncached hasher
        assertTrue("changed file is not deletable", result.validated.isEmpty())
        assertEquals("Content differs from the scanned copy", result.rejected.single().reason)
    }

    @Test fun revalidationReadsTheFilesEveryTimeEvenWhenTheCacheHoldsAnEntry() = runBlocking {
        val keeper = file("a.txt", "AAAA"); val copy = file("b.txt", "AAAA")
        val cache = MemCache()
        val scanHasher = CachingContentHasher(disk, cache)
        val h = scanHasher.sha256(keeper); scanHasher.sha256(copy)
        val group = DuplicateGroup("k", 4, h!!, listOf(keeper, copy))
        val sel = DuplicateSelection().selectAllExceptKeeper(group)
        val reval = DuplicateRevalidator(disk)

        diskReads = 0
        assertEquals(1, reval.revalidate(listOf(group), sel).validated.size)
        val firstPass = diskReads
        assertEquals("keeper and the selected copy are both hashed again", 2, firstPass)
        reval.revalidate(listOf(group), sel)
        assertEquals("no result is reused between passes", 2 * firstPass, diskReads)
        assertEquals("the cache is not part of revalidation", 2, cache.map.size)
    }

    @Test fun aChangedKeeperRejectsTheWholeGroup() = runBlocking {
        val keeper = file("a.txt", "AAAA"); val copy = file("b.txt", "AAAA")
        val scanned = Sha256.hash("AAAA".toByteArray())
        val group = DuplicateGroup("k", 4, scanned, listOf(keeper, copy))
        val sel = DuplicateSelection().selectAllExceptKeeper(group)
        content[sel.keeperId(group)] = "ZZZZ"
        val r = DuplicateRevalidator(disk).revalidate(listOf(group), sel)
        assertTrue(r.validated.isEmpty())
        assertFalse(r.rejected.isEmpty())
        assertTrue(r.rejected.single().reason.startsWith("Preserved copy could not be verified"))
    }

    @Test fun sizeOrMtimeChangeStillInvalidatesTheScanCache() = runBlocking {
        val f = file("c.txt", "CCCC"); val cache = MemCache(); val h = CachingContentHasher(disk, cache)
        val first = h.sha256(f)
        content[f.id] = "DDDDD"
        assertFalse("different size misses the cache", first == h.sha256(f.copy(sizeBytes = 5)))
        content[f.id] = "EEEEE"
        assertFalse("different mtime misses the cache", first == h.sha256(f.copy(sizeBytes = 5, lastModifiedMillis = 6_000)))
    }
}
