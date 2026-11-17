package com.patronhubdevs.mobilecleaner.domain.model

import java.util.Locale

/**
 * One installed application visible to this app.
 *
 * [sizeBytes] and [lastUsedMillis] are null when Android does not let us read them;
 * the UI shows "Unavailable" and no value is ever estimated.
 */
data class AppEntry(
    val packageName: String,
    val label: String,
    val versionName: String?,
    val versionCode: Long,
    val isSystem: Boolean,
    val isUpdatedSystemApp: Boolean,
    val isLaunchable: Boolean,
    val installedAtMillis: Long,
    val updatedAtMillis: Long,
    val sizeBytes: Long?,
    val lastUsedMillis: Long?,
)

data class AppLoadResult(
    val apps: List<AppEntry>,
    val usageAccessGranted: Boolean,
    /** Number of days of usage history that was queried; meaningful only if [usageAccessGranted]. */
    val usageWindowDays: Int,
    val visibilityNote: String,
)

enum class AppFilter { ALL, USER, SYSTEM }
enum class AppSort { NAME, SIZE, INSTALLED, LAST_USED }

data class AppQuery(
    val text: String = "",
    val filter: AppFilter = AppFilter.USER,
    val sort: AppSort = AppSort.NAME,
)

object AppListOps {
    fun apply(apps: List<AppEntry>, query: AppQuery): List<AppEntry> {
        val needle = query.text.trim().lowercase(Locale.ROOT)
        val filtered = apps.filter { app ->
            val typeOk = when (query.filter) {
                AppFilter.ALL -> true
                AppFilter.USER -> !app.isSystem
                AppFilter.SYSTEM -> app.isSystem
            }
            val textOk = needle.isEmpty() ||
                app.label.lowercase(Locale.ROOT).contains(needle) ||
                app.packageName.lowercase(Locale.ROOT).contains(needle)
            typeOk && textOk
        }
        val byName = compareBy<AppEntry> { it.label.lowercase(Locale.ROOT) }.thenBy { it.packageName }
        return when (query.sort) {
            AppSort.NAME -> filtered.sortedWith(byName)
            // Unknown sizes / usage sort last so they are never mistaken for "zero".
            AppSort.SIZE -> filtered.sortedWith(compareByDescending<AppEntry> { it.sizeBytes ?: Long.MIN_VALUE }.then(byName))
            AppSort.INSTALLED -> filtered.sortedWith(compareByDescending<AppEntry> { it.installedAtMillis }.then(byName))
            AppSort.LAST_USED -> filtered.sortedWith(compareBy<AppEntry> { it.lastUsedMillis ?: Long.MIN_VALUE }.then(byName))
        }
    }
}

object UnusedAppPolicy {
    private const val DAY_MILLIS = 24L * 60 * 60 * 1000

    /**
     * Returns true/false only when the answer is reliable, otherwise null:
     * - usage access must be granted,
     * - the app must be a non-system app installed longer than the threshold,
     * - the queried usage window must be at least as long as the threshold.
     */
    fun isPotentiallyUnused(
        app: AppEntry,
        nowMillis: Long,
        thresholdDays: Int,
        usageAccessGranted: Boolean,
        usageWindowDays: Int,
    ): Boolean? {
        if (!usageAccessGranted || app.isSystem) return null
        if (usageWindowDays < thresholdDays) return null
        val cutoff = nowMillis - thresholdDays * DAY_MILLIS
        if (app.installedAtMillis > cutoff) return false
        val last = app.lastUsedMillis
        // No usage recorded at all inside a window that covers the threshold means "not used in the window".
        return last == null || last < cutoff
    }
}
