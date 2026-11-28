package com.patronhubdevs.mobilecleaner.cleaner

import com.patronhubdevs.mobilecleaner.FakeDeleter
import com.patronhubdevs.mobilecleaner.fileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import com.patronhubdevs.mobilecleaner.presentation.common.DeletionController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private fun mediaFile(n: String, size: Long = 50) =
    fileItem("DCIM/$n", size, source = FileSource.MEDIA_STORE).copy(uri = "content://media/external/images/media/$n")

private const val SAF_TREE = "content://com.android.externalstorage.documents/tree/primary%3ADownload"
private fun safFile(n: String) = fileItem("Download/$n", 50, source = FileSource.SAF, tree = SAF_TREE)
    .copy(uri = "$SAF_TREE/document/primary%3ADownload%2F$n")

/** F-07: every failure carries a specific, typed reason and never leaks a path or URI. */
class TypedFailureTest {
    private fun media(sdk: Int, e: Exception) =
        MediaDeleter(FakeMediaOps(sdk).apply { behaviour = { throw e } }, sdk).delete(mediaFile("1")) as DeleteOutcome.Failed

    private fun saf(e: Exception): DeleteOutcome.Failed {
        val ops = FakeSafOps().apply { deleteThrows = e }; val item = safFile("a"); ops.add(item)
        return SafDeleter(ops).delete(item) as DeleteOutcome.Failed
    }

    @Test fun permissionFailures() {
        assertEquals(FailureReason.PERMISSION_DENIED, media(28, SecurityException()).reason)
        assertEquals(FailureReason.PERMISSION_DENIED, saf(SecurityException()).reason)
        val ops = FakeSafOps().apply { write = false }; val item = safFile("a"); ops.add(item)
        assertEquals(FailureReason.PERMISSION_DENIED, (SafDeleter(ops).delete(item) as DeleteOutcome.Failed).reason)
        assertTrue("nothing was attempted without access", ops.deleteCalls.isEmpty())
    }

    @Test fun invalidUrisAreTypedNotGenericIoErrors() {
        assertEquals(FailureReason.INVALID_URI, media(30, IllegalArgumentException("Invalid URI: content://secret/x")).reason)
        assertEquals(FailureReason.INVALID_URI, saf(IllegalArgumentException("bad document id")).reason)
        val noTree = fileItem("Download/a", 5, source = FileSource.SAF, tree = null)
        assertEquals(FailureReason.PERMISSION_DENIED, (SafDeleter(FakeSafOps()).delete(noTree) as DeleteOutcome.Failed).reason)
        val wrongScheme = safFile("a").copy(uri = "content://some.other.provider/doc/1")
        assertEquals(FailureReason.UNSUPPORTED, (SafDeleter(FakeSafOps()).delete(wrongScheme) as DeleteOutcome.Failed).reason)
    }

    @Test fun providerErrorsKeepOnlyTheExceptionType() {
        val m = media(30, IllegalStateException("provider died at content://media/external/images/media/1 /storage/emulated/0/DCIM/1.jpg"))
        assertEquals(FailureReason.PROVIDER_ERROR, m.reason)
        assertEquals("IllegalStateException", m.detail)
        val s = saf(RuntimeException("secret path /storage/emulated/0/Download/a"))
        assertEquals(FailureReason.PROVIDER_ERROR, s.reason)
        assertEquals("RuntimeException", s.detail)
        assertEquals(FailureReason.IO_ERROR, media(30, java.io.IOException("disk")).reason)
        assertEquals(FailureReason.IO_ERROR, saf(java.io.IOException("disk")).reason)
    }

    @Test fun reportTextNamesTheReasonAndNeverThePath() = runBlocking {
        val a = fileItem("Download/secret-folder/a.tmp", 10)
        val deleter = FakeDeleter(throwing = setOf(a.id), existing = listOf(a))
        val r = CleanupExecutor(deleter).execute(DeletionPlanner().plan(listOf(a)).confirm())
        val text = r.failed.single().reason
        assertEquals("Storage provider error (IllegalStateException)", text)
        assertFalse(text.contains("boom"))
        assertFalse(text.contains("secret-folder"))
        assertEquals(0, r.freedBytes)
    }

    @Test fun everyFailureReasonHasAUserFacingMessage() {
        for (r in FailureReason.entries) assertTrue("$r", r.message.isNotBlank())
        assertEquals(FailureReason.entries.size, FailureReason.entries.map { it.message }.toSet().size)
    }

    @Test fun afterConsentRetryErrorIsTypedAndStillNeverCountedAsDeleted() = runBlocking {
        val a = fileItem("DCIM/a.jpg", 10)
        val deleter = object : FileDeleter {
            override suspend fun delete(item: FileItem) = DeleteOutcome.NeedsConsent
            override suspend fun exists(item: FileItem) = true
            override suspend fun afterConsentDialog(item: FileItem) { throw IllegalStateException("x") }
        }
        val r = CleanupExecutor(deleter).reconcileAfterConsent(listOf(a))
        assertTrue(r.deleted.isEmpty())
        assertEquals("Storage provider error (IllegalStateException)", r.failed.single().reason)
    }
}

/** F-07: CancellationException is never swallowed, mapped to a failure or counted as an outcome. */
class CancellationPropagationTest {
    private fun assertCancels(block: suspend () -> Unit) {
        try {
            runBlocking { block() }
            fail("CancellationException must propagate")
        } catch (_: CancellationException) {
        }
    }

    private class CancellingDeleter(val where: String) : FileDeleter {
        override suspend fun delete(item: FileItem): DeleteOutcome = if (where == "delete") throw CancellationException("c") else DeleteOutcome.Deleted
        override suspend fun exists(item: FileItem): Boolean = if (where == "exists") throw CancellationException("c") else false
        override suspend fun afterConsentDialog(item: FileItem) { if (where == "after") throw CancellationException("c") }
    }

    @Test fun executorRethrowsFromDeleteAndExists() {
        val a = fileItem("Download/a.tmp", 1)
        for (where in listOf("delete", "exists")) assertCancels { CleanupExecutor(CancellingDeleter(where)).execute(DeletionPlanner().plan(listOf(a)).confirm()) }
    }

    @Test fun reconcileRethrowsFromRetryAndExists() {
        val a = fileItem("DCIM/a.jpg", 1)
        for (where in listOf("after", "exists")) assertCancels { CleanupExecutor(CancellingDeleter(where)).reconcileAfterConsent(listOf(a)) }
    }

    @Test fun verifyOnlyAndRevalidateRethrow() {
        val a = fileItem("DCIM/a.jpg", 1)
        assertCancels { CleanupExecutor(CancellingDeleter("exists")).verifyOnly(listOf(a), FailureReason.INTERNAL_ERROR) }
        assertCancels { CleanupExecutor(CancellingDeleter("exists")).revalidate(listOf(a)) }
    }

    @Test fun platformDeletersRethrowCancellation() {
        val media = MediaDeleter(FakeMediaOps(30).apply { behaviour = { throw CancellationException("c") } }, 30)
        try { media.delete(mediaFile("1")); fail() } catch (_: CancellationException) {}
        try { media.retryAfterConsent(mediaFile("1")); fail() } catch (_: CancellationException) {}
        val ops = FakeSafOps().apply { deleteThrows = CancellationException("c") }; val item = safFile("a"); ops.add(item)
        try { SafDeleter(ops).delete(item); fail() } catch (_: CancellationException) {}
    }

    @Test fun cancelledOperationLeavesNoFakeReportAndNothingIsCountedDeleted() {
        val a = fileItem("Download/a.tmp", 10)
        val started = CompletableDeferred<Unit>()
        val hanging = object : FileDeleter {
            override suspend fun delete(item: FileItem): DeleteOutcome { started.complete(Unit); awaitCancellation() }
            override suspend fun exists(item: FileItem) = true
        }
        val removed = mutableSetOf<String>()
        val recorded = mutableListOf<AuditEntry>()
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val c = DeletionController(
            scope, DeletionPlanner(), CleanupExecutor(hanging),
            onItemsRemoved = { removed += it }, audit = AuditSink { recorded += it },
        )
        c.preview(listOf(a)); c.confirm()
        assertTrue(started.isCompleted)
        scope.cancel()
        assertNull("cancellation is not turned into an error report", c.state.value.report)
        assertTrue(removed.isEmpty())
        assertTrue("nothing audited for an operation that never finished", recorded.isEmpty())
    }
}

/** F-07: an unexpected error mid-operation is reported from verification, never assumed. */
class ControllerFailSafeTest {
    private class ExplodingExecutor(d: FileDeleter) : CleanupExecutor(d) {
        override suspend fun execute(confirmed: ConfirmedDeletion): CleanupReport = throw IllegalStateException("secret /storage/emulated/0/x")
    }

    @Test fun unexpectedExecutorErrorIsVerifiedPerItemAndTyped() {
        val a = fileItem("Download/a.tmp", 10); val b = fileItem("Download/b.tmp", 20)
        val deleter = FakeDeleter(existing = listOf(a, b))
        deleter.existingIds.remove(a.id) // a really is gone
        val recorded = mutableListOf<AuditEntry>(); val removed = mutableSetOf<String>()
        val c = DeletionController(CoroutineScope(Dispatchers.Unconfined), DeletionPlanner(), ExplodingExecutor(deleter), { removed += it }, audit = AuditSink { recorded += it })
        c.preview(listOf(a, b)); c.confirm()
        val s = c.state.value
        assertTrue(s.finished); assertFalse(s.running)
        assertEquals(listOf(a.id), s.report!!.deleted.map { it.id })
        assertEquals("Cleanup stopped by an unexpected error (IllegalStateException)", s.report!!.failed.single().reason)
        assertFalse(s.report!!.failed.single().reason.contains("secret"))
        assertEquals(setOf(a.id), removed)
        assertEquals(2, recorded.size)
        assertTrue("no deletion attempt was made by the fail-safe path", deleter.deleteCalls.isEmpty())
    }
}

/** F-08: bounded sequential consent requests, aggregated, verified. */
class ConsentChunkingTest {
    private val chunker = ConsentChunker(250)

    private fun items(n: Int) = (1..n).map { fileItem("DCIM/img$it.jpg", 10, id = "id$it") }

    private fun controller(d: FakeDeleter, removed: MutableSet<String> = mutableSetOf()) =
        DeletionController(CoroutineScope(Dispatchers.Unconfined), DeletionPlanner(), CleanupExecutor(d), { removed += it })

    private fun needsConsent(all: List<FileItem>) = FakeDeleter(outcomes = all.associate { it.id to DeleteOutcome.NeedsConsent }, existing = all)

    /** One fake system dialog: [approve] decides which of the chunk's files Android deletes. */
    private fun round(c: DeletionController, d: FakeDeleter, approve: (FileItem) -> Boolean): List<FileItem> {
        val chunk = chunker.next(c.state.value.consentItems)
        c.consentRequested(chunk)
        chunk.filter(approve).forEach { d.existingIds.remove(it.id) }
        c.onConsentResult()
        return chunk
    }

    @Test fun fiveThousandItemsAreRequestedInBoundedSequentialRounds() {
        val all = items(5_000); val d = needsConsent(all); val removed = mutableSetOf<String>()
        val c = controller(d, removed)
        c.preview(all); c.confirm()
        assertEquals(5_000, c.state.value.consentItems.size)
        var rounds = 0
        while (c.state.value.consentItems.isNotEmpty()) {
            val chunk = round(c, d) { true }
            assertTrue("chunk of ${chunk.size} exceeds the bound", chunk.size <= 250)
            rounds++
            assertTrue("runaway loop", rounds <= 100)
        }
        assertEquals(20, rounds)
        assertEquals(chunker.rounds(5_000), rounds)
        val s = c.state.value
        assertTrue(s.finished)
        assertEquals(5_000, s.report!!.deleted.size)
        assertEquals(50_000L, s.report!!.freedBytes)
        assertTrue(s.report!!.failed.isEmpty())
        assertEquals(5_000, removed.size)
        assertTrue(d.existingIds.isEmpty())
    }

    @Test fun partialApprovalWithinAChunkIsReportedHonestlyAndLaterChunksStillRun() {
        val all = items(600); val d = needsConsent(all)
        val c = controller(d)
        c.preview(all); c.confirm()
        val half = all.take(125).map { it.id }.toSet()
        round(c, d) { it.id in half }                 // chunk 1: only 125 of 250 approved
        assertFalse(c.state.value.finished)
        round(c, d) { true }; round(c, d) { true }    // chunks 2 and 3 (250 + 100)
        val s = c.state.value
        assertTrue(s.finished)
        assertEquals(125 + 250 + 100, s.report!!.deleted.size)
        assertEquals(125, s.report!!.failed.size)
        assertTrue(s.report!!.failed.all { it.reason == FailureReason.CONSENT_DECLINED.message })
        assertEquals((125 + 250 + 100) * 10L, s.report!!.freedBytes)
    }

    @Test fun declinedBatchStopsFurtherRequestsAndMarksTheRestNotAttempted() {
        val all = items(1_000); val d = needsConsent(all); val removed = mutableSetOf<String>()
        val c = controller(d, removed)
        c.preview(all); c.confirm()
        round(c, d) { true }                          // chunk 1 approved
        round(c, d) { false }                         // chunk 2 declined entirely
        val s = c.state.value
        assertTrue("no more dialogs after a declined batch", s.finished && s.consentItems.isEmpty())
        assertEquals(250, s.report!!.deleted.size)
        assertEquals(250, s.report!!.failed.count { it.reason == FailureReason.CONSENT_DECLINED.message })
        assertEquals(500, s.report!!.failed.count { it.reason == FailureReason.NOT_ATTEMPTED.message })
        assertEquals(250, removed.size)
        assertEquals("not-attempted files are untouched", 750, d.existingIds.size)
    }

    @Test fun approvalIsNeverTrustedOnlyAbsenceCounts() {
        val all = items(300); val d = needsConsent(all)
        val c = controller(d)
        c.preview(all); c.confirm()
        // Android says OK for the chunk, but the provider keeps the files ("lies"): nothing is deleted from our side.
        val chunk = chunker.next(c.state.value.consentItems)
        c.consentRequested(chunk); c.onConsentResult()
        assertEquals(0, c.state.value.report!!.deleted.size)
        val r = c.state.value.report!!
        assertEquals(250, r.failed.count { it.reason == FailureReason.CONSENT_DECLINED.message })
        assertEquals("the declined batch ends the operation", 50, r.failed.count { it.reason == FailureReason.NOT_ATTEMPTED.message })
        assertEquals(300, d.existingIds.size)
    }

    @Test fun chunkerBoundsAndValidates() {
        assertEquals(0, ConsentChunker(250).rounds(0))
        assertEquals(1, ConsentChunker(250).rounds(250))
        assertEquals(2, ConsentChunker(250).rounds(251))
        assertEquals(listOf(1, 2), ConsentChunker(2).next(items(5)).map { it.id.removePrefix("id").toInt() })
        assertEquals(3, ConsentChunker(10).next(items(3)).size)
        assertTrue(ConsentChunker().next(emptyList()).isEmpty())
        try { ConsentChunker(0); fail() } catch (_: IllegalArgumentException) {}
        assertTrue(ConsentChunker.DEFAULT_MAX_PER_REQUEST in 1..500)
    }

    @Test fun consentUnavailableChecksOnlyAndNeverRetriesOrAssumesSuccess() {
        val a = fileItem("DCIM/a.jpg", 10); val b = fileItem("DCIM/b.jpg", 20)
        val d = needsConsent(listOf(a, b))
        val c = controller(d)
        c.preview(listOf(a, b)); c.confirm()
        val callsBefore = d.deleteCalls.size
        d.existingIds.remove(a.id) // a vanished by other means
        c.onConsentUnavailable()
        val s = c.state.value
        assertTrue(s.finished)
        assertEquals(listOf(a.id), s.report!!.deleted.map { it.id })
        assertEquals("Not deleted (Android could not show the confirmation dialog)", s.report!!.failed.single().reason)
        assertEquals("no deletion was retried", callsBefore, d.deleteCalls.size)
        assertNotNull(s.report)
    }
}
