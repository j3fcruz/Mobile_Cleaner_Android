package com.patronhubdevs.mobilecleaner.duplicates

import android.content.Context
import android.net.Uri
import com.patronhubdevs.mobilecleaner.cleaner.FileStatProvider
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Reads content locally through ContentResolver (nothing is copied or transmitted) and hashes it with the
 * streaming [StreamHasher] on Dispatchers.IO. Unreadable files yield null; files that changed while being
 * hashed raise [FileModifiedException] (counted separately by the detector); cancellation propagates.
 */
class ContentHasherImpl(context: Context, stats: FileStatProvider? = null) : ContentHasher {
    private val resolver = context.applicationContext.contentResolver

    private val delegate = StreamHasher(
        open = { item: FileItem ->
            try {
                resolver.openInputStream(Uri.parse(item.uri))
            } catch (_: FileNotFoundException) {
                null
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        },
        stats = stats,
    )

    override suspend fun sha256(item: FileItem): String? = withContext(Dispatchers.IO) {
        try {
            delegate.sha256(item)
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }
}
