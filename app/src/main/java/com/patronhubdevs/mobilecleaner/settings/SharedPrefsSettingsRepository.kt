package com.patronhubdevs.mobilecleaner.settings

import android.content.Context
import android.content.SharedPreferences
import com.patronhubdevs.mobilecleaner.domain.model.AppSettings
import com.patronhubdevs.mobilecleaner.domain.model.ThemeMode
import com.patronhubdevs.mobilecleaner.domain.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** Settings are tiny and local-only, so plain SharedPreferences avoids an extra dependency. */
class SharedPrefsSettingsRepository(context: Context) : SettingsRepository {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())

    override val settings: Flow<AppSettings> = state.asStateFlow()

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(state.value).sanitized()
        withContext(Dispatchers.IO) {
            prefs.edit()
                .putString(KEY_THEME, next.themeMode.name)
                .putInt(KEY_LARGE_MB, next.largeFileThresholdMb)
                .putInt(KEY_APK_DAYS, next.oldApkAgeDays)
                .putInt(KEY_DOWNLOAD_DAYS, next.oldDownloadAgeDays)
                .putInt(KEY_UNUSED_DAYS, next.unusedAppDays)
                .apply()
        }
        state.value = next
    }

    private fun read(): AppSettings {
        val defaults = AppSettings()
        val theme = runCatching { ThemeMode.valueOf(prefs.getString(KEY_THEME, null) ?: "") }.getOrDefault(defaults.themeMode)
        return AppSettings(
            themeMode = theme,
            largeFileThresholdMb = prefs.getInt(KEY_LARGE_MB, defaults.largeFileThresholdMb),
            oldApkAgeDays = prefs.getInt(KEY_APK_DAYS, defaults.oldApkAgeDays),
            oldDownloadAgeDays = prefs.getInt(KEY_DOWNLOAD_DAYS, defaults.oldDownloadAgeDays),
            unusedAppDays = prefs.getInt(KEY_UNUSED_DAYS, defaults.unusedAppDays),
        ).sanitized()
    }

    private companion object {
        const val KEY_THEME = "theme"
        const val KEY_LARGE_MB = "large_mb"
        const val KEY_APK_DAYS = "apk_days"
        const val KEY_DOWNLOAD_DAYS = "download_days"
        const val KEY_UNUSED_DAYS = "unused_days"
    }
}
