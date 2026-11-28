package com.patronhubdevs.mobilecleaner.cleaner

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.documentfile.provider.DocumentFile
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import com.patronhubdevs.mobilecleaner.domain.model.UNKNOWN_SIZE
import com.patronhubdevs.mobilecleaner.storage.SafSupport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android bindings for the deletion engine. All decision logic (verification, consent bookkeeping,
 * partial failures) lives in the unit-tested [SafDeleter], [MediaDeleter] and [CleanupExecutor];
 * this file only adapts them to the platform APIs.
 */
class AndroidDeletion(context: Context, private val sdkInt: Int = Build.VERSION.SDK_INT) {
    private val app = context.applicationContext
    private val registry = ConsentRegistry()
    private val mediaDeleter = MediaDeleter(ResolverMediaDeleteOps(app.contentResolver, sdkInt), sdkInt, registry)
    private val safDeleter = SafDeleter(DocumentFileSafOps(app))

    val deleter: FileDeleter = IoFileDeleter(RoutingFileDeleter(safDeleter, mediaDeleter))
    val consent: DeletionConsentSource = AndroidDeletionConsent(app.contentResolver, mediaDeleter, sdkInt)
    val stats: FileStatProvider = AndroidFileStatProvider(app)
}

/** Blocking provider calls never run on the caller's (main) thread. */
class IoFileDeleter(private val delegate: FileDeleter) : FileDeleter {
    override suspend fun delete(item: FileItem): DeleteOutcome = withContext(Dispatchers.IO) { delegate.delete(item) }
    override suspend fun exists(item: FileItem): Boolean = withContext(Dispatchers.IO) { delegate.exists(item) }
    override suspend fun afterConsentDialog(item: FileItem) = withContext(Dispatchers.IO) { delegate.afterConsentDialog(item) }
}

/** Pending-state file I/O never runs on the caller's (main) thread. */
class IoPendingDeletionStore(private val delegate: PendingDeletionStore) : PendingDeletionStore {
    override suspend fun save(items: List<FileItem>) = withContext(Dispatchers.IO) { delegate.save(items) }
    override suspend fun load(): List<FileItem> = withContext(Dispatchers.IO) { delegate.load() }
    override suspend fun clear() = withContext(Dispatchers.IO) { delegate.clear() }
}

// ------------------------------------------------------------------------------------- MediaStore

class ResolverMediaDeleteOps(private val resolver: ContentResolver, private val sdkInt: Int) : MediaDeleteOps {
    override fun delete(uri: String): Int = try {
        resolver.delete(Uri.parse(uri), null, null)
    } catch (e: SecurityException) {
        // Android 10 only: the exception carries a per-file consent dialog. Android 11+ uses createDeleteRequest.
        if (sdkInt == Build.VERSION_CODES.Q) throw ConsentRequiredException(consentSenderOf(e)) else throw e
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun consentSenderOf(e: SecurityException): IntentSender? =
        (e as? RecoverableSecurityException)?.userAction?.actionIntent?.intentSender

    override fun exists(uri: String): Boolean? = try {
        resolver.query(Uri.parse(uri), arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count > 0 }
    } catch (_: Exception) {
        null // unknown is treated as "still exists" by the caller
    }
}

/** A system dialog the user must answer, and what to do once it closes. */
class ConsentRequest(
    val sender: IntentSender,
    /** Items this dialog decides. Success is never assumed: they are verified afterwards. */
    val covers: List<FileItem>,
)

fun interface DeletionConsentSource {
    /** Next dialog for [pending], or null when Android offers no way to ask (items then stay "not deleted"). */
    fun next(pending: List<FileItem>): ConsentRequest?
}

class AndroidDeletionConsent(
    private val resolver: ContentResolver,
    private val media: MediaDeleter,
    private val sdkInt: Int,
    private val chunker: ConsentChunker = ConsentChunker(),
) : DeletionConsentSource {

    override fun next(pending: List<FileItem>): ConsentRequest? {
        val mediaItems = pending.filter { it.source == FileSource.MEDIA_STORE }
        if (mediaItems.isEmpty()) return null
        return when {
            sdkInt >= Build.VERSION_CODES.R -> batchRequest(chunker.next(mediaItems))
            sdkInt == Build.VERSION_CODES.Q -> perFileRequest(mediaItems)
            else -> null
        }
    }

    /**
     * Android 11+: one dialog per bounded chunk ([ConsentChunker]); later chunks are requested after this one is
     * verified. Returns null when the request cannot be built, which the caller reports as CONSENT_UNAVAILABLE.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun batchRequest(items: List<FileItem>): ConsentRequest? = try {
        ConsentRequest(MediaStore.createDeleteRequest(resolver, items.map { Uri.parse(it.uri) }).intentSender, items)
    } catch (_: Exception) {
        null
    }

    /** Android 10: one dialog per file, using the sender from its RecoverableSecurityException. */
    private fun perFileRequest(items: List<FileItem>): ConsentRequest? {
        for (item in items) {
            val sender = media.takeConsentToken(item.id) as? IntentSender ?: continue
            return ConsentRequest(sender, listOf(item))
        }
        return null
    }
}

// --------------------------------------------------------------------------------------------- SAF

class DocumentFileSafOps(private val context: Context) : SafDeleteOps {
    private val resolver get() = context.contentResolver

    override fun hasWriteAccess(treeUri: String) = SafSupport.hasPersistedAccess(resolver, treeUri, needWrite = true)
    override fun hasReadAccess(treeUri: String) = SafSupport.hasPersistedAccess(resolver, treeUri, needWrite = false)

    /**
     * Documents providers answer a missing document with a null/empty cursor. Callers check
     * [hasReadAccess] first, so null here means "gone"; an exception means "cannot tell".
     */
    override fun exists(docUri: String): Boolean? = try {
        val cursor = resolver.query(Uri.parse(docUri), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
        cursor?.use { it.count > 0 } ?: false
    } catch (_: Exception) {
        null
    }

    override fun isDirectory(docUri: String): Boolean? = try {
        resolver.query(Uri.parse(docUri), arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) == DocumentsContract.Document.MIME_TYPE_DIR else null
        }
    } catch (_: Exception) {
        null
    }

    override fun isEmptyDirectory(treeUri: String, docUri: String): Boolean? = try {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(Uri.parse(treeUri), DocumentsContract.getDocumentId(Uri.parse(docUri)))
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.count == 0 }
    } catch (_: Exception) {
        null
    }

    override fun delete(docUri: String): Boolean =
        DocumentFile.fromSingleUri(context, Uri.parse(docUri))?.delete() ?: false
}

// --------------------------------------------------------------------------------------- Live stat

/** Reads the current size / modification time so changed files are never deleted or hashed blindly. */
class AndroidFileStatProvider(context: Context) : FileStatProvider {
    private val resolver = context.applicationContext.contentResolver

    override suspend fun stat(item: FileItem): FileStat? = withContext(Dispatchers.IO) {
        try {
            when (item.source) {
                FileSource.SAF -> statSaf(item)
                FileSource.MEDIA_STORE -> statMedia(item)
                FileSource.APP_PRIVATE -> null
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun statSaf(item: FileItem): FileStat? {
        val tree = item.treeUri ?: return null
        if (!SafSupport.hasPersistedAccess(resolver, tree, needWrite = false)) return null
        val cols = arrayOf(DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        val cursor = resolver.query(Uri.parse(item.uri), cols, null, null, null) ?: return FileStat(false, UNKNOWN_SIZE, 0)
        return cursor.use { c ->
            if (!c.moveToFirst()) FileStat(false, UNKNOWN_SIZE, 0)
            else FileStat(true, if (c.isNull(0)) UNKNOWN_SIZE else c.getLong(0), if (c.isNull(1)) 0 else c.getLong(1))
        }
    }

    private fun statMedia(item: FileItem): FileStat? {
        val cols = arrayOf(MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED)
        val cursor = resolver.query(Uri.parse(item.uri), cols, null, null, null) ?: return null
        return cursor.use { c ->
            if (!c.moveToFirst()) FileStat(false, UNKNOWN_SIZE, 0)
            else FileStat(true, if (c.isNull(0)) UNKNOWN_SIZE else c.getLong(0), if (c.isNull(1)) 0 else c.getLong(1) * 1000L)
        }
    }
}
