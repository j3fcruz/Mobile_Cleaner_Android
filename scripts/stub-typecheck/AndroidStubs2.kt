package android.os
import java.io.File
class Bundle { fun putString(k: String, v: String?) {}; fun putStringArray(k: String, v: Array<String>?) {}; fun putInt(k: String, v: Int) {} }
class CancellationSignal
object Build { object VERSION { val SDK_INT: Int = 34 }; object VERSION_CODES { const val Q = 29; const val R = 30 } }
object Environment { @JvmStatic fun getExternalStorageDirectory(): File = File("/") }
