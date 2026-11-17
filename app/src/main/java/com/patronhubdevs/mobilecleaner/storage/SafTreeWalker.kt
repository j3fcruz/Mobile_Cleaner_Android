package com.patronhubdevs.mobilecleaner.storage

import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import com.patronhubdevs.mobilecleaner.domain.model.ScanDiagnostics
import com.patronhubdevs.mobilecleaner.security.PathGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Platform-neutral view of one SAF document. The Android adapter wraps DocumentFile. */
interface DocNode {
    /** Stable unique identity (the document URI). Used to detect cycles. */
    val id: String
    val name: String?
    val isDirectory: Boolean
    val mimeType: String?
    /** UNKNOWN_SIZE (-1) when the provider does not report one. */
    val sizeBytes: Long
    val lastModifiedMillis: Long

    /**
     * Direct children, or null when the folder cannot be listed. Implementations must return null
     * (never an empty list) when a failed query could be mistaken for an empty folder.
     */
    fun children(): List<DocNode>?
}

data class WalkEntry(
    val node: DocNode,
    val relativePath: String,
    val isDirectory: Boolean,
    /** Number of direct children for folders (raw, including skipped ones), null for files. */
    val childCount: Int?,
)

/**
 * Iterative, cancellable walk of an authorized tree.
 * - Paths are rebuilt from validated names, so a provider cannot smuggle "..", separators or NULs.
 * - Directory identities are tracked, so a provider that exposes link-like loops cannot trap the scan.
 * - A folder that cannot be listed is counted as inaccessible and never reported (so it can never look empty).
 * - Revoked permission ends the walk and flags the source as failed instead of reporting success.
 */
class SafTreeWalker(
    private val maxDepth: Int = 32,
    private val maxEntries: Int = 500_000,
) {
    private class Frame(val node: DocNode, val path: String, val depth: Int)

    fun walk(
        root: DocNode,
        rootRelativePath: String,
        diagnostics: ScanDiagnostics,
        label: String,
        hasAccess: () -> Boolean = { true },
    ): Flow<WalkEntry> = flow {
        val visited = HashSet<String>()
        visited.add(root.id)
        val stack = ArrayDeque<Frame>()
        stack.addLast(Frame(root, PathGuard.normalizeRelative(rootRelativePath) ?: "", 0))
        var emitted = 0

        while (stack.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            if (!hasAccess()) {
                diagnostics.recordSourceFailure("$label (access revoked)")
                return@flow
            }
            val frame = stack.removeLast()
            val kids: List<DocNode>? = try {
                frame.node.children()
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                null
            } catch (_: Exception) {
                null
            }
            if (kids == null) {
                diagnostics.recordInaccessible()
                continue
            }

            if (frame.depth > 0) {
                emit(WalkEntry(frame.node, frame.path, true, kids.size))
                emitted++
            }

            for (child in kids) {
                currentCoroutineContext().ensureActive()
                val name = child.name
                if (name == null || !PathGuard.isSafeFileName(name)) {
                    diagnostics.recordInaccessible()
                    continue
                }
                val path = if (frame.path.isEmpty()) name else "${frame.path}/$name"
                if (PathGuard.normalizeRelative(path) != path) {
                    diagnostics.recordInaccessible()
                    continue
                }
                if (child.isDirectory) {
                    when {
                        !visited.add(child.id) -> diagnostics.recordInaccessible() // loop / duplicate identity
                        frame.depth + 1 > maxDepth -> diagnostics.recordInaccessible() // too deep: not scanned
                        else -> stack.addLast(Frame(child, path, frame.depth + 1))
                    }
                } else {
                    emit(WalkEntry(child, path, false, null))
                    emitted++
                }
            }
            if (emitted >= maxEntries) {
                diagnostics.recordSourceFailure("$label (entry limit reached)")
                return@flow
            }
        }
    }
}

/** Converts a walked entry into the app's [FileItem]. Pure so it can be unit-tested. */
fun WalkEntry.toFileItem(rootId: String, treeUri: String): FileItem {
    val name = node.name.orEmpty()
    val mime = node.mimeType
    return FileItem(
        id = "saf:${node.id}",
        uri = node.id,
        name = name,
        parentPath = relativePath.substringBeforeLast('/', ""),
        relativePath = relativePath,
        sizeBytes = if (isDirectory) 0L else node.sizeBytes,
        lastModifiedMillis = node.lastModifiedMillis,
        mimeType = mime,
        isDirectory = isDirectory,
        childCount = childCount,
        source = FileSource.SAF,
        category = FileCategorizer.categorize(name, mime),
        rootId = rootId,
        treeUri = treeUri,
    )
}
