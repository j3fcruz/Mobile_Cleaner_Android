package com.patronhubdevs.mobilecleaner.cleaner

import kotlinx.coroutines.flow.Flow

enum class AuditOutcome { DELETED, FAILED, BLOCKED }

/**
 * One line of deletion history. Stored locally only (never uploaded) and clearable from Settings.
 * It keeps the relative path so the user can tell what was removed; nothing else about the file.
 */
data class AuditEntry(
    val timestampMillis: Long,
    val operation: String,
    val name: String,
    val relativePath: String,
    val sizeBytes: Long,
    val outcome: AuditOutcome,
    val reason: String?,
)

fun interface AuditSink {
    suspend fun record(entries: List<AuditEntry>)
}

interface AuditHistoryRepository : AuditSink {
    fun observeRecent(limit: Int): Flow<List<AuditEntry>>
    suspend fun clear()
}

object AuditMapper {
    /** Pending-consent items are not recorded: they get an entry once their result is verified. */
    fun from(report: CleanupReport, operation: String, nowMillis: Long): List<AuditEntry> {
        val out = ArrayList<AuditEntry>()
        report.deleted.forEach {
            out.add(AuditEntry(nowMillis, operation, it.name, it.relativePath, it.effectiveSize, AuditOutcome.DELETED, null))
        }
        report.failed.forEach {
            out.add(AuditEntry(nowMillis, operation, it.item.name, it.item.relativePath, it.item.effectiveSize, AuditOutcome.FAILED, it.reason))
        }
        report.blocked.forEach {
            out.add(AuditEntry(nowMillis, operation, it.item.name, it.item.relativePath, it.item.effectiveSize, AuditOutcome.BLOCKED, it.reason))
        }
        return out
    }
}
