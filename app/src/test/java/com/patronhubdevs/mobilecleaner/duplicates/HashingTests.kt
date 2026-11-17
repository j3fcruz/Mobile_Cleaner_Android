package com.patronhubdevs.mobilecleaner.duplicates

import com.patronhubdevs.mobilecleaner.cleaner.FileStat
import com.patronhubdevs.mobilecleaner.cleaner.FileStatProvider
import com.patronhubdevs.mobilecleaner.fileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

/** Deterministic pseudo-content of [size] bytes that is never held in memory as a whole. */
private class GeneratedStream(private val size: Long, private val seed: Int = 7, private val onRead: (Int) -> Unit = {}) : InputStream() {
    var position = 0L
    var maxRequested = 0
    override fun read(): Int = if (position >= size) -1 else byteAt(position++).toInt() and 0xFF
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        maxRequested = maxOf(maxRequested, len)
        onRead(len)
        if (position >= size) return -1
        val n = minOf(len.toLong(), size - position).toInt()
        for (i in 0 until n) b[off + i] = byteAt(position + i)
        position += n
        return n
    }
    private fun byteAt(p: Long) = ((p * 31 + seed) % 251).toByte()
}

private fun expectedHashOf(size: Long, seed: Int = 7): String {
    val md = MessageDigest.getInstance("SHA-256")
    val s = GeneratedStream(size, seed)
    val buf = ByteArray(8192)
    while (true) { val n = s.read(buf, 0, buf.size); if (n < 0) break; md.update(buf, 0, n) }
    return hex(md.digest())
}

class StreamingHashTest {
    @Test fun largeStreamIsReadInBoundedBlocksAndMatchesReferenceDigest() = runBlocking {
        val size = 40L * 1024 * 1024
        val stream = GeneratedStream(size)
        val hash = Sha256.hash(stream)
        assertEquals(expectedHashOf(size), hash)
        assertTrue("never requests more than 64 KiB at once", stream.maxRequested <= 64 * 1024)
        assertEquals(size, stream.position)
    }

    @Test fun sameContentGivesSameHashRegardlessOfChunking() = runBlocking {
        val data = ByteArray(300_000) { (it % 13).toByte() }
        val oneByteAtATime = object : InputStream() {
            var i = 0
            override fun read() = if (i < data.size) data[i++].toInt() and 0xFF else -1
        }
        val whole = Sha256.hash(ByteArrayInputStream(data))
        assertEquals(whole, Sha256.hash(oneByteAtATime))
        assertEquals(whole, Sha256.hash(data))
    }

    @Test fun cancelledHashStopsReading() {
        lateinit var job: kotlinx.coroutines.Job
        var reads = 0
        val endless = object : InputStream() {
            override fun read() = 1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                reads++
                if (reads == 3) job.cancel()
                return len
            }
        }
        runBlocking {
            job = launch { Sha256.hash(endless) }
            job.join()
            assertTrue(job.isCancelled)
        }
        assertTrue("stopped promptly after cancellation, reads=$reads", reads <= 4)
    }
}

class StreamHasherTest {
    private class Stats(vararg seq: FileStat?) : FileStatProvider {
        private val items = seq.toList(); var calls = 0
        override suspend fun stat(item: FileItem): FileStat? = items.getOrElse(calls++) { items.last() }
    }

    private val item = fileItem("Download/a.bin", 5, modified = 9_000)
    private val same = FileStat(true, 5, 9_000)
    private fun hasher(stats: FileStatProvider?, data: ByteArray? = "hello".toByteArray()) =
        StreamHasher({ data?.let { d -> ByteArrayInputStream(d) } }, stats)

    @Test fun hashesStableFile() = runBlocking {
        assertEquals(Sha256.hash("hello".toByteArray()), hasher(Stats(same)).sha256(item))
    }

    @Test fun worksWithoutStatProvider() = runBlocking {
        assertEquals(Sha256.hash("hello".toByteArray()), hasher(null).sha256(item))
    }

    @Test fun unreadableFileReturnsNull() = runBlocking { assertNull(hasher(Stats(same), data = null).sha256(item)) }

    @Test fun missingFileReturnsNull() = runBlocking { assertNull(hasher(Stats(FileStat(false, -1, 0))).sha256(item)) }

    @Test fun fileChangedSinceScanIsRefused() = runBlocking {
        try { hasher(Stats(FileStat(true, 6, 9_000))).sha256(item); fail() } catch (e: FileModifiedException) { assertTrue(e.message!!.contains("since scan")) }
        try { hasher(Stats(FileStat(true, 5, 9_500))).sha256(item); fail() } catch (_: FileModifiedException) { }
    }

    @Test fun fileModifiedWhileHashingIsRefused() = runBlocking {
        try { hasher(Stats(same, FileStat(true, 5, 9_001))).sha256(item); fail() } catch (e: FileModifiedException) { assertTrue(e.message!!.contains("while hashing")) }
        try { hasher(Stats(same, FileStat(true, 50, 9_000))).sha256(item); fail() } catch (_: FileModifiedException) { }
        try { hasher(Stats(same, FileStat(false, -1, 0))).sha256(item); fail() } catch (_: FileModifiedException) { }
    }

    @Test fun ioErrorWhileReadingPropagatesAsException() = runBlocking {
        val broken = StreamHasher({ object : InputStream() { override fun read(): Int = throw IOException("disk") } }, null)
        try { broken.sha256(item); fail() } catch (_: IOException) { }
    }

    @Test fun streamIsClosedEvenOnFailure() = runBlocking {
        var closed = false
        val s = object : InputStream() { override fun read(): Int = throw IOException(); override fun close() { closed = true } }
        try { StreamHasher({ s }, null).sha256(item) } catch (_: IOException) { }
        assertTrue(closed)
    }
}

class CachingHasherTest {
    private class CountingHasher(var result: String? = "H1", var throwModified: Boolean = false) : ContentHasher {
        var calls = 0
        override suspend fun sha256(item: FileItem): String? { calls++; if (throwModified) throw FileModifiedException("x"); return result }
    }

    private class MemCache : HashCache {
        val map = mutableMapOf<String, Triple<Long, Long, String>>()
        var failing = false
        override suspend fun get(uri: String, sizeBytes: Long, lastModifiedMillis: Long): String? {
            if (failing) throw IllegalStateException("db")
            return map[uri]?.takeIf { it.first == sizeBytes && it.second == lastModifiedMillis }?.third
        }
        override suspend fun put(uri: String, sizeBytes: Long, lastModifiedMillis: Long, sha256: String) {
            if (failing) throw IllegalStateException("db")
            map[uri] = Triple(sizeBytes, lastModifiedMillis, sha256)
        }
        override suspend fun prune(olderThanMillis: Long) {}
    }

    private val item = fileItem("a.bin", 10, modified = 5_000)

    @Test fun secondLookupIsServedFromCache() = runBlocking {
        val d = CountingHasher(); val h = CachingContentHasher(d, MemCache())
        assertEquals("H1", h.sha256(item)); assertEquals("H1", h.sha256(item))
        assertEquals(1, d.calls)
    }

    @Test fun changedSizeOrModifiedTimeInvalidatesCache() = runBlocking {
        val d = CountingHasher(); val h = CachingContentHasher(d, MemCache())
        h.sha256(item)
        d.result = "H2"
        assertEquals("H2", h.sha256(item.copy(lastModifiedMillis = 6_000)))
        assertEquals("H2", h.sha256(item.copy(sizeBytes = 11)))
        assertEquals(3, d.calls)
    }

    @Test fun filesWithoutReliableModifiedTimeOrSizeAreNeverCached() = runBlocking {
        val d = CountingHasher(); val cache = MemCache(); val h = CachingContentHasher(d, cache)
        h.sha256(item.copy(lastModifiedMillis = 0)); h.sha256(item.copy(lastModifiedMillis = 0))
        h.sha256(item.copy(sizeBytes = -1)); h.sha256(item.copy(sizeBytes = -1))
        assertEquals(4, d.calls)
        assertTrue(cache.map.isEmpty())
    }

    @Test fun failuresAreNeverCached() = runBlocking {
        val cache = MemCache()
        assertNull(CachingContentHasher(CountingHasher(result = null), cache).sha256(item))
        try { CachingContentHasher(CountingHasher(throwModified = true), cache).sha256(item); fail() } catch (_: FileModifiedException) { }
        assertTrue(cache.map.isEmpty())
    }

    @Test fun brokenCacheDegradesToPlainHashing() = runBlocking {
        val d = CountingHasher(); val h = CachingContentHasher(d, MemCache().apply { failing = true })
        assertEquals("H1", h.sha256(item)); assertEquals("H1", h.sha256(item))
        assertEquals(2, d.calls)
    }
}

class DuplicateDetectionWithRealHashingTest {
    private val content = mutableMapOf<String, ByteArray>()
    private fun file(path: String, data: String, modified: Long = 1_000): FileItem {
        val bytes = data.toByteArray(); content["id:$path"] = bytes
        return fileItem(path, bytes.size.toLong(), modified = modified)
    }
    private val hasher = StreamHasher({ content[it.id]?.let { b -> ByteArrayInputStream(b) } }, null)

    private fun find(items: List<FileItem>, h: ContentHasher = hasher) = runBlocking { DuplicateDetector(h).find(items).toList() }
    private fun done(e: List<DuplicateEvent>) = e.last() as DuplicateEvent.Completed

    @Test fun identicalContentIsGroupedAndSameSizeDifferentContentIsNot() {
        val a = file("DCIM/a.jpg", "AAAA"); val b = file("Download/copy.jpg", "AAAA"); val c = file("Pictures/c.jpg", "BBBB"); val d = file("x/d.jpg", "AAAAA")
        val groups = done(find(listOf(a, b, c, d))).groups
        assertEquals(1, groups.size)
        assertEquals(setOf(a.id, b.id), groups.single().files.map { it.id }.toSet())
        assertEquals(Sha256.hash("AAAA".toByteArray()), groups.single().sha256)
    }

    @Test fun hashIsConsistentAcrossRuns() {
        val a = file("a", "same-content"); val b = file("b", "same-content")
        assertEquals(done(find(listOf(a, b))).groups.single().sha256, done(find(listOf(b, a))).groups.single().sha256)
    }

    @Test fun modifiedFilesAreExcludedAndCountedSeparately() {
        val a = file("a", "AAAA"); val b = file("b", "AAAA"); val c = file("c", "AAAA")
        val flaky = ContentHasher { item -> if (item.id == c.id) throw FileModifiedException("changed") else hasher.sha256(item) }
        val result = done(find(listOf(a, b, c), flaky))
        assertEquals(1, result.modifiedCount)
        assertEquals(0, result.unreadableCount)
        assertEquals(setOf(a.id, b.id), result.groups.single().files.map { it.id }.toSet())
    }

    @Test fun hashingIsCancellable() {
        val a = file("a", "AAAA"); val b = file("b", "AAAA")
        val hung = ContentHasher { awaitCancellation() }
        val finished = runBlocking { withTimeoutOrNull(300) { DuplicateDetector(hung).find(listOf(a, b)).toList() } }
        assertNull("scan must be abandoned, not completed", finished)
    }
}

class DuplicateRevalidatorTest {
    private val data = mutableMapOf<String, String>()
    private fun file(path: String, content: String): FileItem { data["id:$path"] = content; return fileItem(path, content.length.toLong(), modified = 100 + path.length.toLong()) }
    private val hashes = ContentHasher { item -> data[item.id]?.let { Sha256.hash(it.toByteArray()) } }

    private fun group(vararg f: FileItem) = DuplicateGroup("k", f.first().sizeBytes, Sha256.hash("same".toByteArray()), f.toList())
    private fun reval(h: ContentHasher, g: DuplicateGroup, sel: DuplicateSelection) = runBlocking { DuplicateRevalidator(h).revalidate(listOf(g), sel) }

    @Test fun unchangedCopiesAreValidated() {
        val a = file("a", "same"); val b = file("bb", "same")
        val g = group(a, b); val sel = DuplicateSelection().selectAllExceptKeeper(g)
        val r = reval(hashes, g, sel)
        assertEquals(1, r.validated.size)
        assertTrue(r.rejected.isEmpty())
        assertFalse("the keeper is never in the deletion list", r.validated.any { it.id == sel.keeperId(g) })
    }

    @Test fun selectedCopyWhoseContentChangedIsRejected() {
        val a = file("a", "same"); val b = file("bb", "same"); val c = file("ccc", "same")
        val g = group(a, b, c); val sel = DuplicateSelection().selectAllExceptKeeper(g)
        data["id:ccc"] = "edited!"
        val r = reval(hashes, g, sel)
        assertEquals(listOf("bb"), r.validated.map { it.name })
        assertEquals("Content differs from the scanned copy", r.rejected.single().reason)
    }

    @Test fun changedKeeperRejectsTheWholeGroupSoNoGoodCopyIsLost() {
        val a = file("a", "same"); val b = file("bb", "same")
        val g = group(a, b); val sel = DuplicateSelection().selectAllExceptKeeper(g)
        data["id:a"] = "different now" // 'a' is the oldest => keeper
        val r = reval(hashes, g, sel)
        assertTrue(r.validated.isEmpty())
        assertTrue(r.rejected.single().reason.startsWith("Preserved copy could not be verified"))
    }

    @Test fun unreadableAndModifiedFilesAreRejectedWithReasons() {
        val a = file("a", "same"); val b = file("bb", "same"); val c = file("ccc", "same")
        val g = group(a, b, c); val sel = DuplicateSelection().selectAllExceptKeeper(g)
        val h = ContentHasher { item ->
            when (item.name) { "bb" -> null; "ccc" -> throw FileModifiedException("x"); else -> Sha256.hash("same".toByteArray()) }
        }
        val reasons = reval(h, g, sel).rejected.associate { it.item.name to it.reason }
        assertEquals("File cannot be read", reasons["bb"])
        assertEquals("File was modified", reasons["ccc"])
    }

    @Test fun groupsWithoutSelectionAreIgnored() {
        val a = file("a", "same"); val b = file("bb", "same")
        val r = reval(hashes, group(a, b), DuplicateSelection())
        assertTrue(r.validated.isEmpty() && r.rejected.isEmpty())
    }
}
