package com.patronhubdevs.mobilecleaner.presentation.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.widget.Toast
import com.patronhubdevs.mobilecleaner.domain.model.FileCategory
import com.patronhubdevs.mobilecleaner.permissions.MediaAccessLevel
import com.patronhubdevs.mobilecleaner.presentation.common.DeletionHost
import com.patronhubdevs.mobilecleaner.presentation.common.EmptyState
import com.patronhubdevs.mobilecleaner.presentation.common.FileLine
import com.patronhubdevs.mobilecleaner.presentation.common.Hint
import com.patronhubdevs.mobilecleaner.presentation.common.MediaPermissionBanner
import com.patronhubdevs.mobilecleaner.presentation.common.NoticeCard
import com.patronhubdevs.mobilecleaner.presentation.common.SecondaryButton
import com.patronhubdevs.mobilecleaner.presentation.common.SectionCard
import com.patronhubdevs.mobilecleaner.presentation.common.openWithSystemViewer
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.DuplicatePhase
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.DuplicatesViewModel
import com.patronhubdevs.mobilecleaner.storage.ByteFormatter

@Composable
fun DuplicatesScreen(vm: DuplicatesViewModel, mediaAccess: MediaAccessLevel, onRequestMedia: () -> Unit) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    DeletionHost(vm.deletion)

    state.preview?.let { item ->
        AlertDialog(
            onDismissRequest = { vm.showPreview(null) },
            title = { Text(item.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThumbnailImage(item, size = 160.dp)
                    FileLine(item)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (!openWithSystemViewer(context, item)) Toast.makeText(context, "No app can open this file.", Toast.LENGTH_SHORT).show()
                }) { Text("Open") }
            },
            dismissButton = { TextButton(onClick = { vm.showPreview(null) }) { Text("Close") } },
        )
    }

    val busy = state.phase == DuplicatePhase.INDEXING || state.phase == DuplicatePhase.HASHING

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { MediaPermissionBanner(mediaAccess, onRequestMedia) }
        item {
            SectionCard {
                Text("Duplicate Finder", style = MaterialTheme.typography.titleLarge)
                Hint("Files are compared by size first, then by SHA-256 of their content, computed locally in the background. One copy in every group is always kept.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(FileCategory.IMAGE, FileCategory.VIDEO, FileCategory.DOCUMENT, FileCategory.OTHER).forEach { cat ->
                        FilterChip(selected = cat in state.categories, onClick = { vm.toggleCategory(cat) }, label = { Text(cat.label) }, enabled = !busy)
                    }
                }
                Hint(if (state.categories.isEmpty()) "All file types" else "Only the selected types")
                if (busy) {
                    if (state.phase == DuplicatePhase.HASHING && state.total > 0) {
                        LinearProgressIndicator(progress = { state.hashed.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
                        Hint("Hashed ${state.hashed} of ${state.total} candidate files")
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Hint("Indexing files...")
                    }
                    SecondaryButton("Cancel", vm::cancel)
                } else {
                    Button(onClick = vm::scan, modifier = Modifier.fillMaxWidth()) {
                        Text(if (state.phase == DuplicatePhase.DONE) "Scan again" else "Find duplicates")
                    }
                }
            }
        }
        state.error?.let { msg -> item { NoticeCard(msg, warning = true) } }

        if (state.phase == DuplicatePhase.DONE) {
            if (state.unreadable > 0) item { NoticeCard("${state.unreadable} file(s) could not be read and were skipped.", warning = true) }
            if (state.modified > 0) item { NoticeCard("${state.modified} file(s) changed while being compared and were excluded.", warning = true) }
            if (state.groups.isEmpty()) {
                item { EmptyState("No duplicates found", "No two readable files have identical content.") }
            } else {
                item {
                    SectionCard {
                        Text("${state.groups.size} group(s) - up to ${ByteFormatter.format(state.reclaimableBytes)} reclaimable", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = vm::selectAllGroups) { Text("Select all extra copies") }
                            TextButton(onClick = vm::clearSelection) { Text("Clear") }
                        }
                        Button(onClick = vm::requestDeletion, enabled = state.selectedCount > 0 && !state.revalidating, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                if (state.revalidating) "Verifying files..."
                                else "Review ${state.selectedCount} selected (${ByteFormatter.format(state.selectedBytes)})",
                            )
                        }
                    }
                }
                items(state.groups, key = { it.key }) { group ->
                    val keeper = state.selection.keeperId(group)
                    SectionCard {
                        Text("${group.files.size} copies - ${ByteFormatter.format(group.sizeBytes)} each", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { vm.selectAllExceptKeeper(group) }) { Text("Select extras") }
                            TextButton(onClick = { vm.clearGroup(group) }) { Text("Clear") }
                        }
                        group.files.forEach { file ->
                            val isKeeper = file.id == keeper
                            Row(Modifier.fillMaxWidth().clickable { vm.showPreview(file) }, verticalAlignment = Alignment.CenterVertically) {
                                if (isKeeper) {
                                    Checkbox(checked = false, onCheckedChange = null, enabled = false)
                                } else {
                                    Checkbox(checked = state.selection.isSelected(file.id), onCheckedChange = { vm.toggleFile(group, file.id) })
                                }
                                ThumbnailImage(file, size = 48.dp)
                                FileLine(file, Modifier.weight(1f))
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = isKeeper, onClick = { vm.setKeeper(group, file.id) })
                                Text(if (isKeeper) "Keeping this copy" else "Keep this copy instead", style = MaterialTheme.typography.bodyMedium)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}
