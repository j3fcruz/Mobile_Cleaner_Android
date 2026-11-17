// Hand-written stand-ins for the Android/AndroidX signatures used by the adapters. NOT the real SDK.
package android.net
class Uri private constructor(private val s: String) {
    val authority: String? get() = s.substringAfter("://", "").substringBefore('/')
    fun buildUpon(): Builder = Builder(s)
    class Builder(private var s: String) { fun appendQueryParameter(k: String, v: String): Builder { s += "?$k=$v"; return this }; fun build(): Uri = Uri(s) }
    override fun toString() = s
    companion object { @JvmStatic fun parse(s: String): Uri = Uri(s) }
}
