package com.sphere.audioeditor.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AlignHorizontalLeft
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sphere.audioeditor.audio.PlaybackState
import com.sphere.audioeditor.project.TrackRole
import com.sphere.audioeditor.ui.DawSection
import com.sphere.audioeditor.ui.SphereUiState
import com.sphere.audioeditor.ui.SphereViewModel
import com.sphere.audioeditor.ui.components.DawSliderRow
import com.sphere.audioeditor.ui.components.TransportBar
import com.sphere.audioeditor.ui.theme.SphereColors
import com.sphere.audioeditor.ui.theme.formatFramesTime
import kotlin.math.max

@Composable
fun MultitrackStudioScreen(
    uiState: SphereUiState,
    playbackState: PlaybackState,
    vm: SphereViewModel,
    onImportNewTrack: () -> Unit
) {
    val project = uiState.project
    if (project == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No active session", color = SphereColors.TextSecondary)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { vm.createProject("Multitrack Session", podcastTemplate = false) }) {
                    Text("Create Multitrack Session")
                }
            }
        }
        return
    }

    val totalFrames = max(
        project.sampleRate * 10L,
        project.tracks.flatMap { it.clips }.maxOfOrNull { it.timelineStartFrame + it.lengthFrames } ?: 0L
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header Controls
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("MULTITRACK STUDIO", color = SphereColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("${project.tracks.size} Tracks • ${project.bpm} BPM • ${project.sampleRate} Hz", color = SphereColors.TextMuted, fontSize = 11.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { vm.addTrack() }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Track", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = onImportNewTrack, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Icon(Icons.Default.AudioFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Import", fontSize = 11.sp)
                    }
                }
            }
        }

        // Transport Bar (Multitrack Mixdown mode)
        item {
            TransportBar(
                playbackState = playbackState,
                onPlayPause = {
                    vm.togglePlaybackMode(true)
                    vm.playback.togglePlayPause()
                },
                onStop = { vm.playback.stop() },
                onSeekStart = { vm.playback.seekTo(0L) },
                onToggleLoop = { vm.toggleLoopSelection() },
                onCycleSpeed = {
                    val next = if (playbackState.speed < 1.25f) 1.5f else 1.0f
                    vm.playback.setSpeed(next)
                }
            )
        }

        // Beat Grid, Metronome, Podcast Balance & Group Tools
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                border = BorderStroke(1.dp, SphereColors.BorderSubtle)
            ) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.GridOn, contentDescription = null, tint = SphereColors.VioletAccent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Beat Grid", fontSize = 12.sp, color = SphereColors.TextSecondary)
                            Spacer(Modifier.width(6.dp))
                            Switch(
                                checked = project.beatGridEnabled,
                                onCheckedChange = { vm.toggleBeatGridAndMetronome(beatGrid = it) }
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Metronome", fontSize = 12.sp, color = SphereColors.TextSecondary)
                            Spacer(Modifier.width(6.dp))
                            Switch(
                                checked = project.metronomeEnabled,
                                onCheckedChange = { vm.toggleBeatGridAndMetronome(metronome = it) }
                            )
                        }
                    }
                    DawSliderRow(
                        label = "Project Tempo (BPM)",
                        value = project.bpm,
                        range = 50f..200f,
                        valueLabel = "${"%.1f".format(project.bpm)} BPM",
                        onValueChange = { vm.toggleBeatGridAndMetronome(bpm = it) }
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { vm.balancePodcastLevels() },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.Podcasts, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Podcast Balance", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { vm.smartAlignActiveClipToTrack1() },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.AlignHorizontalLeft, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Smart Align", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                val ids = project.tracks.map { it.id }
                                vm.createTrackGroup("Mix Bus", ids)
                            },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            Text("Group All", fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // Tracks List
        items(project.tracks, key = { it.id }) { track ->
            val isSelected = track.id == project.activeTrackId
            Card(
                colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                border = BorderStroke(
                    1.dp,
                    if (isSelected) MaterialTheme.colorScheme.primary else SphereColors.BorderSubtle
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // Track Header Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    track.clips.firstOrNull()?.let { vm.selectClip(track.id, it.id) }
                                }
                        ) {
                            Text(
                                track.name,
                                color = SphereColors.TextPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (track.role != TrackRole.STANDARD) {
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    color = SphereColors.VioletAccent.copy(alpha = 0.2f),
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Text(
                                        track.role.name.replace('_', ' '),
                                        color = SphereColors.VioletAccent,
                                        fontSize = 9.sp,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            if (track.effectChain.any { it.enabled }) {
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Text(
                                        "FX(${track.effectChain.count { it.enabled }})",
                                        color = MaterialTheme.colorScheme.primary,
                                        fontSize = 9.sp,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            MuteSoloButton("M", track.muted, SphereColors.AmberWarn) {
                                vm.updateTrackMix(track.id, muted = !track.muted)
                            }
                            MuteSoloButton("S", track.solo, MaterialTheme.colorScheme.primary) {
                                vm.updateTrackMix(track.id, solo = !track.solo)
                            }
                            IconButton(
                                onClick = { vm.deleteTrack(track.id) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete track", tint = SphereColors.TextMuted, modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    // Timeline Lane Canvas showing Clips + Automation + Playhead
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF070B12))
                            .border(1.dp, SphereColors.BorderSubtle, RoundedCornerShape(8.dp))
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height
                            val span = totalFrames.coerceAtLeast(1L).toFloat()

                            // Clips
                            for (clip in track.clips) {
                                val x0 = (clip.timelineStartFrame / span) * w
                                val cw = ((clip.lengthFrames / span) * w).coerceAtLeast(14f)
                                val color = Color(clip.colorHex)
                                drawRect(
                                    color = color.copy(alpha = 0.28f),
                                    topLeft = Offset(x0, 4f),
                                    size = Size(cw, h - 8f)
                                )
                                drawRect(
                                    color = color,
                                    topLeft = Offset(x0, 4f),
                                    size = Size(cw, 3f)
                                )
                            }

                            // Volume automation line
                            if (track.volumeAutomation.size >= 2) {
                                for (i in 0 until track.volumeAutomation.size - 1) {
                                    val a = track.volumeAutomation[i]
                                    val b = track.volumeAutomation[i + 1]
                                    val x0 = (a.frame / span) * w
                                    val x1 = (b.frame / span) * w
                                    val y0 = h * (1f - ((a.gainDb + 24f) / 36f).coerceIn(0.1f, 0.9f))
                                    val y1 = h * (1f - ((b.gainDb + 24f) / 36f).coerceIn(0.1f, 0.9f))
                                    drawLine(SphereColors.EmeraldMeter, Offset(x0, y0), Offset(x1, y1), strokeWidth = 2f)
                                }
                            }

                            // Playhead
                            val px = (playbackState.positionFrame / span) * w
                            drawLine(Color.White, Offset(px, 0f), Offset(px, h), strokeWidth = 2f)
                        }
                    }

                    // Clip selection & move / crossfade / automation controls
                    if (track.clips.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            track.clips.forEach { c ->
                                FilterChip(
                                    selected = c.id == project.activeClipId,
                                    onClick = { vm.selectClip(track.id, c.id) },
                                    label = {
                                        Text("${c.name} (${formatFramesTime(c.timelineStartFrame, c.sampleRate)})", fontSize = 10.sp)
                                    }
                                )
                            }
                        }

                        val activeTrackClip = track.clips.firstOrNull { it.id == project.activeClipId } ?: track.clips.first()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = { vm.moveClipTimelinePosition(track.id, activeTrackClip.id, -250L) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("-250ms", fontSize = 10.sp) }
                            OutlinedButton(
                                onClick = { vm.moveClipTimelinePosition(track.id, activeTrackClip.id, 250L) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("+250ms", fontSize = 10.sp) }
                            OutlinedButton(
                                onClick = {
                                    vm.selectClip(track.id, activeTrackClip.id)
                                    vm.duplicateActiveClip()
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.FileCopy, contentDescription = null, modifier = Modifier.size(12.dp))
                                Spacer(Modifier.width(2.dp))
                                Text("Dup", fontSize = 10.sp)
                            }
                            if (track.clips.size >= 2) {
                                OutlinedButton(
                                    onClick = { vm.applyCrossfadeOnTrack(track.id, 300L) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    modifier = Modifier.weight(1f)
                                ) { Text("X-Fade", fontSize = 10.sp) }
                            }
                        }
                    }

                    // Volume & Pan faders + Automation Pin
                    DawSliderRow(
                        label = "Track Volume",
                        value = track.volumeDb,
                        range = -48f..12f,
                        valueLabel = "${"%+.1f".format(track.volumeDb)} dB",
                        onValueChange = { vm.updateTrackMix(track.id, volumeDb = it) }
                    )
                    DawSliderRow(
                        label = "Stereo Pan",
                        value = track.pan,
                        range = -1f..1f,
                        valueLabel = when {
                            track.pan < -0.05f -> "L ${(-track.pan * 100).toInt()}%"
                            track.pan > 0.05f -> "R ${(track.pan * 100).toInt()}%"
                            else -> "Center"
                        },
                        onValueChange = { vm.updateTrackMix(track.id, pan = it) }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { vm.addAutomationPointAtPlayhead(track.id, track.volumeDb, track.pan) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Timeline, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Pin Vol/Pan Auto (${track.volumeAutomation.size})", fontSize = 10.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                track.clips.firstOrNull()?.let { vm.selectClip(track.id, it.id) }
                                vm.navigateTo(DawSection.EDITOR)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Default.GraphicEq, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Edit", fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MuteSoloButton(
    letter: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) activeColor.copy(alpha = 0.25f) else SphereColors.SurfaceCard)
            .border(1.dp, if (active) activeColor else SphereColors.BorderSubtle, RoundedCornerShape(6.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            letter,
            color = if (active) activeColor else SphereColors.TextSecondary,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp
        )
    }
}
