package com.patronhubdevs.mobilecleaner.domain.model

enum class FileCategory(val label: String) {
    IMAGE("Images"),
    VIDEO("Videos"),
    AUDIO("Audio"),
    DOCUMENT("Documents"),
    ARCHIVE("Archives"),
    APK("Installers (APK)"),
    OTHER("Other"),
}

enum class FileSource { MEDIA_STORE, SAF, APP_PRIVATE }

/** Marker for providers that do not report a size. Never treated as "empty". */
const val UNKNOWN_SIZE = -1L

/**
 * Platform-neutral description of one file or folder found by an enumerator.
 *
 * @property id stable unique key (URI based).
 * @property uri content:// URI (MediaStore / SAF) or file: URI (app-private).
 * @property parentPath display location, e.g. "Download/Invoices".
 * @property relativePath normalized path including the name, relative to the storage volume root.
 * @property sizeBytes size in bytes or [UNKNOWN_SIZE].
 * @property childCount number of direct children for directories, null when not known.
 * @property rootId id of the authorized folder this item was found in (SAF only).
 * @property treeUri SAF tree URI granting access to this item (SAF only).
 */
data class FileItem(
    val id: String,
    val uri: String,
    val name: String,
    val parentPath: String,
    val relativePath: String,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val mimeType: String?,
    val isDirectory: Boolean,
    val childCount: Int?,
    val source: FileSource,
    val category: FileCategory,
    val rootId: String? = null,
    val treeUri: String? = null,
) {
    val sizeKnown: Boolean get() = sizeBytes >= 0

    /** Size used for totals; unknown sizes count as zero rather than being invented. */
    val effectiveSize: Long get() = if (sizeBytes > 0) sizeBytes else 0L

    /** Same physical file reached through MediaStore and SAF shares this key. */
    val dedupeKey: String
        get() = if (relativePath.isNotBlank()) "p:${relativePath.lowercase()}|$sizeBytes|$isDirectory" else "i:$id"
}

enum class CleanerCategory(val label: String, val description: String, val needsReview: Boolean = false) {
    EMPTY_DIRECTORY("Empty folders", "Folders that contain nothing"),
    EMPTY_FILE("Empty files", "Zero-byte files"),
    OLD_APK("Old installer files", "APK files that have not been touched for a while"),
    TEMP_FILE("Temporary files", "Leftover temp, partial-download and cache files"),
    OLD_DOWNLOAD("Old downloads", "Downloaded files not modified for a long time"),
    LARGE_FILE("Large files", "Files above your size threshold - review before deleting"),
    USER_FOLDER("Selected folders", "Files inside folders you chose for cleanup"),

    /**
     * Files in generically named folders (tmp, temp, cache, ...). These can be user documents or exports,
     * so they are listed for review only: never preselected, never part of a bulk selection or of the
     * reclaimable total. The user must tick each one individually.
     */
    TEMP_REVIEW(
        "Review: files in temp/cache-named folders",
        "Folder names alone do not prove these are disposable - check each file before selecting it",
        needsReview = true,
    ),
}
