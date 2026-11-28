package com.patronhubdevs.mobilecleaner.cleaner

import com.patronhubdevs.mobilecleaner.FakeDeleter
import com.patronhubdevs.mobilecleaner.NOW
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import com.patronhubdevs.mobilecleaner.fileItem
import com.patronhubdevs.mobilecleaner.presentation.common.DeletionController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Activity recreation while a consent dialog is open: the controller (ViewModel scope) must keep which items
 * the dialog decides, must not allow a second dialog, and must never assume deletion succeeded.
 */
class ConsentRecreationTest {
    private fun controller(deleter: FileDeleter, removed: MutableSet<String> = mutableSetOf()) = DeletionController(
        scope = CoroutineScope(Dispatchers.Unconfined),
        planner = DeletionPlanner(),
        executor = CleanupExecutor(deleter),
        onItemsRemoved = { removed += it },
        clock = { NOW },
    )

    private fun pendingTwo(): Triple<FakeDeleter, FileItem, FileItem> {
        val a = fileItem("DCIM/a.jpg", 10); val b = fileItem("DCIM/b.jpg", 20)
        val d = FakeDeleter(outcomes = mapOf(a.id to DeleteOutcome.NeedsConsent, b.id to DeleteOutcome.NeedsConsent), existing = listOf(a, b))
        return Triple(d, a, b)
    }

    @Test fun inFlightItemsSurviveInControllerState() {
        val (d, a, b) = pendingTwo()
        val c = controller(d)
        c.preview(listOf(a, b)); c.confirm()
        c.consentRequested(listOf(a))
        assertEquals(listOf(a), c.state.value.awaitingConsent)
        c.consentRequested(listOf(b)) // a recreated activity asks again: must not replace the open dialog's items
        assertEquals(listOf(a), c.state.value.awaitingConsent)
    }

    @Test fun resultAfterRecreationUsesRecordedItemsAndKeepsTheRestPending() {
        val (d, a, b) = pendingTwo()
        val removed = mutableSetOf<String>()
        val c = controller(d, removed)
        c.preview(listOf(a, b)); c.confirm()
        c.consentRequested(listOf(a))
        d.existingIds.remove(a.id) // the user approved and Android deleted it
        c.onConsentResult() // new Activity instance, no list in hand
        assertEquals(listOf(b), c.state.value.consentItems)
        assertTrue(c.state.value.awaitingConsent.isEmpty())
        assertEquals(setOf(a.id), removed)
        assertFalse(c.state.value.finished)
    }

    @Test fun lostStateVerifiesEveryPendingItemAndNeverAssumesSuccess() {
        val (d, a, b) = pendingTwo()
        val removed = mutableSetOf<String>()
        val c = controller(d, removed)
        c.preview(listOf(a, b)); c.confirm()
        d.existingIds.remove(a.id) // only a was really deleted
        c.onConsentResult() // nothing was recorded
        assertTrue(c.state.value.finished)
        val report = c.state.value.report!!
        assertEquals(listOf(a.id), report.deleted.map { it.id })
        assertEquals(listOf(b.id), report.failed.map { it.item.id })
        assertEquals(10, report.freedBytes)
        assertEquals(setOf(a.id), removed)
    }

    /** Counts what the executor asks the deleter, so duplicate callbacks are provably ignored (not just "total == 2"). */
    private class CountingDeleter(private val inner: FileDeleter, private val gate: CompletableDeferred<Unit>? = null) : FileDeleter {
        var deleteCalls = 0; var afterConsentCalls = 0; var existsCalls = 0
        override suspend fun delete(item: FileItem): DeleteOutcome { deleteCalls++; return inner.delete(item) }
        override suspend fun exists(item: FileItem): Boolean { existsCalls++; return inner.exists(item) }
        override suspend fun afterConsentDialog(item: FileItem) { afterConsentCalls++; gate?.await(); inner.afterConsentDialog(item) }
    }

    @Test fun duplicateCallbackAfterCompletionDoesNotRunTheExecutorAgainAndKeepsTheSameReport() {
        val (d, a, b) = pendingTwo()
        val counting = CountingDeleter(d)
        val c = controller(counting)
        c.preview(listOf(a, b)); c.confirm()
        assertEquals("one delete attempt per item", 2, counting.deleteCalls)

        c.onConsentResult()
        val first = c.state.value.report!!
        assertTrue(c.state.value.finished)
        assertEquals("one verification pass per item", 2, counting.afterConsentCalls)
        val existsAfterFirst = counting.existsCalls

        c.onConsentResult() // duplicate callback after recreation
        assertEquals("no second pass", 2, counting.afterConsentCalls)
        assertEquals("no extra existence checks", existsAfterFirst, counting.existsCalls)
        assertEquals("no extra delete attempts", 2, counting.deleteCalls)
        assertSame("report identity unchanged", first, c.state.value.report)
        assertEquals(2, first.failed.size + first.deleted.size)
    }

    @Test fun duplicateCallbackWhileVerifyingIsIgnored() {
        val (d, a, b) = pendingTwo()
        val gate = CompletableDeferred<Unit>()
        val counting = CountingDeleter(d, gate)
        val c = controller(counting)
        c.preview(listOf(a, b)); c.confirm()
        c.onConsentResult()                       // starts verifying, suspended at the gate on the first item
        assertTrue(c.state.value.running)
        c.onConsentResult(); c.onConsentResult()  // duplicate callbacks while a verification is in flight
        gate.complete(Unit)
        assertEquals("exactly one pass over the two items", 2, counting.afterConsentCalls)
        assertEquals(2, counting.deleteCalls)
        assertTrue(c.state.value.finished)
        assertEquals(2, c.state.value.report!!.failed.size + c.state.value.report!!.deleted.size)
    }

    // ---- Android 10: the retry happens in the deleter layer, so it also happens after recreation

    private class Api29Ops : MediaDeleteOps {
        val present = mutableSetOf<String>()
        var approved = false
        var tokenIssued = 0
        override fun delete(uri: String): Int {
            if (!approved) { tokenIssued++; throw ConsentRequiredException(Any()) }
            return if (present.remove(uri)) 1 else 0
        }
        override fun exists(uri: String): Boolean? = present.contains(uri)
    }

    private fun media(name: String, size: Long) =
        fileItem("DCIM/$name", size, source = FileSource.MEDIA_STORE).copy(uri = "content://media/external/images/media/$name")

    private fun api29Setup(): Triple<Api29Ops, DeletionController, FileItem> {
        val ops = Api29Ops(); val item = media("1", 50); ops.present.add(item.uri)
        val deleter = RoutingFileDeleter(SafDeleter(FakeSafOps()), MediaDeleter(ops, 29, ConsentRegistry()))
        val c = controller(deleter)
        c.preview(listOf(item)); c.confirm()
        return Triple(ops, c, item)
    }

    @Test fun androidTenApprovalIsRetriedAndOnlyVerifiedAbsenceCounts() {
        val (ops, c, item) = api29Setup()
        assertEquals(listOf(item), c.state.value.consentItems)
        assertEquals(1, ops.tokenIssued)
        c.consentRequested(listOf(item))
        ops.approved = true // the user tapped "Allow"
        c.onConsentResult() // retry happens inside reconcile, no UI closure needed
        assertTrue(c.state.value.finished)
        assertEquals(50, c.state.value.report!!.freedBytes)
        assertFalse(ops.present.contains(item.uri))
    }

    @Test fun androidTenDeclinedStaysNotDeleted() {
        val (ops, c, item) = api29Setup()
        c.consentRequested(listOf(item))
        c.onConsentResult() // user pressed "Deny": the retry is refused again
        assertTrue(c.state.value.finished)
        assertEquals(0, c.state.value.report!!.freedBytes)
        assertEquals(1, c.state.value.report!!.failed.size)
        assertTrue(ops.present.contains(item.uri))
    }

    @Test fun androidTenRecreationBeforeResultStillRetriesAndVerifies() {
        val (ops, c, item) = api29Setup()
        c.consentRequested(listOf(item))
        // activity destroyed here; the new instance only sees controller state
        ops.approved = true
        c.onConsentResult()
        assertEquals(listOf(item.id), c.state.value.report!!.deleted.map { it.id })
    }
}
