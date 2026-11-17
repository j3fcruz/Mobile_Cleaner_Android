package com.patronhubdevs.mobilecleaner.appmanager

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.storage.StorageManager
import com.patronhubdevs.mobilecleaner.domain.model.AppEntry
import com.patronhubdevs.mobilecleaner.domain.model.AppLoadResult
import com.patronhubdevs.mobilecleaner.domain.repository.AppRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lists only what Android's package visibility rules reveal (launchable apps plus this app) because
 * QUERY_ALL_PACKAGES is deliberately not requested. Sizes and last-used times come exclusively from
 * system APIs behind the user-granted Usage Access; otherwise they stay null ("Unavailable").
 */
class AppRepositoryImpl(context: Context) : AppRepository {
    private val app = context.applicationContext
    private val pm: PackageManager = app.packageManager

    override fun isUsageAccessGranted(): Boolean {
        val ops = app.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    override suspend fun loadApps(usageWindowDays: Int): AppLoadResult = withContext(Dispatchers.IO) {
        val usageGranted = isUsageAccessGranted()
        val now = System.currentTimeMillis()
        val lastUsed: Map<String, Long> = if (usageGranted) readLastUsed(now, usageWindowDays) else emptyMap()
        val statsManager = if (usageGranted) app.getSystemService(StorageStatsManager::class.java) else null

        val packages: List<PackageInfo> = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(0)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }

        val apps = packages.mapNotNull { info ->
            val ai = info.applicationInfo ?: return@mapNotNull null
            val flags = ai.flags
            AppEntry(
                packageName = info.packageName,
                label = runCatching { ai.loadLabel(pm).toString() }.getOrDefault(info.packageName),
                versionName = info.versionName,
                versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else {
                    @Suppress("DEPRECATION") info.versionCode.toLong()
                },
                isSystem = flags and ApplicationInfo.FLAG_SYSTEM != 0,
                isUpdatedSystemApp = flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0,
                isLaunchable = pm.getLaunchIntentForPackage(info.packageName) != null,
                installedAtMillis = info.firstInstallTime,
                updatedAtMillis = info.lastUpdateTime,
                sizeBytes = statsManager?.let { readSize(it, info.packageName, ai.uid) },
                lastUsedMillis = lastUsed[info.packageName],
            )
        }.sortedBy { it.label.lowercase() }

        AppLoadResult(
            apps = apps,
            usageAccessGranted = usageGranted,
            usageWindowDays = usageWindowDays,
            visibilityNote = "Android only shows apps this app is allowed to see (launchable apps). " +
                "Some installed apps, mostly background system components, are hidden by package visibility rules.",
        )
    }

    private fun readSize(stats: StorageStatsManager, pkg: String, uid: Int): Long? = try {
        val s = stats.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, UserHandle.getUserHandleForUid(uid))
        s.appBytes + s.dataBytes + s.cacheBytes
    } catch (_: Exception) {
        null // never estimated
    }

    private fun readLastUsed(now: Long, windowDays: Int): Map<String, Long> = try {
        val manager = app.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val begin = now - windowDays * 24L * 60 * 60 * 1000
        manager.queryAndAggregateUsageStats(begin, now)
            .mapNotNull { (pkg, st) -> if (st.lastTimeUsed > 0L) pkg to st.lastTimeUsed else null }
            .toMap()
    } catch (_: Exception) {
        emptyMap()
    }
}
