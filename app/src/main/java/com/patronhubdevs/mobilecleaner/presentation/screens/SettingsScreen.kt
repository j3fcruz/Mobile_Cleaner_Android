package com.patronhubdevs.mobilecleaner.presentation.screens

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.patronhubdevs.mobilecleaner.domain.model.ThemeMode
import com.patronhubdevs.mobilecleaner.presentation.common.Hint
import com.patronhubdevs.mobilecleaner.presentation.common.NoticeCard
import com.patronhubdevs.mobilecleaner.presentation.common.SecondaryButton
import com.patronhubdevs.mobilecleaner.presentation.common.SectionCard
import com.patronhubdevs.mobilecleaner.presentation.common.SectionTitle
import com.patronhubdevs.mobilecleaner.presentation.common.StatRow
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.SettingsViewModel
import com.patronhubdevs.mobilecleaner.storage.ByteFormatter

// Literal action strings of public StorageManager constants (API 26+).
private const val ACTION_MANAGE_STORAGE = "android.os.storage.action.MANAGE_STORAGE"
private const val ACTION_CLEAR_APP_CACHE = "android.os.storage.action.CLEAR_APP_CACHE"

@Composable
fun SettingsScreen(vm: SettingsViewModel, onOpenAbout: () -> Unit) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var confirmClearCache by remember { mutableStateOf(false) }
    var confirmSystemCache by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.addFolder(uri.toString())
    }
    val systemCacheLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.refreshCache() }

    if (confirmClearCache) {
        AlertDialog(
            onDismissRequest = { confirmClearCache = false },
            title = { Text("Clear this app's cache?") },
            text = { Text("Only PatronHubDevs Mobile Cleaner's own temporary files are removed. No other app is touched.") },
            confirmButton = { TextButton(onClick = { confirmClearCache = false; vm.clearOwnCache() }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { confirmClearCache = false }) { Text("Cancel") } },
        )
    }
    if (confirmSystemCache) {
        AlertDialog(
            onDismissRequest = { confirmSystemCache = false },
            title = { Text("Ask Android to clear app caches?") },
            text = { Text("This only asks Android's own system dialog. Android decides whether and which caches are cleared; this app cannot clear other apps' caches itself, and the request is not available on every device.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmSystemCache = false
                    try { systemCacheLauncher.launch(Intent(ACTION_CLEAR_APP_CACHE)) }
                    catch (_: Exception) { android.widget.Toast.makeText(context, "Not available on this device.", android.widget.Toast.LENGTH_LONG).show() }
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { confirmSystemCache = false }) { Text("Cancel") } },
        )
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        state.message?.let { NoticeCard(it) }

        SectionCard {
            SectionTitle("Appearance")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { m ->
                    FilterChip(selected = state.settings.themeMode == m, onClick = { vm.update { it.copy(themeMode = m) } }, label = { Text(m.name.lowercase().replaceFirstChar { it.uppercase() }) })
                }
            }
        }

        SectionCard {
            SectionTitle("Scan thresholds")
            Stepper("Large file threshold", "${state.settings.largeFileThresholdMb} MB", { vm.update { it.copy(largeFileThresholdMb = it.largeFileThresholdMb - 50) } }, { vm.update { it.copy(largeFileThresholdMb = it.largeFileThresholdMb + 50) } })
            Stepper("Old installer age", "${state.settings.oldApkAgeDays} days", { vm.update { it.copy(oldApkAgeDays = it.oldApkAgeDays - 7) } }, { vm.update { it.copy(oldApkAgeDays = it.oldApkAgeDays + 7) } })
            Stepper("Old download age", "${state.settings.oldDownloadAgeDays} days", { vm.update { it.copy(oldDownloadAgeDays = it.oldDownloadAgeDays - 30) } }, { vm.update { it.copy(oldDownloadAgeDays = it.oldDownloadAgeDays + 30) } })
            Stepper("Unused app window", "${state.settings.unusedAppDays} days", { vm.update { it.copy(unusedAppDays = it.unusedAppDays - 7) } }, { vm.update { it.copy(unusedAppDays = it.unusedAppDays + 7) } })
        }

        SectionCard {
            SectionTitle("Authorized folders")
            Hint("Folders you allow through Android's folder picker. This app can read only these (plus your media library) and never touches Android/data or Android/obb. Revoke any time here or in system settings.")
            if (state.folders.isEmpty()) Hint("No folders authorized yet.")
            state.folders.forEach { f ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(f.displayName, style = MaterialTheme.typography.bodyLarge)
                    if (!f.accessible) Text("Access lost - add this folder again.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Include in cleanup scans", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(checked = f.isCleanupTarget, onCheckedChange = { vm.setCleanupTarget(f.id, it) }, enabled = f.accessible)
                        TextButton(onClick = { vm.removeFolder(f.id) }) { Text("Remove") }
                    }
                }
            }
            Button(onClick = { folderPicker.launch(null) }) { Text("Authorize a folder") }
        }

        SectionCard {
            SectionTitle("Cache management")
            val cache = state.cache
            StatRow("This app's cache", cache?.let { ByteFormatter.format(it.totalBytes) } ?: "Unavailable")
            Button(onClick = { confirmClearCache = true }, enabled = (cache?.totalBytes ?: 0L) > 0L) { Text("Clear this app's cache") }
            state.cacheResult?.let { r ->
                Hint("Freed ${ByteFormatter.format(r.freedBytes)}." + if (r.failedEntries > 0) " ${r.failedEntries} item(s) could not be removed." else "")
            }
            Hint("Android controls other apps' caches. They can only be cleared from system settings or through Android's own consent dialog.")
            SecondaryButton("Open system storage settings", { startSafely(context, Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) }, Modifier.fillMaxWidth())
            SecondaryButton("Open storage manager", { startSafely(context, Intent(ACTION_MANAGE_STORAGE)) }, Modifier.fillMaxWidth())
            SecondaryButton("Ask Android to clear app caches", { confirmSystemCache = true }, Modifier.fillMaxWidth())
        }

        SectionCard {
            SectionTitle("Privacy")
            Hint("Everything is processed on your device. There is no internet permission, no account, no telemetry and no ads. Scan history stores totals only. Deletion history (below) lists what this app deleted, by relative path, and stays on this device.")
            SecondaryButton("Clear scan history", vm::clearHistory)
        }

        SectionCard {
            SectionTitle("Deletion history")
            if (state.deletionHistory.isEmpty()) Hint("Nothing has been deleted by this app yet.")
            state.deletionHistory.forEach { e ->
                val path = if (e.relativePath.isBlank()) e.name else e.relativePath
                StatRow(
                    "${e.outcome.name.lowercase().replaceFirstChar { it.uppercase() }}: $path",
                    if (e.sizeBytes >= 0) com.patronhubdevs.mobilecleaner.storage.ByteFormatter.format(e.sizeBytes) else "-",
                )
            }
            if (state.deletionHistory.isNotEmpty()) SecondaryButton("Clear deletion history", vm::clearDeletionHistory)
        }

        SectionCard {
            SectionTitle("About")
            Hint("Version, build, publisher, release notes and official website.")
            SecondaryButton("About this app", onOpenAbout, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onMinus) { Text("-") }
        TextButton(onClick = onPlus) { Text("+") }
    }
}
