package com.patronhubdevs.mobilecleaner.cleaner

import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import com.patronhubdevs.mobilecleaner.domain.model.FileItem
import com.patronhubdevs.mobilecleaner.domain.model.FileSource
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Remembers which items a confirmed deletion still had in flight, so that a process death (system kills the app while a
 * consent dialog is open, or mid-operation) does not silently lose them.
 *
 * What is stored is NOT authorization. After restoration every item is re-validated (see [CleanupExecutor.revalidate])
 * and anything still present goes through a fresh preview and an explicit confirmation. Nothing is ever deleted from
 * restored state alone.
 *
 * Stored in a small private file rather than SavedStateHandle: saved-state Bundles share the ~1 MB Binder transaction
 * budget, which thousands of items can exceed.
 */
interface PendingDeletionStore {
    suspend fun save(items: List<FileItem>)

    /** Empty when nothing was stored or the stored data cannot be read (corrupt data is discarded, never guessed). */
    suspend fun load(): List<FileItem>

    suspend fun clear()
}

/** Text codec: one header line, then one percent-encoded, tab-separated line per item. Pure JVM. */
object PendingDeletionCodec {
    private const val HEADER = "PHD-PENDING 1"
    private const val NULL = "~" // '~' is always percent-encoded in real values, so it cannot collide
    private const val FIELDS = 14

    fun encode(items: List<FileItem>): String = buildString {
        append(HEADER).append('\n')
        for (i in items) {
            append(
                listOf(
                    enc(i.id), enc(i.uri), enc(i.name), enc(i.parentPath), enc(i.relativePath),
                    i.sizeBytes.toString(), i.lastModifiedMillis.toString(), encN(i.mimeType), i.isDirectory.toString(),
                    i.childCount?.toString() ?: NULL, i.source.name, i.category.name, encN(i.rootId), encN(i.treeUri),
                ).joinToString("\t"),
            ).append('\n')
        }
    }

    /** Returns null when the text is not a valid current-format file. All-or-nothing: a bad line invalidates the file. */
    fun decode(text: String): List<FileItem>? {
        val lines = text.split('\n').filter { it.isNotEmpty() }
        if (lines.firstOrNull() != HEADER) return null
        val out = ArrayList<FileItem>(lines.size - 1)
        for (line in lines.drop(1)) {
            val f = line.split('\t')
            if (f.size != FIELDS) return null
            try {
                out.add(
                    FileItem(
                        id = dec(f[0]), uri = dec(f[1]), name = dec(f[2]), parentPath = dec(f[3]), relativePath = dec(f[4]),
                        sizeBytes = f[5].toLong(), lastModifiedMillis = f[6].toLong(), mimeType = decN(f[7]),
                        isDirectory = f[8].toStrictBoolean(), childCount = if (f[9] == NULL) null else f[9].toInt(),
                        source = FileSource.valueOf(f[10]), category = FileCategory.valueOf(f[11]),
                        rootId = decN(f[12]), treeUri = decN(f[13]),
                    ),
                )
            } catch (_: IllegalArgumentException) { // NumberFormatException and enum failures
                return null
            }
        }
        return out
    }

    private fun String.toStrictBoolean(): Boolean = when (this) {
        "true" -> true
        "false" -> false
        else -> throw IllegalArgumentException("bad boolean")
    }

    private fun enc(s: String): String = URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("~", "%7E")
    private fun encN(s: String?): String = if (s == null) NULL else enc(s)
    private fun dec(s: String): String = URLDecoder.decode(s, StandardCharsets.UTF_8.name())
    private fun decN(s: String): String? = if (s == NULL) null else dec(s)
}

/** File-backed store: atomic replace via a temp file, so a crash mid-write leaves the previous content intact. */
class FilePendingDeletionStore(private val file: File) : PendingDeletionStore {
    override suspend fun save(items: List<FileItem>) {
        if (items.isEmpty()) return clear()
        file.absoluteFile.parentFile?.mkdirs()
        val tmp = File(file.absolutePath + ".tmp")
        tmp.writeText(PendingDeletionCodec.encode(items), StandardCharsets.UTF_8)
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    override suspend fun load(): List<FileItem> {
        if (!file.isFile) return emptyList()
        val decoded = try {
            PendingDeletionCodec.decode(file.readText(StandardCharsets.UTF_8))
        } catch (_: java.io.IOException) {
            null
        }
        if (decoded == null) {
            clear() // unreadable state is dropped: the items are simply not offered again, and nothing is deleted
            return emptyList()
        }
        return decoded
    }

    override suspend fun clear() {
        file.delete()
        File(file.absolutePath + ".tmp").delete()
    }
}
