package com.sphere.audioeditor.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sphere.audioeditor.audio.RecordingState
import com.sphere.audioeditor.audio.RecordingStatus
import com.sphere.audioeditor.ui.SphereUiState
import com.sphere.audioeditor.ui.SphereViewModel
import com.sphere.audioeditor.ui.theme.SphereColors
import com.sphere.audioeditor.ui.theme.formatTimeMs

@Composable
fun RecordingStudioScreen(
    uiState: SphereUiState,
    recordingState: RecordingState,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    vm: SphereViewModel
) {
    val supportedRates = remember { vm.recorder.supportedSampleRates() }
    var selectedSr by remember { mutableIntStateOf(uiState.settings.recordingSampleRate.takeIf { it in supportedRates } ?: supportedRates.last()) }
    var stereo by remember { mutableStateOf(uiState.settings.recordingStereo) }
    var monitoring by remember { mutableStateOf(uiState.settings.enableHeadphoneMonitor) }
    var overdub by remember { mutableStateOf(false) }
    var takeName by remember { mutableStateOf("Studio Take") }
    var podcastMode by remember { mutableStateOf(uiState.project?.isPodcastTemplate == true) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp),
        contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("RECORDING STUDIO", color = SphereColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("High-precision PCM microphone capture with pause/resume & overdub", color = SphereColors.TextMuted, fontSize = 11.sp)
        }

        if (!hasMicPermission) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF28121A)),
                    border = BorderStroke(1.dp, SphereColors.RoseClip)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Microphone Permission Required", color = SphereColors.TextPrimary, fontWeight = FontWeight.Bold)
                        Text("Grant RECORD_AUDIO permission to record voice, instruments, or podcast tracks.", color = SphereColors.TextSecondary, fontSize = 12.sp)
                        Button(onClick = onRequestMicPermission) {
                            Icon(Icons.Default.Mic, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Grant Microphone Access")
                        }
                    }
                }
            }
        }

        // Live Meter & Waveform Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                border = BorderStroke(1.dp, if (recordingState.status == RecordingStatus.RECORDING) SphereColors.RoseClip else SphereColors.BorderSubtle)
            ) {
                Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when (recordingState.status) {
                                RecordingStatus.IDLE -> "READY"
                                RecordingStatus.RECORDING -> "● RECORDING"
                                RecordingStatus.PAUSED -> "❚❚ PAUSED"
                            },
                            color = when (recordingState.status) {
                                RecordingStatus.IDLE -> SphereColors.TextSecondary
                                RecordingStatus.RECORDING -> SphereColors.RoseClip
                                RecordingStatus.PAUSED -> SphereColors.AmberWarn
                            },
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        )
                        Text(
                            text = "PEAK ${"%.1f".format(recordingState.livePeakDb)} dBFS" + if (recordingState.clipped) " [CLIP]" else "",
                            color = if (recordingState.clipped) SphereColors.RoseClip else SphereColors.EmeraldMeter,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = formatTimeMs(recordingState.durationMs),
                        color = SphereColors.TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 32.sp
                    )
                    Spacer(Modifier.height(12.dp))

                    // Live Scrolling Amplitude Bars
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(96.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF060910))
                            .border(1.dp, SphereColors.BorderSubtle, RoundedCornerShape(10.dp))
                            .padding(6.dp)
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val bars = recordingState.liveWaveformTail
                            if (bars.isEmpty()) return@Canvas
                            val w = size.width
                            val h = size.height
                            val midY = h * 0.5f
                            val step = w / 100f
                            bars.forEachIndexed { idx, amp ->
                                val barH = (amp.coerceIn(0.02f, 1f) * h * 0.9f)
                                val x = idx * step
                                val col = if (amp > 0.95f) SphereColors.RoseClip else SphereColors.CyanAccent
                                drawRect(
                                    color = col,
                                    topLeft = Offset(x, midY - barH * 0.5f),
                                    size = Size((step * 0.72f).coerceAtLeast(2f), barH)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    // Transport Controls for Recording
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (recordingState.status == RecordingStatus.IDLE) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(SphereColors.RoseClip)
                                    .clickable(enabled = hasMicPermission) {
                                        vm.startRecording(selectedSr, stereo, monitoring, overdub)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.FiberManualRecord, contentDescription = "Start Recording", tint = Color.White, modifier = Modifier.size(30.dp))
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    if (recordingState.status == RecordingStatus.RECORDING) vm.recorder.pauseRecording()
                                    else vm.recorder.resumeRecording()
                                },
                                modifier = Modifier.height(48.dp)
                            ) {
                                Icon(
                                    if (recordingState.status == RecordingStatus.RECORDING) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = "Pause or Resume"
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (recordingState.status == RecordingStatus.RECORDING) "Pause" else "Resume")
                            }
                            Button(
                                onClick = { vm.stopRecordingAndCommit(takeName.ifBlank { "Mic Take" }) },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = "Stop & Save", tint = Color.Black)
                                Spacer(Modifier.width(4.dp))
                                Text("Finish Take", color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    recordingState.errorMessage?.let { err ->
                        Spacer(Modifier.height(8.dp))
                        Text(err, color = SphereColors.RoseClip, fontSize = 12.sp)
                    }
                }
            }
        }

        // Recording Configuration
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                border = BorderStroke(1.dp, SphereColors.BorderSubtle)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = takeName,
                        onValueChange = { takeName = it },
                        label = { Text("Take / Clip Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text("Sample Rate & Quality", color = SphereColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        supportedRates.forEach { sr ->
                            FilterChip(
                                selected = selectedSr == sr,
                                onClick = { if (recordingState.status == RecordingStatus.IDLE) selectedSr = sr },
                                label = { Text("${sr / 1000.0}k", fontSize = 11.sp) }
                            )
                        }
                    }

                    Text("Channels", color = SphereColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !stereo,
                            onClick = { if (recordingState.status == RecordingStatus.IDLE) stereo = false },
                            label = { Text("Mono (Voice/Podcast)") }
                        )
                        FilterChip(
                            selected = stereo,
                            onClick = { if (recordingState.status == RecordingStatus.IDLE) stereo = true },
                            label = { Text("Stereo") }
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Headphones, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Live Input Monitoring", color = SphereColors.TextPrimary, fontSize = 13.sp)
                            }
                            Text("Use wired headphones to prevent speaker feedback", color = SphereColors.TextMuted, fontSize = 10.sp)
                        }
                        Switch(
                            checked = monitoring,
                            onCheckedChange = {
                                monitoring = it
                                vm.recorder.toggleMonitoring(it)
                            }
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Overdub with Backing Tracks", color = SphereColors.TextPrimary, fontSize = 13.sp)
                            Text("Plays existing project tracks while recording", color = SphereColors.TextMuted, fontSize = 10.sp)
                        }
                        Switch(checked = overdub, onCheckedChange = { overdub = it })
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Podcast Recording Mode", color = SphereColors.TextPrimary, fontSize = 13.sp)
                            Text("Optimize for voice clarity + quick AI cleanup after take", color = SphereColors.TextMuted, fontSize = 10.sp)
                        }
                        Switch(checked = podcastMode, onCheckedChange = { podcastMode = it })
                    }
                }
            }
        }
    }
}
