package com.patronhubdevs.mobilecleaner.presentation.common

import com.patronhubdevs.mobilecleaner.cleaner.AuditMapper
import com.patronhubdevs.mobilecleaner.cleaner.AuditSink
import com.patronhubdevs.mobilecleaner.cleaner.CleanupExecutor
import com.patronhubdevs.mobilecleaner.cleaner.CleanupFailure
import com.patronhubdevs.mobilecleaner.cleaner.CleanupReport
import com.patronhubdevs.mobilecleaner.cleaner.DeletionPlan
import com.patronhubdevs.mobilecleaner.cleaner.DeletionPlanner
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
) {
    private val _state = MutableStateFlow(DeletionUiState())
    val state: StateFlow<DeletionUiState> = _state.asStateFlow()
    private var job: Job? = null

    fun preview(items: Collection<FileItem>, alsoBlocked: List<CleanupFailure> = emptyList()) {
        if (_state.value.running) return
        _state.value = DeletionUiState(plan = planner.plan(items).withBlocked(alsoBlocked))
    }

    fun cancelPreview() {
        if (!_state.value.running) _state.value = DeletionUiState()
    }

    fun confirm() {
        val plan = _state.value.plan ?: return
        if (_state.value.running || plan.isEmpty) return
        val confirmed = plan.confirm()
        _state.update { it.copy(plan = null, running = true, report = null, finished = false) }
        job = scope.launch {
            try {
                val report = executor.execute(confirmed)
                record(report)
                applyReport(report, previous = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(running = false, finished = true) }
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
                record(reconciled)
                val coveredIds = targets.mapTo(HashSet()) { it.id }
                val remaining = current.consentItems.filter { it.id !in coveredIds }
                val previous = current.report ?: CleanupReport()
                applyReport(reconciled.copy(pendingConsent = remaining), previous)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(running = false, finished = true, consentItems = emptyList(), awaitingConsent = emptyList()) }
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

    private fun applyReport(report: CleanupReport, previous: CleanupReport?) {
        val merged = if (previous == null) report else previous.copy(pendingConsent = emptyList()) + report
        if (report.deleted.isNotEmpty()) onItemsRemoved(report.deletedIds)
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
