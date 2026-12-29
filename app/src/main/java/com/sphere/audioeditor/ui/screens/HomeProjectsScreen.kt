package com.sphere.audioeditor.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sphere.audioeditor.project.ProjectEntity
import com.sphere.audioeditor.ui.DawSection
import com.sphere.audioeditor.ui.SphereUiState
import com.sphere.audioeditor.ui.theme.SphereColors
import com.sphere.audioeditor.ui.theme.formatTimeMs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeProjectsScreen(
    uiState: SphereUiState,
    recentProjects: List<ProjectEntity>,
    onCreateProject: (name: String, podcast: Boolean) -> Unit,
    onOpenProject: (String, Boolean) -> Unit,
    onSaveProject: () -> Unit,
    onSaveProjectAs: (String) -> Unit,
    onDeleteProject: (String) -> Unit,
    onDismissRecovery: () -> Unit,
    onImportAudio: () -> Unit,
    onNavigate: (DawSection) -> Unit
) {
    var showNewDialog by remember { mutableStateOf(false) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("Studio Session") }
    var newIsPodcast by remember { mutableStateOf(false) }
    var saveAsName by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Brand Hero Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF0E1A2F), Color(0xFF15122B), Color(0xFF0D1B2A))
                        )
                    )
                    .padding(16.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "SPHERE AUDIO EDITOR",
                            color = SphereColors.TextPrimary,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp,
                            letterSpacing = 0.8.sp
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Mobile Digital Audio Workstation • Multitrack, DSP Mastering & On-Device ONNX AI",
                        color = SphereColors.TextSecondary,
                        style = MaterialTheme.typography.bodySmall
                    )
                    uiState.project?.let { active ->
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            color = Color(0xFF0B1220),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("ACTIVE SESSION", color = MaterialTheme.colorScheme.primary, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    Text(active.name, color = SphereColors.TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${active.tracks.size} track(s) • ${active.sampleRate} Hz", color = SphereColors.TextMuted, fontSize = 11.sp)
                                }
                                Row {
                                    IconButton(onClick = onSaveProject) {
                                        Icon(Icons.Default.Save, contentDescription = "Save", tint = SphereColors.CyanAccent)
                                    }
                                    IconButton(onClick = {
                                        saveAsName = "${active.name} Copy"
                                        showSaveAsDialog = true
                                    }) {
                                        Icon(Icons.Default.FileCopy, contentDescription = "Save As", tint = SphereColors.TextSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Crash Recovery Banner
        uiState.recoverableProject?.let { rec ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF281D0A)),
                    border = BorderStroke(1.dp, SphereColors.AmberWarn)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Restore, contentDescription = null, tint = SphereColors.AmberWarn)
                            Spacer(Modifier.width(8.dp))
                            Text("Unsaved Session Found: ${rec.name}", color = SphereColors.TextPrimary, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onOpenProject(rec.id, true) },
                                colors = ButtonDefaults.buttonColors(containerColor = SphereColors.AmberWarn)
                            ) {
                                Text("Recover Session", color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(onClick = onDismissRecovery) {
                                Text("Discard")
                            }
                        }
                    }
                }
            }
        }

        // Quick Actions Grid
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickActionTile(
                    icon = Icons.Default.Add,
                    title = "New Project",
                    subtitle = "Blank DAW",
                    accent = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        newIsPodcast = false
                        newName = "Studio Session ${recentProjects.size + 1}"
                        showNewDialog = true
                    }
                )
                QuickActionTile(
                    icon = Icons.Default.Podcasts,
                    title = "Podcast Studio",
                    subtitle = "4-Track Voice",
                    accent = SphereColors.VioletAccent,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        newIsPodcast = true
                        newName = "Podcast Ep ${recentProjects.size + 1}"
                        showNewDialog = true
                    }
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickActionTile(
                    icon = Icons.Default.AudioFile,
                    title = "Import Audio",
                    subtitle = "WAV/MP3/AAC/FLAC",
                    accent = SphereColors.BlueAccent,
                    modifier = Modifier.weight(1f),
                    onClick = onImportAudio
                )
                QuickActionTile(
                    icon = Icons.Default.Mic,
                    title = "Record Mic",
                    subtitle = "Live Capture",
                    accent = SphereColors.RoseClip,
                    modifier = Modifier.weight(1f),
                    onClick = { onNavigate(DawSection.RECORD) }
                )
            }
        }

        // Recent Projects Header
        item {
            Text(
                "RECENT PROJECTS (${recentProjects.size})",
                color = SphereColors.TextSecondary,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        if (recentProjects.isEmpty()) {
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
                        Icon(Icons.Default.FolderOpen, contentDescription = null, tint = SphereColors.TextMuted, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.height(8.dp))
                        Text("No saved projects yet", color = SphereColors.TextPrimary, fontWeight = FontWeight.Medium)
                        Text("Create a new session, start a Podcast template, or import an audio file.", color = SphereColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        } else {
            items(recentProjects, key = { it.id }) { proj ->
                val dateStr = remember(proj.updatedAtMs) {
                    SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()).format(Date(proj.updatedAtMs))
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
                    border = BorderStroke(
                        1.dp,
                        if (proj.id == uiState.project?.id) MaterialTheme.colorScheme.primary else SphereColors.BorderSubtle
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenProject(proj.id, false) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    proj.name,
                                    color = SphereColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (proj.isPodcastTemplate) {
                                    Spacer(Modifier.width(6.dp))
                                    Surface(
                                        color = SphereColors.VioletAccent.copy(alpha = 0.2f),
                                        shape = RoundedCornerShape(4.dp)
                                    ) {
                                        Text("PODCAST", color = SphereColors.VioletAccent, fontSize = 9.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
                                    }
                                }
                            }
                            Text(
                                "${proj.trackCount} track(s) • ${formatTimeMs(proj.durationMs)} • ${proj.sampleRate} Hz • $dateStr",
                                color = SphereColors.TextMuted,
                                fontSize = 11.sp
                            )
                        }
                        IconButton(onClick = { onDeleteProject(proj.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete project", tint = SphereColors.TextMuted)
                        }
                    }
                }
            }
        }
    }

    if (showNewDialog) {
        AlertDialog(
            onDismissRequest = { showNewDialog = false },
            containerColor = SphereColors.SurfaceElevated,
            title = { Text(if (newIsPodcast) "New Podcast Project" else "New Audio Project") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Project Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    showNewDialog = false
                    onCreateProject(newName, newIsPodcast)
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showSaveAsDialog) {
        AlertDialog(
            onDismissRequest = { showSaveAsDialog = false },
            containerColor = SphereColors.SurfaceElevated,
            title = { Text("Save Project As") },
            text = {
                OutlinedTextField(
                    value = saveAsName,
                    onValueChange = { saveAsName = it },
                    label = { Text("New Project Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    showSaveAsDialog = false
                    onSaveProjectAs(saveAsName)
                }) { Text("Save Copy") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveAsDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier.clickable { onClick() },
        colors = CardDefaults.cardColors(containerColor = SphereColors.SurfaceElevated),
        border = BorderStroke(1.dp, SphereColors.BorderSubtle),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, color = SphereColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(subtitle, color = SphereColors.TextMuted, fontSize = 10.sp)
            }
        }
    }
}
