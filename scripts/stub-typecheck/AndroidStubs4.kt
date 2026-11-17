package android.content
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import java.io.InputStream
abstract class Context { abstract val contentResolver: ContentResolver; abstract val applicationContext: Context }
class IntentSender
class Intent { companion object { const val FLAG_GRANT_READ_URI_PERMISSION = 1; const val FLAG_GRANT_WRITE_URI_PERMISSION = 2 } }
class UriPermission { val uri: Uri get() = Uri.parse("x"); val isReadPermission: Boolean get() = true; val isWritePermission: Boolean get() = true }
abstract class ContentResolver {
    abstract fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor?
    abstract fun query(uri: Uri, projection: Array<String>?, queryArgs: Bundle?, signal: CancellationSignal?): Cursor?
    abstract fun delete(uri: Uri, where: String?, args: Array<String>?): Int
    abstract fun openInputStream(uri: Uri): InputStream?
    abstract val persistedUriPermissions: List<UriPermission>
    abstract fun takePersistableUriPermission(uri: Uri, flags: Int)
    abstract fun releasePersistableUriPermission(uri: Uri, flags: Int)
    companion object {
        const val QUERY_ARG_SQL_SELECTION = "android:query-arg-sql-selection"
        const val QUERY_ARG_SQL_SELECTION_ARGS = "android:query-arg-sql-selection-args"
        const val QUERY_ARG_SQL_SORT_ORDER = "android:query-arg-sql-sort-order"
        const val QUERY_ARG_LIMIT = "android:query-arg-limit"
    }
}
