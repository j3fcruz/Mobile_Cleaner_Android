package com.patronhubdevs.mobilecleaner.cleaner

import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import kotlinx.coroutines.CancellationException
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Thrown by a [MediaDeleteOps] when Android wants the user to approve this deletion. */
class ConsentRequiredException(val token: Any? = null) : Exception("User consent required")

/** Remembers per-item consent tokens (Android 10 RecoverableSecurityException intent senders). */
class ConsentRegistry {
    private val tokens = ConcurrentHashMap<String, Any>()
    fun put(itemId: String, token: Any) { tokens[itemId] = token }
    fun take(itemId: String): Any? = tokens.remove(itemId)
    fun has(itemId: String): Boolean = tokens.containsKey(itemId)
}

// ----------------------------------------------------------------------------------- MediaStore

interface MediaDeleteOps {
    /** ContentResolver.delete semantics: rows removed. May throw SecurityException or [ConsentRequiredException]. */
    fun delete(uri: String): Int

    /** True/false when known, null when it cannot be determined. */
    fun exists(uri: String): Boolean?
}

class MediaDeleter(
    private val ops: MediaDeleteOps,
    private val sdkInt: Int,
    private val registry: ConsentRegistry = ConsentRegistry(),
) {
    fun delete(item: FileItem): DeleteOutcome = try {
        val rows = ops.delete(item.uri)
        if (rows > 0) DeleteOutcome.Deleted else DeleteOutcome.Failed(FailureReason.NOT_FOUND)
    } catch (e: CancellationException) {
        throw e
    } catch (e: ConsentRequiredException) {
        e.token?.let { registry.put(item.id, it) }
        DeleteOutcome.NeedsConsent
    } catch (_: SecurityException) {
        // Android 11+: createDeleteRequest. Android 10 without a recoverable exception, or Android 8-9: no way forward.
        if (sdkInt >= 30) DeleteOutcome.NeedsConsent
        else DeleteOutcome.Failed(FailureReason.PERMISSION_DENIED, "approval required by Android")
    } catch (_: FileNotFoundException) {
        DeleteOutcome.Failed(FailureReason.NOT_FOUND)
    } catch (_: IOException) {
        DeleteOutcome.Failed(FailureReason.IO_ERROR)
    } catch (_: IllegalArgumentException) {
        DeleteOutcome.Failed(FailureReason.INVALID_URI)
    } catch (e: Exception) {
        DeleteOutcome.Failed(FailureReason.PROVIDER_ERROR, e.javaClass.simpleName)
    }

    /** Android 10: after the user approved the per-file dialog the delete must be attempted again. */
    fun retryAfterConsent(item: FileItem): Boolean = try {
        ops.delete(item.uri) > 0
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /** Pending consent token for [itemId] (Android 10 only), removed on read. */
    fun takeConsentToken(itemId: String): Any? = registry.take(itemId)

    /** True whenever existence cannot be established. */
    fun exists(item: FileItem): Boolean = try {
        ops.exists(item.uri) ?: true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        true
    }
}

// --------------------------------------------------------------------------------------- SAF

interface SafDeleteOps {
    fun hasWriteAccess(treeUri: String): Boolean
    fun hasReadAccess(treeUri: String): Boolean
    fun exists(docUri: String): Boolean?
    fun isDirectory(docUri: String): Boolean?

    /** Null when emptiness cannot be verified (a failed listing must never look like "empty"). */
    fun isEmptyDirectory(treeUri: String, docUri: String): Boolean?
    fun delete(docUri: String): Boolean
}

class SafDeleter(private val ops: SafDeleteOps) {
    fun delete(item: FileItem): DeleteOutcome {
        val tree = item.treeUri ?: return DeleteOutcome.Failed(FailureReason.PERMISSION_DENIED)
        if (!item.uri.startsWith(EXTERNAL_STORAGE_PREFIX)) return DeleteOutcome.Failed(FailureReason.UNSUPPORTED)
        return try {
            if (!ops.hasWriteAccess(tree)) return DeleteOutcome.Failed(FailureReason.PERMISSION_DENIED, "folder access revoked")
            when (ops.exists(item.uri)) {
                false -> return DeleteOutcome.Failed(FailureReason.NOT_FOUND)
                null -> return DeleteOutcome.Failed(FailureReason.IO_ERROR, "cannot verify target")
                true -> Unit
            }
            val isDir = ops.isDirectory(item.uri)
                ?: return DeleteOutcome.Failed(FailureReason.IO_ERROR, "cannot verify target type")
            if (isDir != item.isDirectory) return DeleteOutcome.Failed(FailureReason.UNSUPPORTED, "type changed since scan")
            if (isDir) {
                // DocumentFile.delete() on a folder is recursive, so emptiness is re-verified right now.
                when (ops.isEmptyDirectory(tree, item.uri)) {
                    true -> Unit
                    false -> return DeleteOutcome.Failed(FailureReason.NOT_EMPTY)
                    null -> return DeleteOutcome.Failed(FailureReason.IO_ERROR, "cannot verify folder is empty")
                }
            }
            if (ops.delete(item.uri)) DeleteOutcome.Deleted else DeleteOutcome.Failed(FailureReason.IO_ERROR)
        } catch (e: CancellationException) {
            throw e
        } catch (_: FileNotFoundException) {
            DeleteOutcome.Failed(FailureReason.NOT_FOUND)
        } catch (_: SecurityException) {
            DeleteOutcome.Failed(FailureReason.PERMISSION_DENIED)
        } catch (_: IOException) {
            DeleteOutcome.Failed(FailureReason.IO_ERROR)
        } catch (_: IllegalArgumentException) {
            DeleteOutcome.Failed(FailureReason.INVALID_URI)
        } catch (e: Exception) {
            DeleteOutcome.Failed(FailureReason.PROVIDER_ERROR, e.javaClass.simpleName)
        }
    }

    /** True whenever existence cannot be established (including revoked access). */
    fun exists(item: FileItem): Boolean = try {
        val tree = item.treeUri
        if (tree == null || !ops.hasReadAccess(tree)) true else ops.exists(item.uri) ?: true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        true
    }

    companion object {
        const val EXTERNAL_STORAGE_PREFIX = "content://com.android.externalstorage.documents/"
    }
}

/** Routes each item to the right engine by its source. */
class RoutingFileDeleter(
    private val saf: SafDeleter,
    private val media: MediaDeleter,
) : FileDeleter {
    override suspend fun delete(item: FileItem): DeleteOutcome = when (item.source) {
        FileSource.SAF -> saf.delete(item)
        FileSource.MEDIA_STORE -> media.delete(item)
        FileSource.APP_PRIVATE -> DeleteOutcome.Failed(FailureReason.UNSUPPORTED)
    }

    override suspend fun afterConsentDialog(item: FileItem) {
        if (item.source == FileSource.MEDIA_STORE) media.retryAfterConsent(item)
    }

    override suspend fun exists(item: FileItem): Boolean = when (item.source) {
        FileSource.SAF -> saf.exists(item)
        FileSource.MEDIA_STORE -> media.exists(item)
        FileSource.APP_PRIVATE -> true
    }
}
