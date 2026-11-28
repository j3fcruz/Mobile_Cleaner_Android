package com.patronhubdevs.mobilecleaner.cleaner

import com.patronhubdevs.mobilecleaner.FakeDeleter
import com.patronhubdevs.mobilecleaner.fileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import com.patronhubdevs.mobilecleaner.presentation.common.DeletionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** F-09: process death mid-operation. State is re-validated, never trusted, and never resumed without a new confirmation. */
class PendingRestorationTest {
    private val dir: File = Files.createTempDirectory("pending-test").toFile().also { it.deleteOnExit() }
    private val file = File(dir, "pending-cleaner.txt")
    private val store = FilePendingDeletionStore(file)

    private class Stats(private val map: Map<String, FileStat?>) : FileStatProvider {
        override suspend fun stat(item: FileItem): FileStat? = map[item.id]
    }

    private fun controller(
        deleter: FakeDeleter,
        stats: FileStatProvider? = null,
        removed: MutableSet<String> = mutableSetOf(),
        audit: MutableList<AuditEntry>? = null,
        withStore: Boolean = true,
    ) = DeletionController(
        scope = CoroutineScope(Dispatchers.Unconfined),
        planner = DeletionPlanner(),
        executor = CleanupExecutor(deleter, stats = stats),
        onItemsRemoved = { removed += it },
        audit = audit?.let { sink -> AuditSink { sink += it } },
        pendingStore = if (withStore) store else null,
    )

    private fun saved() = runBlocking { store.load() }

    private val a = fileItem("DCIM/a.jpg", 10, modified = 1_000)
    private val b = fileItem("DCIM/b.jpg", 20, modified = 2_000)
    private val c = fileItem("DCIM/c.jpg", 30, modified = 3_000)

    // ------------------------------------------------------------------ codec / store

    @Test fun codecRoundTripsEveryFieldIncludingAwkwardText() {
        val odd = fileItem("Pics/we\tird\nname ~ é 日本.jpg", 7, source = FileSource.SAF, tree = "content://tree/x%3Ay", root = "root 1", children = null)
            .copy(mimeType = "image/jpeg", uri = "content://p/doc/a b&c=d%20e", id = "id with ~ and \t tab")
        val dirItem = fileItem("Pics/empty", isDir = true, children = 0).copy(mimeType = null)
        val unknown = fileItem("x/y", 1).copy(sizeBytes = -1L, lastModifiedMillis = 0L)
        val items = listOf(odd, dirItem, unknown, a)
        assertEquals(items, PendingDeletionCodec.decode(PendingDeletionCodec.encode(items)))
        assertEquals(emptyList<FileItem>(), PendingDeletionCodec.decode(PendingDeletionCodec.encode(emptyList())))
    }

    @Test fun codecRejectsAnythingThatIsNotAValidCurrentFile() {
        val good = PendingDeletionCodec.encode(listOf(a))
        assertNull(PendingDeletionCodec.decode(""))
        assertNull(PendingDeletionCodec.decode("garbage"))
        assertNull(PendingDeletionCodec.decode(good.replace("PHD-PENDING 1", "PHD-PENDING 9")))
        assertNull("truncated line", PendingDeletionCodec.decode(good.trimEnd('\n').dropLast(20)))
        assertNull("bad enum", PendingDeletionCodec.decode(good.replace("MEDIA_STORE", "NOPE")))
        assertNull("bad number", PendingDeletionCodec.decode(good.replace("\t10\t", "\tten\t")))
        assertNull("bad boolean", PendingDeletionCodec.decode(good.replace("\tfalse\t", "\tmaybe\t")))
    }

    @Test fun storeSavesLoadsReplacesAndClears() = runBlocking {
        assertTrue(store.load().isEmpty())
        store.save(listOf(a, b)); assertEquals(listOf(a, b), store.load())
        store.save(listOf(c)); assertEquals(listOf(c), store.load())
        store.save(emptyList()); assertFalse("saving nothing clears", file.exists())
        store.save(listOf(a)); store.clear(); assertTrue(store.load().isEmpty())
    }

    @Test fun corruptStoreIsDiscardedAndYieldsNothing() = runBlocking {
        file.writeText("PHD-PENDING 1\nnot\ta\tvalid\tline\n")
        assertTrue(store.load().isEmpty())
        assertFalse("unreadable state is removed", file.exists())
        File(file.absolutePath + ".tmp").writeText("half written")
        assertTrue("a leftover temp file is never read", store.load().isEmpty())
    }

    // ------------------------------------------------------------------ persistence during the operation

    @Test fun inFlightItemsAreRecordedAtConfirmAndKeptWhileConsentIsPending() {
        val d = FakeDeleter(outcomes = mapOf(a.id to DeleteOutcome.NeedsConsent, b.id to DeleteOutcome.NeedsConsent), existing = listOf(a, b))
        val ctl = controller(d)
        ctl.preview(listOf(a, b)); ctl.confirm()
        assertEquals(setOf(a.id, b.id), saved().map { it.id }.toSet())
        d.existingIds.remove(a.id)
        ctl.consentRequested(listOf(a)); ctl.onConsentResult()
        assertEquals("only what is still pending stays recorded", listOf(b.id), saved().map { it.id })
    }

    @Test fun nothingStaysRecordedAfterTheOperationFinishes() {
        val d = FakeDeleter(existing = listOf(a, b))
        val ctl = controller(d)
        ctl.preview(listOf(a, b)); ctl.confirm()
        assertTrue(ctl.state.value.finished)
        assertTrue(saved().isEmpty())
    }

    // ------------------------------------------------------------------ restoration after process death

    private fun interruptedRun() {
        val d1 = FakeDeleter(outcomes = listOf(a, b, c).associate { it.id to DeleteOutcome.NeedsConsent }, existing = listOf(a, b, c))
        val first = controller(d1)
        first.preview(listOf(a, b, c)); first.confirm() // dialog is open ... process is killed here
        assertEquals(3, saved().size)
    }

    @Test fun restoredStateIsRevalidatedAndNeverDeletedWithoutANewConfirmation() {
        interruptedRun()
        // New process: a was deleted meanwhile, b untouched, c was edited (different size).
        val d2 = FakeDeleter(existing = listOf(b, c))
        val stats = Stats(mapOf(b.id to FileStat(true, b.sizeBytes, b.lastModifiedMillis), c.id to FileStat(true, c.sizeBytes + 5, c.lastModifiedMillis)))
        val removed = mutableSetOf<String>(); val audit = mutableListOf<AuditEntry>()
        val ctl = controller(d2, stats, removed, audit)

        ctl.restorePending()

        val s = ctl.state.value
        assertEquals("only the untouched file is offered again", listOf(b), s.plan!!.allowed)
        assertTrue("explicit confirmation is required", !s.running && !s.finished)
        assertTrue(d2.deleteCalls.isEmpty())
        assertTrue("b still exists", b.id in d2.existingIds)
        assertEquals(setOf(a.id), removed)
        assertEquals("verified-gone and changed items are both recorded", listOf(AuditOutcome.DELETED, AuditOutcome.FAILED), audit.map { it.outcome })
        assertTrue(s.restoredNote!!.contains("1 item(s) are verified gone, 1 changed"))
        assertTrue("offered once: a second death must not re-offer it", saved().isEmpty())

        // Only the user's confirmation deletes it, through the normal verified path.
        ctl.confirm()
        assertEquals(listOf(b.id), ctl.state.value.report!!.deleted.map { it.id })
        assertEquals(setOf(a.id, b.id), removed)
        assertTrue(c.id in d2.existingIds)
    }

    @Test fun everythingAlreadyGoneIsReportedAsVerifiedAndOffersNothing() {
        interruptedRun()
        val d2 = FakeDeleter(existing = emptyList())
        val removed = mutableSetOf<String>()
        val ctl = controller(d2, removed = removed)
        ctl.restorePending()
        val s = ctl.state.value
        assertNull(s.plan)
        assertTrue(s.finished)
        assertEquals(setOf(a.id, b.id, c.id), s.report!!.deleted.map { it.id }.toSet())
        assertEquals(setOf(a.id, b.id, c.id), removed)
        assertTrue(d2.deleteCalls.isEmpty())
    }

    @Test fun itemsWhoseStateCannotBeDeterminedCountAsStillPresentNeverDeleted() {
        interruptedRun()
        val flaky = object : FileDeleter {
            val calls = mutableListOf<String>()
            override suspend fun delete(item: FileItem): DeleteOutcome { calls += item.id; return DeleteOutcome.Deleted }
            override suspend fun exists(item: FileItem): Boolean = throw IllegalStateException("provider unavailable")
        }
        val ctl = DeletionController(CoroutineScope(Dispatchers.Unconfined), DeletionPlanner(), CleanupExecutor(flaky), {}, pendingStore = store)
        ctl.restorePending()
        assertEquals(3, ctl.state.value.plan!!.allowed.size)
        assertTrue(flaky.calls.isEmpty())
        assertTrue(ctl.state.value.report == null)
    }

    @Test fun unrecoverableStateOffersNothingAndDeletesNothing() {
        file.writeText("not a valid file")
        val d = FakeDeleter(existing = listOf(a, b))
        val ctl = controller(d)
        ctl.restorePending()
        assertNull(ctl.state.value.plan)
        assertFalse(ctl.state.value.finished)
        assertNull(ctl.state.value.restoredNote)
        assertTrue(d.deleteCalls.isEmpty())
        assertEquals(setOf(a.id, b.id), d.existingIds)
    }

    @Test fun nothingRecordedMeansNothingHappens() {
        val ctl = controller(FakeDeleter(existing = listOf(a)))
        ctl.restorePending()
        assertNull(ctl.state.value.plan); assertNull(ctl.state.value.report)
    }

    @Test fun restoreIsIgnoredWhileAnOperationIsActive() {
        interruptedRun()
        val d2 = FakeDeleter(existing = listOf(b))
        val ctl = controller(d2)
        ctl.preview(listOf(b))
        ctl.restorePending()
        assertEquals("the user's current preview is not replaced", listOf(b), ctl.state.value.plan!!.allowed)
        assertNull(ctl.state.value.restoredNote)
        assertEquals("still recorded for a later restore", 3, saved().size)
    }

    @Test fun controllerWithoutAStoreSimplyForgets() {
        interruptedRun()
        val ctl = controller(FakeDeleter(existing = listOf(a, b, c)), withStore = false)
        ctl.restorePending()
        assertNull(ctl.state.value.plan)
        assertNotNull(saved())
    }
}
