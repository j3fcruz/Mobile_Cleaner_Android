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

    /** A suggestion plus the human-readable reason shown beside the file's full path. */
    data class Classification(val category: CleanerCategory, val reason: String)

    fun classify(item: FileItem, nowMillis: Long, config: ScanConfig): CleanerCategory? =
        classifyWithReason(item, nowMillis, config)?.category

    fun classifyWithReason(item: FileItem, nowMillis: Long, config: ScanConfig): Classification? {
        if (policy.evaluate(item) !is SafetyVerdict.Allowed) return null

        if (item.isDirectory) {
            return if (item.childCount == 0) Classification(CleanerCategory.EMPTY_DIRECTORY, "Folder contains nothing") else null
        }

        // Unknown size (-1) is deliberately not "empty".
        if (item.sizeBytes == 0L && !item.name.startsWith(".")) return Classification(CleanerCategory.EMPTY_FILE, "Zero-byte file")

        val ageDays = ageInDays(item, nowMillis)

        if (item.category == FileCategory.APK && ageDays != null && ageDays >= config.oldApkAgeDays) {
            return Classification(CleanerCategory.OLD_APK, "Installer file untouched for $ageDays days")
        }
        when (val temp = tempVerdict(item)) {
            is TempVerdict.KnownCache -> return Classification(CleanerCategory.TEMP_FILE, temp.reason)
            is TempVerdict.Review -> return Classification(CleanerCategory.TEMP_REVIEW, temp.reason)
            TempVerdict.None -> Unit
        }
        if (isInDownloads(item) && item.category != FileCategory.APK &&
            ageDays != null && ageDays >= config.oldDownloadAgeDays
        ) {
            return Classification(CleanerCategory.OLD_DOWNLOAD, "In Downloads, not modified for $ageDays days")
        }
        if (item.sizeBytes >= config.largeFileThresholdBytes) return Classification(CleanerCategory.LARGE_FILE, "Larger than your size threshold")
        if (item.rootId != null && item.rootId in config.cleanupRootIds) return Classification(CleanerCategory.USER_FOLDER, "Inside a folder you chose for cleanup")
        return null
    }

    /** Outcome of looking only at temp/cache indicators. */
    sealed interface TempVerdict {
        /** Defensible disposable location or file pattern: may be offered as junk. */
        data class KnownCache(val reason: String) : TempVerdict

        /** Ambiguous: listed for review, never preselected or bulk-selected. */
        data class Review(val reason: String) : TempVerdict

        data object None : TempVerdict
    }

    fun tempVerdict(item: FileItem): TempVerdict {
        val ext = FileCategorizer.extension(item.name)
        if (ext in TEMP_EXTENSIONS) return TempVerdict.KnownCache("Temporary or partial-download file type (.$ext)")
        if (item.name.endsWith("~")) return TempVerdict.KnownCache("Editor backup file (name ends with ~)")
        val directories = item.relativePath.split('/').dropLast(1)
        if (directories.any { it.equals(THUMBNAIL_DIRECTORY, ignoreCase = true) }) {
            return TempVerdict.KnownCache("Thumbnail cache folder ($THUMBNAIL_DIRECTORY)")
        }
        val generic = directories.firstOrNull { isGenericTempName(it) }
        if (generic != null) {
            return TempVerdict.Review("Inside a folder named \"$generic\" - the name alone does not prove it is disposable")
        }
        return TempVerdict.None
    }

    private fun isGenericTempName(segment: String): Boolean = segment.lowercase() in GENERIC_TEMP_DIRECTORY_NAMES

    private fun ageInDays(item: FileItem, nowMillis: Long): Long? =
        if (item.lastModifiedMillis <= 0L || item.lastModifiedMillis > nowMillis) null
        else (nowMillis - item.lastModifiedMillis) / DAY_MILLIS

    private fun isInDownloads(item: FileItem): Boolean {
        val first = item.relativePath.substringBefore('/')
        return first.equals("Download", ignoreCase = true) || first.equals("Downloads", ignoreCase = true)
    }

    companion object {
        private const val DAY_MILLIS = 24L * 60 * 60 * 1000
        private val TEMP_EXTENSIONS = setOf("tmp", "temp", "cache", "crdownload", "part", "partial", "download", "dmp")
        private const val THUMBNAIL_DIRECTORY = ".thumbnails"

        /** Folder names that suggest, but do not prove, disposable content. Review-only. */
        private val GENERIC_TEMP_DIRECTORY_NAMES = setOf(".cache", ".tmp", ".temp", "tmp", "temp", "cache", "caches", "temporary")
    }
}
