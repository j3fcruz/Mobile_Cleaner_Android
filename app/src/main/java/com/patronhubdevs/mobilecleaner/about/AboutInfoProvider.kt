package com.patronhubdevs.mobilecleaner.about

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.patronhubdevs.mobilecleaner.BuildConfig
import com.patronhubdevs.mobilecleaner.R
import java.time.Year

/** Reads every About value from the running app / platform. Works offline. */
object AboutInfoProvider {
    fun load(context: Context): AboutInfo {
        val pm = context.packageManager
        val packageInfo = try {
            pm.getPackageInfo(context.packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        return AboutInfoFactory.create(
            RuntimeAboutSource(
                appName = context.getString(R.string.app_name),
                versionName = packageInfo?.versionName,
                versionCode = packageInfo?.let { PackageInfoCompat.getLongVersionCode(it) } ?: -1L,
                applicationId = context.packageName,
                buildType = BuildConfig.BUILD_TYPE,
                androidRelease = Build.VERSION.RELEASE,
                sdkInt = Build.VERSION.SDK_INT,
                year = Year.now().value,
            ),
        )
    }

    /** Opens [link] in the default external browser. Returns false when the URL is unsafe or no browser exists. */
    fun open(context: Context, link: WebLink): Boolean {
        val safe = SafeLinks.httpsOrNull(link.url) ?: return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safe)).addCategory(Intent.CATEGORY_BROWSABLE)
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
