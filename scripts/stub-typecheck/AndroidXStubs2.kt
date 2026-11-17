package androidx.documentfile.provider
import android.content.Context
import android.net.Uri
abstract class DocumentFile {
    abstract val uri: Uri; abstract val name: String?; abstract val type: String?; abstract val isDirectory: Boolean
    abstract fun length(): Long; abstract fun lastModified(): Long; abstract fun exists(): Boolean; abstract fun delete(): Boolean
    abstract fun listFiles(): Array<DocumentFile>
    companion object { @JvmStatic fun fromTreeUri(c: Context, u: Uri): DocumentFile? = null; @JvmStatic fun fromSingleUri(c: Context, u: Uri): DocumentFile? = null }
}
