package com.patronhubdevs.mobilecleaner.cleaner

import android.content.Context
import com.patronhubdevs.mobilecleaner.domain.model.CacheClearResult
import com.patronhubdevs.mobilecleaner.domain.model.CacheInfo
import com.patronhubdevs.mobilecleaner.domain.repository.CacheRepository
import com.patronhubdevs.mobilecleaner.security.PathGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Touches only this application's own cache directories. Symlinks are never followed. */
class CacheRepositoryImpl(context: Context) : CacheRepository {
    private val app = context.applicationContext

    private fun roots(): Pair<File, File?> = app.cacheDir to app.externalCacheDir

    override suspend fun ownCache(): CacheInfo = withContext(Dispatchers.IO) {
        val (internal, external) = roots()
        CacheInfo(sizeOf(internal), external?.let(::sizeOf) ?: 0L)
    }

    override suspend fun clearOwnCache(): CacheClearResult = withContext(Dispatchers.IO) {
        val (internal, external) = roots()
        var freed = 0L
        var failed = 0
        for (root in listOfNotNull(internal, external)) {
            val children = root.listFiles() ?: continue
            for (child in children) {
                if (!PathGuard.isWithin(root, child)) { failed++; continue }
                val size = sizeOf(child)
                if (deleteTree(root, child)) freed += size else failed++
            }
        }
        CacheClearResult(freed, ownCache().totalBytes, failed)
    }

    // Traversal is iterative, bounded and symlink-safe (see CacheTree); no recursion over user-influenced depth.
    private fun sizeOf(f: File): Long = CacheTree.sizeOf(f)

    private fun deleteTree(root: File, f: File): Boolean = CacheTree.deleteTree(root, f)
}
