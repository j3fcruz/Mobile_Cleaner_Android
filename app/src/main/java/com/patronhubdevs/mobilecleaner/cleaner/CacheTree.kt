package com.patronhubdevs.mobilecleaner.cleaner

import com.patronhubdevs.mobilecleaner.security.PathGuard
import java.io.File
import java.nio.file.Files

/**
 * Iterative, bounded, symlink-safe traversal for the app's OWN cache directories (pure JVM, no Android types).
 *
 * - No recursion: stack depth does not grow with directory depth (a pathological tree cannot cause StackOverflowError).
 * - Bounded: at most [maxDepth] directory levels and [maxEntries] entries are visited.
 * - Symlinks are never followed. A link counts as zero bytes and is removed as a link, never touching its target.
 */
object CacheTree {
    const val DEFAULT_MAX_DEPTH = 256
    const val DEFAULT_MAX_ENTRIES = 500_000

    private fun isLink(f: File) = Files.isSymbolicLink(f.toPath())

    /** Total bytes of regular files under [root] (a file or a directory). Entries beyond the bounds are not counted. */
    fun sizeOf(root: File, maxDepth: Int = DEFAULT_MAX_DEPTH, maxEntries: Int = DEFAULT_MAX_ENTRIES): Long {
        if (isLink(root)) return 0L
        if (root.isFile) return root.length()
        var total = 0L
        var visited = 0
        val stack = ArrayDeque<Pair<File, Int>>()
        stack.addLast(root to 0)
        while (stack.isNotEmpty()) {
            val (dir, depth) = stack.removeLast()
            if (depth >= maxDepth) continue
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (++visited > maxEntries) return total
                if (isLink(child)) continue
                if (child.isFile) total += child.length() else if (child.isDirectory) stack.addLast(child to depth + 1)
            }
        }
        return total
    }

    /**
     * Deletes [target] (a file, directory tree or symlink) which must lie inside [base]. Returns true only if
     * [target] no longer exists. Directories deeper than [maxDepth] or beyond [maxEntries] are left in place and the
     * result is false, never a partial success reported as complete.
     */
    fun deleteTree(base: File, target: File, maxDepth: Int = DEFAULT_MAX_DEPTH, maxEntries: Int = DEFAULT_MAX_ENTRIES): Boolean {
        if (isLink(target)) return target.delete() // removes the link only
        if (!PathGuard.isWithin(base, target)) return false
        if (!target.isDirectory) return target.delete()

        val directories = ArrayList<File>() // pre-order: a parent always precedes its children
        val stack = ArrayDeque<Pair<File, Int>>()
        stack.addLast(target to 0)
        var visited = 0
        var complete = true
        while (stack.isNotEmpty()) {
            val (dir, depth) = stack.removeLast()
            directories.add(dir)
            if (depth >= maxDepth) { complete = false; continue }
            val children = dir.listFiles()
            if (children == null) { complete = false; continue }
            for (child in children) {
                if (++visited > maxEntries) { complete = false; break }
                when {
                    isLink(child) -> if (!child.delete()) complete = false
                    child.isDirectory -> if (PathGuard.isWithin(base, child)) stack.addLast(child to depth + 1) else complete = false
                    else -> if (!child.delete()) complete = false
                }
            }
            if (!complete && visited > maxEntries) break
        }
        for (dir in directories.asReversed()) if (!dir.delete()) complete = false // children before parents
        return complete && !target.exists()
    }
}
