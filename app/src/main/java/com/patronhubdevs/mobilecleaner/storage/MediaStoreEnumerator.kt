package com.patronhubdevs.mobilecleaner.storage

import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileEnumerator
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.ScanDiagnostics
import com.patronhubdevs.mobilecleaner.permissions.MediaKind
import com.patronhubdevs.mobilecleaner.permissions.StoragePermissionPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import java.io.File

/** Streams every readable MediaStore collection through the paged, cancellable [MediaStoreScanner]. */
class MediaStoreEnumerator(
    private val collections: () -> List<MediaCollection>,
    private val scanner: MediaStoreScanner = MediaStoreScanner(),
) : FileEnumerator {
    override val label: String = "Media library"

    override fun enumerate(diagnostics: ScanDiagnostics): Flow<FileItem> =
        scanner.scan(collections(), diagnostics).flowOn(Dispatchers.IO)
}

/**
 * One MediaStore table queried with keyset pagination (`_id > ? ORDER BY _id LIMIT n`).
 * Only the columns that are needed are projected.
 */
class ResolverMediaCollection(
    private val resolver: ContentResolver,
    override val label: String,
    private val contentUri: Uri,
    private val kind: MediaKind,
    private val sdkInt: Int,
    private val granted: () -> Set<String>,
    private val mapper: MediaRowMapper,
) : MediaCollection {

    override fun isReadable(): Boolean = StoragePermissionPolicy.canReadCollection(sdkInt, kind, granted())

    @Suppress("DEPRECATION")
    override fun page(afterId: Long, limit: Int): MediaPage {
        val pathColumn = if (sdkInt >= 29) MediaStore.MediaColumns.RELATIVE_PATH else MediaStore.MediaColumns.DATA
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.MIME_TYPE,
            pathColumn,
        )
        val selection = buildString {
            append("${MediaStore.MediaColumns._ID} > ?")
            if (sdkInt >= 29) append(" AND ${MediaStore.MediaColumns.IS_PENDING} = 0")
            if (kind == MediaKind.OTHER_FILES) {
                append(" AND ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ${MediaStore.Files.FileColumns.MEDIA_TYPE_NONE}")
                if (sdkInt < 29) append(" AND format <> 12289") // folder rows
            }
        }
        val args = arrayOf(afterId.toString())
        val sort = "${MediaStore.MediaColumns._ID} ASC"

        val cursor = if (sdkInt >= 30) {
            val bundle = Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sort)
                putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
            }
            resolver.query(contentUri, projection, bundle, null)
        } else {
            // Older MediaProvider versions understand the "limit" URI parameter.
            resolver.query(contentUri.buildUpon().appendQueryParameter("limit", limit.toString()).build(), projection, selection, args, sort)
        } ?: return MediaPage.Failed("no cursor")

        val rows = ArrayList<MediaRow>(limit)
        cursor.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val sizeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val dateCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val mimeCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
            val pathCol = c.getColumnIndexOrThrow(pathColumn)
            // The row cap makes correctness independent of whether the provider honoured the limit.
            while (rows.size < limit && c.moveToNext()) {
                rows.add(
                    MediaRow(
                        id = c.getLong(idCol),
                        name = c.getString(nameCol),
                        path = c.getString(pathCol),
                        sizeBytes = if (c.isNull(sizeCol)) null else c.getLong(sizeCol),
                        modifiedSeconds = if (c.isNull(dateCol)) null else c.getLong(dateCol),
                        mime = c.getString(mimeCol),
                    ),
                )
            }
        }
        return MediaPage.Rows(rows)
    }

    override fun toItem(row: MediaRow): FileItem? = mapper.map(row)
}

object MediaCollections {
    fun create(resolver: ContentResolver, sdkInt: Int, granted: () -> Set<String>): List<MediaCollection> {
        val primaryPrefix = Environment.getExternalStorageDirectory().path.trimEnd('/') + "/"
        fun collection(label: String, uri: Uri, kind: MediaKind, forced: FileCategory?): MediaCollection =
            ResolverMediaCollection(
                resolver, label, uri, kind, sdkInt, granted,
                MediaRowMapper(uri.toString(), sdkInt, primaryPrefix, forced) { path -> File(path).exists() },
            )

        val list = ArrayList<MediaCollection>()
        list.add(collection("Images", MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaKind.IMAGES, FileCategory.IMAGE))
        list.add(collection("Videos", MediaStore.Video.Media.EXTERNAL_CONTENT_URI, MediaKind.VIDEO, FileCategory.VIDEO))
        list.add(collection("Audio", MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, MediaKind.AUDIO, FileCategory.AUDIO))
        if (StoragePermissionPolicy.isCollectionApplicable(sdkInt, MediaKind.OTHER_FILES)) {
            list.add(collection("Other files", MediaStore.Files.getContentUri("external"), MediaKind.OTHER_FILES, null))
        }
        return list
    }
}
