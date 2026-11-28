package com.patronhubdevs.mobilecleaner.cleaner

import com.patronhubdevs.mobilecleaner.domain.model.FileItem

/**
 * Bounds how many items one Android 11+ `MediaStore.createDeleteRequest` covers.
 *
 * The request carries every URI inside a PendingIntent that crosses a Binder transaction, so an unbounded batch can
 * exceed the transaction limit and fail as a whole. Chunks are asked for one after another: after each system dialog
 * closes, the deletion controller verifies that chunk's files and the next chunk is requested for what is still pending.
 * Success is never counted here; only verified absence is.
 */
class ConsentChunker(val maxPerRequest: Int = DEFAULT_MAX_PER_REQUEST) {
    init {
        require(maxPerRequest > 0) { "maxPerRequest must be positive" }
    }

    /** The next bounded chunk of [pending], in the original order. Empty only when nothing is pending. */
    fun next(pending: List<FileItem>): List<FileItem> = if (pending.size <= maxPerRequest) pending else pending.subList(0, maxPerRequest).toList()

    /** Number of dialogs needed for [count] items when the user approves every chunk. */
    fun rounds(count: Int): Int = if (count <= 0) 0 else (count + maxPerRequest - 1) / maxPerRequest

    companion object {
        /** Conservative: a few hundred URIs is far below Binder limits yet keeps dialogs to a handful for big cleanups. */
        const val DEFAULT_MAX_PER_REQUEST = 250
    }
}
