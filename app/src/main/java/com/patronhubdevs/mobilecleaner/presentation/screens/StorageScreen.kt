package com.patronhubdevs.mobilecleaner.presentation.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import com.patronhubdevs.mobilecleaner.permissions.MediaAccessLevel
import com.patronhubdevs.mobilecleaner.presentation.common.DeletionHost
import com.patronhubdevs.mobilecleaner.presentation.common.DonutGauge
import com.patronhubdevs.mobilecleaner.presentation.common.EmptyState
import com.patronhubdevs.mobilecleaner.presentation.common.FileLine
import com.patronhubdevs.mobilecleaner.presentation.common.Hint
import com.patronhubdevs.mobilecleaner.presentation.common.LabeledBar
import com.patronhubdevs.mobilecleaner.presentation.common.MediaPermissionBanner
import com.patronhubdevs.mobilecleaner.presentation.common.NoticeCard
import com.patronhubdevs.mobilecleaner.presentation.common.SectionCard
import com.patronhubdevs.mobilecleaner.presentation.common.SectionTitle
import com.patronhubdevs.mobilecleaner.presentation.common.StatRow
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.StorageViewModel
import com.patronhubdevs.mobilecleaner.storage.ByteFormatter
import com.patronhubdevs.mobilecleaner.storage.SortKey

private val TABS = listOf("Overview", "Files", "Folders")

@Composable
fun StorageScreen(vm: StorageViewModel, mediaAccess: MediaAccessLevel, onRequestMedia: () -> Unit) {
    val state by vm.state.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    DeletionHost(vm.deletion)

    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            TABS.forEachIndexed { i, title -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) }) }
        }
        if (state.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Hint("Indexed ${state.indexedCount} files...", Modifier.padding(16.dp))
        }
        when (tab) {
            0 -> OverviewTab(vm, mediaAccess, onRequestMedia)
            1 -> FilesTab(vm)
            else -> FoldersTab(vm)
        }
    }
}

@Composable
private fun IndexPrompt(vm: StorageViewModel, notIndexed: Boolean, loading: Boolean) {
    if (notIndexed && !loading) {
        EmptyState(
            "Storage not analyzed yet",
            "Analyze to list the files this app can read: media from your library plus any folders you authorize in Settings.",
            action = { Button(onClick = vm::rescan) { Text("Analyze storage") } },
        )
    }
}

@Composable
private fun OverviewTab(vm: StorageViewModel, mediaAccess: MediaAccessLevel, onRequestMedia: () -> Unit) {
    val state by vm.state.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { MediaPermissionBanner(mediaAccess, onRequestMedia) }
        state.device?.let { dev ->
            item {
                SectionCard {
                    SectionTitle("Internal storage")
                    DonutGauge(dev.storage.usedFraction, "${(dev.storage.usedFraction * 100).toInt()}%", "used", Modifier.align(Alignment.CenterHorizontally))
                    StatRow("Total", ByteFormatter.format(dev.storage.totalBytes))
                    StatRow("Used", ByteFormatter.format(dev.storage.usedBytes))
                    StatRow("Available", ByteFormatter.format(dev.storage.freeBytes))
                    Hint("System files, apps and other users' data are included in 'used' even though they cannot be listed here.")
                }
            }
        }
        item { IndexPrompt(vm, state.notIndexed, state.loading) }
        if (!state.notIndexed) {
            item {
                SectionCard {
                    SectionTitle("By type (${state.indexedCount} readable files)")
                    val max = state.breakdown.values.maxOfOrNull { it.bytes }?.coerceAtLeast(1L) ?: 1L
                    FileCategory.entries.forEach { cat ->
                        val t = state.breakdown[cat] ?: return@forEach
                        LabeledBar("${cat.label} (${t.count})", ByteFormatter.format(t.bytes), t.bytes.toFloat() / max)
                    }
                    if (state.breakdown.isEmpty()) Hint("No readable files were found.")
                    if (state.inaccessibleCount > 0) Hint("${state.inaccessibleCount} entries could not be read.")
                    if (state.failedSources.isNotEmpty()) NoticeCard("Could not read: ${state.failedSources.joinToString()}", warning = true)
                    TextButton(onClick = vm::rescan) { Text("Re-analyze") }
                }
            }
            item { SectionTitle("Largest files") }
            items(state.largest, key = { it.id }) { f -> FileLine(f); HorizontalDivider() }
        }
    }
}

@Composable
private fun FilesTab(vm: StorageViewModel) {
    val state by vm.state.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { IndexPrompt(vm, state.notIndexed, state.loading) }
        if (!state.notIndexed) {
            item {
                OutlinedTextField(
                    value = state.query.text,
                    onValueChange = vm::setText,
                    label = { Text("Search name or folder") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SortKey.entries.forEach { key ->
                        FilterChip(
                            selected = state.query.sortKey == key,
                            onClick = { vm.setSort(key) },
                            label = { Text(key.name.lowercase().replaceFirstChar { it.uppercase() } + if (state.query.sortKey == key) (if (state.query.ascending) " up" else " down") else "") },
                        )
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(FileCategory.IMAGE, FileCategory.VIDEO, FileCategory.AUDIO, FileCategory.DOCUMENT, FileCategory.ARCHIVE).forEach { cat ->
                        FilterChip(selected = cat in state.query.categories, onClick = { vm.toggleCategory(cat) }, label = { Text(cat.label) })
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Min size:", style = MaterialTheme.typography.bodyMedium)
                    listOf(0L to "Any", 1L * 1024 * 1024 to "1 MB", 50L * 1024 * 1024 to "50 MB", 500L * 1024 * 1024 to "500 MB").forEach { (bytes, label) ->
                        FilterChip(selected = state.query.minSizeBytes == bytes, onClick = { vm.setMinSize(bytes) }, label = { Text(label) })
                    }
                }
            }
            item {
                Button(onClick = vm::requestDeletion, enabled = state.selection.size > 0, modifier = Modifier.fillMaxWidth()) {
                    Text("Review ${state.selection.size} selected for deletion")
                }
            }
            if (state.files.isEmpty()) item { EmptyState("No matching files", "Try changing the search or filters.") }
            items(state.files.take(MAX_LISTED), key = { it.id }) { f ->
                FileLine(
                    f,
                    Modifier.clickable { vm.toggle(f) },
                    leading = { Checkbox(checked = state.selection.contains(f.id), onCheckedChange = { vm.toggle(f) }) },
                )
                HorizontalDivider()
            }
            if (state.files.size > MAX_LISTED) item { Hint("Showing the first $MAX_LISTED of ${state.files.size}. Narrow the filters to see more.") }
        }
    }
}

@Composable
private fun FoldersTab(vm: StorageViewModel) {
    val state by vm.state.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { IndexPrompt(vm, state.notIndexed, state.loading) }
        if (!state.notIndexed) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = vm::folderUp, enabled = state.folderPath.isNotEmpty()) { Text("Up") }
                    Text("/" + state.folderPath, style = MaterialTheme.typography.bodyMedium)
                }
            }
            item { Hint("Sizes cover only files this app can read in authorized locations.") }
            if (state.folderEntries.isEmpty()) item { EmptyState("Empty here", "No readable files in this location.") }
            items(state.folderEntries, key = { it.path }) { e ->
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = e.isFolder) { vm.openFolder(e.path) }.padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text((if (e.isFolder) "[Folder] " else "") + e.name, style = MaterialTheme.typography.bodyLarge)
                        if (e.isFolder) Hint("${e.fileCount} file(s)")
                    }
                    Text(ByteFormatter.format(e.bytes), style = MaterialTheme.typography.bodyMedium)
                }
                HorizontalDivider()
            }
        }
    }
}

private const val MAX_LISTED = 500
