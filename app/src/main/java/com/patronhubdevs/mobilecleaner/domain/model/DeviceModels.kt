package com.patronhubdevs.mobilecleaner.domain.model

data class StorageUsage(val totalBytes: Long, val freeBytes: Long) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0L)
    val usedFraction: Float
        get() = if (totalBytes <= 0L) 0f else (usedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
}

data class MemoryUsage(
    val totalBytes: Long,
    val availableBytes: Long,
    val lowMemory: Boolean,
    val lowMemoryThresholdBytes: Long,
) {
    val usedBytes: Long get() = (totalBytes - availableBytes).coerceAtLeast(0L)
    val usedFraction: Float
        get() = if (totalBytes <= 0L) 0f else (usedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
}

enum class PlugType { NONE, AC, USB, WIRELESS, OTHER }

data class BatteryStatus(
    val levelPercent: Int?,
    val isCharging: Boolean,
    val plugType: PlugType,
    val temperatureCelsius: Float?,
)

data class DeviceInfo(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int,
    val supportedAbis: List<String>,
    val cpuCores: Int,
    val hardware: String,
)

data class DeviceSnapshot(
    val storage: StorageUsage,
    val memory: MemoryUsage,
    val battery: BatteryStatus,
    val info: DeviceInfo,
    val capturedAtMillis: Long,
)

data class CacheInfo(val internalBytes: Long, val externalBytes: Long) {
    val totalBytes: Long get() = internalBytes + externalBytes
}

data class CacheClearResult(val freedBytes: Long, val remainingBytes: Long, val failedEntries: Int)
