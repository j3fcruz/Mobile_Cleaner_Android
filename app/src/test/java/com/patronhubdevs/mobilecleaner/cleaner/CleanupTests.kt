package com.patronhubdevs.mobilecleaner.cleaner

import com.patronhubdevs.mobilecleaner.FakeDeleter
import com.patronhubdevs.mobilecleaner.fileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupSafetyPolicyTest {
    private val policy = CleanupSafetyPolicy()

    private fun blockedReason(item: com.patronhubdevs.mobilecleaner.domain.model.FileItem) =
        (policy.evaluate(item) as? SafetyVerdict.Blocked)?.reason

    @Test fun allowsOrdinaryFile() {
        assertEquals(SafetyVerdict.Allowed, policy.evaluate(fileItem("Download/old.apk")))
    }

    @Test fun blocksAndroidDataAndObb() {
        assertEquals(BlockReason.APP_DATA_AREA, blockedReason(fileItem("Android/data/com.x/files/a.tmp")))
        assertEquals(BlockReason.APP_DATA_AREA, blockedReason(fileItem("android/obb/com.x/main.obb")))
    }

    @Test fun blocksTraversalAndRoots() {
        assertEquals(BlockReason.PATH_TRAVERSAL, blockedReason(fileItem("Download/../Android/data/x")))
        assertEquals(BlockReason.ROOT_OR_EMPTY_PATH, blockedReason(fileItem("", isDir = true)))
    }

    @Test fun blocksTopLevelAndNonEmptyAndUnknownDirectories() {
        assertEquals(BlockReason.TOP_LEVEL_FOLDER, blockedReason(fileItem("DCIM", isDir = true, children = 0)))
        assertEquals(BlockReason.DIRECTORY_NOT_EMPTY, blockedReason(fileItem("Download/sub", isDir = true, children = 3)))
        val unknownChildren = fileItem("Download/sub", isDir = true).copy(childCount = null)
        assertEquals(BlockReason.DIRECTORY_NOT_EMPTY, blockedReason(unknownChildren))
        assertEquals(SafetyVerdict.Allowed, policy.evaluate(fileItem("Download/sub", isDir = true, children = 0)))
    }

    @Test fun blocksNomediaAndBadNamesAndMissingAuthorization() {
        assertEquals(BlockReason.HIDDEN_MARKER, blockedReason(fileItem("Pictures/.nomedia", size = 0)))
        assertEquals(BlockReason.INVALID_NAME, blockedReason(fileItem("Download/x.txt").copy(name = "a/b")))
        assertEquals(BlockReason.INVALID_URI, blockedReason(fileItem("Download/x.txt").copy(uri = " ")))
        assertEquals(BlockReason.MISSING_AUTHORIZATION, blockedReason(fileItem("Download/x.txt", source = FileSource.SAF, tree = null)))
    }
}

class DeletionPlannerTest {
    @Test fun planSeparatesProtectedItemsAndSumsOnlyAllowed() {
        val ok = fileItem("Download/a.tmp", 40)
        val protectedItem = fileItem("Android/data/x/b.tmp", 999)
        val plan = DeletionPlanner().plan(listOf(ok, protectedItem, ok))
        assertEquals(listOf(ok), plan.allowed)
        assertEquals(1, plan.blocked.size)
        assertEquals(40, plan.totalBytes)
    }
}

class CleanupExecutorTest {
    private fun run(executor: CleanupExecutor, items: List<com.patronhubdevs.mobilecleaner.domain.model.FileItem>): CleanupReport =
        runBlocking { executor.execute(DeletionPlanner().plan(items).confirm()) }

    @Test fun reportsVerifiedDeletionsAndFreedBytes() {
        val a = fileItem("Download/a.tmp", 100)
        val b = fileItem("Download/b.tmp", 250)
        val deleter = FakeDeleter(existing = listOf(a, b))
        val report = run(CleanupExecutor(deleter), listOf(a, b))
        assertEquals(setOf(a.id, b.id), report.deletedIds)
        assertEquals(350, report.freedBytes)
        assertTrue(report.failed.isEmpty())
    }

    @Test fun protectedItemsNeverReachTheDeleter() {
        val protectedItem = fileItem("Android/data/app/x.tmp")
        val deleter = FakeDeleter(existing = listOf(protectedItem))
        val report = run(CleanupExecutor(deleter), listOf(protectedItem))
        assertTrue(deleter.deleteCalls.isEmpty())
        assertTrue(report.deleted.isEmpty())
        assertEquals(0, report.freedBytes)
    }

    @Test fun executorRechecksPolicyEvenForHandBuiltConfirmations() {
        // A stale/forged item reaching the executor is still blocked at the moment of deletion.
        val protectedItem = fileItem("Android/obb/x/main.obb")
        val deleter = FakeDeleter(existing = listOf(protectedItem))
        val confirmed = ConfirmedDeletion(listOf(protectedItem))
        val report = runBlocking { CleanupExecutor(deleter).execute(confirmed) }
        assertTrue(deleter.deleteCalls.isEmpty())
        assertEquals(1, report.blocked.size)
        assertTrue(report.deleted.isEmpty())
    }

    @Test fun deleterThatLiesIsNotReportedAsSuccess() {
        val a = fileItem("Download/a.tmp", 100)
        val deleter = FakeDeleter(lies = setOf(a.id), existing = listOf(a))
        val report = run(CleanupExecutor(deleter), listOf(a))
        assertTrue(report.deleted.isEmpty())
        assertEquals(0, report.freedBytes)
        assertEquals(FailureReason.VERIFICATION_FAILED.message, report.failed.single().reason)
    }

    @Test fun inaccessibleFilesAreFailuresNotSuccesses() {
        val a = fileItem("Download/a.tmp", 100)
        val deleter = FakeDeleter(
            outcomes = mapOf(a.id to DeleteOutcome.Failed(FailureReason.PERMISSION_DENIED)),
            existing = listOf(a),
        )
        val report = run(CleanupExecutor(deleter), listOf(a))
        assertTrue(report.deleted.isEmpty())
        assertEquals(1, report.failed.size)
        assertEquals(0, report.freedBytes)
    }

    @Test fun exceptionsAreCapturedPerItemAndRemainingItemsStillProcessed() {
        val bad = fileItem("Download/bad.tmp")
        val good = fileItem("Download/good.tmp", 10)
        val deleter = FakeDeleter(throwing = setOf(bad.id), existing = listOf(bad, good))
        val report = run(CleanupExecutor(deleter), listOf(bad, good))
        assertEquals(listOf(good), report.deleted)
        assertEquals(1, report.failed.size)
    }

    @Test fun missingFileIsNotCountedAsFreedSpace() {
        val a = fileItem("Download/gone.tmp", 500)
        val report = run(CleanupExecutor(FakeDeleter(existing = emptyList())), listOf(a))
        assertTrue(report.deleted.isEmpty())
        assertEquals(0, report.freedBytes)
    }

    @Test fun consentRequiredItemsArePendingNotDeleted() {
        val m = fileItem("DCIM/Camera/a.jpg", 5000)
        val deleter = FakeDeleter(outcomes = mapOf(m.id to DeleteOutcome.NeedsConsent), existing = listOf(m))
        val report = run(CleanupExecutor(deleter), listOf(m))
        assertEquals(listOf(m), report.pendingConsent)
        assertTrue(report.deleted.isEmpty())
    }

    @Test fun reconcileAfterConsentTrustsOnlyVerifiedAbsence() {
        val gone = fileItem("DCIM/a.jpg", 10)
        val stays = fileItem("DCIM/b.jpg", 20)
        val deleter = FakeDeleter(existing = listOf(stays)) // 'gone' is absent, 'stays' still exists
        val report = runBlocking { CleanupExecutor(deleter).reconcileAfterConsent(listOf(gone, stays)) }
        assertEquals(listOf(gone), report.deleted)
        assertEquals(FailureReason.CONSENT_DECLINED.message, report.failed.single().reason)
        assertEquals(10, report.freedBytes)
    }
}
