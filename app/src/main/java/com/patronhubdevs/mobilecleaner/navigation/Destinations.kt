package com.patronhubdevs.mobilecleaner.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector

/** Sub-screen of Settings (Settings -> About); intentionally not a drawer destination. */
const val ABOUT_ROUTE = "settings/about"

enum class Destination(val route: String, val title: String, val icon: ImageVector) {
    DASHBOARD("dashboard", "Dashboard", Icons.Filled.Dashboard),
    CLEANER("cleaner", "Cleaner", Icons.Filled.CleaningServices),
    STORAGE("storage", "Storage", Icons.Filled.PieChart),
    APPS("apps", "Apps", Icons.Filled.Apps),
    DUPLICATES("duplicates", "Duplicates", Icons.Filled.ContentCopy),
    MONITOR("monitor", "Device Monitor", Icons.Filled.Monitor),
    SETTINGS("settings", "Settings", Icons.Filled.Settings),
}
