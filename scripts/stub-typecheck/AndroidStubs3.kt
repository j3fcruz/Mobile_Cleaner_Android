package android.database
interface Cursor : java.io.Closeable {
    val count: Int
    fun moveToFirst(): Boolean; fun moveToNext(): Boolean
    fun getLong(i: Int): Long; fun getString(i: Int): String?; fun isNull(i: Int): Boolean
    fun getColumnIndexOrThrow(n: String): Int
}
