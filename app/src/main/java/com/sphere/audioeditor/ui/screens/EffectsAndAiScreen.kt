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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sphere.ai.AiModelInfo
import com.sphere.ai.AiModelRegistry
import com.sphere.ai.AiModelState
import com.sphere.audioeditor.audio.PlaybackState
import com.sphere.audioeditor.project.CustomEffectPresetEntity
import com.sphere.audioeditor.ui.SphereUiState
import com.sphere.audioeditor.ui.SphereViewModel
import com.sphere.audioeditor.ui.components.DawSliderRow
import com.sphere.audioeditor.ui.components.MetersSummaryStrip
import com.sphere.audioeditor.ui.components.SpectrumAnalyzerCanvas
import com.sphere.audioeditor.ui.theme.SphereColors
import com.sphere.dsp.AudioAnalysisSnapshot
import com.sphere.dsp.DistortionType
import com.sphere.dsp.EffectNode
import com.sphere.dsp.EffectType
import com.sphere.dsp.EffectsChainProcessor
import com.sphere.dsp.EqPresets
import com.sphere.dsp.TenBandEqConfig
import com.sphere.dsp.ThirtyOneBandEqConfig

@Composable
fun EffectsAndAiScreen(
    uiState: SphereUiState,
    playbackState: PlaybackState,
    liveAnalysis: AudioAnalysisSnapshot,
    aiModels: List<AiModelInfo>,
    customPresets: List<CustomEffectPresetEntity>,
    vm: SphereViewModel
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }
    var aiStrength by remember { mutableFloatStateOf(0.90f) }

    val activeTrack = uiState.activeTrack
    val chain = activeTrack?.effectChain.orEmpty()

    Column(Modifier.fillMaxSize()) {
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = SphereColors.SurfaceDark,
            contentColor = MaterialTheme.colorScheme.primary
        ) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Effect Chain (${chain.size})", fontSize = 12.sp) })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("AI Voice Studio", fontSize = 12.sp) })
            Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Meters & FFT", fontSize = 12.sp) })
        }

        when (selectedTab) {
            0 -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Action Bar: Preview, Apply, Add, Save Preset, Reset
                    item {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    vm.bindPlaybackEngine(multitrack = false)
                                    vm.playback.togglePlayPause()
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Icon(if (playbackState.isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (playbackState.isPlaying) "Stop" else "Preview", fontSize = 11.sp)
                            }
                            Button(
                                onClick = { vm.renderEffectsChainToClip() },
                                enabled = uiState.activeClip != null && chain.any { it.enabled },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Apply FX", fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = { showAddDialog = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("Add", fontSize = 11.sp)
                            }
                        }

                        Spacer(Modifier.height(6.dp))
                        // Presets Strip
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            EffectsChainProcessor.defaultChainPresets.forEach { preset ->
                                FilterChip(
                                    selected = false,
                                    onClick = { vm.applyEffectChainPreset(preset.nodes, preset.name) },
                                    label = { Text(preset.name, fontSize = 10.sp) }
                                )
                            }
                            customPresets.forEach { cp ->
                                FilterChip(
                                    selected = false,
                                    onClick = { vm.applyEffectChainPreset(vm.repo.decodeEffectPreset(cp.chainJson), cp.name) },
                                    label = { Text("★ ${cp.name}", fontSize = 10.sp) }
                                )
                            }
                            IconButton(onClick = {
                                presetName = "My Chain"
                                showSavePresetDialog = true
                            }) {
                                Icon(Icons.Default.Save, contentDescription = "Save Preset", tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = { vm.resetEffectChain() }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Reset Chain", tint = SphereColors.TextSecondary)
                            }
                        }
                    }

                    if (chain.isEmpty()) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                                border = BorderStroke(1.dp, SphereColors.BorderSubtle)
                            ) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text("Effect Chain is Empty", color = SphereColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                    Text("Tap + Add to insert EQ, Dynamics, Reverb, Delay, Pitch/Tempo, or Audio Cleaning modules.", color = SphereColors.TextMuted, fontSize = 11.sp)
                                }
                            }
                        }
                    } else {
                        itemsIndexed(chain, key = { _, node -> node.id }) { index, node ->
                            EffectNodeCard(
                                node = node,
                                canMoveUp = index > 0,
                                canMoveDown = index < chain.lastIndex,
                                onUpdate = { vm.updateEffectNode(it) },
                                onMoveUp = { vm.moveEffectNode(index, -1) },
                                onMoveDown = { vm.moveEffectNode(index, +1) },
                                onDelete = { vm.removeEffectNode(node.id) }
                            )
                        }
                    }
                }
            }

            // TAB 1: GENUINE AI VOICE STUDIO
            1 -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF10192D)),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(8.dp))
                                    Text("ON-DEVICE NEURAL VOICE STUDIO", fontWeight = FontWeight.Bold, color = SphereColors.TextPrimary, fontSize = 14.sp)
                                }
                                Text(
                                    "Powered by real ONNX Runtime neural models — never disguised EQ or filters.",
                                    color = SphereColors.TextSecondary,
                                    fontSize = 11.sp
                                )
                                DawSliderRow(
                                    label = "GTCRN Neural Suppression / Clarity Blend",
                                    value = aiStrength,
                                    range = 0.1f..1.0f,
                                    valueLabel = "${(aiStrength * 100).toInt()}%",
                                    onValueChange = { aiStrength = it }
                                )
                                Button(
                                    onClick = { vm.runAiVoiceEnhancement(aiStrength) },
                                    enabled = uiState.activeClip != null && !uiState.isBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Enhance Voice & Suppress Noise (GTCRN Offline)")
                                }
                            }
                        }
                    }

                    // Stem Separation & Neural De-Reverb Actions
                    val vocalModelReady = aiModels.firstOrNull { it.spec.id == AiModelRegistry.MODEL_UVR_VOCAL }?.state == AiModelState.DOWNLOADED_READY
                    val dereverbModelReady = aiModels.firstOrNull { it.spec.id == AiModelRegistry.MODEL_UVR_DEREVERB }?.state == AiModelState.DOWNLOADED_READY

                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                            border = BorderStroke(1.dp, SphereColors.VioletAccent.copy(alpha = 0.5f))
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("DEEP LEARNING STEM SEPARATION & RESTORATION", color = SphereColors.VioletAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Button(
                                    onClick = { vm.runAiVocalSeparation() },
                                    enabled = vocalModelReady && uiState.activeClip != null && !uiState.isBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        if (vocalModelReady) "Separate Vocals & Instrumentals (UVR-MDX-NET)"
                                        else "Download UVR Vocal Model Below to Separate Stems"
                                    )
                                }
                                Button(
                                    onClick = { vm.runAiNeuralDeReverb() },
                                    enabled = dereverbModelReady && uiState.activeClip != null && !uiState.isBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        if (dereverbModelReady) "AI Neural De-Reverb (FoxJoy MDX-Net)"
                                        else "Download FoxJoy De-Reverb Model Below"
                                    )
                                }
                            }
                        }
                    }

                    // Model Registry & Requirements Cards
                    item {
                        Text("AI MODEL REGISTRY & HARDWARE REQUIREMENTS", color = SphereColors.TextSecondary, style = MaterialTheme.typography.titleSmall)
                    }
                    itemsIndexed(aiModels, key = { _, m -> m.spec.id }) { _, info ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                            border = BorderStroke(1.dp, SphereColors.BorderSubtle)
                        ) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(info.spec.name, color = SphereColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Surface(
                                        color = when (info.state) {
                                            AiModelState.BUNDLED_READY, AiModelState.DOWNLOADED_READY -> SphereColors.EmeraldMeter.copy(alpha = 0.2f)
                                            AiModelState.DOWNLOADING -> SphereColors.AmberWarn.copy(alpha = 0.2f)
                                            else -> SphereColors.SurfaceCard
                                        },
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            when (info.state) {
                                                AiModelState.BUNDLED_READY -> "BUNDLED OFFLINE"
                                                AiModelState.DOWNLOADED_READY -> "READY"
                                                AiModelState.DOWNLOADING -> "DOWNLOADING"
                                                AiModelState.NOT_DOWNLOADED -> "${info.spec.sizeBytes / (1024 * 1024)} MB"
                                                AiModelState.ERROR -> "ERROR"
                                            },
                                            color = SphereColors.TextPrimary,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                Text(info.spec.architecture, color = MaterialTheme.colorScheme.primary, fontSize = 11.sp)
                                Text(
                                    "License: ${info.spec.license} • Min RAM: ${info.spec.minRamMb} MB • SR: ${info.spec.sampleRateHz} Hz",
                                    color = SphereColors.TextMuted,
                                    fontSize = 10.sp
                                )
                                Text(info.spec.notes, color = SphereColors.TextSecondary, fontSize = 11.sp)

                                if (info.state == AiModelState.DOWNLOADING) {
                                    LinearProgressIndicator(progress = { info.downloadProgress }, modifier = Modifier.fillMaxWidth())
                                } else if (info.state == AiModelState.NOT_DOWNLOADED || info.state == AiModelState.ERROR) {
                                    info.errorMessage?.let { Text(it, color = SphereColors.RoseClip, fontSize = 11.sp) }
                                    OutlinedButton(onClick = { vm.downloadAiModel(info.spec.id) }) {
                                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Download Model (${info.spec.sizeBytes / (1024 * 1024)} MB)")
                                    }
                                } else if (info.state == AiModelState.DOWNLOADED_READY) {
                                    TextButton(onClick = { vm.aiManager.deleteDownloadedModel(info.spec.id) }) {
                                        Text("Delete Cached Model", color = SphereColors.TextMuted, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // TAB 2: METERS & REAL-TIME SPECTRUM ANALYZER
            else -> {
                val snap = if (playbackState.isPlaying) liveAnalysis else uiState.staticAnalysis
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        SpectrumAnalyzerCanvas(snapshot = snap)
                    }
                    item {
                        MetersSummaryStrip(snapshot = snap)
                    }
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                            border = BorderStroke(1.dp, SphereColors.BorderSubtle)
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("DETAILED LOUDNESS & FREQUENCY ANALYSIS", color = SphereColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                AnalysisRow("LUFS Momentary (400ms)", "${"%.1f".format(snap.lufsMomentary)} LUFS")
                                AnalysisRow("LUFS Short-Term (3s)", "${"%.1f".format(snap.lufsShortTerm)} LUFS")
                                AnalysisRow("LUFS Integrated (Gated)", "${"%.1f".format(snap.lufsIntegrated)} LUFS")
                                AnalysisRow("4x Oversampled True Peak", "${"%.2f".format(snap.truePeakDb)} dBTP")
                                AnalysisRow("Sample Peak / RMS", "${"%.2f".format(snap.peakDb)} / ${"%.2f".format(snap.rmsDb)} dBFS")
                                AnalysisRow("Dominant Spectral Frequency", "${"%.1f".format(snap.dominantFreqHz)} Hz")
                                AnalysisRow("Clipped Samples (>= 0 dBFS)", "${snap.clippedSamples}")
                                Spacer(Modifier.height(6.dp))
                                Button(onClick = { vm.updateStaticAnalysis() }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Re-Analyze Current Audio Clip")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            containerColor = SphereColors.SurfaceElevated,
            title = { Text("Add Audio Effect") },
            text = {
                LazyColumn(Modifier.height(360.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(EffectType.entries) { _, eff ->
                        Surface(
                            color = SphereColors.SurfaceCard,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(eff.displayName, color = SphereColors.TextPrimary, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                    Text(eff.category, color = SphereColors.TextMuted, fontSize = 10.sp)
                                }
                                TextButton(onClick = {
                                    vm.addEffectNode(eff)
                                    showAddDialog = false
                                }) { Text("Add") }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("Close") }
            }
        )
    }

    if (showSavePresetDialog) {
        AlertDialog(
            onDismissRequest = { showSavePresetDialog = false },
            containerColor = SphereColors.SurfaceElevated,
            title = { Text("Save Effect Chain Preset") },
            text = {
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { presetName = it },
                    label = { Text("Preset Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    vm.saveCustomEffectPreset(presetName)
                    showSavePresetDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showSavePresetDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun AnalysisRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = SphereColors.TextSecondary, fontSize = 12.sp)
        Text(value, color = MaterialTheme.colorScheme.primary, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
    }
}

@Composable
private fun EffectNodeCard(
    node: EffectNode,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onUpdate: (EffectNode) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
        border = BorderStroke(1.dp, if (node.enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else SphereColors.BorderSubtle)
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Switch(checked = node.enabled, onCheckedChange = { onUpdate(node.copy(enabled = it)) })
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(node.type.displayName, color = SphereColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(node.type.category, color = SphereColors.TextMuted, fontSize = 10.sp)
                    }
                }
                Row {
                    IconButton(onClick = onMoveUp, enabled = canMoveUp, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.ArrowUpward, contentDescription = "Move up", modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onMoveDown, enabled = canMoveDown, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.ArrowDownward, contentDescription = "Move down", modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "Remove", tint = SphereColors.RoseClip, modifier = Modifier.size(16.dp))
                    }
                }
            }

            DawSliderRow(
                label = "Wet / Dry Mix",
                value = node.wetDry,
                range = 0f..1f,
                valueLabel = "${(node.wetDry * 100).toInt()}%",
                onValueChange = { onUpdate(node.copy(wetDry = it)) }
            )

            // Specific DSP Controls per EffectType
            when (node.type) {
                EffectType.EQ_10_BAND -> {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        EqPresets.tenBandPresets.forEach { (name, gains) ->
                            FilterChip(
                                selected = false,
                                onClick = { onUpdate(node.copy(tenBandEq = node.tenBandEq.copy(gainsDb = gains))) },
                                label = { Text(name, fontSize = 10.sp) }
                            )
                        }
                    }
                    TenBandEqConfig.LABELS.forEachIndexed { idx, lbl ->
                        val g = node.tenBandEq.gainsDb.getOrElse(idx) { 0f }
                        DawSliderRow(
                            label = "$lbl Hz",
                            value = g,
                            range = -18f..18f,
                            valueLabel = "${"%+.1f".format(g)} dB",
                            onValueChange = { newG ->
                                val list = node.tenBandEq.gainsDb.toMutableList()
                                while (list.size < 10) list.add(0f)
                                list[idx] = newG
                                onUpdate(node.copy(tenBandEq = node.tenBandEq.copy(gainsDb = list)))
                            }
                        )
                    }
                }
                EffectType.EQ_31_BAND -> {
                    var bandPage by remember { mutableIntStateOf(0) }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Low (20-160)", "Mid (200-1.6k)", "High (2k-20k)").forEachIndexed { idx, title ->
                            FilterChip(selected = bandPage == idx, onClick = { bandPage = idx }, label = { Text(title, fontSize = 10.sp) })
                        }
                    }
                    val startIdx = bandPage * 10
                    val endIdx = minOf(31, if (bandPage == 2) 31 else startIdx + 10)
                    for (idx in startIdx until endIdx) {
                        val f = ThirtyOneBandEqConfig.FREQUENCIES[idx]
                        val g = node.thirtyOneBandEq.gainsDb.getOrElse(idx) { 0f }
                        DawSliderRow(
                            label = "${f.toInt()} Hz",
                            value = g,
                            range = -18f..18f,
                            valueLabel = "${"%+.1f".format(g)} dB",
                            onValueChange = { newG ->
                                val list = node.thirtyOneBandEq.gainsDb.toMutableList()
                                while (list.size < 31) list.add(0f)
                                list[idx] = newG
                                onUpdate(node.copy(thirtyOneBandEq = node.thirtyOneBandEq.copy(gainsDb = list)))
                            }
                        )
                    }
                }
                EffectType.EQ_PARAMETRIC -> {
                    node.parametricEq.bands.forEachIndexed { idx, band ->
                        Text("Band ${idx + 1} (${band.type.name})", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        DawSliderRow("Freq", band.freqHz, 20f..16000f, "${band.freqHz.toInt()} Hz", { f ->
                            val updated = node.parametricEq.bands.mapIndexed { i, b -> if (i == idx) b.copy(freqHz = f, enabled = true) else b }
                            onUpdate(node.copy(parametricEq = node.parametricEq.copy(bands = updated)))
                        })
                        DawSliderRow("Gain", band.gainDb, -18f..18f, "${"%+.1f".format(band.gainDb)} dB", { g ->
                            val updated = node.parametricEq.bands.mapIndexed { i, b -> if (i == idx) b.copy(gainDb = g, enabled = true) else b }
                            onUpdate(node.copy(parametricEq = node.parametricEq.copy(bands = updated)))
                        })
                        DawSliderRow("Q", band.q, 0.3f..10f, "${"%.2f".format(band.q)}", { q ->
                            val updated = node.parametricEq.bands.mapIndexed { i, b -> if (i == idx) b.copy(q = q) else b }
                            onUpdate(node.copy(parametricEq = node.parametricEq.copy(bands = updated)))
                        })
                    }
                }
                EffectType.COMPRESSOR -> {
                    DawSliderRow("Threshold", node.compressor.thresholdDb, -48f..0f, "${"%.1f".format(node.compressor.thresholdDb)} dB", {
                        onUpdate(node.copy(compressor = node.compressor.copy(thresholdDb = it)))
                    })
                    DawSliderRow("Ratio", node.compressor.ratio, 1f..20f, "${"%.1f".format(node.compressor.ratio)}:1", {
                        onUpdate(node.copy(compressor = node.compressor.copy(ratio = it)))
                    })
                    DawSliderRow("Attack", node.compressor.attackMs, 0.5f..80f, "${"%.1f".format(node.compressor.attackMs)} ms", {
                        onUpdate(node.copy(compressor = node.compressor.copy(attackMs = it)))
                    })
                    DawSliderRow("Makeup Gain", node.compressor.makeupGainDb, 0f..18f, "+${"%.1f".format(node.compressor.makeupGainDb)} dB", {
                        onUpdate(node.copy(compressor = node.compressor.copy(makeupGainDb = it)))
                    })
                }
                EffectType.LIMITER -> {
                    DawSliderRow("True Peak Ceiling", node.limiter.ceilingDb, -12f..0f, "${"%.1f".format(node.limiter.ceilingDb)} dB", {
                        onUpdate(node.copy(limiter = node.limiter.copy(ceilingDb = it)))
                    })
                    DawSliderRow("Release", node.limiter.releaseMs, 10f..250f, "${"%.0f".format(node.limiter.releaseMs)} ms", {
                        onUpdate(node.copy(limiter = node.limiter.copy(releaseMs = it)))
                    })
                }
                EffectType.NOISE_GATE -> {
                    DawSliderRow("Threshold", node.noiseGate.thresholdDb, -70f..-10f, "${"%.0f".format(node.noiseGate.thresholdDb)} dB", {
                        onUpdate(node.copy(noiseGate = node.noiseGate.copy(thresholdDb = it)))
                    })
                    DawSliderRow("Hold", node.noiseGate.holdMs, 0f..300f, "${"%.0f".format(node.noiseGate.holdMs)} ms", {
                        onUpdate(node.copy(noiseGate = node.noiseGate.copy(holdMs = it)))
                    })
                }
                EffectType.EXPANDER -> {
                    DawSliderRow("Threshold", node.expander.thresholdDb, -60f..-10f, "${"%.0f".format(node.expander.thresholdDb)} dB", {
                        onUpdate(node.copy(expander = node.expander.copy(thresholdDb = it)))
                    })
                    DawSliderRow("Ratio", node.expander.ratio, 1f..6f, "${"%.1f".format(node.expander.ratio)}:1", {
                        onUpdate(node.copy(expander = node.expander.copy(ratio = it)))
                    })
                }
                EffectType.MULTIBAND_COMP -> {
                    DawSliderRow("Low Crossover", node.multibandComp.lowCrossoverHz, 80f..500f, "${node.multibandComp.lowCrossoverHz.toInt()} Hz", {
                        onUpdate(node.copy(multibandComp = node.multibandComp.copy(lowCrossoverHz = it)))
                    })
                    DawSliderRow("High Crossover", node.multibandComp.highCrossoverHz, 1200f..6000f, "${node.multibandComp.highCrossoverHz.toInt()} Hz", {
                        onUpdate(node.copy(multibandComp = node.multibandComp.copy(highCrossoverHz = it)))
                    })
                }
                EffectType.REVERB -> {
                    DawSliderRow("Room Size", node.reverb.roomSize, 0.05f..1f, "${(node.reverb.roomSize * 100).toInt()}%", {
                        onUpdate(node.copy(reverb = node.reverb.copy(roomSize = it)))
                    })
                    DawSliderRow("Damping", node.reverb.damping, 0f..0.95f, "${(node.reverb.damping * 100).toInt()}%", {
                        onUpdate(node.copy(reverb = node.reverb.copy(damping = it)))
                    })
                    DawSliderRow("Pre-Delay", node.reverb.preDelayMs, 0f..150f, "${"%.0f".format(node.reverb.preDelayMs)} ms", {
                        onUpdate(node.copy(reverb = node.reverb.copy(preDelayMs = it)))
                    })
                }
                EffectType.DELAY -> {
                    DawSliderRow("Delay Time", node.delay.delayMs, 20f..1200f, "${"%.0f".format(node.delay.delayMs)} ms", {
                        onUpdate(node.copy(delay = node.delay.copy(delayMs = it)))
                    })
                    DawSliderRow("Feedback", node.delay.feedback, 0f..0.88f, "${(node.delay.feedback * 100).toInt()}%", {
                        onUpdate(node.copy(delay = node.delay.copy(feedback = it)))
                    })
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Ping-Pong Stereo", fontSize = 12.sp, color = SphereColors.TextSecondary)
                        Switch(checked = node.delay.pingPong, onCheckedChange = {
                            onUpdate(node.copy(delay = node.delay.copy(pingPong = it)))
                        })
                    }
                }
                EffectType.CHORUS -> {
                    DawSliderRow("Rate", node.chorus.rateHz, 0.1f..5f, "${"%.2f".format(node.chorus.rateHz)} Hz", {
                        onUpdate(node.copy(chorus = node.chorus.copy(rateHz = it)))
                    })
                    DawSliderRow("Depth", node.chorus.depthMs, 0.5f..12f, "${"%.1f".format(node.chorus.depthMs)} ms", {
                        onUpdate(node.copy(chorus = node.chorus.copy(depthMs = it)))
                    })
                }
                EffectType.FLANGER -> {
                    DawSliderRow("Rate", node.flanger.rateHz, 0.1f..4f, "${"%.2f".format(node.flanger.rateHz)} Hz", {
                        onUpdate(node.copy(flanger = node.flanger.copy(rateHz = it)))
                    })
                    DawSliderRow("Feedback", node.flanger.feedback, -0.8f..0.8f, "${(node.flanger.feedback * 100).toInt()}%", {
                        onUpdate(node.copy(flanger = node.flanger.copy(feedback = it)))
                    })
                }
                EffectType.DISTORTION -> {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DistortionType.entries.forEach { t ->
                            FilterChip(
                                selected = node.distortion.type == t,
                                onClick = { onUpdate(node.copy(distortion = node.distortion.copy(type = t))) },
                                label = { Text(t.name, fontSize = 10.sp) }
                            )
                        }
                    }
                    DawSliderRow("Drive", node.distortion.drive, 1f..20f, "${"%.1f".format(node.distortion.drive)}x", {
                        onUpdate(node.copy(distortion = node.distortion.copy(drive = it)))
                    })
                    DawSliderRow("Tone Cutoff", node.distortion.toneHz, 800f..14000f, "${node.distortion.toneHz.toInt()} Hz", {
                        onUpdate(node.copy(distortion = node.distortion.copy(toneHz = it)))
                    })
                }
                EffectType.STEREO_WIDTH -> {
                    DawSliderRow("Stereo Width", node.stereo.width, 0f..2f, "${(node.stereo.width * 100).toInt()}%", {
                        onUpdate(node.copy(stereo = node.stereo.copy(width = it)))
                    })
                    DawSliderRow("Pan", node.stereo.pan, -1f..1f, "${"%.2f".format(node.stereo.pan)}", {
                        onUpdate(node.copy(stereo = node.stereo.copy(pan = it)))
                    })
                }
                EffectType.PITCH_SHIFT -> {
                    DawSliderRow("Pitch Semitones", node.pitchTempo.pitchSemitones, -12f..12f, "${"%+.1f".format(node.pitchTempo.pitchSemitones)} st", {
                        onUpdate(node.copy(pitchTempo = node.pitchTempo.copy(pitchSemitones = it)))
                    })
                }
                EffectType.TEMPO_STRETCH -> {
                    DawSliderRow("Tempo Factor (Pitch Preserved)", node.pitchTempo.tempoFactor, 0.5f..2.0f, "${"%.2f".format(node.pitchTempo.tempoFactor)}x", {
                        onUpdate(node.copy(pitchTempo = node.pitchTempo.copy(tempoFactor = it)))
                    })
                }
                EffectType.NORMALIZE -> {
                    DawSliderRow("Peak Target", node.normalizeTargetDb, -12f..0f, "${"%.1f".format(node.normalizeTargetDb)} dBFS", {
                        onUpdate(node.copy(normalizeTargetDb = it))
                    })
                }
                EffectType.NOISE_REDUCTION -> {
                    DawSliderRow("Reduction", node.noiseReduction.reductionAmount, 0f..1f, "${(node.noiseReduction.reductionAmount * 100).toInt()}%", {
                        onUpdate(node.copy(noiseReduction = node.noiseReduction.copy(reductionAmount = it)))
                    })
                    DawSliderRow("Sensitivity", node.noiseReduction.sensitivityDb, 0f..18f, "${"%.1f".format(node.noiseReduction.sensitivityDb)} dB", {
                        onUpdate(node.copy(noiseReduction = node.noiseReduction.copy(sensitivityDb = it)))
                    })
                }
                EffectType.HUM_REMOVAL -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(50f, 60f).forEach { hz ->
                            FilterChip(
                                selected = node.humRemoval.baseFreqHz == hz,
                                onClick = { onUpdate(node.copy(humRemoval = node.humRemoval.copy(baseFreqHz = hz))) },
                                label = { Text("${hz.toInt()} Hz Mains") }
                            )
                        }
                    }
                }
                EffectType.CLICK_REMOVAL -> {
                    DawSliderRow("Sensitivity", node.clickRemoval.sensitivity, 0.1f..1f, "${(node.clickRemoval.sensitivity * 100).toInt()}%", {
                        onUpdate(node.copy(clickRemoval = node.clickRemoval.copy(sensitivity = it)))
                    })
                }
                EffectType.POP_REDUCTION -> {
                    DawSliderRow("Plosive Sensitivity", node.popReduction.sensitivity, 0.1f..1f, "${(node.popReduction.sensitivity * 100).toInt()}%", {
                        onUpdate(node.copy(popReduction = node.popReduction.copy(sensitivity = it)))
                    })
                }
                EffectType.DE_ESSER -> {
                    DawSliderRow("Sibilance Freq", node.deEsser.freqHz, 3500f..10000f, "${node.deEsser.freqHz.toInt()} Hz", {
                        onUpdate(node.copy(deEsser = node.deEsser.copy(freqHz = it)))
                    })
                    DawSliderRow("Threshold", node.deEsser.thresholdDb, -40f..-6f, "${"%.0f".format(node.deEsser.thresholdDb)} dB", {
                        onUpdate(node.copy(deEsser = node.deEsser.copy(thresholdDb = it)))
                    })
                }
                EffectType.DE_REVERB -> {
                    DawSliderRow("Suppression Amount", node.deReverb.amount, 0f..1f, "${(node.deReverb.amount * 100).toInt()}%", {
                        onUpdate(node.copy(deReverb = node.deReverb.copy(amount = it)))
                    })
                }
            }
        }
    }
}
