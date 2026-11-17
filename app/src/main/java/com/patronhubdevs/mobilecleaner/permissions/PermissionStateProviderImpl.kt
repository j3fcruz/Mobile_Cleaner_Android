package com.patronhubdevs.mobilecleaner.permissions

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

class PermissionStateProviderImpl(private val context: Context) {
    fun granted(): Set<String> = StoragePermissionPolicy.requestable(Build.VERSION.SDK_INT)
        .filter { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        .toSet()

    fun mediaAccess(): MediaAccessLevel = StoragePermissionPolicy.evaluate(Build.VERSION.SDK_INT, granted())
}
