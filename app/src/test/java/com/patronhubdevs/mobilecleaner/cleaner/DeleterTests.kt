package com.patronhubdevs.mobilecleaner.cleaner

import com.patronhubdevs.mobilecleaner.FakeDeleter
import com.patronhubdevs.mobilecleaner.NOW
import com.patronhubdevs.mobilecleaner.fileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import com.patronhubdevs.mobilecleaner.presentation.common.DeletionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException

private const val TREE = "content://com.android.externalstorage.documents/tree/primary%3ADownload"
private fun safUri(name: String) = "content://com.android.externalstorage.documents/tree/primary%3ADownload/document/primary%3ADownload%2F$name"

private fun safItem(name: String, size: Long = 100, dir: Boolean = false, children: Int? = null, tree: String? = TREE): FileItem =
    fileItem("Download/$name", size, isDir = dir, children = children, source = FileSource.SAF, tree = tree).copy(uri = safUri(name))

private fun mediaItem(name: String, size: Long = 100): FileItem =
    fileItem("DCIM/$name", size, source = FileSource.MEDIA_STORE).copy(uri = "content://media/external/images/media/$name")

class FakeSafOps : SafDeleteOps {
    val docs = mutableMapOf<String, Boolean>() // uri -> isDirectory
    var write = true
    var read = true
    var existsOverride: Boolean? = null
    var existsUnknown = false
    var emptyDir: Boolean? = true
    var deleteReturns = true
    var removeOnDelete = true
    var deleteThrows: Exception? = null
    val deleteCalls = mutableListOf<String>()

    fun add(item: FileItem) { docs[item.uri] = item.isDirectory }
    override fun hasWriteAccess(treeUri: String) = write
    override fun hasReadAccess(treeUri: String) = read
    override fun exists(docUri: String): Boolean? = if (existsUnknown) null else (existsOverride ?: docs.containsKey(docUri))
    override fun isDirectory(docUri: String): Boolean? = docs[docUri]
    override fun isEmptyDirectory(treeUri: String, docUri: String): Boolean? = emptyDir
    override fun delete(docUri: String): Boolean {
        deleteCalls.add(docUri)
        deleteThrows?.let { throw it }
        if (deleteReturns && removeOnDelete) docs.remove(docUri)
        return deleteReturns
    }
}

class FakeMediaOps(var sdk: Int = 30) : MediaDeleteOps {
    val present = mutableSetOf<String>()
    var behaviour: (String) -> Int = { uri -> if (present.remove(uri)) 1 else 0 }
    var existsResult: (String) -> Boolean? = { present.contains(it) }
    val deleteCalls = mutableListOf<String>()
    override fun delete(uri: String): Int { deleteCalls.add(uri); return behaviour(uri) }
    override fun exists(uri: String): Boolean? = existsResult(uri)
}

class SafDeleterTest {
    private fun deleter(ops: FakeSafOps) = SafDeleter(ops)

    @Test fun deletesExistingFile() {
        val ops = FakeSafOps(); val item = safItem("a.tmp"); ops.add(item)
        assertEquals(DeleteOutcome.Deleted, deleter(ops).delete(item))
        assertFalse(deleter(ops).exists(item))
    }

    @Test fun revokedWriteAccessIsPermissionDeniedAndNothingIsDeleted() {
        val ops = FakeSafOps().apply { write = false }; val item = safItem("a.tmp"); ops.add(item)
        val out = deleter(ops).delete(item) as DeleteOutcome.Failed
        assertEquals(FailureReason.PERMISSION_DENIED, out.reason)
        assertTrue(ops.deleteCalls.isEmpty())
    }

    @Test fun revokedReadAccessMeansExistenceIsUnknownSoNeverReportedGone() {
        val ops = FakeSafOps().apply { read = false }
        assertTrue(deleter(ops).exists(safItem("gone.tmp")))
    }

    @Test fun missingFileIsNotFound() {
        val out = deleter(FakeSafOps()).delete(safItem("nope.tmp")) as DeleteOutcome.Failed
        assertEquals(FailureReason.NOT_FOUND, out.reason)
    }

    @Test fun undeterminableTargetIsFailureNotDeletion() {
        val ops = FakeSafOps().apply { existsUnknown = true }
        assertEquals(FailureReason.IO_ERROR, (deleter(ops).delete(safItem("a.tmp")) as DeleteOutcome.Failed).reason)
        assertTrue(deleter(ops).exists(safItem("a.tmp")))
    }

    @Test fun nonEmptyFolderIsNeverDeletedEvenIfItWasEmptyAtScanTime() {
        val ops = FakeSafOps().apply { emptyDir = false }; val dir = safItem("old", dir = true, children = 0); ops.add(dir)
        assertEquals(FailureReason.NOT_EMPTY, (deleter(ops).delete(dir) as DeleteOutcome.Failed).reason)
        assertTrue(ops.deleteCalls.isEmpty())
    }

    @Test fun unverifiableFolderEmptinessBlocksDeletion() {
        val ops = FakeSafOps().apply { emptyDir = null }; val dir = safItem("old", dir = true, children = 0); ops.add(dir)
        assertEquals(FailureReason.IO_ERROR, (deleter(ops).delete(dir) as DeleteOutcome.Failed).reason)
        assertTrue(ops.deleteCalls.isEmpty())
    }

    @Test fun emptyFolderIsDeleted() {
        val ops = FakeSafOps(); val dir = safItem("old", dir = true, children = 0); ops.add(dir)
        assertEquals(DeleteOutcome.Deleted, deleter(ops).delete(dir))
    }

    @Test fun typeChangeSinceScanIsRefused() {
        val ops = FakeSafOps(); val asFile = safItem("x"); ops.docs[asFile.uri] = true // now a folder
        assertEquals(FailureReason.UNSUPPORTED, (deleter(ops).delete(asFile) as DeleteOutcome.Failed).reason)
    }

    @Test fun providerExceptionsAreMapped() {
        fun outcome(e: Exception): FailureReason {
            val ops = FakeSafOps().apply { deleteThrows = e }; val item = safItem("a"); ops.add(item)
            return (deleter(ops).delete(item) as DeleteOutcome.Failed).reason
        }
        assertEquals(FailureReason.PERMISSION_DENIED, outcome(SecurityException()))
        assertEquals(FailureReason.NOT_FOUND, outcome(FileNotFoundException()))
        assertEquals(FailureReason.IO_ERROR, outcome(IOException("disk")))
        assertEquals(FailureReason.PROVIDER_ERROR, outcome(IllegalStateException()))
        assertEquals(FailureReason.INVALID_URI, outcome(IllegalArgumentException()))
    }

    @Test fun providerReturningFalseIsAFailure() {
        val ops = FakeSafOps().apply { deleteReturns = false }; val item = safItem("a"); ops.add(item)
        assertEquals(FailureReason.IO_ERROR, (deleter(ops).delete(item) as DeleteOutcome.Failed).reason)
    }

    @Test fun foreignProvidersAndMissingAuthorizationAreRefused() {
        val foreign = safItem("a").copy(uri = "content://com.google.android.apps.docs.storage/document/1")
        assertEquals(FailureReason.UNSUPPORTED, (deleter(FakeSafOps()).delete(foreign) as DeleteOutcome.Failed).reason)
        val unauthorized = safItem("a", tree = null)
        assertEquals(FailureReason.PERMISSION_DENIED, (deleter(FakeSafOps()).delete(unauthorized) as DeleteOutcome.Failed).reason)
    }
}

class MediaDeleterTest {
    private fun deleter(ops: FakeMediaOps, reg: ConsentRegistry = ConsentRegistry()) = MediaDeleter(ops, ops.sdk, reg)

    @Test fun legacyDirectDeleteAndMissingRow() {
        val ops = FakeMediaOps(28); val item = mediaItem("1"); ops.present.add(item.uri)
        assertEquals(DeleteOutcome.Deleted, deleter(ops).delete(item))
        assertEquals(FailureReason.NOT_FOUND, (deleter(ops).delete(item) as DeleteOutcome.Failed).reason)
    }

    @Test fun api28SecurityExceptionIsPermissionDenied() {
        val ops = FakeMediaOps(28).apply { behaviour = { throw SecurityException() } }
        val out = deleter(ops).delete(mediaItem("1")) as DeleteOutcome.Failed
        assertEquals(FailureReason.PERMISSION_DENIED, out.reason)
    }

    @Test fun api30SecurityExceptionRequestsBatchConsent() {
        val ops = FakeMediaOps(30).apply { behaviour = { throw SecurityException() } }
        assertEquals(DeleteOutcome.NeedsConsent, deleter(ops).delete(mediaItem("1")))
    }

    @Test fun api29RecoverableExceptionRegistersPerFileConsentToken() {
        val token = Any(); val reg = ConsentRegistry(); val item = mediaItem("1")
        val ops = FakeMediaOps(29).apply { behaviour = { throw ConsentRequiredException(token) } }
        val d = deleter(ops, reg)
        assertEquals(DeleteOutcome.NeedsConsent, d.delete(item))
        assertTrue(reg.has(item.id))
        assertSame(token, d.takeConsentToken(item.id))
        assertNull("token is single use", d.takeConsentToken(item.id))
    }

    @Test fun api29PlainSecurityExceptionIsNotTreatedAsConsent() {
        val ops = FakeMediaOps(29).apply { behaviour = { throw SecurityException() } }
        assertTrue(deleter(ops).delete(mediaItem("1")) is DeleteOutcome.Failed)
    }

    @Test fun retryAfterConsentDeletesAgainAndReportsHonestly() {
        val item = mediaItem("1"); val ops = FakeMediaOps(29)
        ops.present.add(item.uri)
        assertTrue(deleter(ops).retryAfterConsent(item))
        assertFalse("already gone: second retry deletes nothing", deleter(ops).retryAfterConsent(item))
        ops.behaviour = { throw SecurityException() }
        assertFalse(deleter(ops).retryAfterConsent(item))
    }

    @Test fun otherErrorsMapToFailures() {
        fun reason(e: Exception) = (deleter(FakeMediaOps(30).apply { behaviour = { throw e } }).delete(mediaItem("1")) as DeleteOutcome.Failed).reason
        assertEquals(FailureReason.NOT_FOUND, reason(FileNotFoundException()))
        assertEquals(FailureReason.IO_ERROR, reason(IOException()))
        assertEquals(FailureReason.INVALID_URI, reason(IllegalArgumentException()))
        assertEquals(FailureReason.PROVIDER_ERROR, reason(IllegalStateException()))
    }

    @Test fun undeterminableExistenceIsReportedAsExisting() {
        val item = mediaItem("1")
        assertTrue(deleter(FakeMediaOps().apply { existsResult = { null } }).exists(item))
        assertTrue(deleter(FakeMediaOps().apply { existsResult = { throw SecurityException() } }).exists(item))
    }
}

class RoutedBatchDeletionTest {
    private fun routed(saf: FakeSafOps, media: FakeMediaOps) = RoutingFileDeleter(SafDeleter(saf), MediaDeleter(media, media.sdk))
    private fun run(deleter: FileDeleter, items: List<FileItem>) = runBlocking { CleanupExecutor(deleter).execute(DeletionPlanner().plan(items).confirm()) }

    @Test fun partialFailuresAreReportedPerItemAndOnlyVerifiedBytesCount() {
        val saf = FakeSafOps(); val media = FakeMediaOps(30)
        val ok1 = safItem("ok1.tmp", 100); val denied = safItem("denied.tmp", 1000); val ok2 = mediaItem("m1", 50)
        val consent = mediaItem("m2", 7000); val missing = safItem("missing.tmp", 900)
        saf.add(ok1); saf.add(denied); media.present.add(ok2.uri); media.present.add(consent.uri)
        val denyingSaf = object : SafDeleteOps by saf {
            override fun hasWriteAccess(treeUri: String) = true
            override fun delete(docUri: String): Boolean { if (docUri == denied.uri) throw SecurityException(); return saf.delete(docUri) }
        }
        media.behaviour = { uri -> if (uri == consent.uri) throw SecurityException() else if (media.present.remove(uri)) 1 else 0 }
        val report = run(RoutingFileDeleter(SafDeleter(denyingSaf), MediaDeleter(media, 30)), listOf(ok1, denied, ok2, consent, missing))
        assertEquals(setOf(ok1.id, ok2.id), report.deletedIds)
        assertEquals(150, report.freedBytes)
        assertEquals(setOf(denied.id, missing.id), report.failed.map { it.item.id }.toSet())
        assertEquals(listOf(consent), report.pendingConsent)
    }

    @Test fun deleterThatClaimsSuccessWithoutRemovingTheFileIsNotCountedAsFreed() {
        val saf = FakeSafOps().apply { removeOnDelete = false } // returns true but the file stays
        val item = safItem("liar.tmp", 4000); saf.add(item)
        val report = run(routed(saf, FakeMediaOps()), listOf(item))
        assertTrue(report.deleted.isEmpty())
        assertEquals(0, report.freedBytes)
        assertEquals(FailureReason.VERIFICATION_FAILED.message, report.failed.single().reason)
    }

    @Test fun mediaRowDeletedButFileStillQueryableIsNotCountedAsFreed() {
        val media = FakeMediaOps(28); val item = mediaItem("1", 999)
        media.behaviour = { 1 } // reports one row deleted
        media.existsResult = { true } // but it is still there
        val report = run(routed(FakeSafOps(), media), listOf(item))
        assertEquals(0, report.freedBytes)
        assertEquals(1, report.failed.size)
    }

    @Test fun revokedFolderAccessNeverYieldsSuccessAfterConsentReconcileEither() {
        val saf = FakeSafOps().apply { read = false }
        val item = safItem("a.tmp", 10); saf.add(item)
        val executor = CleanupExecutor(routed(saf, FakeMediaOps()))
        val report = runBlocking { executor.reconcileAfterConsent(listOf(item)) }
        assertTrue(report.deleted.isEmpty())
    }
}

class ExecutorRevalidationAndCancellationTest {
    private class Stats(private val map: Map<String, FileStat?>, private val throwing: Boolean = false) : FileStatProvider {
        override suspend fun stat(item: FileItem): FileStat? { if (throwing) throw IllegalStateException(); return map[item.id] }
    }

    private fun exec(deleter: FakeDeleter, stats: FileStatProvider?, items: List<FileItem>) =
        runBlocking { CleanupExecutor(deleter, stats = stats).execute(DeletionPlanner().plan(items).confirm()) }

    @Test fun fileModifiedSinceScanIsSkipped() {
        val a = fileItem("Download/a.tmp", 100, modified = 5_000)
        val deleter = FakeDeleter(existing = listOf(a))
        val grown = exec(deleter, Stats(mapOf(a.id to FileStat(true, 200, 5_000))), listOf(a))
        val touched = exec(deleter, Stats(mapOf(a.id to FileStat(true, 100, 6_000))), listOf(a))
        assertTrue(deleter.deleteCalls.isEmpty())
        assertEquals(FailureReason.CHANGED_SINCE_SCAN.message, grown.failed.single().reason)
        assertEquals(FailureReason.CHANGED_SINCE_SCAN.message, touched.failed.single().reason)
        assertEquals(0, grown.freedBytes)
    }

    @Test fun fileMissingAtRevalidationIsNotFoundAndNotDeleted() {
        val a = fileItem("Download/a.tmp", 100)
        val deleter = FakeDeleter(existing = listOf(a))
        val r = exec(deleter, Stats(mapOf(a.id to FileStat(false, -1, 0))), listOf(a))
        assertTrue(deleter.deleteCalls.isEmpty())
        assertEquals(FailureReason.NOT_FOUND.message, r.failed.single().reason)
    }

    @Test fun unchangedFileProceeds() {
        val a = fileItem("Download/a.tmp", 100, modified = 5_000)
        val r = exec(FakeDeleter(existing = listOf(a)), Stats(mapOf(a.id to FileStat(true, 100, 5_000))), listOf(a))
        assertEquals(listOf(a), r.deleted)
    }

    @Test fun undeterminableOrFailingStatFallsBackToDeleterChecks() {
        val a = fileItem("Download/a.tmp", 100)
        assertEquals(listOf(a), exec(FakeDeleter(existing = listOf(a)), Stats(mapOf(a.id to null)), listOf(a)).deleted)
        assertEquals(listOf(a), exec(FakeDeleter(existing = listOf(a)), Stats(emptyMap(), throwing = true), listOf(a)).deleted)
    }

    @Test fun cancellationBetweenItemsStopsFurtherDeletions() {
        val items = (1..5).map { fileItem("Download/f$it.tmp", 10) }
        lateinit var job: kotlinx.coroutines.Job
        val deleter = object : FileDeleter {
            val calls = mutableListOf<String>()
            override suspend fun delete(item: FileItem): DeleteOutcome {
                calls.add(item.id)
                if (calls.size == 2) job.cancel()
                return DeleteOutcome.Deleted
            }
            override suspend fun exists(item: FileItem) = false
        }
        runBlocking {
            job = launch { CleanupExecutor(deleter).execute(DeletionPlanner().plan(items).confirm()) }
            job.join()
            assertTrue(job.isCancelled)
        }
        assertEquals(2, deleter.calls.size)
    }
}

class AuditTest {
    private class Sink : AuditSink {
        val entries = mutableListOf<AuditEntry>()
        override suspend fun record(entries: List<AuditEntry>) { this.entries.addAll(entries) }
    }

    private fun controller(deleter: FakeDeleter, sink: AuditSink?, removed: MutableSet<String> = mutableSetOf()) = DeletionController(
        scope = CoroutineScope(Dispatchers.Unconfined),
        planner = DeletionPlanner(),
        executor = CleanupExecutor(deleter),
        onItemsRemoved = { removed += it },
        audit = sink,
        operation = "cleaner",
        clock = { NOW },
    )

    @Test fun mapperCoversDeletedFailedAndBlocked() {
        val a = fileItem("Download/a.tmp", 10); val b = fileItem("Download/b.tmp", 20); val c = fileItem("Download/c.tmp", 30)
        val report = CleanupReport(
            deleted = listOf(a),
            failed = listOf(CleanupFailure(b, "Permission denied")),
            blocked = listOf(CleanupFailure(c, "protected")),
            pendingConsent = listOf(fileItem("DCIM/p.jpg")),
        )
        val e = AuditMapper.from(report, "cleaner", NOW)
        assertEquals(listOf(AuditOutcome.DELETED, AuditOutcome.FAILED, AuditOutcome.BLOCKED), e.map { it.outcome })
        assertEquals("Download/a.tmp", e[0].relativePath)
        assertEquals("Permission denied", e[1].reason)
        assertTrue("pending consent is not recorded yet", e.none { it.name == "p.jpg" })
    }

    @Test fun controllerRecordsEveryOutcomeAfterConfirmation() {
        val ok = fileItem("Download/ok.tmp", 10); val gone = fileItem("Download/gone.tmp", 20); val prot = fileItem("Android/data/x/p.tmp", 5)
        val sink = Sink()
        val c = controller(FakeDeleter(existing = listOf(ok, prot)), sink)
        c.preview(listOf(ok, gone, prot))
        assertTrue("nothing is recorded before confirmation", sink.entries.isEmpty())
        c.confirm()
        assertEquals(1, sink.entries.count { it.outcome == AuditOutcome.DELETED })
        assertEquals(1, sink.entries.count { it.outcome == AuditOutcome.FAILED })
        assertTrue(sink.entries.all { it.operation == "cleaner" && it.timestampMillis == NOW })
    }

    @Test fun auditFailureNeverBreaksDeletionReporting() {
        val a = fileItem("Download/a.tmp", 10)
        val failing = AuditSink { throw IllegalStateException("disk full") }
        val c = controller(FakeDeleter(existing = listOf(a)), failing)
        c.preview(listOf(a)); c.confirm()
        assertTrue(c.state.value.finished)
        assertEquals(10, c.state.value.report!!.freedBytes)
    }

    @Test fun consentResultsAreAuditedOnlyAfterVerification() {
        val m = fileItem("DCIM/a.jpg", 100)
        val deleter = FakeDeleter(outcomes = mapOf(m.id to DeleteOutcome.NeedsConsent), existing = listOf(m))
        val sink = Sink(); val c = controller(deleter, sink)
        c.preview(listOf(m)); c.confirm()
        assertTrue(sink.entries.isEmpty())
        deleter.existingIds.remove(m.id)
        c.onConsentResult(listOf(m))
        assertEquals(listOf(AuditOutcome.DELETED), sink.entries.map { it.outcome })
    }

    @Test fun androidTenSequentialConsentKeepsRemainingItemsPending() {
        val a = fileItem("DCIM/a.jpg", 10); val b = fileItem("DCIM/b.jpg", 20)
        val deleter = FakeDeleter(
            outcomes = mapOf(a.id to DeleteOutcome.NeedsConsent, b.id to DeleteOutcome.NeedsConsent), existing = listOf(a, b),
        )
        val removed = mutableSetOf<String>(); val c = controller(deleter, null, removed)
        c.preview(listOf(a, b)); c.confirm()
        assertEquals(listOf(a, b), c.state.value.consentItems)

        deleter.existingIds.remove(a.id) // user approved the first dialog
        c.onConsentResult(listOf(a))
        assertFalse(c.state.value.finished)
        assertEquals(listOf(b), c.state.value.consentItems)
        assertEquals(setOf(a.id), removed)

        c.onConsentResult(listOf(b)) // user declined the second
        assertTrue(c.state.value.finished)
        assertEquals(10, c.state.value.report!!.freedBytes)
        assertEquals(1, c.state.value.report!!.failed.size)
    }

    @Test fun alsoBlockedItemsShowInPreviewAndAreNeverDeleted() {
        val a = fileItem("Download/a.tmp", 10); val b = fileItem("Download/b.tmp", 10)
        val deleter = FakeDeleter(existing = listOf(a, b))
        val c = controller(deleter, null)
        c.preview(listOf(a), alsoBlocked = listOf(CleanupFailure(b, "Content differs")))
        assertEquals(1, c.state.value.plan!!.blocked.size)
        c.confirm()
        assertEquals(listOf(a.id), deleter.deleteCalls)
    }
}
