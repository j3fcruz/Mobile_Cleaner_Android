package com.patronhubdevs.mobilecleaner.security

import java.io.File
import java.io.IOException

/** Path-traversal defenses. Pure JVM so they are unit-testable. */
object PathGuard {
    private val ENCODED_DANGEROUS = listOf("%2e", "%2f", "%5c")

    /**
     * Normalizes a relative path ("a//b/./c" -> "a/b/c").
     * Returns null when the path is unsafe: contains "..", is absolute, contains NUL, or hides
     * separators/dots behind percent-encoding. An empty string means "the root".
     */
    fun normalizeRelative(raw: String): String? {
        if (raw.indexOf('\u0000') >= 0) return null
        val lowered = raw.lowercase()
        if (ENCODED_DANGEROUS.any { lowered.contains(it) }) return null
        val unified = raw.replace('\\', '/')
        if (unified.startsWith("/")) return null
        if (unified.length >= 2 && unified[1] == ':' && unified[0].isLetter()) return null // Windows drive style
        val out = ArrayList<String>()
        for (segment in unified.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> return null
                else -> out.add(segment)
            }
        }
        return out.joinToString("/")
    }

    /** True when [target] resolves (symlinks included) to [base] itself or something inside it. */
    fun isWithin(base: File, target: File): Boolean = try {
        val baseCanonical = base.canonicalFile
        val targetCanonical = target.canonicalFile
        targetCanonical == baseCanonical ||
            targetCanonical.path.startsWith(baseCanonical.path + File.separator)
    } catch (_: IOException) {
        false
    }

    /** A file name must be a single path segment. */
    fun isSafeFileName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." &&
            !name.contains('/') && !name.contains('\\') && !name.contains('\u0000')
}
