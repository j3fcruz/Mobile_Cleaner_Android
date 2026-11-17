package com.patronhubdevs.mobilecleaner.storage

import com.patronhubdevs.mobilecleaner.domain.model.CategoryTotal
import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.MemoryUsage
import com.patronhubdevs.mobilecleaner.domain.model.StorageUsage
import java.util.Locale

object StorageCalculator {
    /** Clamps inconsistent platform values (free > total, negatives) instead of propagating them. */
    fun usage(totalBytes: Long, freeBytes: Long): StorageUsage {
        val total = totalBytes.coerceAtLeast(0L)
        val free = freeBytes.coerceIn(0L, total)
        return StorageUsage(total, free)
    }

    fun memory(totalBytes: Long, availableBytes: Long, lowMemory: Boolean, thresholdBytes: Long): MemoryUsage {
        val total = totalBytes.coerceAtLeast(0L)
        return MemoryUsage(total, availableBytes.coerceIn(0L, total), lowMemory, thresholdBytes.coerceAtLeast(0L))
    }

    /** Per-category totals over files only (folders are skipped). */
    fun breakdown(items: Collection<FileItem>): Map<FileCategory, CategoryTotal> {
        val counts = HashMap<FileCategory, Int>()
        val bytes = HashMap<FileCategory, Long>()
        for (item in items) {
            if (item.isDirectory) continue
            counts[item.category] = (counts[item.category] ?: 0) + 1
            bytes[item.category] = (bytes[item.category] ?: 0L) + item.effectiveSize
        }
        return FileCategory.entries
            .filter { counts.containsKey(it) }
            .associateWith { CategoryTotal(counts.getValue(it), bytes.getValue(it)) }
    }

    fun totalBytes(items: Collection<FileItem>): Long = items.sumOf { if (it.isDirectory) 0L else it.effectiveSize }

    fun largest(items: Collection<FileItem>, limit: Int, minBytes: Long = 0L): List<FileItem> =
        items.asSequence()
            .filter { !it.isDirectory && it.effectiveSize >= minBytes }
            .sortedByDescending { it.effectiveSize }
            .take(limit)
            .toList()
}

object ByteFormatter {
    private val UNITS = arrayOf("B", "KB", "MB", "GB", "TB")

    fun format(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        var value = bytes.toDouble()
        var index = 0
        while (value >= 1024.0 && index < UNITS.lastIndex) {
            value /= 1024.0
            index++
        }
        return if (index == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", value, UNITS[index])
    }
}
