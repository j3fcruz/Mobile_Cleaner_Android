package com.patronhubdevs.mobilecleaner.scanner

import com.patronhubdevs.mobilecleaner.cleaner.CleanupSafetyPolicy
import com.patronhubdevs.mobilecleaner.cleaner.SafetyVerdict
import com.patronhubdevs.mobilecleaner.domain.model.CleanerCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.ScanConfig
import com.patronhubdevs.mobilecleaner.storage.FileCategorizer

/**
 * Assigns each file at most one cleanup category (so reclaimable space is never double counted).
 * Items the safety policy would refuse to delete are never suggested.
 */
class CleanerClassifier(private val policy: CleanupSafetyPolicy = CleanupSafetyPolicy()) {

    fun classify(item: FileItem, nowMillis: Long, config: ScanConfig): CleanerCategory? {
        if (policy.evaluate(item) !is SafetyVerdict.Allowed) return null

        if (item.isDirectory) {
            return if (item.childCount == 0) CleanerCategory.EMPTY_DIRECTORY else null
        }

        // Unknown size (-1) is deliberately not "empty".
        if (item.sizeBytes == 0L && !item.name.startsWith(".")) return CleanerCategory.EMPTY_FILE

        val ageDays = ageInDays(item, nowMillis)

        if (item.category == FileCategory.APK && ageDays != null && ageDays >= config.oldApkAgeDays) {
            return CleanerCategory.OLD_APK
        }
        if (isTemporary(item)) return CleanerCategory.TEMP_FILE
        if (isInDownloads(item) && item.category != FileCategory.APK &&
            ageDays != null && ageDays >= config.oldDownloadAgeDays
        ) {
            return CleanerCategory.OLD_DOWNLOAD
        }
        if (item.sizeBytes >= config.largeFileThresholdBytes) return CleanerCategory.LARGE_FILE
        if (item.rootId != null && item.rootId in config.cleanupRootIds) return CleanerCategory.USER_FOLDER
        return null
    }

    private fun ageInDays(item: FileItem, nowMillis: Long): Long? =
        if (item.lastModifiedMillis <= 0L || item.lastModifiedMillis > nowMillis) null
        else (nowMillis - item.lastModifiedMillis) / DAY_MILLIS

    private fun isTemporary(item: FileItem): Boolean {
        if (FileCategorizer.extension(item.name) in TEMP_EXTENSIONS) return true
        if (item.name.endsWith("~")) return true
        val directories = item.relativePath.split('/').dropLast(1)
        return directories.any { it.lowercase() in TEMP_DIRECTORY_NAMES }
    }

    private fun isInDownloads(item: FileItem): Boolean {
        val first = item.relativePath.substringBefore('/')
        return first.equals("Download", ignoreCase = true) || first.equals("Downloads", ignoreCase = true)
    }

    companion object {
        private const val DAY_MILLIS = 24L * 60 * 60 * 1000
        private val TEMP_EXTENSIONS = setOf("tmp", "temp", "cache", "crdownload", "part", "partial", "download", "dmp")
        private val TEMP_DIRECTORY_NAMES = setOf(".thumbnails", ".cache", "tmp", "temp", "cache")
    }
}
