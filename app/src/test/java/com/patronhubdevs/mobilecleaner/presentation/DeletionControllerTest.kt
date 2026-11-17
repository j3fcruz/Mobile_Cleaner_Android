package com.patronhubdevs.mobilecleaner.presentation

import com.patronhubdevs.mobilecleaner.FakeDeleter
import com.patronhubdevs.mobilecleaner.cleaner.CleanupExecutor
import com.patronhubdevs.mobilecleaner.cleaner.DeleteOutcome
import com.patronhubdevs.mobilecleaner.cleaner.DeletionPlanner
import com.patronhubdevs.mobilecleaner.fileItem
import com.patronhubdevs.mobilecleaner.presentation.common.DeletionController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeletionControllerTest {
    private val removed = mutableSetOf<String>()

    private fun controller(deleter: FakeDeleter) = DeletionController(
        scope = CoroutineScope(Dispatchers.Unconfined),
        planner = DeletionPlanner(),
        executor = CleanupExecutor(deleter),
        onItemsRemoved = { removed += it },
    )

    @Test fun previewNeverDeletes() {
        val a = fileItem("Download/a.tmp", 10)
        val deleter = FakeDeleter(existing = listOf(a))
        val c = controller(deleter)
        c.preview(listOf(a))
        assertNotNull(c.state.value.plan)
        assertTrue(deleter.deleteCalls.isEmpty())
        c.cancelPreview()
        assertNull(c.state.value.plan)
        assertTrue(deleter.deleteCalls.isEmpty())
    }

    @Test fun confirmWithoutPreviewDoesNothing() {
        val deleter = FakeDeleter()
        controller(deleter).confirm()
        assertTrue(deleter.deleteCalls.isEmpty())
    }

    @Test fun confirmDeletesVerifiesAndNotifies() {
        val a = fileItem("Download/a.tmp", 10)
        val b = fileItem("Download/b.tmp", 30)
        val deleter = FakeDeleter(existing = listOf(a, b))
        val c = controller(deleter)
        c.preview(listOf(a, b))
        c.confirm()
        val state = c.state.value
        assertTrue(state.finished)
        assertEquals(40, state.report!!.freedBytes)
        assertEquals(setOf(a.id, b.id), removed)
    }

    @Test fun protectedItemsInPreviewAreExcludedAndNeverDeleted() {
        val ok = fileItem("Download/a.tmp", 10)
        val protectedItem = fileItem("Android/data/x/y.tmp", 10)
        val deleter = FakeDeleter(existing = listOf(ok, protectedItem))
        val c = controller(deleter)
        c.preview(listOf(ok, protectedItem))
        assertEquals(1, c.state.value.plan!!.blocked.size)
        c.confirm()
        assertEquals(listOf(ok.id), deleter.deleteCalls)
    }

    @Test fun consentFlowReportsOnlyVerifiedRemoval() {
        val m = fileItem("DCIM/a.jpg", 100)
        val deleter = FakeDeleter(outcomes = mapOf(m.id to DeleteOutcome.NeedsConsent), existing = listOf(m))
        val c = controller(deleter)
        c.preview(listOf(m))
        c.confirm()
        assertFalse(c.state.value.finished)
        assertEquals(listOf(m), c.state.value.consentItems)
        assertTrue(removed.isEmpty())

        // User declines: the item still exists, so it must be reported as not deleted.
        c.onConsentResult(listOf(m))
        val declined = c.state.value
        assertTrue(declined.finished)
        assertTrue(declined.report!!.deleted.isEmpty())
        assertEquals(1, declined.report!!.failed.size)
        assertTrue(removed.isEmpty())
    }

    @Test fun consentFlowAcceptedWhenItemIsGone() {
        val m = fileItem("DCIM/a.jpg", 100)
        val deleter = FakeDeleter(outcomes = mapOf(m.id to DeleteOutcome.NeedsConsent), existing = listOf(m))
        val c = controller(deleter)
        c.preview(listOf(m))
        c.confirm()
        deleter.existingIds.remove(m.id) // system dialog deleted it
        c.onConsentResult(listOf(m))
        assertEquals(100, c.state.value.report!!.freedBytes)
        assertEquals(setOf(m.id), removed)
    }
}
