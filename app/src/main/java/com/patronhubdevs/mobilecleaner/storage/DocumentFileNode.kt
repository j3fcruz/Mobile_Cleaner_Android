package com.patronhubdevs.mobilecleaner.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.patronhubdevs.mobilecleaner.domain.model.UNKNOWN_SIZE

/**
 * [DocNode] backed by androidx DocumentFile. Each property is one provider query, so values are
 * read lazily and only once.
 *
 * Two DocumentFile behaviours are corrected here because they would otherwise create dangerous false
 * positives in a cleaner:
 *  - length() returns 0 for "size not reported". A zero is therefore re-checked against the raw
 *    column and reported as unknown when the provider gave no value (never "empty file").
 *  - listFiles() swallows provider errors and returns an empty array. An empty result is therefore
 *    re-verified with a direct query; if that cannot confirm the folder is empty, children() returns
 *    null (inaccessible) instead of an empty list (never "empty folder").
 */
class DocumentFileNode(
    private val context: Context,
    private val file: DocumentFile,
    private val treeUri: Uri,
) : DocNode {
    private val resolver get() = context.contentResolver

    override val id: String = file.uri.toString()
    override val name: String? by lazy { file.name }
    override val isDirectory: Boolean by lazy { file.isDirectory }
    override val mimeType: String? by lazy { if (isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else file.type }
    override val lastModifiedMillis: Long by lazy { file.lastModified() }
    override val sizeBytes: Long by lazy { if (isDirectory) 0L else readSize() }

    private fun readSize(): Long {
        val length = file.length()
        if (length != 0L) return length
        return try {
            resolver.query(file.uri, arrayOf(DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else UNKNOWN_SIZE
            } ?: UNKNOWN_SIZE
        } catch (_: Exception) {
            UNKNOWN_SIZE
        }
    }

    override fun children(): List<DocNode>? {
        val listed = file.listFiles()
        if (listed.isNotEmpty()) return listed.map { DocumentFileNode(context, it, treeUri) }
        return if (isVerifiablyEmpty()) emptyList() else null
    }

    private fun isVerifiablyEmpty(): Boolean = try {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, DocumentsContract.getDocumentId(file.uri))
        resolver.query(childrenUri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
            ?.use { it.count == 0 } ?: false
    } catch (_: Exception) {
        false
    }
}
