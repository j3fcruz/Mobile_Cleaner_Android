package com.patronhubdevs.mobilecleaner.cleaner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** F-11: own-cache traversal is iterative, bounded and never follows symlinks. */
class CacheTreeTest {
    private fun tempDir(): File = Files.createTempDirectory("cache-tree").toFile().also { it.deleteOnExit() }

    private fun File.fileOfSize(name: String, size: Int): File = File(this, name).also { it.writeBytes(ByteArray(size)) }

    /** base/d/d/d/... [depth] levels deep, with a [bytes]-byte file at the bottom. Returns the top directory. */
    private fun deepTree(base: File, depth: Int, bytes: Int): File {
        var path = base.toPath().resolve("d")
        val top = path.toFile()
        repeat(depth - 1) { path = path.resolve("d") }
        Files.createDirectories(path)
        path.toFile().fileOfSize("leaf.bin", bytes)
        return top
    }

    private fun onSmallStack(block: () -> Unit) {
        var error: Throwable? = null
        val t = Thread(null, { try { block() } catch (e: Throwable) { error = e } }, "small-stack", 96 * 1024)
        t.start(); t.join()
        error?.let { throw it }
    }

    @Test fun deeplyNestedTreeIsMeasuredAndDeletedWithoutStackGrowth() {
        val base = tempDir()
        val top = deepTree(base, depth = 1_000, bytes = 1_000)
        base.fileOfSize("top.bin", 24)
        val deep = 5_000 // raised above the 1 000 levels so the whole tree is within bounds
        onSmallStack {
            assertEquals(1_024L, CacheTree.sizeOf(base, maxDepth = deep))
            assertEquals(1_000L, CacheTree.sizeOf(top, maxDepth = deep))
            assertTrue(CacheTree.deleteTree(base, top, maxDepth = deep))
        }
        assertFalse(top.exists())
        assertTrue("sibling files are untouched", File(base, "top.bin").exists())
        assertEquals(24L, CacheTree.sizeOf(base))
    }

    @Test fun defaultBoundIsAppliedToPathologicallyDeepTrees() {
        val base = tempDir()
        val top = deepTree(base, depth = CacheTree.DEFAULT_MAX_DEPTH + 40, bytes = 1_000)
        base.fileOfSize("near.bin", 8)
        assertEquals("the leaf lies below the default bound and is not counted", 8L, CacheTree.sizeOf(base))
        assertFalse("and is not falsely reported as deleted", CacheTree.deleteTree(base, top))
        assertTrue(top.exists())
    }

    @Test fun depthBoundStopsTheWalkAndNeverReportsAPartialDeleteAsComplete() {
        val base = tempDir()
        val top = deepTree(base, depth = 50, bytes = 500)
        base.fileOfSize("near.bin", 10)
        assertEquals("the leaf is below the bound, so it is not counted", 10L, CacheTree.sizeOf(base, maxDepth = 10))
        assertFalse("cannot honestly delete what it cannot reach", CacheTree.deleteTree(base, top, maxDepth = 10))
        assertTrue(top.exists())
        assertTrue("with enough depth it succeeds", CacheTree.deleteTree(base, top, maxDepth = 100))
        assertFalse(top.exists())
    }

    @Test fun entryBoundIsRespected() {
        val base = tempDir()
        repeat(40) { base.fileOfSize("f$it.bin", 1) }
        assertEquals(10L, CacheTree.sizeOf(base, maxEntries = 10))
        assertFalse(CacheTree.deleteTree(base, base, maxEntries = 10))
    }

    @Test fun symlinksAreNeverFollowedMeasuredOrUsedToDeleteTheirTarget() {
        val base = tempDir(); val outside = tempDir()
        val secret = outside.fileOfSize("secret.bin", 5_000)
        val inner = File(base, "inner").also { it.mkdirs() }
        inner.fileOfSize("mine.bin", 100)
        Files.createSymbolicLink(File(inner, "to-outside").toPath(), outside.toPath())
        Files.createSymbolicLink(File(inner, "to-file").toPath(), secret.toPath())
        assertEquals("links count as zero bytes", 100L, CacheTree.sizeOf(base))
        assertTrue(CacheTree.deleteTree(base, inner))
        assertFalse(inner.exists())
        assertTrue("the link target is untouched", secret.exists())
        assertEquals(5_000L, secret.length())
    }

    @Test fun symlinkLoopsTerminate() {
        val base = tempDir()
        val a = File(base, "a").also { it.mkdirs() }
        a.fileOfSize("x.bin", 7)
        Files.createSymbolicLink(File(a, "loop").toPath(), base.toPath())
        assertEquals(7L, CacheTree.sizeOf(base))
        assertTrue(CacheTree.deleteTree(base, a))
        assertTrue("the loop's target (the base itself) survives", base.exists())
    }

    @Test fun aSymlinkAsTheTargetIsRemovedAsALinkOnly() {
        val base = tempDir(); val outside = tempDir()
        outside.fileOfSize("keep.bin", 1)
        val link = File(base, "lnk"); Files.createSymbolicLink(link.toPath(), outside.toPath())
        assertEquals(0L, CacheTree.sizeOf(link))
        assertTrue(CacheTree.deleteTree(base, link))
        assertFalse(Files.exists(link.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertTrue(File(outside, "keep.bin").exists())
    }

    @Test fun targetsOutsideTheBaseAreRefused() {
        val base = tempDir(); val outside = tempDir()
        val victim = outside.fileOfSize("victim.bin", 3)
        val victimDir = File(outside, "dir").also { it.mkdirs() }
        assertFalse(CacheTree.deleteTree(base, victim))
        assertFalse(CacheTree.deleteTree(base, victimDir))
        assertFalse(CacheTree.deleteTree(base, File(base, "../${outside.name}/victim.bin")))
        assertTrue(victim.exists() && victimDir.exists())
    }

    @Test fun ordinaryTreesAndMissingPathsBehave() {
        val base = tempDir()
        val d = File(base, "a/b/c").also { it.mkdirs() }
        d.fileOfSize("1.bin", 10); File(base, "a").fileOfSize("2.bin", 20)
        assertEquals(30L, CacheTree.sizeOf(File(base, "a")))
        assertTrue(CacheTree.deleteTree(base, File(base, "a")))
        assertFalse(File(base, "a").exists())
        assertEquals(0L, CacheTree.sizeOf(File(base, "missing")))
        assertTrue(CacheTree.deleteTree(base, base.fileOfSize("single.bin", 1)))
    }
}
