package com.patronhubdevs.mobilecleaner.presentation.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.patronhubdevs.mobilecleaner.domain.model.CleanerCategory
import com.patronhubdevs.mobilecleaner.permissions.MediaAccessLevel
import com.patronhubdevs.mobilecleaner.presentation.common.DeletionHost
import com.patronhubdevs.mobilecleaner.presentation.common.EmptyState
import com.patronhubdevs.mobilecleaner.presentation.common.FileLine
import com.patronhubdevs.mobilecleaner.presentation.common.Hint
import com.patronhubdevs.mobilecleaner.presentation.common.MediaPermissionBanner
import com.patronhubdevs.mobilecleaner.presentation.common.NoticeCard
import com.patronhubdevs.mobilecleaner.presentation.common.SecondaryButton
import com.patronhubdevs.mobilecleaner.presentation.common.SectionCard
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.CleanerViewModel
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.ScanPhase
import com.patronhubdevs.mobilecleaner.storage.ByteFormatter

@Composable
fun CleanerScreen(vm: CleanerViewModel, mediaAccess: MediaAccessLevel, onRequestMedia: () -> Unit) {
    val state by vm.state.collectAsState()
    val folders by vm.folders.collectAsState()
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.addFolder(uri.toString())
    }

    DeletionHost(vm.deletion)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { MediaPermissionBanner(mediaAccess, onRequestMedia) }

        item {
            SectionCard {
                Text("Smart Cleaner", style = MaterialTheme.typography.titleLarge)
                Hint("Finds empty folders and files, old installers, temporary files, old downloads and large files. Review everything first - nothing is deleted automatically.")
                when (state.phase) {
                    ScanPhase.SCANNING -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Hint("Examined ${state.scannedCount} files... ${state.currentName}")
                        SecondaryButton("Cancel", vm::cancelScan)
                    }
                    else -> Button(onClick = vm::startScan, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.phase == ScanPhase.DONE) "Scan again" else "Start scan")
                    }
                }
                SecondaryButton("Add a folder to clean", { folderPicker.launch(null) }, Modifier.fillMaxWidth())
                if (folders.any { it.isCleanupTarget }) {
                    Hint("Cleanup folders: " + folders.filter { it.isCleanupTarget }.joinToString { it.displayName })
                }
            }
        }

        state.folderMessage?.let { msg -> item { NoticeCard(msg) } }
        state.error?.let { msg -> item { NoticeCard(msg, warning = true) } }

        val report = state.report
        if (report != null && state.phase != ScanPhase.SCANNING) {
            item {
                SectionCard {
                    Text("Reclaimable: ${ByteFormatter.format(report.reclaimableBytes)}", style = MaterialTheme.typography.titleLarge)
                    Hint("Counted from ${report.bulkSelectableItems.size} listed files out of ${report.scannedCount} examined. Space is only counted for files this app could actually see.")
                    if (report.inaccessibleCount > 0) Hint("${report.inaccessibleCount} entries could not be read and are not counted.")
                    if (report.failedSources.isNotEmpty()) NoticeCard("Some sources could not be read: " + report.failedSources.joinToString(), warning = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = vm::selectAll) { Text("Select all") }
                        TextButton(onClick = vm::clearSelection) { Text("Clear") }
                    }
                    Button(onClick = vm::requestDeletion, enabled = state.selection.size > 0, modifier = Modifier.fillMaxWidth()) {
                        Text("Review ${state.selection.size} selected (${ByteFormatter.format(state.selectedBytes)})")
                    }
                }
            }

            if (report.categories.isEmpty()) {
                item { EmptyState("Nothing to clean", "No junk was found in the locations this app can read.") }
            }

            report.categories.forEach { (category, items) ->
                val open = category.name in expanded
                val allSelected = items.all { state.selection.contains(it.id) }
                item(key = "h:${category.name}") {
                    SectionCard {
                        Row(
                            Modifier.fillMaxWidth().clickable { expanded = if (open) expanded - category.name else expanded + category.name },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = allSelected && !category.needsReview,
                                enabled = !category.needsReview,
                                onCheckedChange = { vm.setCategorySelected(category, it) },
                            )
                            Column(Modifier.weight(1f)) {
                                Text(category.label, style = MaterialTheme.typography.titleMedium)
                                Hint("${items.size} item(s) - ${ByteFormatter.format(report.bytesIn(category))}")
                            }
                            Text(if (open) "Hide" else "Show", color = MaterialTheme.colorScheme.primary)
                        }
                        if (category.needsReview) {
                            Hint("Not selected and not counted as reclaimable. These may be your own documents or exports - open the list and tick only files you are sure about.")
                        }
                        if (category == CleanerCategory.LARGE_FILE || category == CleanerCategory.USER_FOLDER) {
                            Hint("Review carefully: these may be files you still want.")
                        }
                    }
                }
                if (open) {
                    items(items, key = { it.id }) { item ->
                        FileLine(
                            item,
                            Modifier.clickable { vm.toggle(item) },
                            fullPath = true,
                            reason = report.reasons[item.id],
                            leading = { Checkbox(checked = state.selection.contains(item.id), onCheckedChange = { vm.toggle(item) }) },
                        )
                        HorizontalDivider()
                    }
                }
            }
        } else if (state.phase == ScanPhase.IDLE && report == null) {
            item { EmptyState("Ready when you are", "Run a scan to see what can be cleaned.") }
        }
    }
}
