package com.patronhubdevs.mobilecleaner.presentation.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.DisposableEffect
import com.patronhubdevs.mobilecleaner.domain.model.AppEntry
import com.patronhubdevs.mobilecleaner.domain.model.AppFilter
import com.patronhubdevs.mobilecleaner.domain.model.AppSort
import com.patronhubdevs.mobilecleaner.domain.model.UnusedAppPolicy
import com.patronhubdevs.mobilecleaner.presentation.common.EmptyState
import com.patronhubdevs.mobilecleaner.presentation.common.Hint
import com.patronhubdevs.mobilecleaner.presentation.common.NoticeCard
import com.patronhubdevs.mobilecleaner.presentation.common.formatDate
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.AppsViewModel
import com.patronhubdevs.mobilecleaner.storage.ByteFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AppsScreen(vm: AppsViewModel) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    var expandedPkg by rememberSaveable { mutableStateOf<String?>(null) }

    // Usage access is granted in system settings; reload when the user comes back.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.load() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    val result = state.result
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        state.error?.let { msg -> item { NoticeCard(msg, warning = true) } }

        if (result != null && !result.usageAccessGranted) {
            item {
                NoticeCard("App sizes and 'possibly unused' hints need Usage Access, which only you can grant in system settings. Until then they are shown as Unavailable - never estimated.")
                Button(onClick = { startSafely(context, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) { Text("Open Usage Access settings") }
            }
        }
        item {
            OutlinedTextField(
                value = state.query.text, onValueChange = vm::setText, singleLine = true,
                label = { Text("Search name or package ID") }, modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppFilter.entries.forEach { f -> FilterChip(selected = state.query.filter == f, onClick = { vm.setFilter(f) }, label = { Text(f.name.lowercase().replaceFirstChar { it.uppercase() }) }) }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Sort:", style = MaterialTheme.typography.bodyMedium)
                AppSort.entries.forEach { s -> FilterChip(selected = state.query.sort == s, onClick = { vm.setSort(s) }, label = { Text(s.name.lowercase().replaceFirstChar { it.uppercase() }.replace("_", " ")) }) }
            }
        }
        result?.let { r -> item { Hint(r.visibilityNote) } }

        val visible = state.visible
        if (result != null && visible.isEmpty() && !state.loading) item { EmptyState("No apps match", "Change the search or the filter.") }

        items(visible, key = { it.packageName }) { app ->
            val unused = result?.let {
                UnusedAppPolicy.isPotentiallyUnused(app, System.currentTimeMillis(), state.unusedDays, it.usageAccessGranted, it.usageWindowDays)
            }
            AppRow(app, unused, expandedPkg == app.packageName, onToggle = { expandedPkg = if (expandedPkg == app.packageName) null else app.packageName })
            HorizontalDivider()
        }
    }
}

@Composable
private fun AppRow(app: AppEntry, unused: Boolean?, expanded: Boolean, onToggle: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppIcon(app.packageName)
            Column(Modifier.weight(1f)) {
                Text(app.label, style = MaterialTheme.typography.bodyLarge)
                Text(app.packageName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    (if (app.isSystem) "System app" else "User app") + "  -  " + (app.sizeBytes?.let { ByteFormatter.format(it) } ?: "Size unavailable"),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (unused == true) Text("Possibly unused", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (expanded) {
            Column(Modifier.padding(start = 60.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Hint("Version ${app.versionName ?: "unknown"} (${app.versionCode})")
                Hint("Installed ${formatDate(app.installedAtMillis)}, updated ${formatDate(app.updatedAtMillis)}")
                Hint("Last used: " + (app.lastUsedMillis?.let { formatDate(it) } ?: "Unavailable"))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (app.isLaunchable) TextButton(onClick = { launchApp(context, app.packageName) }) { Text("Open") }
                    TextButton(onClick = { startSafely(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}"))) }) { Text("App info") }
                    if (!app.isSystem || app.isUpdatedSystemApp) {
                        // The system shows its own confirmation; this app never uninstalls silently.
                        TextButton(onClick = { startSafely(context, Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}"))) }) {
                            Text(if (app.isSystem) "Remove updates" else "Uninstall")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIcon(pkg: String) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
    Box(Modifier.size(48.dp)) {
        icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(48.dp)) }
    }
}

private fun launchApp(context: Context, pkg: String) {
    val intent = context.packageManager.getLaunchIntentForPackage(pkg)
    if (intent == null) Toast.makeText(context, "This app cannot be opened.", Toast.LENGTH_SHORT).show()
    else startSafely(context, intent)
}

internal fun startSafely(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        Toast.makeText(context, "Not available on this device.", Toast.LENGTH_SHORT).show()
    }
}
