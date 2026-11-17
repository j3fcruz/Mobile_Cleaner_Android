package com.patronhubdevs.mobilecleaner.cleaner

import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import com.patronhubdevs.mobilecleaner.security.PathGuard

enum class BlockReason(val message: String) {
    PATH_TRAVERSAL("Path looks unsafe"),
    ROOT_OR_EMPTY_PATH("Storage or folder root cannot be deleted"),
    APP_DATA_AREA("Android/ app data area is protected"),
    TOP_LEVEL_FOLDER("Top-level storage folders are protected"),
    DIRECTORY_NOT_EMPTY("Folder is not empty or its contents are unknown"),
    INVALID_NAME("File name is invalid"),
    INVALID_URI("Missing location"),
    MISSING_AUTHORIZATION("No folder authorization recorded for this item"),
    HIDDEN_MARKER("Marker files such as .nomedia are kept"),
}

sealed interface SafetyVerdict {
    data object Allowed : SafetyVerdict
    data class Blocked(val reason: BlockReason) : SafetyVerdict
}

/**
 * Last line of defence against deleting something that should never be deleted.
 * It is evaluated when suggesting candidates, when building the deletion preview,
 * and again immediately before each deletion.
 */
class CleanupSafetyPolicy {
    fun evaluate(item: FileItem): SafetyVerdict {
        val normalized = PathGuard.normalizeRelative(item.relativePath)
            ?: return SafetyVerdict.Blocked(BlockReason.PATH_TRAVERSAL)
        if (normalized.isEmpty()) return SafetyVerdict.Blocked(BlockReason.ROOT_OR_EMPTY_PATH)
        if (!PathGuard.isSafeFileName(item.name)) return SafetyVerdict.Blocked(BlockReason.INVALID_NAME)
        if (item.uri.isBlank()) return SafetyVerdict.Blocked(BlockReason.INVALID_URI)

        val segments = normalized.split('/')
        if (segments.first().equals("Android", ignoreCase = true)) {
            return SafetyVerdict.Blocked(BlockReason.APP_DATA_AREA)
        }

        if (item.isDirectory) {
            if (segments.size == 1) return SafetyVerdict.Blocked(BlockReason.TOP_LEVEL_FOLDER)
            if (item.childCount != 0) return SafetyVerdict.Blocked(BlockReason.DIRECTORY_NOT_EMPTY)
        } else if (item.name.equals(".nomedia", ignoreCase = true)) {
            return SafetyVerdict.Blocked(BlockReason.HIDDEN_MARKER)
        }

        if (item.source == FileSource.SAF && item.treeUri.isNullOrBlank()) {
            return SafetyVerdict.Blocked(BlockReason.MISSING_AUTHORIZATION)
        }
        return SafetyVerdict.Allowed
    }
}
