package com.patronhubdevs.mobilecleaner.storage

import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import java.util.Locale

object FileCategorizer {
    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "svg", "tif", "tiff", "dng", "raw")
    private val VIDEO_EXT = setOf("mp4", "mkv", "mov", "avi", "webm", "3gp", "3g2", "m4v", "wmv", "flv", "ts", "mpg", "mpeg")
    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "oga", "opus", "amr", "mid", "midi", "wma")
    private val DOC_EXT = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "ods", "odp",
        "csv", "md", "epub", "mobi", "json", "xml", "html", "htm",
    )
    private val ARCHIVE_EXT = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst", "iso", "cab")
    private val DOC_MIME_HINTS = listOf("pdf", "msword", "officedocument", "opendocument", "rtf", "epub")
    private val ARCHIVE_MIME_HINTS = listOf("zip", "x-rar", "x-7z", "x-tar", "gzip", "x-bzip", "x-xz", "compressed")

    fun extension(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot < 0 || dot == name.length - 1) "" else name.substring(dot + 1).lowercase(Locale.ROOT)
    }

    fun categorize(name: String, mimeType: String?): FileCategory {
        val ext = extension(name)
        val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()

        if (ext == "apk" || mime == "application/vnd.android.package-archive") return FileCategory.APK
        when {
            mime.startsWith("image/") -> return FileCategory.IMAGE
            mime.startsWith("video/") -> return FileCategory.VIDEO
            mime.startsWith("audio/") -> return FileCategory.AUDIO
        }
        if (ARCHIVE_MIME_HINTS.any { mime.contains(it) } && !mime.startsWith("text/")) return FileCategory.ARCHIVE
        if (mime.startsWith("text/") || DOC_MIME_HINTS.any { mime.contains(it) }) return FileCategory.DOCUMENT

        return when (ext) {
            in IMAGE_EXT -> FileCategory.IMAGE
            in VIDEO_EXT -> FileCategory.VIDEO
            in AUDIO_EXT -> FileCategory.AUDIO
            in ARCHIVE_EXT -> FileCategory.ARCHIVE
            in DOC_EXT -> FileCategory.DOCUMENT
            else -> FileCategory.OTHER
        }
    }
}
