package com.patronhubdevs.mobilecleaner.presentation.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import com.patronhubdevs.mobilecleaner.domain.model.PlugType
import com.patronhubdevs.mobilecleaner.presentation.common.Hint
import com.patronhubdevs.mobilecleaner.presentation.common.LabeledBar
import com.patronhubdevs.mobilecleaner.presentation.common.NoticeCard
import com.patronhubdevs.mobilecleaner.presentation.common.SectionCard
import com.patronhubdevs.mobilecleaner.presentation.common.SectionTitle
import com.patronhubdevs.mobilecleaner.presentation.common.StatRow
import com.patronhubdevs.mobilecleaner.presentation.viewmodels.MonitorViewModel
import com.patronhubdevs.mobilecleaner.storage.ByteFormatter

@Composable
fun MonitorScreen(vm: MonitorViewModel) {
    val state by vm.state.collectAsState()
    // Polling is tied to Lifecycle.State.STARTED: it stops when the app goes to the background or this screen is left,
    // and resumes (if auto-refresh is still on) when the screen is STARTED again.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> vm.onScreenStarted()
                Lifecycle.Event.ON_STOP -> vm.onScreenStopped()
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(obs) // replays ON_START immediately when the owner is already STARTED
        onDispose {
            owner.lifecycle.removeObserver(obs)
            vm.onScreenStopped()
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        state.error?.let { NoticeCard(it, warning = true) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Button(onClick = vm::refresh) { Text("Refresh") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Auto-refresh (3 s)", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = state.autoRefresh, onCheckedChange = vm::setAutoRefresh)
            }
        }
        val snap = state.snapshot
        if (snap == null) {
            Hint("Reading device state...")
            return@Column
        }
        SectionCard {
            SectionTitle("Memory")
            LabeledBar("RAM in use", "${ByteFormatter.format(snap.memory.usedBytes)} / ${ByteFormatter.format(snap.memory.totalBytes)}", snap.memory.usedFraction)
            StatRow("Available", ByteFormatter.format(snap.memory.availableBytes))
            StatRow("Low-memory threshold", ByteFormatter.format(snap.memory.lowMemoryThresholdBytes))
            StatRow("System low-memory state", if (snap.memory.lowMemory) "Low" else "Normal")
            Hint("Values come from ActivityManager.MemoryInfo. This app does not free RAM or stop other apps.")
        }
        SectionCard {
            SectionTitle("Storage")
            LabeledBar("Used", "${ByteFormatter.format(snap.storage.usedBytes)} / ${ByteFormatter.format(snap.storage.totalBytes)}", snap.storage.usedFraction)
            StatRow("Available", ByteFormatter.format(snap.storage.freeBytes))
        }
        SectionCard {
            SectionTitle("Battery")
            val b = snap.battery
            StatRow("Level", b.levelPercent?.let { "$it%" } ?: "Unavailable")
            StatRow("Charging", if (b.isCharging) "Yes" else "No")
            StatRow("Power source", when (b.plugType) {
                PlugType.NONE -> "Battery"
                PlugType.AC -> "AC"
                PlugType.USB -> "USB"
                PlugType.WIRELESS -> "Wireless"
                PlugType.OTHER -> "Other"
            })
            StatRow("Temperature", b.temperatureCelsius?.let { "%.1f C".format(it) } ?: "Unavailable")
        }
        SectionCard {
            SectionTitle("Device")
            StatRow("Manufacturer", snap.info.manufacturer)
            StatRow("Model", snap.info.model)
            StatRow("Android", "${snap.info.androidRelease} (API ${snap.info.sdkInt})")
            StatRow("CPU cores", snap.info.cpuCores.toString())
            StatRow("Hardware", snap.info.hardware.ifBlank { "Unavailable" })
            StatRow("ABIs", snap.info.supportedAbis.joinToString().ifBlank { "Unavailable" })
        }
    }
}
