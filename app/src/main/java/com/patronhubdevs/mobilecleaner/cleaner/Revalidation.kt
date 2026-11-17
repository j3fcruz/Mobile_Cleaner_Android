package com.patronhubdevs.mobilecleaner.cleaner

import com.patronhubdevs.mobilecleaner.domain.model.FileItem

/** Live metadata of a file, read at the moment of the check. */
data class FileStat(val exists: Boolean, val sizeBytes: Long, val lastModifiedMillis: Long)

fun interface FileStatProvider {
    /** Null when the state cannot be determined (the caller then relies on the deleter's own checks). */
    suspend fun stat(item: FileItem): FileStat?
}

object ChangeDetector {
    /** True when size or modification time differ from what the scan recorded (known values only). */
    fun changedSinceScan(item: FileItem, now: FileStat): Boolean {
        if (item.isDirectory) return false
        if (item.sizeKnown && now.sizeBytes >= 0 && item.sizeBytes != now.sizeBytes) return true
        if (item.lastModifiedMillis > 0 && now.lastModifiedMillis > 0 && item.lastModifiedMillis != now.lastModifiedMillis) return true
        return false
    }

    fun changedBetween(before: FileStat, after: FileStat): Boolean =
        before.sizeBytes != after.sizeBytes || before.lastModifiedMillis != after.lastModifiedMillis || before.exists != after.exists
}
