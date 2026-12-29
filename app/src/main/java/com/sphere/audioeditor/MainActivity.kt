package com.sphere.audioeditor

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.sphere.audioeditor.ui.DawSection
import com.sphere.audioeditor.ui.SphereViewModel
import com.sphere.audioeditor.ui.screens.AudioEditorScreen
import com.sphere.audioeditor.ui.screens.EffectsAndAiScreen
import com.sphere.audioeditor.ui.screens.ExportScreen
import com.sphere.audioeditor.ui.screens.HomeProjectsScreen
import com.sphere.audioeditor.ui.screens.MasteringStudioScreen
import com.sphere.audioeditor.ui.screens.MultitrackStudioScreen
import com.sphere.audioeditor.ui.screens.RecordingStudioScreen
import com.sphere.audioeditor.ui.screens.SettingsScreen
import com.sphere.audioeditor.ui.theme.SphereAudioEditorTheme
import com.sphere.audioeditor.ui.theme.SphereColors
import java.io.File

class MainActivity : ComponentActivity() {

    private val vm: SphereViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri -> vm.importAudioUri(uri, addAsNewTrack = false) }
        }

        setContent {
            val uiState by vm.uiState.collectAsState()
            val playbackState by vm.playback.state.collectAsState()
            val liveAnalysis by vm.playback.analysis.collectAsState()
            val recordingState by vm.recorder.state.collectAsState()
            val recentProjects by vm.recentProjects.collectAsState()
            val aiModels by vm.aiModels.collectAsState()
            val customEffectPresets by vm.customEffectPresets.collectAsState()
            val customExportPresets by vm.customExportPresets.collectAsState()
            val snapshots by vm.projectSnapshots.collectAsState()

            var importAsNewTrack by remember { mutableStateOf(false) }
            var hasMicPerm by remember {
                mutableStateOf(
                    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                )
            }

            val micPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) { perms ->
                hasMicPerm = perms[Manifest.permission.RECORD_AUDIO] == true
            }

            val openAudioLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    runCatching {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    vm.importAudioUri(uri, addAsNewTrack = importAsNewTrack)
                }
            }

            val saveExportLauncher = rememberLauncherForActivityResult(
                object : androidx.activity.result.contract.ActivityResultContract<Pair<String, String>, android.net.Uri?>() {
                    override fun createIntent(context: android.content.Context, input: Pair<String, String>): Intent {
                        return Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = input.second
                            putExtra(Intent.EXTRA_TITLE, input.first)
                        }
                    }

                    override fun parseResult(resultCode: Int, intent: Intent?): android.net.Uri? {
                        return if (resultCode == RESULT_OK) intent?.data else null
                    }
                }
            ) { uri ->
                if (uri != null) {
                    vm.saveLastExportToSafUri(uri)
                }
            }

            fun triggerImport(newTrack: Boolean) {
                importAsNewTrack = newTrack
                openAudioLauncher.launch(arrayOf("audio/*"))
            }

            fun requestMicPermissions() {
                val req = mutableListOf(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    req.add(Manifest.permission.POST_NOTIFICATIONS)
                }
                micPermissionLauncher.launch(req.toTypedArray())
            }

            fun shareExportFile(file: File, mimeType: String) {
                val uri = FileProvider.getUriForFile(this, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(share, "Share Exported Audio"))
            }

            SphereAudioEditorTheme(
                accentTheme = uiState.settings.accentTheme,
                highContrastDark = uiState.settings.highContrastDark
            ) {
                Scaffold(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .safeDrawingPadding(),
                    containerColor = MaterialTheme.colorScheme.background,
                    topBar = {
                        Surface(color = SphereColors.SurfaceDark, shadowElevation = 2.dp) {
                            Column {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        Icon(
                                            Icons.Default.GraphicEq,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Column {
                                            Text(
                                                "SPHERE",
                                                color = SphereColors.TextPrimary,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 13.sp,
                                                letterSpacing = 1.sp
                                            )
                                            Text(
                                                uiState.project?.name ?: uiState.section.title,
                                                color = SphereColors.TextMuted,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (uiState.project != null) {
                                        IconButton(onClick = { vm.saveCurrentProject() }, modifier = Modifier.size(34.dp)) {
                                            Icon(Icons.Default.Save, contentDescription = "Save Project", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                                uiState.statusBanner?.let { banner ->
                                    Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(banner, color = SphereColors.TextPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                            IconButton(onClick = { vm.dismissStatusBanner() }, modifier = Modifier.size(22.dp)) {
                                                Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = SphereColors.TextSecondary, modifier = Modifier.size(14.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                    bottomBar = {
                        DawNavigationRailBar(
                            currentSection = uiState.section,
                            onSelect = { vm.navigateTo(it) }
                        )
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        when (uiState.section) {
                            DawSection.HOME -> HomeProjectsScreen(
                                uiState = uiState,
                                recentProjects = recentProjects,
                                onCreateProject = { name, podcast -> vm.createProject(name, podcast) },
                                onOpenProject = { id, auto -> vm.openProject(id, auto) },
                                onSaveProject = { vm.saveCurrentProject() },
                                onSaveProjectAs = { vm.saveProjectAs(it) },
                                onDeleteProject = { vm.deleteProject(it) },
                                onDismissRecovery = { vm.dismissRecovery() },
                                onImportAudio = { triggerImport(false) },
                                onNavigate = { vm.navigateTo(it) }
                            )
                            DawSection.EDITOR -> AudioEditorScreen(
                                uiState = uiState,
                                playbackState = playbackState,
                                liveAnalysis = liveAnalysis,
                                vm = vm,
                                onImportAudio = { triggerImport(false) }
                            )
                            DawSection.MULTITRACK -> MultitrackStudioScreen(
                                uiState = uiState,
                                playbackState = playbackState,
                                vm = vm,
                                onImportNewTrack = { triggerImport(true) }
                            )
                            DawSection.RECORD -> RecordingStudioScreen(
                                uiState = uiState,
                                recordingState = recordingState,
                                hasMicPermission = hasMicPerm,
                                onRequestMicPermission = { requestMicPermissions() },
                                vm = vm
                            )
                            DawSection.EFFECTS -> EffectsAndAiScreen(
                                uiState = uiState,
                                playbackState = playbackState,
                                liveAnalysis = liveAnalysis,
                                aiModels = aiModels,
                                customPresets = customEffectPresets,
                                vm = vm
                            )
                            DawSection.MASTERING -> MasteringStudioScreen(
                                uiState = uiState,
                                playbackState = playbackState,
                                liveAnalysis = liveAnalysis,
                                vm = vm
                            )
                            DawSection.EXPORT -> ExportScreen(
                                uiState = uiState,
                                customExportPresets = customExportPresets,
                                vm = vm,
                                onSaveToSaf = { fileName, mime ->
                                    saveExportLauncher.launch(fileName to mime)
                                },
                                onShareFile = { file, mime -> shareExportFile(file, mime) }
                            )
                            DawSection.SETTINGS -> SettingsScreen(
                                uiState = uiState,
                                snapshots = snapshots,
                                vm = vm
                            )
                        }
                    }
                }

                if (uiState.isBusy) {
                    AlertDialog(
                        onDismissRequest = {},
                        containerColor = SphereColors.SurfaceElevated,
                        title = { Text("Processing Audio") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(uiState.busyMessage, color = SphereColors.TextSecondary, fontSize = 13.sp)
                                if (uiState.busyProgress > 0f) {
                                    LinearProgressIndicator(progress = { uiState.busyProgress }, modifier = Modifier.fillMaxWidth())
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                        },
                        confirmButton = {}
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri -> vm.importAudioUri(uri, addAsNewTrack = false) }
        }
    }
}

@Composable
private fun DawNavigationRailBar(
    currentSection: DawSection,
    onSelect: (DawSection) -> Unit
) {
    Surface(color = SphereColors.SurfaceDark, shadowElevation = 8.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            DawSection.entries.forEach { sec ->
                val selected = sec == currentSection
                val icon = sectionIcon(sec)
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { onSelect(sec) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        icon,
                        contentDescription = sec.title,
                        tint = if (selected) MaterialTheme.colorScheme.primary else SphereColors.TextMuted,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        sec.shortLabel,
                        color = if (selected) MaterialTheme.colorScheme.primary else SphereColors.TextSecondary,
                        fontSize = 10.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

private fun sectionIcon(section: DawSection): ImageVector = when (section) {
    DawSection.HOME -> Icons.Default.FolderOpen
    DawSection.EDITOR -> Icons.Default.GraphicEq
    DawSection.MULTITRACK -> Icons.Default.Layers
    DawSection.RECORD -> Icons.Default.Mic
    DawSection.EFFECTS -> Icons.Default.AutoFixHigh
    DawSection.MASTERING -> Icons.Default.Tune
    DawSection.EXPORT -> Icons.Default.Download
    DawSection.SETTINGS -> Icons.Default.Settings
}
