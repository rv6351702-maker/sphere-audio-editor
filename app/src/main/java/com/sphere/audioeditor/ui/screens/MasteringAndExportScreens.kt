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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import com.sphere.audioeditor.audio.PlaybackState
import com.sphere.audioeditor.project.CustomExportPresetEntity
import com.sphere.audioeditor.project.ExportFormat
import com.sphere.audioeditor.ui.DawSection
import com.sphere.audioeditor.ui.SphereUiState
import com.sphere.audioeditor.ui.SphereViewModel
import com.sphere.audioeditor.ui.components.DawSliderRow
import com.sphere.audioeditor.ui.components.MetersSummaryStrip
import com.sphere.audioeditor.ui.components.TransportBar
import com.sphere.audioeditor.ui.theme.SphereColors
import com.sphere.dsp.AudioAnalysisSnapshot
import com.sphere.dsp.MasteringPresets
import java.io.File

@Composable
fun MasteringStudioScreen(
    uiState: SphereUiState,
    playbackState: PlaybackState,
    liveAnalysis: AudioAnalysisSnapshot,
    vm: SphereViewModel
) {
    val project = uiState.project
    val cfg = project?.masteringConfig ?: MasteringPresets.all.first()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp),
        contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("MASTERING STUDIO", color = SphereColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("LUFS Loudness Target • True Peak Ceiling • Stereo Imager", color = SphereColors.TextMuted, fontSize = 11.sp)
                }
                OutlinedButton(onClick = { vm.toggleMasteringAbComparison() }) {
                    Icon(Icons.Default.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (cfg.bypass) "A/B: BYPASSED" else "A/B: MASTERED", fontSize = 11.sp)
                }
            }
        }

        item {
            TransportBar(
                playbackState = playbackState,
                onPlayPause = {
                    vm.bindPlaybackEngine(multitrack = true)
                    vm.playback.updatePreviewMastering(cfg, cfg.bypass)
                    vm.playback.togglePlayPause()
                },
                onStop = { vm.playback.stop() },
                onSeekStart = { vm.playback.seekTo(0L) },
                onToggleLoop = { vm.toggleLoopSelection() },
                onCycleSpeed = { vm.playback.setSpeed(1.0f) }
            )
        }

        item {
            MetersSummaryStrip(if (playbackState.isPlaying) liveAnalysis else uiState.staticAnalysis)
        }

        // Mastering Presets
        item {
            Text("MASTERING PRESETS", color = SphereColors.TextSecondary, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MasteringPresets.all.forEach { preset ->
                    FilterChip(
                        selected = cfg.presetName == preset.presetName,
                        onClick = { vm.updateMasteringConfig(preset.copy(bypass = cfg.bypass)) },
                        label = { Text(preset.presetName, fontSize = 11.sp) }
                    )
                }
            }
        }

        // Mastering Controls
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                border = BorderStroke(1.dp, SphereColors.BorderSubtle)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DawSliderRow(
                        label = "Loudness Normalization Target (LUFS)",
                        value = cfg.targetLufs,
                        range = -24f..-6f,
                        valueLabel = "${"%.1f".format(cfg.targetLufs)} LUFS",
                        onValueChange = { vm.updateMasteringConfig(cfg.copy(targetLufs = it)) }
                    )
                    DawSliderRow(
                        label = "True Peak Ceiling (Limiter)",
                        value = cfg.truePeakCeilingDb,
                        range = -6f..-0.1f,
                        valueLabel = "${"%.1f".format(cfg.truePeakCeilingDb)} dBTP",
                        onValueChange = { vm.updateMasteringConfig(cfg.copy(truePeakCeilingDb = it)) }
                    )
                    DawSliderRow(
                        label = "Stereo Width Enhancement",
                        value = cfg.stereoWidth,
                        range = 0.5f..1.6f,
                        valueLabel = "${(cfg.stereoWidth * 100).toInt()}%",
                        onValueChange = { vm.updateMasteringConfig(cfg.copy(stereoWidth = it)) }
                    )
                    DawSliderRow(
                        label = "Low Warmth (95 Hz Shelf)",
                        value = cfg.lowWarmthDb,
                        range = -6f..6f,
                        valueLabel = "${"%+.1f".format(cfg.lowWarmthDb)} dB",
                        onValueChange = { vm.updateMasteringConfig(cfg.copy(lowWarmthDb = it)) }
                    )
                    DawSliderRow(
                        label = "Air & Brilliance (10.5 kHz Shelf)",
                        value = cfg.airBoostDb,
                        range = -6f..6f,
                        valueLabel = "${"%+.1f".format(cfg.airBoostDb)} dB",
                        onValueChange = { vm.updateMasteringConfig(cfg.copy(airBoostDb = it)) }
                    )
                    DawSliderRow(
                        label = "Glue Bus Compression",
                        value = cfg.glueCompression,
                        range = 0f..1f,
                        valueLabel = "${(cfg.glueCompression * 100).toInt()}%",
                        onValueChange = { vm.updateMasteringConfig(cfg.copy(glueCompression = it)) }
                    )
                }
            }
        }

        // Mastering Analysis & Proceed to Export
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { vm.analyzeMasteringPreview() },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Analyze Master", fontSize = 12.sp)
                }
                Button(
                    onClick = { vm.navigateTo(DawSection.EXPORT) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Go to Export", fontSize = 12.sp)
                }
            }
        }

        uiState.lastMasteringReport?.let { rep ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                    border = BorderStroke(1.dp, SphereColors.EmeraldMeter.copy(alpha = 0.5f))
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("MASTERING ANALYSIS REPORT", color = SphereColors.EmeraldMeter, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        ReportRow("Input -> Output Loudness", "${"%.1f".format(rep.inputLufs)} -> ${"%.1f".format(rep.outputLufs)} LUFS")
                        ReportRow("Input -> Output True Peak", "${"%.2f".format(rep.inputTruePeakDb)} -> ${"%.2f".format(rep.outputTruePeakDb)} dBTP")
                        ReportRow("Applied Loudness Gain", "${"%+.1f".format(rep.appliedGainDb)} dB")
                        ReportRow("Dynamic Range (Crest)", "${"%.1f".format(rep.dynamicRangeDb)} dB")
                        ReportRow("Clipped Samples", "${rep.clippedSamples}")
                    }
                }
            }
        }
    }
}

@Composable
fun ExportScreen(
    uiState: SphereUiState,
    customExportPresets: List<CustomExportPresetEntity>,
    vm: SphereViewModel,
    onSaveToSaf: (suggestedName: String, mimeType: String) -> Unit,
    onShareFile: (File, String) -> Unit
) {
    val cfg = uiState.exportConfig
    var showSavePreset by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp),
        contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("EXPORT AUDIO", color = SphereColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("Render lossless WAV/FLAC or compressed MP3/AAC mixdown", color = SphereColors.TextMuted, fontSize = 11.sp)
        }

        if (customExportPresets.isNotEmpty()) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    customExportPresets.forEach { cp ->
                        FilterChip(
                            selected = false,
                            onClick = { vm.repo.decodeExportPreset(cp.configJson)?.let { vm.updateExportConfig(it) } },
                            label = { Text("★ ${cp.name}", fontSize = 11.sp) }
                        )
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                border = BorderStroke(1.dp, SphereColors.BorderSubtle)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = cfg.fileName,
                            onValueChange = { vm.updateExportConfig(cfg.copy(fileName = it)) },
                            label = { Text("Output File Name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = {
                            presetName = "${cfg.format.name} Preset"
                            showSavePreset = true
                        }) {
                            Icon(Icons.Default.Save, contentDescription = "Save Export Preset", tint = MaterialTheme.colorScheme.primary)
                        }
                    }

                    Text("Audio Format", color = SphereColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ExportFormat.entries.forEach { fmt ->
                            val enabled = fmt != ExportFormat.FLAC || uiState.flacSupported
                            FilterChip(
                                selected = cfg.format == fmt,
                                enabled = enabled,
                                onClick = { vm.updateExportConfig(cfg.copy(format = fmt)) },
                                label = {
                                    Text(
                                        if (fmt == ExportFormat.FLAC && !uiState.flacSupported) "FLAC (Unsupported)" else fmt.displayName,
                                        fontSize = 11.sp
                                    )
                                }
                            )
                        }
                    }

                    Text("Sample Rate", color = SphereColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(16000, 44100, 48000).forEach { sr ->
                            FilterChip(
                                selected = cfg.sampleRate == sr,
                                onClick = { vm.updateExportConfig(cfg.copy(sampleRate = sr)) },
                                label = { Text("${sr / 1000.0} kHz", fontSize = 11.sp) }
                            )
                        }
                    }

                    if (cfg.format == ExportFormat.WAV) {
                        Text("WAV Bit Depth", color = SphereColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(16, 24, 32).forEach { bits ->
                                FilterChip(
                                    selected = cfg.wavBitDepth == bits,
                                    onClick = { vm.updateExportConfig(cfg.copy(wavBitDepth = bits)) },
                                    label = { Text(if (bits == 32) "32-bit Float" else "$bits-bit PCM", fontSize = 11.sp) }
                                )
                            }
                        }
                    } else if (cfg.format == ExportFormat.MP3 || cfg.format == ExportFormat.AAC_M4A) {
                        Text("Bitrate", color = SphereColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(128, 192, 256, 320).forEach { br ->
                                FilterChip(
                                    selected = cfg.bitrateKbps == br,
                                    onClick = { vm.updateExportConfig(cfg.copy(bitrateKbps = br)) },
                                    label = { Text("$br kbps", fontSize = 11.sp) }
                                )
                            }
                        }
                    }

                    Text("Channel Mode", color = SphereColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !cfg.mono, onClick = { vm.updateExportConfig(cfg.copy(mono = false)) }, label = { Text("Stereo") })
                        FilterChip(selected = cfg.mono, onClick = { vm.updateExportConfig(cfg.copy(mono = true)) }, label = { Text("Mono") })
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Apply Mastering Chain", color = SphereColors.TextPrimary, fontSize = 13.sp)
                            Text("Applies LUFS target & True Peak limiter before encoding", color = SphereColors.TextMuted, fontSize = 10.sp)
                        }
                        Switch(
                            checked = cfg.applyMastering,
                            onCheckedChange = { vm.updateExportConfig(cfg.copy(applyMastering = it)) }
                        )
                    }

                    if (uiState.isExporting) {
                        LinearProgressIndicator(progress = { uiState.exportProgress }, modifier = Modifier.fillMaxWidth())
                        Text(uiState.exportStatus, color = MaterialTheme.colorScheme.primary, fontSize = 11.sp)
                    }

                    Button(
                        onClick = { vm.startExport() },
                        enabled = uiState.project != null && !uiState.isExporting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Render & Export ${cfg.format.extension.uppercase()}")
                    }
                }
            }
        }

        uiState.lastExportResult?.let { res ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                    border = BorderStroke(1.dp, SphereColors.EmeraldMeter.copy(alpha = 0.6f))
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("EXPORT READY: ${res.outputFile.name}", color = SphereColors.EmeraldMeter, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        ReportRow("File Size", "${res.fileSizeBytes / 1024} KB")
                        ReportRow("Integrated Loudness", "${"%.1f".format(res.analysis.lufsIntegrated)} LUFS")
                        ReportRow("True Peak", "${"%.2f".format(res.analysis.truePeakDb)} dBTP")
                        ReportRow("Clipped Samples", "${res.analysis.clippedSamples}")
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onSaveToSaf(res.outputFile.name, res.format.mimeType) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Save to Device", fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = { onShareFile(res.outputFile, res.format.mimeType) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Share", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSavePreset) {
        AlertDialog(
            onDismissRequest = { showSavePreset = false },
            containerColor = SphereColors.SurfaceElevated,
            title = { Text("Save Export Preset") },
            text = {
                OutlinedTextField(value = presetName, onValueChange = { presetName = it }, label = { Text("Preset Name") })
            },
            confirmButton = {
                Button(onClick = {
                    vm.saveCustomExportPreset(presetName)
                    showSavePreset = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showSavePreset = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ReportRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = SphereColors.TextSecondary, fontSize = 12.sp)
        Text(value, color = SphereColors.TextPrimary, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
    }
}
