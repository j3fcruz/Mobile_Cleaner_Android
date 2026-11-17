package com.patronhubdevs.mobilecleaner.presentation.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.patronhubdevs.mobilecleaner.permissions.MediaAccessLevel
import com.patronhubdevs.mobilecleaner.presentation.common.DonutGauge
import com.patronhubdevs.mobilecleaner.presentation.common.Hint
import com.patronhubdevs.mobilecleaner.presentation.common.LabeledBar
import com.patronhubdevs.mobilecleaner.presentation.common.MediaPermissionBanner
import com.patronhubdevs.mobilecleaner.presentation.common.NoticeCard
import com.patronhubdevs.mobilecleaner.presentation.common.PrimaryAndSecondaryRow
import com.patronhubdevs.mobilecleaner.presentation.common.SecondaryButton
import com.patronhubdevs.mobilecleaner.presentation.common.SectionCard
import com.patronhubdevs.mobilecleaner.presentation.common.SectionTitle
import com.patronhubdevs.mobilecleaner.presentation.common.StatRow
import com.patronhubdevs.mobilecleaner.presentation.common.formatDate
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.DashboardViewModel
import com.patronhubdevs.mobilecleaner.storage.ByteFormatter

@Composable
fun DashboardScreen(
    vm: DashboardViewModel,
    mediaAccess: MediaAccessLevel,
    onRequestMedia: () -> Unit,
    onOpenCleaner: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenDuplicates: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by vm.state.collectAsState()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        MediaPermissionBanner(mediaAccess, onRequestMedia)

        state.error?.let { NoticeCard(it, warning = true) }

        val snap = state.snapshot
        SectionCard {
            SectionTitle("Internal storage")
            if (snap == null) {
                Hint(if (state.loading) "Reading storage..." else "Storage information is unavailable.")
            } else {
                val s = snap.storage
                DonutGauge(
                    fraction = s.usedFraction,
                    centerTitle = "${(s.usedFraction * 100).toInt()}%",
                    centerSubtitle = "used",
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                StatRow("Total capacity", ByteFormatter.format(s.totalBytes))
                StatRow("Used", ByteFormatter.format(s.usedBytes))
                StatRow("Available", ByteFormatter.format(s.freeBytes))
            }
        }

        if (snap != null) {
            SectionCard {
                SectionTitle("Memory (RAM)")
                LabeledBar(
                    "In use",
                    "${ByteFormatter.format(snap.memory.usedBytes)} / ${ByteFormatter.format(snap.memory.totalBytes)}",
                    snap.memory.usedFraction,
                )
                Hint("Android manages memory automatically. This app does not kill processes or boost RAM.")
            }
            SectionCard {
                SectionTitle("Battery")
                val b = snap.battery
                StatRow("Level", b.levelPercent?.let { "$it%" } ?: "Unavailable")
                StatRow("Status", if (b.isCharging) "Charging" else "Not charging")
            }
            SectionCard {
                SectionTitle("Device")
                StatRow("Model", "${snap.info.manufacturer} ${snap.info.model}".trim())
                StatRow("Android", "${snap.info.androidRelease} (API ${snap.info.sdkInt})")
            }
        }

        SectionCard {
            SectionTitle("Last scan")
            val last = state.lastScan
            if (last == null) Hint("No scan yet. Nothing has been scanned or deleted.")
            else {
                StatRow("Finished", formatDate(last.finishedAtMillis))
                StatRow("Files examined", last.scannedCount.toString())
                StatRow("Reclaimable (listed files)", ByteFormatter.format(last.reclaimableBytes))
                StatRow("Items found", last.itemCount.toString())
                if (last.inaccessibleCount > 0) Hint("${last.inaccessibleCount} entries could not be read.")
            }
        }

        SectionCard {
            SectionTitle("Quick actions")
            Button(onClick = onOpenCleaner, modifier = Modifier.fillMaxWidth()) { Text("Scan for junk") }
            PrimaryAndSecondaryRow(
                primary = { SecondaryButton("Storage", onOpenStorage, Modifier.fillMaxWidth()) },
                secondary = { SecondaryButton("Duplicates", onOpenDuplicates, Modifier.fillMaxWidth()) },
            )
            PrimaryAndSecondaryRow(
                primary = { SecondaryButton("Apps", onOpenApps, Modifier.fillMaxWidth()) },
                secondary = { SecondaryButton("Cache & settings", onOpenSettings, Modifier.fillMaxWidth()) },
            )
            Text(
                "Nothing is ever deleted without your explicit confirmation.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
