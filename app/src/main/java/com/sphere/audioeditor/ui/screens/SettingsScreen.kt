package com.sphere.audioeditor.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sphere.audioeditor.BuildConfig
import com.sphere.audioeditor.project.AppAccentTheme
import com.sphere.audioeditor.project.ExportFormat
import com.sphere.audioeditor.project.ProjectSnapshotEntity
import com.sphere.audioeditor.ui.SphereUiState
import com.sphere.audioeditor.ui.SphereViewModel
import com.sphere.audioeditor.ui.theme.SphereColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    uiState: SphereUiState,
    snapshots: List<ProjectSnapshotEntity>,
    vm: SphereViewModel
) {
    val s = uiState.settings
    var snapshotLabel by remember { mutableStateOf("Milestone") }
    val (projBytes, expBytes, modelBytes) = uiState.storageUsage

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp),
        contentPadding = PaddingValues(top = 10.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("SETTINGS & WORKSPACE", color = SphereColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }

        // Theme & Visual
        item {
            SettingsCard("Appearance & Theme") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppAccentTheme.entries.forEach { theme ->
                        FilterChip(
                            selected = s.accentTheme == theme,
                            onClick = { vm.updateSettings(s.copy(accentTheme = theme)) },
                            label = { Text(theme.label, fontSize = 11.sp) }
                        )
                    }
                }
                SettingsToggleRow(
                    title = "High-Contrast Obsidian Background",
                    subtitle = "Pure OLED black workspace canvas",
                    checked = s.highContrastDark,
                    onCheckedChange = { vm.updateSettings(s.copy(highContrastDark = it)) }
                )
            }
        }

        // Audio Engine & Playback
        item {
            SettingsCard("Audio Quality & Playback") {
                Text("Default Project Sample Rate", color = SphereColors.TextSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(44100, 48000, 96000).forEach { sr ->
                        FilterChip(
                            selected = s.defaultSampleRate == sr,
                            onClick = { vm.updateSettings(s.copy(defaultSampleRate = sr)) },
                            label = { Text("${sr / 1000.0} kHz", fontSize = 11.sp) }
                        )
                    }
                }
                Text("Audio Processing Buffer Size", color = SphereColors.TextSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1024, 2048, 4096).forEach { buf ->
                        FilterChip(
                            selected = s.bufferSizeFrames == buf,
                            onClick = { vm.updateSettings(s.copy(bufferSizeFrames = buf)) },
                            label = { Text("$buf frames", fontSize = 11.sp) }
                        )
                    }
                }
                SettingsToggleRow(
                    title = "Background Playback",
                    subtitle = "Keep audio playing with media notification when minimized",
                    checked = s.backgroundPlaybackEnabled,
                    onCheckedChange = { vm.updateSettings(s.copy(backgroundPlaybackEnabled = it)) }
                )
            }
        }

        // Recording & Export Defaults
        item {
            SettingsCard("Recording & Export Defaults") {
                Text("Default Recording Sample Rate", color = SphereColors.TextSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(16000, 44100, 48000).forEach { sr ->
                        FilterChip(
                            selected = s.recordingSampleRate == sr,
                            onClick = { vm.updateSettings(s.copy(recordingSampleRate = sr)) },
                            label = { Text("${sr / 1000.0} kHz", fontSize = 11.sp) }
                        )
                    }
                }
                SettingsToggleRow(
                    title = "Default Stereo Recording",
                    subtitle = "Use stereo mic capture when hardware supports 2 channels",
                    checked = s.recordingStereo,
                    onCheckedChange = { vm.updateSettings(s.copy(recordingStereo = it)) }
                )
                Text("Default Export Format", color = SphereColors.TextSecondary, fontSize = 12.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExportFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = s.defaultExportFormat == fmt,
                            onClick = { vm.updateSettings(s.copy(defaultExportFormat = fmt)) },
                            label = { Text(fmt.extension.uppercase(), fontSize = 11.sp) }
                        )
                    }
                }
                Text("Default MP3/AAC Bitrate", color = SphereColors.TextSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(128, 192, 256, 320).forEach { br ->
                        FilterChip(
                            selected = s.defaultBitrateKbps == br,
                            onClick = { vm.updateSettings(s.copy(defaultBitrateKbps = br)) },
                            label = { Text("$br kbps", fontSize = 11.sp) }
                        )
                    }
                }
            }
        }

        // Autosave & Project Version History
        item {
            SettingsCard("Autosave & Version History") {
                Text("Autosave Interval", color = SphereColors.TextSecondary, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(10, 20, 60, 0).forEach { sec ->
                        FilterChip(
                            selected = s.autosaveIntervalSec == sec,
                            onClick = { vm.updateSettings(s.copy(autosaveIntervalSec = sec)) },
                            label = { Text(if (sec == 0) "Off" else "${sec}s", fontSize = 11.sp) }
                        )
                    }
                }
                if (uiState.project != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = snapshotLabel,
                            onValueChange = { snapshotLabel = it },
                            label = { Text("Snapshot Label") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = { vm.createVersionSnapshot(snapshotLabel) }) {
                            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Pin", fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        if (snapshots.isNotEmpty()) {
            items(snapshots, key = { it.snapshotId }) { snap ->
                val dateStr = remember(snap.createdAtMs) {
                    SimpleDateFormat("MMM dd HH:mm:ss", Locale.getDefault()).format(Date(snap.createdAtMs))
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                    border = BorderStroke(1.dp, SphereColors.BorderSubtle)
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(snap.label, color = SphereColors.TextPrimary, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                Text(dateStr, color = SphereColors.TextMuted, fontSize = 10.sp)
                            }
                        }
                        TextButton(onClick = { vm.restoreSnapshot(snap) }) {
                            Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Restore")
                        }
                    }
                }
            }
        }

        // Storage Management
        item {
            SettingsCard("Storage Management") {
                StorageRow("Projects & Waveform Caches", projBytes)
                StorageRow("Exported Audio Files", expBytes)
                StorageRow("Downloaded AI ONNX Models", modelBytes)
                Spacer(Modifier.height(4.dp))
                OutlinedButton(
                    onClick = { vm.cleanupStorageCaches() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Clean Orphaned Caches & Temp Files")
                }
            }
        }

        // About & Third-Party Licenses
        item {
            SettingsCard("About Sphere Audio Editor") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("Sphere Audio Editor v${BuildConfig.VERSION_NAME}", color = SphereColors.TextPrimary, fontWeight = FontWeight.Bold)
                        Text("Professional Mobile Digital Audio Workstation", color = SphereColors.TextSecondary, fontSize = 11.sp)
                    }
                }
                Text(
                    "Open-Source Libraries & AI Model Notices:\n" +
                        "• JTransforms 3.2 (BSD-2-Clause) — High-speed FFT/STFT engine\n" +
                        "• ONNX Runtime 1.20.0 (MIT) — On-device neural audio inference\n" +
                        "• GTCRN Speech Enhancer (MIT/Apache-2.0, k2-fsa/sherpa-onnx) — Bundled offline neural voice enhancement & denoising\n" +
                        "• UVR-MDX-NET Voc_FT & FoxJoy Reverb HQ (MIT, optional download) — Deep-learning stem separation & neural de-reverb\n" +
                        "• jump3r 1.0.5 (LGPL v2.1+) — Pure-Java LAME MP3 encoder\n" +
                        "• AndroidX Jetpack Compose, Room, Coroutines & Kotlin Serialization (Apache 2.0)",
                    color = SphereColors.TextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
        border = BorderStroke(1.dp, SphereColors.BorderSubtle)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title.uppercase(), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            content()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = SphereColors.TextPrimary, fontSize = 13.sp)
            Text(subtitle, color = SphereColors.TextMuted, fontSize = 10.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun StorageRow(label: String, bytes: Long) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = SphereColors.TextSecondary, fontSize = 12.sp)
        Text(
            if (bytes >= 1024 * 1024) "${"%.1f".format(bytes / (1024f * 1024f))} MB" else "${bytes / 1024} KB",
            color = SphereColors.TextPrimary,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp
        )
    }
}
