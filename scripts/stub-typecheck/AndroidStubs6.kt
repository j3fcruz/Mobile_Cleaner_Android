package android.provider
import android.app.PendingIntent
import android.content.ContentResolver
import android.net.Uri
object DocumentsContract {
    object Document { const val COLUMN_DOCUMENT_ID = "document_id"; const val COLUMN_MIME_TYPE = "mime_type"; const val COLUMN_SIZE = "_size"
        const val COLUMN_LAST_MODIFIED = "last_modified"; const val MIME_TYPE_DIR = "vnd.android.document/directory" }
    @JvmStatic fun getTreeDocumentId(u: Uri): String = ""
    @JvmStatic fun getDocumentId(u: Uri): String = ""
    @JvmStatic fun buildChildDocumentsUriUsingTree(tree: Uri, id: String): Uri = tree
    @JvmStatic fun deleteDocument(r: ContentResolver, u: Uri): Boolean = true
}
object MediaStore {
    interface MediaColumns { companion object { const val _ID = "_id"; const val DISPLAY_NAME = "_display_name"; const val SIZE = "_size"
        const val DATE_MODIFIED = "date_modified"; const val MIME_TYPE = "mime_type"; const val RELATIVE_PATH = "relative_path"
        const val DATA = "_data"; const val IS_PENDING = "is_pending" } }
    object Files { object FileColumns { const val MEDIA_TYPE = "media_type"; const val MEDIA_TYPE_NONE = 0 }
        @JvmStatic fun getContentUri(v: String): Uri = Uri.parse("content://media/$v/file") }
    object Images { object Media { val EXTERNAL_CONTENT_URI: Uri = Uri.parse("content://media/external/images/media") } }
    object Video { object Media { val EXTERNAL_CONTENT_URI: Uri = Uri.parse("content://media/external/video/media") } }
    object Audio { object Media { val EXTERNAL_CONTENT_URI: Uri = Uri.parse("content://media/external/audio/media") } }
    @JvmStatic fun createDeleteRequest(r: ContentResolver, uris: Collection<Uri>): PendingIntent = PendingIntent()
}
