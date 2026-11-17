package com.patronhubdevs.mobilecleaner.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PathGuardTest {
    @Test fun normalizesRedundantSegments() {
        assertEquals("a/b/c", PathGuard.normalizeRelative("a//b/./c/"))
        assertEquals("", PathGuard.normalizeRelative(""))
        assertEquals("Download/x.apk", PathGuard.normalizeRelative("Download\\x.apk"))
    }

    @Test fun rejectsTraversal() {
        assertNull(PathGuard.normalizeRelative("../secret"))
        assertNull(PathGuard.normalizeRelative("a/../../b"))
        assertNull(PathGuard.normalizeRelative("a/b/.."))
    }

    @Test fun rejectsAbsoluteEncodedAndNulPaths() {
        assertNull(PathGuard.normalizeRelative("/etc/passwd"))
        assertNull(PathGuard.normalizeRelative("C:\\Windows"))
        assertNull(PathGuard.normalizeRelative("a/%2e%2e/b"))
        assertNull(PathGuard.normalizeRelative("a%2Fb"))
        assertNull(PathGuard.normalizeRelative("a\u0000b"))
    }

    @Test fun fileNameMustBeSingleSegment() {
        assertTrue(PathGuard.isSafeFileName("photo.jpg"))
        assertTrue(PathGuard.isSafeFileName(".nomedia"))
        assertFalse(PathGuard.isSafeFileName(".."))
        assertFalse(PathGuard.isSafeFileName("a/b"))
        assertFalse(PathGuard.isSafeFileName(""))
        assertFalse(PathGuard.isSafeFileName("a\\b"))
    }

    @Test fun isWithinRespectsDirectoryBoundaries() {
        val base = Files.createTempDirectory("guard").toFile()
        try {
            val inside = File(base, "cache/a.tmp").also { it.parentFile.mkdirs(); it.writeText("x") }
            val sibling = File(base.parentFile, base.name + "-evil").also { it.mkdirs() }
            assertTrue(PathGuard.isWithin(base, inside))
            assertTrue(PathGuard.isWithin(base, base))
            assertFalse("prefix match must not count", PathGuard.isWithin(base, sibling))
            assertFalse(PathGuard.isWithin(base, File(base, "../outside.txt")))
            sibling.delete()
        } finally {
            base.deleteRecursively()
        }
    }

    @Test fun isWithinFollowsSymlinks() {
        val base = Files.createTempDirectory("guard").toFile()
        val outside = Files.createTempDirectory("outside").toFile()
        try {
            val link = File(base, "link")
            val created = runCatching { Files.createSymbolicLink(link.toPath(), outside.toPath()) }.isSuccess
            assumeTrue("symlinks unavailable", created)
            assertFalse(PathGuard.isWithin(base, File(link, "file.txt")))
        } finally {
            base.deleteRecursively()
            outside.deleteRecursively()
        }
    }
}
