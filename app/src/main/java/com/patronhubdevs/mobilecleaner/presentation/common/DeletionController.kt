package com.patronhubdevs.mobilecleaner.presentation.common

import com.patronhubdevs.mobilecleaner.cleaner.AuditMapper
import com.patronhubdevs.mobilecleaner.cleaner.AuditSink
import com.patronhubdevs.mobilecleaner.cleaner.CleanupExecutor
import com.patronhubdevs.mobilecleaner.cleaner.CleanupFailure
import com.patronhubdevs.mobilecleaner.cleaner.CleanupReport
import com.patronhubdevs.mobilecleaner.cleaner.DeletionPlan
import com.patronhubdevs.mobilecleaner.cleaner.DeletionPlanner
import com.patronhubdevs.mobilecleaner.cleaner.FailureReason
import com.patronhubdevs.mobilecleaner.cleaner.PendingDeletionStore
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DeletionUiState(
    /** Non-null while the user is looking at the deletion preview. */
    val plan: DeletionPlan? = null,
    val running: Boolean = false,
    /** Items waiting for a system consent dialog (protected media). */
    val consentItems: List<FileItem> = emptyList(),
    /**
     * Items whose system dialog is open right now. Held here (ViewModel scope) rather than in the UI so an
     * activity recreation neither opens a second dialog nor forgets which items the open dialog decides.
     */
    val awaitingConsent: List<FileItem> = emptyList(),
    /** Cumulative result of the current deletion operation. */
    val report: CleanupReport? = null,
    val finished: Boolean = false,
    /** Why each previewed item was suggested (item id -> reason); shown with the full origin path. */
    val reasons: Map<String, String> = emptyMap(),
    /**
     * Set when this state was rebuilt after the process died mid-operation: what was found when the recorded items
     * were re-checked. Anything still present is only offered through a normal preview; it is never deleted unasked.
     */
    val restoredNote: String? = null,
)

/**
 * Preview -> explicit confirm -> execute -> (system consent) -> verified result.
 * Nothing is deleted unless [confirm] is called after [preview].
 */
class DeletionController(
    private val scope: CoroutineScope,
    private val planner: DeletionPlanner,
    private val executor: CleanupExecutor,
    private val onItemsRemoved: (Set<String>) -> Unit,
    private val audit: AuditSink? = null,
    private val operation: String = "cleanup",
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** Survives process death. Optional: without it, a killed process simply forgets the operation (nothing is deleted). */
    private val pendingStore: PendingDeletionStore? = null,
) {
    private val _state = MutableStateFlow(DeletionUiState())
    val state: StateFlow<DeletionUiState> = _state.asStateFlow()
    private var job: Job? = null

    fun preview(items: Collection<FileItem>, alsoBlocked: List<CleanupFailure> = emptyList(), reasons: Map<String, String> = emptyMap()) {
        if (_state.value.running) return
        _state.value = DeletionUiState(plan = planner.plan(items).withBlocked(alsoBlocked), reasons = reasons)
    }

    fun cancelPreview() {
        if (!_state.value.running) _state.value = DeletionUiState()
    }

    fun confirm() {
        val plan = _state.value.plan ?: return
        if (_state.value.running || plan.isEmpty) return
        val confirmed = plan.confirm()
        _state.update { it.copy(plan = null, running = true, report = null, finished = false, restoredNote = null) }
        job = scope.launch {
            try {
                persistPending(confirmed.items) // so a process death mid-operation can be re-validated, never resumed blindly
                val report = executor.execute(confirmed)
                record(report)
                applyReport(report, previous = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failSafely(confirmed.items, previous = null, cause = e)
            }
        }
    }

    /** The UI is about to show the dialog deciding [covers]; survives activity recreation. */
    fun consentRequested(covers: List<FileItem>) {
        _state.update { if (it.consentItems.isEmpty() || it.awaitingConsent.isNotEmpty()) it else it.copy(awaitingConsent = covers) }
    }

    /**
     * Called after the system consent dialog closed. Verifies instead of trusting the result code.
     * Without an explicit list, the items recorded by [consentRequested] are used, and if none were
     * recorded (state lost) every pending item is verified, so nothing is ever assumed deleted.
     */
    fun onConsentResult(covered: List<FileItem> = emptyList()) {
        val current = _state.value
        if (current.consentItems.isEmpty() || current.running) return
        val targets = covered.ifEmpty { current.awaitingConsent }.ifEmpty { current.consentItems }
        _state.update { it.copy(running = true, awaitingConsent = emptyList()) }
        job = scope.launch {
            try {
                val reconciled = executor.reconcileAfterConsent(targets)
                val coveredIds = targets.mapTo(HashSet()) { it.id }
                val remainingAll = current.consentItems.filter { it.id !in coveredIds }
                // A declined multi-item batch ends the operation instead of asking again for every later batch.
                // A single-item dialog (Android 10, one per file) may be declined without cancelling the others.
                val declinedBatch = targets.size > 1 && reconciled.deleted.isEmpty() && reconciled.failed.isNotEmpty() && remainingAll.isNotEmpty()
                val skipped = if (declinedBatch) remainingAll.map { CleanupFailure(it, FailureReason.NOT_ATTEMPTED.message) } else emptyList()
                val remaining = if (declinedBatch) emptyList() else remainingAll
                val round = reconciled.copy(failed = reconciled.failed + skipped)
                record(round)
                applyReport(round.copy(pendingConsent = remaining), current.report ?: CleanupReport())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failSafely(current.consentItems, current.report ?: CleanupReport(), e)
            }
        }
    }

    /**
     * Android offered no way to ask (no dialog could be built). Nothing is deleted or retried: each item is only
     * checked, and any still present is reported as not deleted with a specific reason.
     */
    fun onConsentUnavailable() {
        val current = _state.value
        if (current.consentItems.isEmpty() || current.running) return
        _state.update { it.copy(running = true, awaitingConsent = emptyList()) }
        job = scope.launch {
            try {
                val report = executor.verifyOnly(current.consentItems, FailureReason.CONSENT_UNAVAILABLE)
                record(report)
                applyReport(report, current.report ?: CleanupReport())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failSafely(current.consentItems, current.report ?: CleanupReport(), e)
            }
        }
    }

    /**
     * After the process died mid-operation: re-check every recorded item (read-only). Items already gone are
     * reported as verified deleted; changed items are dropped; items still present are shown in a NEW preview that
     * needs a fresh explicit confirmation. Nothing is deleted or retried automatically.
     */
    fun restorePending() {
        val store = pendingStore ?: return
        val s = _state.value
        if (s.running || s.plan != null || s.consentItems.isNotEmpty()) return
        job = scope.launch {
            try {
                val saved = store.load()
                if (saved.isEmpty()) return@launch
                store.clear() // offered once; a second death never re-offers stale state
                val r = executor.revalidate(saved)
                val report = CleanupReport(deleted = r.gone, failed = r.failed)
                record(report)
                if (r.gone.isNotEmpty()) onItemsRemoved(report.deletedIds)
                val plan = if (r.stillPresent.isEmpty()) null else planner.plan(r.stillPresent)
                val note = "An earlier cleanup was interrupted. ${r.gone.size} item(s) are verified gone, ${r.failed.size} changed and were left alone, " +
                    "${r.stillPresent.size} still exist and need your confirmation again."
                _state.update {
                    if (it.running || it.plan != null) it
                    else it.copy(plan = plan, report = if (plan == null) report else null, finished = plan == null, restoredNote = note)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Unrecoverable state: nothing is offered and nothing is deleted. The files remain as they are.
            }
        }
    }

    fun dismissResult() {
        _state.value = DeletionUiState()
    }

    /** Audit failures must never affect the deletion result. */
    private suspend fun record(report: CleanupReport) {
        val sink = audit ?: return
        try {
            sink.record(AuditMapper.from(report, operation, clock()))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** Last-resort handler: whatever happened, report only what verification shows. Never assumes success. */
    private suspend fun failSafely(items: List<FileItem>, previous: CleanupReport?, cause: Exception) {
        val report = try {
            executor.verifyOnly(items, FailureReason.INTERNAL_ERROR, cause.javaClass.simpleName)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            CleanupReport(failed = items.map { CleanupFailure(it, FailureReason.INTERNAL_ERROR.message) })
        }
        record(report)
        applyReport(report, previous)
    }

    /** Persistence is best-effort and must never affect the deletion result. */
    private suspend fun persistPending(items: List<FileItem>) {
        val store = pendingStore ?: return
        try {
            if (items.isEmpty()) store.clear() else store.save(items)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun applyReport(report: CleanupReport, previous: CleanupReport?) {
        val merged = if (previous == null) report else previous.copy(pendingConsent = emptyList()) + report
        if (report.deleted.isNotEmpty()) onItemsRemoved(report.deletedIds)
        persistPending(report.pendingConsent)
        _state.update {
            it.copy(
                running = false,
                report = merged,
                consentItems = report.pendingConsent,
                finished = report.pendingConsent.isEmpty(),
            )
        }
    }
}
