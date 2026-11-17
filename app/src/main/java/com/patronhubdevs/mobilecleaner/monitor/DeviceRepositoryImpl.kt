package com.patronhubdevs.mobilecleaner.monitor

import android.app.ActivityManager
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import com.patronhubdevs.mobilecleaner.domain.model.BatteryStatus
import com.patronhubdevs.mobilecleaner.domain.model.DeviceInfo
import com.patronhubdevs.mobilecleaner.domain.model.DeviceSnapshot
import com.patronhubdevs.mobilecleaner.domain.model.PlugType
import com.patronhubdevs.mobilecleaner.domain.repository.DeviceRepository
import com.patronhubdevs.mobilecleaner.storage.StorageCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class DeviceRepositoryImpl(context: Context) : DeviceRepository {
    private val app = context.applicationContext

    override suspend fun snapshot(): DeviceSnapshot = withContext(Dispatchers.IO) {
        DeviceSnapshot(
            storage = readStorage(),
            memory = readMemory(),
            battery = readBattery(),
            info = readInfo(),
            capturedAtMillis = System.currentTimeMillis(),
        )
    }

    private fun readStorage() = try {
        val stats = app.getSystemService(StorageStatsManager::class.java)
        StorageCalculator.usage(
            stats.getTotalBytes(StorageManager.UUID_DEFAULT),
            stats.getFreeBytes(StorageManager.UUID_DEFAULT),
        )
    } catch (_: Exception) {
        val stat = StatFs(Environment.getDataDirectory().path)
        StorageCalculator.usage(stat.totalBytes, stat.availableBytes)
    }

    private fun readMemory(): com.patronhubdevs.mobilecleaner.domain.model.MemoryUsage {
        val info = ActivityManager.MemoryInfo()
        app.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        return StorageCalculator.memory(info.totalMem, info.availMem, info.lowMemory, info.threshold)
    }

    private fun readBattery(): BatteryStatus {
        val intent: Intent? = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (intent == null) return BatteryStatus(null, false, PlugType.NONE, null)
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percent = if (level >= 0 && scale > 0) (level * 100) / scale else null
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val plug = when (intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
            0 -> PlugType.NONE
            BatteryManager.BATTERY_PLUGGED_AC -> PlugType.AC
            BatteryManager.BATTERY_PLUGGED_USB -> PlugType.USB
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> PlugType.WIRELESS
            else -> PlugType.OTHER
        }
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return BatteryStatus(percent, charging, plug, if (tempTenths == Int.MIN_VALUE) null else tempTenths / 10f)
    }

    private fun readInfo() = DeviceInfo(
        manufacturer = Build.MANUFACTURER.orEmpty(),
        model = Build.MODEL.orEmpty(),
        androidRelease = Build.VERSION.RELEASE.orEmpty(),
        sdkInt = Build.VERSION.SDK_INT,
        supportedAbis = Build.SUPPORTED_ABIS.toList(),
        cpuCores = Runtime.getRuntime().availableProcessors(),
        hardware = Build.HARDWARE.orEmpty(),
    )
}
