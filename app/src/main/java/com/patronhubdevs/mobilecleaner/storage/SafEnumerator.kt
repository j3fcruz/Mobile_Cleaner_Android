package com.patronhubdevs.mobilecleaner.storage

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.patronhubdevs.mobilecleaner.domain.model.AuthorizedFolder
import com.patronhubdevs.mobilecleaner.domain.model.FileEnumerator
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.ScanDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Enumerates one user-authorized folder through DocumentFile. The traversal rules (cycle detection,
 * path validation, revoked-permission handling, cancellation) live in [SafTreeWalker] and are unit-tested.
 *
 * DocumentFile issues several provider queries per entry, so this is slower than raw DocumentsContract
 * on very large trees; it runs entirely on Dispatchers.IO and is cancellable between entries.
 */
class SafEnumerator(
    private val context: Context,
    private val folder: AuthorizedFolder,
    private val walker: SafTreeWalker = SafTreeWalker(),
) : FileEnumerator {
    override val label: String = "Folder: ${folder.displayName}"

    override fun enumerate(diagnostics: ScanDiagnostics): Flow<FileItem> = flow {
        val resolver = context.contentResolver
        if (!SafSupport.hasPersistedAccess(resolver, folder.uri, needWrite = false)) {
            diagnostics.recordSourceFailure("$label (access revoked)")
            return@flow
        }
        val tree = Uri.parse(folder.uri)
        val root = DocumentFile.fromTreeUri(context, tree)
        if (root == null || !root.exists()) {
            diagnostics.recordSourceFailure("$label (folder unavailable)")
            return@flow
        }
        val rootPath = SafSupport.relativePathOf(SafSupport.treeDocumentId(tree))
        emitAll(
            walker.walk(
                root = DocumentFileNode(context, root, tree),
                rootRelativePath = rootPath,
                diagnostics = diagnostics,
                label = label,
                hasAccess = { SafSupport.hasPersistedAccess(resolver, folder.uri, needWrite = false) },
            ).map { it.toFileItem(folder.id, folder.uri) },
        )
    }.flowOn(Dispatchers.IO)
}
