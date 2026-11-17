package com.patronhubdevs.mobilecleaner.domain.model

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val largeFileThresholdMb: Int = 100,
    val oldApkAgeDays: Int = 14,
    val oldDownloadAgeDays: Int = 90,
    val unusedAppDays: Int = 60,
) {
    fun sanitized(): AppSettings = copy(
        largeFileThresholdMb = largeFileThresholdMb.coerceIn(1, 10_240),
        oldApkAgeDays = oldApkAgeDays.coerceIn(1, 3650),
        oldDownloadAgeDays = oldDownloadAgeDays.coerceIn(1, 3650),
        unusedAppDays = unusedAppDays.coerceIn(7, 90),
    )

    fun toScanConfig(cleanupRootIds: Set<String>): ScanConfig = ScanConfig(
        largeFileThresholdBytes = largeFileThresholdMb.toLong() * 1024L * 1024L,
        oldApkAgeDays = oldApkAgeDays,
        oldDownloadAgeDays = oldDownloadAgeDays,
        cleanupRootIds = cleanupRootIds,
    )
}

/** A folder the user granted through the Storage Access Framework. */
data class AuthorizedFolder(
    val id: String,
    val uri: String,
    val displayName: String,
    val isCleanupTarget: Boolean,
    val addedAtMillis: Long,
    /** False when Android no longer holds a persisted permission for [uri] (revoked or cleared). */
    val accessible: Boolean,
)

/** Aggregate-only record of a scan. Contains no file names or paths. */
data class ScanSummary(
    val finishedAtMillis: Long,
    val durationMillis: Long,
    val scannedCount: Int,
    val inaccessibleCount: Int,
    val itemCount: Int,
    val reclaimableBytes: Long,
    val categories: Map<CleanerCategory, CategoryTotal>,
) {
    companion object {
        fun from(report: ScanReport): ScanSummary = ScanSummary(
            finishedAtMillis = report.finishedAtMillis,
            durationMillis = (report.finishedAtMillis - report.startedAtMillis).coerceAtLeast(0L),
            scannedCount = report.scannedCount,
            inaccessibleCount = report.inaccessibleCount,
            itemCount = report.itemCount,
            reclaimableBytes = report.reclaimableBytes,
            categories = report.categories.mapValues { (_, items) ->
                CategoryTotal(items.size, items.sumOf { it.effectiveSize })
            },
        )
    }
}

data class CategoryTotal(val count: Int, val bytes: Long)

/** Compact text codec used to store per-category totals in a single database column. */
object CategorySummaryCodec {
    fun encode(map: Map<CleanerCategory, CategoryTotal>): String =
        map.entries.joinToString(";") { (c, t) -> "${c.name}:${t.count}:${t.bytes}" }

    fun decode(text: String): Map<CleanerCategory, CategoryTotal> {
        if (text.isBlank()) return emptyMap()
        val out = LinkedHashMap<CleanerCategory, CategoryTotal>()
        for (part in text.split(';')) {
            val f = part.split(':')
            if (f.size != 3) continue
            val category = CleanerCategory.entries.firstOrNull { it.name == f[0] } ?: continue
            val count = f[1].toIntOrNull() ?: continue
            val bytes = f[2].toLongOrNull() ?: continue
            out[category] = CategoryTotal(count, bytes)
        }
        return out
    }
}
