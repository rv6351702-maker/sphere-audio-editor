package com.sphere.audioeditor.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sphere.audioeditor.audio.PlaybackState
import com.sphere.audioeditor.ui.SphereUiState
import com.sphere.audioeditor.ui.SphereViewModel
import com.sphere.audioeditor.ui.components.DawSliderRow
import com.sphere.audioeditor.ui.components.MetersSummaryStrip
import com.sphere.audioeditor.ui.components.TransportBar
import com.sphere.audioeditor.ui.components.WaveformEditorCanvas
import com.sphere.audioeditor.ui.theme.SphereColors
import com.sphere.audioeditor.ui.theme.formatFramesTime
import com.sphere.dsp.AudioAnalysisSnapshot

@Composable
fun AudioEditorScreen(
    uiState: SphereUiState,
    playbackState: PlaybackState,
    liveAnalysis: AudioAnalysisSnapshot,
    vm: SphereViewModel,
    onImportAudio: () -> Unit
) {
    val clip = uiState.activeClip
    val project = uiState.project
    var silenceThreshDb by remember { mutableFloatStateOf(-42f) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Top Header + Undo/Redo + Import
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        clip?.name ?: "No Audio Clip Selected",
                        color = SphereColors.TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        if (clip != null) "${clip.sampleRate} Hz • ${if (clip.channels == 1) "Mono" else "Stereo"} • ${formatFramesTime(clip.lengthFrames, clip.sampleRate)}"
                        else "Import or record an audio clip to edit",
                        color = SphereColors.TextMuted,
                        fontSize = 11.sp
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { vm.undo() }, enabled = uiState.canUndo) {
                        Icon(
                            Icons.AutoMirrored.Filled.Undo,
                            contentDescription = "Undo",
                            tint = if (uiState.canUndo) MaterialTheme.colorScheme.primary else SphereColors.TextMuted
                        )
                    }
                    IconButton(onClick = { vm.redo() }, enabled = uiState.canRedo) {
                        Icon(
                            Icons.AutoMirrored.Filled.Redo,
                            contentDescription = "Redo",
                            tint = if (uiState.canRedo) MaterialTheme.colorScheme.primary else SphereColors.TextMuted
                        )
                    }
                    OutlinedButton(onClick = onImportAudio, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Icon(Icons.Default.AudioFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Import", fontSize = 12.sp)
                    }
                }
            }
        }

        // Clip selector chips if track has multiple clips
        val clips = uiState.activeTrack?.clips.orEmpty()
        if (clips.size > 1) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    clips.forEach { c ->
                        FilterChip(
                            selected = c.id == clip?.id,
                            onClick = { vm.selectClip(uiState.activeTrack!!.id, c.id) },
                            label = { Text(c.name, fontSize = 11.sp) }
                        )
                    }
                }
            }
        }

        // Waveform Editor Canvas
        item {
            WaveformEditorCanvas(
                pyramid = uiState.activeWaveform,
                playheadFrame = playbackState.positionFrame,
                selectionStartFrame = uiState.selectionStartFrame,
                selectionEndFrame = uiState.selectionEndFrame,
                zoomLevel = uiState.zoomLevel,
                scrollOffsetRatio = uiState.scrollOffsetRatio,
                markers = project?.markers.orEmpty(),
                regions = project?.regions.orEmpty(),
                smartIntervals = uiState.smartPreview?.intervals.orEmpty(),
                beatFrames = uiState.smartPreview?.beatFrames.orEmpty(),
                beatGridEnabled = project?.beatGridEnabled == true,
                bpm = project?.bpm ?: 120f,
                onSeekFrame = { vm.playback.seekTo(it) },
                onSelectionDrag = { s, e -> vm.setSelectionRange(s, e) },
                onScrollDelta = { delta ->
                    vm.setZoomAndScroll(uiState.zoomLevel, uiState.scrollOffsetRatio + delta)
                }
            )
        }

        // Zoom & Scroll & Selection readout
        if (clip != null) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                    border = BorderStroke(1.dp, SphereColors.BorderSubtle)
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                "SEL: ${formatFramesTime(uiState.selectionStartFrame, clip.sampleRate)} → ${formatFramesTime(uiState.selectionEndFrame, clip.sampleRate)}",
                                color = MaterialTheme.colorScheme.primary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                            Text(
                                "Zoom ${"%.1f".format(uiState.zoomLevel)}x",
                                color = SphereColors.TextSecondary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Zoom", fontSize = 10.sp, color = SphereColors.TextMuted)
                            Slider(
                                value = uiState.zoomLevel,
                                onValueChange = { vm.setZoomAndScroll(it, uiState.scrollOffsetRatio) },
                                valueRange = 1f..32f,
                                modifier = Modifier.weight(1f).height(24.dp)
                            )
                            if (uiState.zoomLevel > 1.05f) {
                                Text("Pan", fontSize = 10.sp, color = SphereColors.TextMuted)
                                Slider(
                                    value = uiState.scrollOffsetRatio,
                                    onValueChange = { vm.setZoomAndScroll(uiState.zoomLevel, it) },
                                    valueRange = 0f..1f,
                                    modifier = Modifier.weight(1f).height(24.dp)
                                )
                            }
                            TextButton(onClick = { vm.selectAll() }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                                Icon(Icons.Default.SelectAll, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(2.dp))
                                Text("All", fontSize = 11.sp)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { vm.setSelectionRange(playbackState.positionFrame, uiState.selectionEndFrame.coerceAtLeast(playbackState.positionFrame)) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("Set Start [I]", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = { vm.setSelectionRange(uiState.selectionStartFrame.coerceAtMost(playbackState.positionFrame), playbackState.positionFrame) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("Set End [O]", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = { vm.addMarkerAtPlayhead("M") },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Default.BookmarkAdd, contentDescription = "Marker", modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
        }

        // Transport Bar
        item {
            TransportBar(
                playbackState = playbackState,
                onPlayPause = {
                    vm.bindPlaybackEngine(multitrack = false)
                    vm.playback.togglePlayPause()
                },
                onStop = { vm.playback.stop() },
                onSeekStart = { vm.playback.seekTo(0L) },
                onToggleLoop = { vm.toggleLoopSelection() },
                onCycleSpeed = {
                    val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
                    val curIdx = speeds.indexOfFirst { kotlin.math.abs(it - playbackState.speed) < 0.05f }
                    val next = speeds[(curIdx + 1) % speeds.size]
                    vm.playback.setSpeed(next)
                }
            )
        }

        // Live Meters Strip
        item {
            MetersSummaryStrip(if (playbackState.isPlaying) liveAnalysis else uiState.staticAnalysis)
        }

        // Editing Operations Toolbar (Cut, Copy, Paste, Delete, Trim, Split, Merge, Duplicate, Reverse, Fade In/Out, Silence)
        if (clip != null) {
            item {
                Text("EDITING OPERATIONS", color = SphereColors.TextSecondary, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EditorToolBtn(Icons.Default.ContentCut, "Cut", Modifier.weight(1f)) { vm.cutSelection() }
                        EditorToolBtn(Icons.Default.ContentCopy, "Copy", Modifier.weight(1f)) { vm.copySelection() }
                        EditorToolBtn(Icons.Default.ContentPaste, "Paste", Modifier.weight(1f)) { vm.pasteAtPlayhead() }
                        EditorToolBtn(Icons.Default.Delete, "Delete", Modifier.weight(1f)) { vm.deleteSelection() }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EditorToolBtn(Icons.Default.Crop, "Trim", Modifier.weight(1f)) { vm.trimToSelection() }
                        EditorToolBtn(Icons.Default.CallSplit, "Split", Modifier.weight(1f)) { vm.splitClipAtPlayhead() }
                        EditorToolBtn(Icons.Default.MergeType, "Merge", Modifier.weight(1f)) { vm.mergeClipsOnActiveTrack() }
                        EditorToolBtn(Icons.Default.FileCopy, "Dup", Modifier.weight(1f)) { vm.duplicateActiveClip() }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EditorToolBtn(Icons.Default.SwapHoriz, "Reverse", Modifier.weight(1f)) { vm.reverseSelection() }
                        EditorToolBtn(Icons.Default.GraphicEq, "Fade In", Modifier.weight(1f)) { vm.fadeSelection(true) }
                        EditorToolBtn(Icons.Default.GraphicEq, "Fade Out", Modifier.weight(1f)) { vm.fadeSelection(false) }
                        EditorToolBtn(Icons.Default.VolumeOff, "+1s Sil", Modifier.weight(1f)) { vm.insertSilence(1000L) }
                    }
                }
            }

            // Clip Gain & Region controls
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                    border = BorderStroke(1.dp, SphereColors.BorderSubtle)
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        DawSliderRow(
                            label = "Clip Gain",
                            value = clip.clipGainDb,
                            range = -24f..12f,
                            valueLabel = "${"%+.1f".format(clip.clipGainDb)} dB",
                            onValueChange = { vm.updateClipProperties(clip.id, gainDb = it) }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { vm.addRegionFromSelection("Region") },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Save Region", fontSize = 11.sp)
                            }
                            if (!project?.markers.isNullOrEmpty()) {
                                OutlinedButton(
                                    onClick = {
                                        val nextM = project!!.markers.firstOrNull { it.frame > playbackState.positionFrame }
                                            ?: project.markers.first()
                                        vm.playback.seekTo(nextM.frame)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Next Marker (${project!!.markers.size})", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }

            // Stage 3: Smart Editing Panel
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                    border = BorderStroke(1.dp, SphereColors.VioletAccent.copy(alpha = 0.45f))
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.AutoFixHigh, contentDescription = null, tint = SphereColors.VioletAccent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("SMART EDITING ASSISTANT", color = SphereColors.VioletAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                        DawSliderRow(
                            label = "Silence / Pause Threshold",
                            value = silenceThreshDb,
                            range = -60f..-20f,
                            valueLabel = "${"%.0f".format(silenceThreshDb)} dBFS",
                            onValueChange = { silenceThreshDb = it }
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { vm.previewSmartSilenceDetection(false, silenceThreshDb) },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                            ) { Text("Find Silences", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = { vm.previewSmartSilenceDetection(true, silenceThreshDb) },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                            ) { Text("Find Pauses", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = { vm.runSmartTrimPreview() },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                            ) { Text("Smart Trim", fontSize = 11.sp) }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { vm.detectBeatsAndUpdateGrid() },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                            ) { Text("Detect Tempo/Beats", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = { vm.detectRegionsAutomatically() },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                            ) { Text("Detect Regions", fontSize = 11.sp) }
                        }

                        // Preview detected intervals before destructive removal
                        uiState.smartPreview?.let { sp ->
                            Surface(
                                color = SphereColors.SurfaceDark,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, SphereColors.BorderSubtle)
                            ) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(sp.modeLabel, color = SphereColors.AmberWarn, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    sp.intervals.take(8).forEachIndexed { idx, iv ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { vm.toggleSmartIntervalSelection(idx) },
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Checkbox(
                                                checked = idx in sp.selectedForAction,
                                                onCheckedChange = { vm.toggleSmartIntervalSelection(idx) }
                                            )
                                            Text(
                                                "${iv.label}: ${iv.startMs}ms – ${iv.endMs}ms (${iv.durationMs}ms)",
                                                color = SphereColors.TextSecondary,
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                    }
                                    if (sp.intervals.isNotEmpty()) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(
                                                onClick = { vm.applySmartSilenceRemoval() },
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Remove Selected (${sp.selectedForAction.size})", fontSize = 11.sp)
                                            }
                                            OutlinedButton(onClick = { vm.dismissSmartPreview() }) {
                                                Text("Dismiss", fontSize = 11.sp)
                                            }
                                        }
                                    } else {
                                        OutlinedButton(onClick = { vm.dismissSmartPreview() }) {
                                            Text("Close", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorToolBtn(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() },
        color = SphereColors.SurfaceElevated,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, SphereColors.BorderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.height(3.dp))
            Text(label, color = SphereColors.TextPrimary, fontSize = 10.sp, maxLines = 1)
        }
    }
}
