package com.patronhubdevs.mobilecleaner.storage

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract

/** Helpers for the Storage Access Framework. Only the device's shared-storage provider is supported. */
object SafSupport {
    const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    fun treeDocumentId(tree: Uri): String = try {
        DocumentsContract.getTreeDocumentId(tree)
    } catch (_: IllegalArgumentException) {
        ""
    }

    /** "primary:DCIM/Camera" -> "DCIM/Camera". Empty for a volume root. */
    fun relativePathOf(documentId: String): String = documentId.substringAfter(':', "")

    /**
     * Cloud providers (Drive, etc.) are rejected: deleting there is a different, remote operation,
     * and the path-based safety rules only make sense for device storage. Volume roots are rejected too.
     */
    fun isSupportedTree(tree: Uri): Boolean {
        if (tree.authority != EXTERNAL_STORAGE_AUTHORITY) return false
        val id = treeDocumentId(tree)
        return id.contains(':') && relativePathOf(id).isNotBlank()
    }

    fun hasPersistedAccess(resolver: ContentResolver, treeUri: String, needWrite: Boolean): Boolean =
        resolver.persistedUriPermissions.any {
            it.uri.toString() == treeUri && it.isReadPermission && (!needWrite || it.isWritePermission)
        }
}
