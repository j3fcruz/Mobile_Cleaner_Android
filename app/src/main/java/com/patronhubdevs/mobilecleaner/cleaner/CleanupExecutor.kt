package com.patronhubdevs.mobilecleaner.cleaner

import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class FailureReason(val message: String) {
    NOT_FOUND("File no longer exists"),
    PERMISSION_DENIED("Permission denied or authorization revoked"),
    NOT_EMPTY("Folder is not empty"),
    IO_ERROR("I/O error"),
    UNSUPPORTED("Not supported for this item"),
    VERIFICATION_FAILED("Deletion reported but the item still exists"),
    CONSENT_DECLINED("Not deleted (system confirmation declined or failed)"),
    CHANGED_SINCE_SCAN("File changed since the scan, so it was not deleted"),
}

sealed interface DeleteOutcome {
    data object Deleted : DeleteOutcome

    /** Android requires an explicit system dialog before this item may be deleted. */
    data object NeedsConsent : DeleteOutcome
    data class Failed(val reason: FailureReason, val detail: String? = null) : DeleteOutcome
}

/** Platform adapter. Implementations must never delete outside the item they are given. */
interface FileDeleter {
    suspend fun delete(item: FileItem): DeleteOutcome

    /** Must return true when existence cannot be determined, so that nothing is wrongly reported deleted. */
    suspend fun exists(item: FileItem): Boolean

    /**
     * Called for every item whose system consent dialog just closed, whatever the user answered.
     * Android 10 needs the delete attempted again after approval; the default does nothing.
     * The result is ignored: only verified absence ([exists]) ever counts as deleted.
     */
    suspend fun afterConsentDialog(item: FileItem) {}
}

data class CleanupFailure(val item: FileItem, val reason: String)

data class CleanupReport(
    val deleted: List<FileItem> = emptyList(),
    val failed: List<CleanupFailure> = emptyList(),
    val blocked: List<CleanupFailure> = emptyList(),
    val pendingConsent: List<FileItem> = emptyList(),
) {
    /** Only items whose absence was verified after deletion. */
    val freedBytes: Long get() = deleted.sumOf { if (it.isDirectory) 0L else it.effectiveSize }
    val deletedIds: Set<String> get() = deleted.mapTo(HashSet()) { it.id }

    operator fun plus(other: CleanupReport): CleanupReport = CleanupReport(
        deleted = deleted + other.deleted,
        failed = failed + other.failed,
        blocked = blocked + other.blocked,
        pendingConsent = other.pendingConsent,
    )
}

/** Preview shown to the user before anything is deleted. */
class DeletionPlan internal constructor(
    val allowed: List<FileItem>,
    val blocked: List<CleanupFailure>,
) {
    val totalBytes: Long get() = allowed.sumOf { it.effectiveSize }
    val isEmpty: Boolean get() = allowed.isEmpty()

    /** Adds items that were rejected by an earlier check (e.g. duplicate revalidation) to the preview. */
    fun withBlocked(extra: List<CleanupFailure>): DeletionPlan = DeletionPlan(allowed, blocked + extra)

    /** Called only from the user's explicit "Delete" confirmation. */
    fun confirm(): ConfirmedDeletion = ConfirmedDeletion(allowed)
}

/** Proof of explicit confirmation; [CleanupExecutor] accepts nothing else. */
class ConfirmedDeletion internal constructor(val items: List<FileItem>)

class DeletionPlanner(private val policy: CleanupSafetyPolicy = CleanupSafetyPolicy()) {
    fun plan(items: Collection<FileItem>): DeletionPlan {
        val allowed = ArrayList<FileItem>()
        val blocked = ArrayList<CleanupFailure>()
        for (item in items.distinctBy { it.id }) {
            when (val verdict = policy.evaluate(item)) {
                SafetyVerdict.Allowed -> allowed.add(item)
                is SafetyVerdict.Blocked -> blocked.add(CleanupFailure(item, verdict.reason.message))
            }
        }
        return DeletionPlan(allowed, blocked)
    }
}

class CleanupExecutor(
    private val deleter: FileDeleter,
    private val policy: CleanupSafetyPolicy = CleanupSafetyPolicy(),
    /** When set, every item is re-read right before deletion and skipped if missing or modified. */
    private val stats: FileStatProvider? = null,
) {
    suspend fun execute(confirmed: ConfirmedDeletion): CleanupReport {
        val deleted = ArrayList<FileItem>()
        val failed = ArrayList<CleanupFailure>()
        val blocked = ArrayList<CleanupFailure>()
        val pending = ArrayList<FileItem>()

        for (item in confirmed.items) {
            currentCoroutineContext().ensureActive()

            // Defence in depth: re-check at the moment of deletion.
            val verdict = policy.evaluate(item)
            if (verdict is SafetyVerdict.Blocked) {
                blocked.add(CleanupFailure(item, verdict.reason.message))
                continue
            }

            if (stats != null) {
                val live = try {
                    stats.stat(item)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (live != null) {
                    if (!live.exists) {
                        failed.add(CleanupFailure(item, FailureReason.NOT_FOUND.message))
                        continue
                    }
                    if (ChangeDetector.changedSinceScan(item, live)) {
                        failed.add(CleanupFailure(item, FailureReason.CHANGED_SINCE_SCAN.message))
                        continue
                    }
                }
            }

            val outcome = try {
                deleter.delete(item)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DeleteOutcome.Failed(FailureReason.IO_ERROR, e.javaClass.simpleName)
            }

            when (outcome) {
                DeleteOutcome.Deleted ->
                    // Success is claimed only after independent verification.
                    if (existsSafely(item)) {
                        failed.add(CleanupFailure(item, FailureReason.VERIFICATION_FAILED.message))
                    } else {
                        deleted.add(item)
                    }
                DeleteOutcome.NeedsConsent -> pending.add(item)
                is DeleteOutcome.Failed -> failed.add(CleanupFailure(item, describe(outcome)))
            }
        }
        return CleanupReport(deleted, failed, blocked, pending)
    }

    /**
     * After the user answered a system consent dialog: an item counts as deleted only if it is
     * verifiably gone, otherwise it is reported as not deleted.
     */
    suspend fun reconcileAfterConsent(items: List<FileItem>): CleanupReport {
        val deleted = ArrayList<FileItem>()
        val failed = ArrayList<CleanupFailure>()
        for (item in items) {
            currentCoroutineContext().ensureActive()
            try {
                deleter.afterConsentDialog(item)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            if (existsSafely(item)) {
                failed.add(CleanupFailure(item, FailureReason.CONSENT_DECLINED.message))
            } else {
                deleted.add(item)
            }
        }
        return CleanupReport(deleted = deleted, failed = failed)
    }

    private suspend fun existsSafely(item: FileItem): Boolean = try {
        deleter.exists(item)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        true
    }

    private fun describe(failure: DeleteOutcome.Failed): String =
        failure.reason.message + (failure.detail?.let { " ($it)" } ?: "")
}
