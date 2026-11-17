package com.patronhubdevs.mobilecleaner.storage

import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.ScanDiagnostics
import com.patronhubdevs.mobilecleaner.domain.model.UNKNOWN_SIZE
import com.patronhubdevs.mobilecleaner.permissions.MediaKind
import com.patronhubdevs.mobilecleaner.permissions.StoragePermissionPolicy as P
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaRowMapperTest {
    private val uri = "content://media/external/images/media"
    private fun row(path: String?, name: String? = "a.jpg", size: Long? = 10, sec: Long? = 5, mime: String? = "image/jpeg", id: Long = 7) =
        MediaRow(id, name, path, size, sec, mime)

    @Test fun api29UsesRelativePath() {
        val item = MediaRowMapper(uri, 29, "/storage/emulated/0/").map(row("DCIM/Camera/"))!!
        assertEquals("DCIM/Camera/a.jpg", item.relativePath)
        assertEquals("DCIM/Camera", item.parentPath)
        assertEquals("content://media/external/images/media/7", item.uri)
        assertEquals("ms:7", item.id)
        assertEquals(5_000, item.lastModifiedMillis)
        assertEquals(FileCategory.IMAGE, item.category)
    }

    @Test fun api26to28UsesAbsoluteDataPathAndStripsVolumePrefix() {
        val mapper = MediaRowMapper(uri, 28, "/storage/emulated/0/")
        assertEquals("DCIM/a.jpg", mapper.map(row("/storage/emulated/0/DCIM/a.jpg"))!!.relativePath)
        assertEquals("Music/a.jpg", mapper.map(row("/storage/ABCD-1234/Music/a.jpg"))!!.relativePath)
        assertNull("unknown location is not guessed", mapper.map(row("/data/local/a.jpg")))
    }

    @Test fun api28StaleRowsAreDropped() {
        val mapper = MediaRowMapper(uri, 28, "/storage/emulated/0/", fileExists = { false })
        assertNull(mapper.map(row("/storage/emulated/0/DCIM/gone.jpg")))
    }

    @Test fun unknownSizeStaysUnknown() {
        assertEquals(UNKNOWN_SIZE, MediaRowMapper(uri, 30, "/").map(row("DCIM/", size = null))!!.sizeBytes)
    }

    @Test fun unusableRowsAreRejected() {
        val m = MediaRowMapper(uri, 30, "/")
        assertNull(m.map(row("DCIM/", name = null)))
        assertNull(m.map(row("DCIM/", name = "")))
        assertNull(m.map(row(null)))
        assertNull(m.map(row("../Android/", name = "a.jpg")))
        assertNull(m.map(row("DCIM/", name = "../x.jpg")))
    }

    @Test fun forcedCategoryOnlyAppliesWhenContentGivesNoHint() {
        val audio = MediaRowMapper("content://media/external/audio/media", 30, "/", forcedCategory = FileCategory.AUDIO)
        assertEquals(FileCategory.AUDIO, audio.map(row("Recordings/", name = "voice", mime = null))!!.category)
        assertEquals(FileCategory.IMAGE, audio.map(row("Recordings/", name = "x.jpg", mime = "image/jpeg"))!!.category)
    }
}

class MediaStoreScannerTest {
    private class FakeCollection(
        override val label: String,
        private val readable: Boolean = true,
        private val rows: List<MediaRow> = emptyList(),
        private val failOnCall: Int? = null,
        private val throwOnCall: Int? = null,
        private val stalled: Boolean = false,
        private val mapper: MediaRowMapper = MediaRowMapper("content://media/external/images/media", 30, "/"),
    ) : MediaCollection {
        val afterIds = mutableListOf<Long>()
        override fun isReadable() = readable
        override fun page(afterId: Long, limit: Int): MediaPage {
            afterIds.add(afterId)
            val call = afterIds.size
            if (call == failOnCall) return MediaPage.Failed("boom")
            if (call == throwOnCall) throw SecurityException("revoked")
            if (stalled) return MediaPage.Rows(rows.take(limit)) // ignores afterId on purpose
            return MediaPage.Rows(rows.filter { it.id > afterId }.sortedBy { it.id }.take(limit))
        }
        override fun toItem(row: MediaRow): FileItem? = mapper.map(row)
    }

    private fun rows(n: Int) = (1..n).map { MediaRow(it.toLong(), "f$it.jpg", "DCIM/", 10, 1, "image/jpeg") }

    private fun scan(vararg c: MediaCollection, pageSize: Int = 2): Pair<List<FileItem>, ScanDiagnostics> {
        val d = ScanDiagnostics()
        val items = runBlocking { MediaStoreScanner(pageSize).scan(c.toList(), d).toList() }
        return items to d
    }

    @Test fun paginatesWithKeysetAndEmitsEveryRowOnce() {
        val c = FakeCollection("Images", rows = rows(5))
        val (items, d) = scan(c)
        assertEquals((1..5).map { "ms:$it" }, items.map { it.id })
        assertEquals(listOf(0L, 2L, 4L), c.afterIds)
        assertEquals(0, d.inaccessibleCount)
        assertTrue(d.failedSources.isEmpty())
    }

    @Test fun exactMultipleOfPageSizeEndsOnEmptyPage() {
        val c = FakeCollection("Images", rows = rows(4))
        val (items, _) = scan(c)
        assertEquals(4, items.size)
        assertEquals(listOf(0L, 2L, 4L), c.afterIds)
    }

    @Test fun collectionWithoutPermissionIsReportedAsNotScanned() {
        val denied = FakeCollection("Videos", readable = false, rows = rows(3))
        val ok = FakeCollection("Images", rows = rows(1))
        val (items, d) = scan(denied, ok)
        assertEquals(1, items.size)
        assertTrue(denied.afterIds.isEmpty())
        assertEquals(listOf("Videos (no permission)"), d.failedSources)
    }

    @Test fun failedQueryKeepsEarlierRowsButFlagsTheSource() {
        val (items, d) = scan(FakeCollection("Images", rows = rows(6), failOnCall = 2))
        assertEquals(2, items.size)
        assertEquals(listOf("Images (query failed)"), d.failedSources)
    }

    @Test fun securityExceptionDuringQueryIsContained() {
        val (items, d) = scan(FakeCollection("Audio", rows = rows(6), throwOnCall = 1), FakeCollection("Images", rows = rows(1)))
        assertEquals(1, items.size)
        assertEquals(listOf("Audio (query failed)"), d.failedSources)
    }

    @Test fun staleOrUnusableRowsAreCountedAsInaccessibleNotScanned() {
        val staleMapper = MediaRowMapper("content://media/external/images/media", 28, "/storage/emulated/0/", fileExists = { it.endsWith("ok.jpg") })
        val rs = listOf(
            MediaRow(1, "ok.jpg", "/storage/emulated/0/DCIM/ok.jpg", 1, 1, "image/jpeg"),
            MediaRow(2, "gone.jpg", "/storage/emulated/0/DCIM/gone.jpg", 1, 1, "image/jpeg"),
            MediaRow(3, null, "/storage/emulated/0/DCIM/", 1, 1, null),
        )
        val (items, d) = scan(FakeCollection("Images", rows = rs, mapper = staleMapper), pageSize = 10)
        assertEquals(listOf("ms:1"), items.map { it.id })
        assertEquals(2, d.inaccessibleCount)
    }

    @Test fun stalledPaginationTerminatesAndIsFlagged() {
        val (items, d) = scan(FakeCollection("Images", rows = rows(2), stalled = true))
        assertEquals(2, items.size)
        assertEquals(listOf("Images (pagination stalled)"), d.failedSources)
    }

    @Test fun cancellationStopsQueryingFurtherPages() {
        val c = FakeCollection("Images", rows = rows(100))
        runBlocking { MediaStoreScanner(2).scan(listOf(c), ScanDiagnostics()).first() }
        assertEquals(listOf(0L), c.afterIds)
    }

    @Test fun pageSizeMustBePositive() {
        try { MediaStoreScanner(0); org.junit.Assert.fail() } catch (_: IllegalArgumentException) { }
    }
}

class CollectionPermissionPolicyTest {
    private val img = P.READ_MEDIA_IMAGES
    private val vid = P.READ_MEDIA_VIDEO
    private val aud = P.READ_MEDIA_AUDIO
    private val sel = P.READ_MEDIA_VISUAL_USER_SELECTED

    @Test fun legacyUsesSingleReadPermissionForEverything() {
        MediaKind.entries.forEach { assertTrue(P.canReadCollection(30, it, setOf(P.READ_EXTERNAL_STORAGE))) }
        MediaKind.entries.forEach { assertFalse(P.canReadCollection(30, it, emptySet())) }
    }

    @Test fun granularPermissionsApplyPerCollection() {
        assertTrue(P.canReadCollection(33, MediaKind.IMAGES, setOf(img)))
        assertFalse(P.canReadCollection(33, MediaKind.VIDEO, setOf(img)))
        assertTrue(P.canReadCollection(33, MediaKind.AUDIO, setOf(aud)))
        assertFalse(P.canReadCollection(33, MediaKind.AUDIO, setOf(img, vid)))
    }

    @Test fun selectedPhotosGrantCoversImagesAndVideoButNotAudioOnApi34() {
        assertTrue(P.canReadCollection(34, MediaKind.IMAGES, setOf(sel)))
        assertTrue(P.canReadCollection(34, MediaKind.VIDEO, setOf(sel)))
        assertFalse(P.canReadCollection(34, MediaKind.AUDIO, setOf(sel)))
        assertFalse(P.canReadCollection(33, MediaKind.IMAGES, setOf(sel)))
    }

    @Test fun nonMediaFilesCollectionDisappearsOnApi33() {
        assertTrue(P.isCollectionApplicable(32, MediaKind.OTHER_FILES))
        assertFalse(P.isCollectionApplicable(33, MediaKind.OTHER_FILES))
        assertFalse(P.canReadCollection(33, MediaKind.OTHER_FILES, setOf(img, vid, aud)))
        assertTrue(P.isCollectionApplicable(33, MediaKind.IMAGES))
    }

    @Test fun revocationDowngradesPerCollection() {
        val granted = mutableSetOf(img, vid, aud)
        assertTrue(P.canReadCollection(33, MediaKind.VIDEO, granted))
        granted.remove(vid)
        assertFalse(P.canReadCollection(33, MediaKind.VIDEO, granted))
        assertTrue(P.canReadCollection(33, MediaKind.IMAGES, granted))
    }
}
