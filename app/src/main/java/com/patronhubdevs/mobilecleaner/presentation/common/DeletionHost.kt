package com.patronhubdevs.mobilecleaner.presentation.common

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.remember
import com.patronhubdevs.mobilecleaner.MobileCleanerApp
import com.patronhubdevs.mobilecleaner.storage.ByteFormatter

/**
 * The only UI path to deletion: preview dialog -> explicit "Delete" -> (system consent) -> verified result.
 * Nothing is deleted by showing this host; [DeletionController.confirm] runs only from the Delete button.
 */
@Composable
fun DeletionHost(controller: DeletionController) {
    val state by controller.state.collectAsState()
    val context = LocalContext.current

    val consentSource = remember { (context.applicationContext as MobileCleanerApp).container.deletionConsent }

    // Re-registered after an activity recreation; the result is delivered to this callback.
    val consentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        // The result code is deliberately ignored: success is decided by verifying the files are gone.
        controller.onConsentResult()
    }

    // Android 11+: one dialog for the batch. Android 10: one dialog per file, looping until none are pending.
    // `awaitingConsent` lives in the ViewModel, so a recreated activity never opens a second dialog.
    LaunchedEffect(state.consentItems, state.running, state.awaitingConsent) {
        if (state.consentItems.isNotEmpty() && !state.running && state.awaitingConsent.isEmpty()) {
            val request = consentSource.next(state.consentItems)
            if (request != null) {
                controller.consentRequested(request.covers)
                consentLauncher.launch(IntentSenderRequest.Builder(request.sender).build())
            } else {
                controller.onConsentUnavailable() // cannot ask -> nothing is deleted or retried; items are verified and reported
            }
        }
    }

    state.plan?.let { plan ->
        AlertDialog(
            onDismissRequest = controller::cancelPreview,
            title = { Text("Delete ${plan.allowed.size} item(s)?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.restoredNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                    Text(
                        if (plan.isEmpty) "Nothing here can be deleted safely."
                        else "This frees about ${ByteFormatter.format(plan.totalBytes)}. Deleted files cannot be restored by this app.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LazyColumn(Modifier.heightIn(max = 280.dp)) {
                        items(plan.allowed, key = { it.id }) { item ->
                            FileLine(item, fullPath = true, reason = state.reasons[item.id])
                        }
                        items(plan.blocked, key = { "b:" + it.item.id }) { b ->
                            Text("Protected: ${b.item.name} - ${b.reason}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = controller::confirm, enabled = !plan.isEmpty) { Text("Delete") } },
            dismissButton = { TextButton(onClick = controller::cancelPreview) { Text("Cancel") } },
        )
    }

    if (state.running) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Deleting...") },
            text = { Box(Modifier.padding(8.dp)) { CircularProgressIndicator() } },
            confirmButton = {},
        )
    }

    val report = state.report
    if (state.finished && report != null) {
        AlertDialog(
            onDismissRequest = controller::dismissResult,
            title = { Text("Cleanup result") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.restoredNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    Text("Deleted and verified: ${report.deleted.size} (${ByteFormatter.format(report.freedBytes)} freed)")
                    val notDeleted = report.failed.size + report.blocked.size
                    if (notDeleted > 0) {
                        Text("Not deleted: $notDeleted", color = MaterialTheme.colorScheme.error)
                        LazyColumn(Modifier.heightIn(max = 200.dp)) {
                            items(report.failed + report.blocked, key = { "f:" + it.item.id }) {
                                Text("${it.item.name}: ${it.reason}", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = controller::dismissResult) { Text("OK") } },
        )
    }
}
