package com.sphere.audioeditor.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sphere.ai.AiModelInfo
import com.sphere.ai.AiModelRegistry
import com.sphere.audioeditor.SphereApplication
import com.sphere.audioeditor.audio.AndroidMediaDecoder
import com.sphere.audioeditor.audio.MultitrackMixer
import com.sphere.audioeditor.project.AppSettings
import com.sphere.audioeditor.project.AudioClip
import com.sphere.audioeditor.project.CustomEffectPresetEntity
import com.sphere.audioeditor.project.CustomExportPresetEntity
import com.sphere.audioeditor.project.ExportConfig
import com.sphere.audioeditor.project.PanAutomationPoint
import com.sphere.audioeditor.project.ProjectEntity
import com.sphere.audioeditor.project.ProjectSnapshotEntity
import com.sphere.audioeditor.project.SmartPreviewState
import com.sphere.audioeditor.project.SphereProject
import com.sphere.audioeditor.project.TimelineMarker
import com.sphere.audioeditor.project.TimelineRegion
import com.sphere.audioeditor.project.Track
import com.sphere.audioeditor.project.TrackGroup
import com.sphere.audioeditor.project.TrackRole
import com.sphere.audioeditor.project.VolumeAutomationPoint
import com.sphere.dsp.AnalysisEngine
import com.sphere.dsp.EffectNode
import com.sphere.dsp.EffectType
import com.sphere.dsp.EffectsChainProcessor
import com.sphere.dsp.MasteringConfig
import com.sphere.dsp.MasteringEngine
import com.sphere.dsp.PagedPcmFile
import com.sphere.dsp.SampleBuffer
import com.sphere.dsp.SmartEditEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

class SphereViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SphereApplication
    val repo = app.repository
    val playback = app.playbackEngine
    val recorder = app.recordingEngine
    val exporter = app.exportEngine
    val aiManager = app.aiModelManager

    private val _uiState = MutableStateFlow(SphereUiState())
    val uiState: StateFlow<SphereUiState> = _uiState.asStateFlow()

    val recentProjects: StateFlow<List<ProjectEntity>> = repo.observeProjects()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val customEffectPresets: StateFlow<List<CustomEffectPresetEntity>> = repo.observeEffectPresets()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val customExportPresets: StateFlow<List<CustomExportPresetEntity>> = repo.observeExportPresets()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val aiModels: StateFlow<List<AiModelInfo>> = aiManager.models

    @Suppress("OPT_IN_USAGE")
    val projectSnapshots: StateFlow<List<ProjectSnapshotEntity>> = _uiState
        .flatMapLatest { state ->
            val pid = state.project?.id
            if (pid != null) repo.observeSnapshots(pid) else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private val undoStack = ArrayDeque<EditSnapshot>()
    private val redoStack = ArrayDeque<EditSnapshot>()
    private val maxHistory = 25
    private var autosaveJob: Job? = null

    init {
        viewModelScope.launch {
            val settings = repo.loadSettings()
            val recoverable = repo.checkRecoverableProject()
            val usage = repo.calculateStorageUsageBytes()
            val flac = exporter.isFlacEncoderSupported()
            playback.updatePreferences(settings.backgroundPlaybackEnabled, settings.bufferSizeFrames)
            _uiState.value = _uiState.value.copy(
                settings = settings,
                recoverableProject = recoverable,
                storageUsage = usage,
                flacSupported = flac,
                exportConfig = ExportConfig(
                    format = settings.defaultExportFormat,
                    sampleRate = settings.defaultSampleRate,
                    bitrateKbps = settings.defaultBitrateKbps
                )
            )
            startAutosaveLoop(settings.autosaveIntervalSec)
        }
    }

    private fun startAutosaveLoop(intervalSec: Int) {
        autosaveJob?.cancel()
        if (intervalSec <= 0) return
        autosaveJob = viewModelScope.launch {
            while (isActive) {
                delay(intervalSec * 1000L)
                _uiState.value.project?.let { proj ->
                    repo.autosaveProject(proj)
                }
            }
        }
    }

    fun navigateTo(section: DawSection) {
        _uiState.value = _uiState.value.copy(section = section)
        if (section == DawSection.SETTINGS) {
            refreshStorageUsage()
        }
        if (section == DawSection.MULTITRACK) {
            bindPlaybackEngine(multitrack = true)
        } else if (section == DawSection.EDITOR) {
            bindPlaybackEngine(multitrack = false)
        }
    }

    fun dismissStatusBanner() {
        _uiState.value = _uiState.value.copy(statusBanner = null)
    }

    private fun showBanner(msg: String) {
        _uiState.value = _uiState.value.copy(statusBanner = msg)
    }

    // ==================== PROJECT MANAGEMENT ====================

    fun createProject(name: String, podcastTemplate: Boolean = false, openInEditor: Boolean = true) {
        viewModelScope.launch {
            val s = _uiState.value.settings
            val proj = repo.createEmptyProject(
                name = name.ifBlank { "Untitled Session" },
                sampleRate = s.defaultSampleRate,
                channels = 2,
                podcastTemplate = podcastTemplate
            )
            loadProjectIntoState(proj, clearHistory = true)
            if (openInEditor) {
                navigateTo(if (podcastTemplate) DawSection.MULTITRACK else DawSection.EDITOR)
            }
            showBanner("Created project \"${proj.name}\"")
        }
    }

    fun openProject(projectId: String, fromAutosave: Boolean = false) {
        viewModelScope.launch {
            val proj = repo.openProject(projectId, preferAutosave = fromAutosave)
            if (proj == null) {
                showBanner("Project files could not be opened.")
                return@launch
            }
            loadProjectIntoState(proj, clearHistory = true)
            _uiState.value = _uiState.value.copy(recoverableProject = null)
            navigateTo(DawSection.EDITOR)
            showBanner("Opened \"${proj.name}\"")
        }
    }

    fun dismissRecovery() {
        repo.clearActiveSessionFlag()
        _uiState.value = _uiState.value.copy(recoverableProject = null)
    }

    fun saveCurrentProject() {
        val proj = _uiState.value.project ?: return
        viewModelScope.launch {
            repo.saveProject(proj)
            repo.clearActiveSessionFlag()
            showBanner("Project \"${proj.name}\" saved")
        }
    }

    fun saveProjectAs(newName: String) {
        val proj = _uiState.value.project ?: return
        if (newName.isBlank()) return
        viewModelScope.launch {
            setBusy(true, "Cloning project...")
            val cloned = repo.saveProjectAs(proj, newName.trim())
            loadProjectIntoState(cloned, clearHistory = true)
            setBusy(false)
            showBanner("Saved as \"${cloned.name}\"")
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            if (_uiState.value.project?.id == projectId) {
                playback.stop()
                _uiState.value = _uiState.value.copy(project = null, activeWaveform = null)
            }
            repo.deleteProject(projectId)
            refreshStorageUsage()
        }
    }

    fun createVersionSnapshot(label: String) {
        val proj = _uiState.value.project ?: return
        viewModelScope.launch {
            repo.createVersionSnapshot(proj, label.ifBlank { "Snapshot" })
            showBanner("Saved version snapshot \"$label\"")
        }
    }

    fun restoreSnapshot(snapshot: ProjectSnapshotEntity) {
        viewModelScope.launch {
            val restored = repo.loadSnapshot(snapshot) ?: return@launch
            commitProjectChange(restored, "Restore snapshot ${snapshot.label}")
            showBanner("Restored snapshot \"${snapshot.label}\"")
        }
    }

    private suspend fun loadProjectIntoState(project: SphereProject, clearHistory: Boolean) {
        if (clearHistory) {
            undoStack.clear()
            redoStack.clear()
        }
        val activeTrk = project.tracks.firstOrNull { it.id == project.activeTrackId } ?: project.tracks.firstOrNull()
        val activeClp = activeTrk?.clips?.firstOrNull { it.id == project.activeClipId } ?: activeTrk?.clips?.firstOrNull()
        val pyramid = activeClp?.let { repo.loadWaveformPyramid(it.peaksCachePath) }

        _uiState.value = _uiState.value.copy(
            project = project,
            activeWaveform = pyramid,
            selectionStartFrame = 0L,
            selectionEndFrame = activeClp?.lengthFrames ?: 0L,
            zoomLevel = 1.0f,
            scrollOffsetRatio = 0f,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            undoLabel = undoStack.lastOrNull()?.description ?: "",
            redoLabel = redoStack.lastOrNull()?.description ?: "",
            exportConfig = _uiState.value.exportConfig.copy(
                fileName = project.name.replace(Regex("[^a-zA-Z0-9_-]"), "_"),
                sampleRate = project.sampleRate
            )
        )
        bindPlaybackEngine(_uiState.value.multitrackPreviewMode)
        updateStaticAnalysis()
    }

    // ==================== IMPORT & AUDIO ACCESS ====================

    fun importAudioUri(uri: Uri, addAsNewTrack: Boolean = false) {
        viewModelScope.launch {
            var proj = _uiState.value.project
            if (proj == null) {
                proj = repo.createEmptyProject(
                    name = "Session ${System.currentTimeMillis() % 10000}",
                    sampleRate = _uiState.value.settings.defaultSampleRate
                )
            }
            setBusy(true, "Importing & decoding audio...", 0.1f)
            try {
                val decoded = AndroidMediaDecoder.importUri(
                    context = app,
                    repo = repo,
                    projectId = proj.id,
                    uri = uri
                ) { p ->
                    _uiState.value = _uiState.value.copy(busyProgress = p)
                }

                val updatedTracks = proj.tracks.toMutableList()
                val targetTrackId: String
                if (addAsNewTrack || updatedTracks.isEmpty()) {
                    val newTrack = Track(
                        id = UUID.randomUUID().toString(),
                        name = decoded.clip.name.take(24),
                        clips = listOf(decoded.clip)
                    )
                    updatedTracks.add(newTrack)
                    targetTrackId = newTrack.id
                } else {
                    val activeId = proj.activeTrackId ?: updatedTracks.first().id
                    val idx = updatedTracks.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
                    val trk = updatedTracks[idx]
                    val tailFrame = trk.clips.maxOfOrNull { it.timelineStartFrame + it.lengthFrames } ?: 0L
                    val placedClip = decoded.clip.copy(timelineStartFrame = tailFrame)
                    updatedTracks[idx] = trk.copy(clips = trk.clips + placedClip)
                    targetTrackId = trk.id
                }

                val nextProject = proj.copy(
                    sampleRate = if (proj.tracks.all { it.clips.isEmpty() }) decoded.clip.sampleRate else proj.sampleRate,
                    tracks = updatedTracks,
                    activeTrackId = targetTrackId,
                    activeClipId = decoded.clip.id
                )
                commitProjectChange(nextProject, "Import ${decoded.clip.name}")
                repo.saveProject(nextProject)
                if (_uiState.value.section == DawSection.HOME) {
                    navigateTo(DawSection.EDITOR)
                }
                showBanner("Imported \"${decoded.clip.name}\" (${decoded.clip.sampleRate} Hz)")
            } catch (e: Exception) {
                showBanner("Import failed: ${e.message}")
            } finally {
                setBusy(false)
            }
        }
    }

    // ==================== SELECTION, ZOOM & TRANSPORT ====================

    fun selectClip(trackId: String, clipId: String) {
        val proj = _uiState.value.project ?: return
        val updated = proj.copy(activeTrackId = trackId, activeClipId = clipId)
        viewModelScope.launch {
            loadProjectIntoState(updated, clearHistory = false)
        }
    }

    fun setSelectionRange(startFrame: Long, endFrame: Long) {
        val clip = _uiState.value.activeClip ?: return
        val s = startFrame.coerceIn(0L, clip.lengthFrames)
        val e = endFrame.coerceIn(s, clip.lengthFrames)
        _uiState.value = _uiState.value.copy(selectionStartFrame = s, selectionEndFrame = e)
        if (playback.state.value.loopEnabled) {
            playback.setLoop(true, s, e)
        }
    }

    fun selectAll() {
        val clip = _uiState.value.activeClip ?: return
        setSelectionRange(0L, clip.lengthFrames)
    }

    fun setZoomAndScroll(zoom: Float, scrollRatio: Float) {
        _uiState.value = _uiState.value.copy(
            zoomLevel = zoom.coerceIn(1f, 64f),
            scrollOffsetRatio = scrollRatio.coerceIn(0f, 1f)
        )
    }

    fun togglePlaybackMode(multitrack: Boolean) {
        _uiState.value = _uiState.value.copy(multitrackPreviewMode = multitrack)
        bindPlaybackEngine(multitrack)
    }

    fun bindPlaybackEngine(multitrack: Boolean = _uiState.value.multitrackPreviewMode) {
        val proj = _uiState.value.project ?: return
        if (multitrack) {
            playback.bindMultitrack(proj)
        } else {
            val clip = _uiState.value.activeClip
            val paged = clip?.let { File(it.workingPcmPath) }?.takeIf { it.exists() }?.let {
                PagedPcmFile(it, clip.sampleRate, clip.channels)
            }
            val fx = _uiState.value.activeTrack?.effectChain.orEmpty()
            playback.bindSingleSource(paged, clip?.name ?: proj.name, fx)
        }
    }

    fun toggleLoopSelection() {
        val cur = playback.state.value.loopEnabled
        if (!cur) {
            val s = _uiState.value.selectionStartFrame
            val e = _uiState.value.selectionEndFrame
            val total = playback.state.value.totalFrames
            val useEnd = if (e > s) e else total
            playback.setLoop(true, s, useEnd)
        } else {
            playback.setLoop(false)
        }
    }

    // ==================== UNDO / REDO & NON-DESTRUCTIVE CLIP EDITING ====================

    private suspend fun commitProjectChange(newProject: SphereProject, description: String) {
        _uiState.value.project?.let { prev ->
            undoStack.addLast(EditSnapshot(prev, description))
            while (undoStack.size > maxHistory) undoStack.removeFirst()
            redoStack.clear()
        }
        repo.autosaveProject(newProject)
        loadProjectIntoState(newProject, clearHistory = false)
    }

    fun undo() {
        val snap = undoStack.removeLastOrNull() ?: return
        val current = _uiState.value.project
        if (current != null) {
            redoStack.addLast(EditSnapshot(current, snap.description))
        }
        viewModelScope.launch {
            loadProjectIntoState(snap.project, clearHistory = false)
            showBanner("Undid: ${snap.description}")
        }
    }

    fun redo() {
        val snap = redoStack.removeLastOrNull() ?: return
        val current = _uiState.value.project
        if (current != null) {
            undoStack.addLast(EditSnapshot(current, snap.description))
        }
        viewModelScope.launch {
            loadProjectIntoState(snap.project, clearHistory = false)
            showBanner("Redid: ${snap.description}")
        }
    }

    private fun activePagedPcm(): Pair<AudioClip, PagedPcmFile>? {
        val clip = _uiState.value.activeClip ?: return null
        val file = File(clip.workingPcmPath)
        if (!file.exists()) return null
        return clip to PagedPcmFile(file, clip.sampleRate, clip.channels)
    }

    private fun effectiveSelection(clip: AudioClip): Pair<Long, Long> {
        val s = _uiState.value.selectionStartFrame.coerceIn(0L, clip.lengthFrames)
        val e = _uiState.value.selectionEndFrame.coerceIn(s, clip.lengthFrames)
        return if (e - s >= 32L) s to e else 0L to clip.lengthFrames
    }

    private suspend fun replaceActiveClipPcm(
        clip: AudioClip,
        newPcm: PagedPcmFile,
        label: String
    ) {
        val proj = _uiState.value.project ?: return
        val newPeaksPath = File(repo.peaksDir(proj.id), "${clip.id}_${System.currentTimeMillis()}.peaks").absolutePath
        val pyramid = newPcm.buildWaveformPyramid()
        repo.saveWaveformPyramid(newPeaksPath, pyramid)

        val updatedClip = clip.copy(
            workingPcmPath = newPcm.file.absolutePath,
            peaksCachePath = newPeaksPath,
            totalSourceFrames = newPcm.totalFrames,
            sourceOffsetFrame = 0L,
            lengthFrames = newPcm.totalFrames
        )
        val updatedTracks = proj.tracks.map { trk ->
            trk.copy(clips = trk.clips.map { if (it.id == clip.id) updatedClip else it })
        }
        commitProjectChange(proj.copy(tracks = updatedTracks), label)
    }

    fun copySelection() {
        val (_, paged) = activePagedPcm() ?: return
        val (clip, _) = activePagedPcm() ?: return
        val (s, e) = effectiveSelection(clip)
        viewModelScope.launch(Dispatchers.IO) {
            val len = (e - s).coerceAtMost(clip.sampleRate * 120L).toInt() // up to 2 min clipboard safely
            val buf = paged.readFrames(s, len)
            _uiState.value = _uiState.value.copy(clipboardBuffer = buf)
            showBanner("Copied ${(len * 1000L / clip.sampleRate)} ms to clipboard")
        }
    }

    fun cutSelection() {
        val proj = _uiState.value.project ?: return
        val (clip, paged) = activePagedPcm() ?: return
        val (s, e) = effectiveSelection(clip)
        if (e <= s) return
        viewModelScope.launch {
            setBusy(true, "Cutting selection...")
            withContext(Dispatchers.IO) {
                val len = (e - s).coerceAtMost(clip.sampleRate * 120L).toInt()
                val copied = paged.readFrames(s, len)
                _uiState.value = _uiState.value.copy(clipboardBuffer = copied)
                val dst = File(repo.editsDir(proj.id), "${clip.id}_cut_${System.currentTimeMillis()}.pcm32")
                val outPcm = PagedPcmFile.deleteRange(paged, s, e, dst)
                replaceActiveClipPcm(clip, outPcm, "Cut selection")
            }
            setBusy(false)
        }
    }

    fun deleteSelection() {
        val proj = _uiState.value.project ?: return
        val (clip, paged) = activePagedPcm() ?: return
        val (s, e) = effectiveSelection(clip)
        if (e <= s || (s == 0L && e == clip.lengthFrames)) return
        viewModelScope.launch {
            setBusy(true, "Deleting selection...")
            withContext(Dispatchers.IO) {
                val dst = File(repo.editsDir(proj.id), "${clip.id}_del_${System.currentTimeMillis()}.pcm32")
                val outPcm = PagedPcmFile.deleteRange(paged, s, e, dst)
                replaceActiveClipPcm(clip, outPcm, "Delete selection")
            }
            setBusy(false)
        }
    }

    fun trimToSelection() {
        val proj = _uiState.value.project ?: return
        val (clip, paged) = activePagedPcm() ?: return
        val (s, e) = effectiveSelection(clip)
        if (e <= s) return
        viewModelScope.launch {
            setBusy(true, "Trimming clip...")
            withContext(Dispatchers.IO) {
                val dst = File(repo.editsDir(proj.id), "${clip.id}_trim_${System.currentTimeMillis()}.pcm32")
                val outPcm = PagedPcmFile.trimRange(paged, s, e, dst)
                replaceActiveClipPcm(clip, outPcm, "Trim to selection")
            }
            setBusy(false)
        }
    }

    fun pasteAtPlayhead() {
        val proj = _uiState.value.project ?: return
        val clipboard = _uiState.value.clipboardBuffer ?: run {
            showBanner("Clipboard is empty. Copy or Cut a selection first.")
            return
        }
        val (clip, paged) = activePagedPcm() ?: return
        val insertPos = playback.state.value.positionFrame.coerceIn(0L, paged.totalFrames)
        viewModelScope.launch {
            setBusy(true, "Pasting audio...")
            withContext(Dispatchers.IO) {
                val dst = File(repo.editsDir(proj.id), "${clip.id}_paste_${System.currentTimeMillis()}.pcm32")
                val outPcm = PagedPcmFile.insertBuffer(paged, insertPos, clipboard, dst)
                replaceActiveClipPcm(clip, outPcm, "Paste at playhead")
            }
            setBusy(false)
        }
    }

    fun insertSilence(durationMs: Long = 1000L) {
        val proj = _uiState.value.project ?: return
        val (clip, paged) = activePagedPcm() ?: return
        val insertPos = playback.state.value.positionFrame.coerceIn(0L, paged.totalFrames)
        val silFrames = (durationMs * clip.sampleRate) / 1000L
        viewModelScope.launch {
            setBusy(true, "Inserting silence...")
            withContext(Dispatchers.IO) {
                val dst = File(repo.editsDir(proj.id), "${clip.id}_sil_${System.currentTimeMillis()}.pcm32")
                val outPcm = PagedPcmFile.insertSilence(paged, insertPos, silFrames, dst)
                replaceActiveClipPcm(clip, outPcm, "Insert ${durationMs}ms silence")
            }
            setBusy(false)
        }
    }

    fun reverseSelection() {
        val proj = _uiState.value.project ?: return
        val (clip, paged) = activePagedPcm() ?: return
        val (s, e) = effectiveSelection(clip)
        viewModelScope.launch {
            setBusy(true, "Reversing audio...")
            withContext(Dispatchers.IO) {
                val dst = File(repo.editsDir(proj.id), "${clip.id}_rev_${System.currentTimeMillis()}.pcm32")
                val outPcm = PagedPcmFile.reverseRange(paged, s, e, dst)
                replaceActiveClipPcm(clip, outPcm, "Reverse audio")
            }
            setBusy(false)
        }
    }

    fun fadeSelection(fadeIn: Boolean) {
        val proj = _uiState.value.project ?: return
        val (clip, paged) = activePagedPcm() ?: return
        var (s, e) = effectiveSelection(clip)
        if (s == 0L && e == clip.lengthFrames) {
            val defaultSpan = min(clip.lengthFrames, clip.sampleRate.toLong())
            if (fadeIn) e = defaultSpan else s = (clip.lengthFrames - defaultSpan).coerceAtLeast(0L)
        }
        viewModelScope.launch {
            setBusy(true, if (fadeIn) "Applying Fade In..." else "Applying Fade Out...")
            withContext(Dispatchers.IO) {
                val dst = File(repo.editsDir(proj.id), "${clip.id}_fade_${System.currentTimeMillis()}.pcm32")
                val outPcm = PagedPcmFile.fadeRange(paged, s, e, fadeIn, dst)
                replaceActiveClipPcm(clip, outPcm, if (fadeIn) "Fade In" else "Fade Out")
            }
            setBusy(false)
        }
    }

    fun splitClipAtPlayhead() {
        val proj = _uiState.value.project ?: return
        val trk = _uiState.value.activeTrack ?: return
        val (clip, paged) = activePagedPcm() ?: return
        val splitPos = playback.state.value.positionFrame.coerceIn(1L, paged.totalFrames - 1L)
        if (paged.totalFrames < 64L || splitPos <= 0L || splitPos >= paged.totalFrames) return

        viewModelScope.launch {
            setBusy(true, "Splitting clip...")
            withContext(Dispatchers.IO) {
                val leftFile = File(repo.editsDir(proj.id), "${clip.id}_spL_${System.currentTimeMillis()}.pcm32")
                val rightFile = File(repo.editsDir(proj.id), "${clip.id}_spR_${System.currentTimeMillis()}.pcm32")
                val leftPcm = PagedPcmFile.trimRange(paged, 0L, splitPos, leftFile)
                val rightPcm = PagedPcmFile.trimRange(paged, splitPos, paged.totalFrames, rightFile)

                val leftPeaksPath = File(repo.peaksDir(proj.id), "${clip.id}_spL_${System.currentTimeMillis()}.peaks").absolutePath
                val rightId = UUID.randomUUID().toString()
                val rightPeaksPath = File(repo.peaksDir(proj.id), "${rightId}.peaks").absolutePath
                repo.saveWaveformPyramid(leftPeaksPath, leftPcm.buildWaveformPyramid())
                repo.saveWaveformPyramid(rightPeaksPath, rightPcm.buildWaveformPyramid())

                val leftClip = clip.copy(
                    workingPcmPath = leftPcm.file.absolutePath,
                    peaksCachePath = leftPeaksPath,
                    totalSourceFrames = leftPcm.totalFrames,
                    lengthFrames = leftPcm.totalFrames
                )
                val rightClip = clip.copy(
                    id = rightId,
                    name = "${clip.name} (Part 2)",
                    workingPcmPath = rightPcm.file.absolutePath,
                    peaksCachePath = rightPeaksPath,
                    timelineStartFrame = clip.timelineStartFrame + splitPos,
                    totalSourceFrames = rightPcm.totalFrames,
                    lengthFrames = rightPcm.totalFrames
                )
                val updatedTracks = proj.tracks.map { t ->
                    if (t.id == trk.id) {
                        val newClips = t.clips.flatMap { if (it.id == clip.id) listOf(leftClip, rightClip) else listOf(it) }
                        t.copy(clips = newClips)
                    } else t
                }
                commitProjectChange(proj.copy(tracks = updatedTracks, activeClipId = leftClip.id), "Split clip")
            }
            setBusy(false)
        }
    }

    fun mergeClipsOnActiveTrack() {
        val proj = _uiState.value.project ?: return
        val trk = _uiState.value.activeTrack ?: return
        if (trk.clips.size < 2) {
            showBanner("Need at least 2 clips on the active track to merge.")
            return
        }
        viewModelScope.launch {
            setBusy(true, "Merging ${trk.clips.size} clips...")
            withContext(Dispatchers.IO) {
                val sorted = trk.clips.sortedBy { it.timelineStartFrame }
                val sources = sorted.mapNotNull { c ->
                    File(c.workingPcmPath).takeIf { it.exists() }?.let { PagedPcmFile(it, c.sampleRate, c.channels) }
                }
                if (sources.isEmpty()) return@withContext
                val mergedId = UUID.randomUUID().toString()
                val dst = File(repo.editsDir(proj.id), "${mergedId}_merged.pcm32")
                val mergedPcm = PagedPcmFile.mergeFiles(sources, dst)
                val peaksPath = File(repo.peaksDir(proj.id), "${mergedId}.peaks").absolutePath
                repo.saveWaveformPyramid(peaksPath, mergedPcm.buildWaveformPyramid())

                val mergedClip = sorted.first().copy(
                    id = mergedId,
                    name = "${trk.name} Merged",
                    workingPcmPath = mergedPcm.file.absolutePath,
                    peaksCachePath = peaksPath,
                    sampleRate = mergedPcm.sampleRate,
                    channels = mergedPcm.channels,
                    totalSourceFrames = mergedPcm.totalFrames,
                    sourceOffsetFrame = 0L,
                    lengthFrames = mergedPcm.totalFrames
                )
                val updatedTracks = proj.tracks.map { if (it.id == trk.id) it.copy(clips = listOf(mergedClip)) else it }
                commitProjectChange(proj.copy(tracks = updatedTracks, activeClipId = mergedId), "Merge clips")
            }
            setBusy(false)
        }
    }

    fun duplicateActiveClip() {
        val proj = _uiState.value.project ?: return
        val trk = _uiState.value.activeTrack ?: return
        val clip = _uiState.value.activeClip ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val newId = UUID.randomUUID().toString()
                val srcFile = File(clip.workingPcmPath)
                val dstFile = File(repo.editsDir(proj.id), "${newId}_dup.pcm32")
                if (srcFile.exists()) srcFile.copyTo(dstFile, overwrite = true)
                val newPeaks = File(repo.peaksDir(proj.id), "${newId}.peaks")
                val srcPeaks = File(clip.peaksCachePath)
                if (srcPeaks.exists()) srcPeaks.copyTo(newPeaks, overwrite = true)

                val tail = trk.clips.maxOfOrNull { it.timelineStartFrame + it.lengthFrames } ?: 0L
                val dup = clip.copy(
                    id = newId,
                    name = "${clip.name} Copy",
                    workingPcmPath = dstFile.absolutePath,
                    peaksCachePath = newPeaks.absolutePath,
                    timelineStartFrame = tail
                )
                val updatedTracks = proj.tracks.map {
                    if (it.id == trk.id) it.copy(clips = it.clips + dup) else it
                }
                commitProjectChange(proj.copy(tracks = updatedTracks, activeClipId = newId), "Duplicate clip")
            }
        }
    }

    // ==================== MULTITRACK, AUTOMATION, MARKERS & PODCAST ====================

    fun addTrack(name: String? = null, role: TrackRole = TrackRole.STANDARD) {
        val proj = _uiState.value.project ?: return
        val newTrack = Track(
            id = UUID.randomUUID().toString(),
            name = name ?: "Track ${proj.tracks.size + 1}",
            role = role
        )
        viewModelScope.launch {
            commitProjectChange(
                proj.copy(tracks = proj.tracks + newTrack, activeTrackId = newTrack.id),
                "Add ${newTrack.name}"
            )
        }
    }

    fun deleteTrack(trackId: String) {
        val proj = _uiState.value.project ?: return
        if (proj.tracks.size <= 1) {
            showBanner("At least one track must remain in the project.")
            return
        }
        val remaining = proj.tracks.filterNot { it.id == trackId }
        viewModelScope.launch {
            commitProjectChange(
                proj.copy(
                    tracks = remaining,
                    activeTrackId = remaining.firstOrNull()?.id,
                    activeClipId = remaining.firstOrNull()?.clips?.firstOrNull()?.id
                ),
                "Delete track"
            )
        }
    }

    fun updateTrackMix(trackId: String, volumeDb: Float? = null, pan: Float? = null, muted: Boolean? = null, solo: Boolean? = null) {
        val proj = _uiState.value.project ?: return
        val updated = proj.copy(
            tracks = proj.tracks.map { trk ->
                if (trk.id == trackId) {
                    trk.copy(
                        volumeDb = volumeDb ?: trk.volumeDb,
                        pan = pan ?: trk.pan,
                        muted = muted ?: trk.muted,
                        solo = solo ?: trk.solo
                    )
                } else trk
            }
        )
        _uiState.value = _uiState.value.copy(project = updated)
        if (_uiState.value.multitrackPreviewMode) {
            playback.bindMultitrack(updated)
        }
    }

    fun moveClipTimelinePosition(trackId: String, clipId: String, deltaMs: Long) {
        val proj = _uiState.value.project ?: return
        val deltaFrames = (deltaMs * proj.sampleRate) / 1000L
        val updated = proj.copy(
            tracks = proj.tracks.map { trk ->
                if (trk.id == trackId) {
                    trk.copy(clips = trk.clips.map { c ->
                        if (c.id == clipId) c.copy(timelineStartFrame = max(0L, c.timelineStartFrame + deltaFrames)) else c
                    })
                } else trk
            }
        )
        viewModelScope.launch {
            commitProjectChange(updated, "Move clip")
        }
    }

    fun updateClipProperties(clipId: String, gainDb: Float? = null, fadeInMs: Long? = null, fadeOutMs: Long? = null, groupId: String? = null) {
        val proj = _uiState.value.project ?: return
        val updated = proj.copy(
            tracks = proj.tracks.map { trk ->
                trk.copy(clips = trk.clips.map { c ->
                    if (c.id == clipId) {
                        c.copy(
                            clipGainDb = gainDb ?: c.clipGainDb,
                            fadeInFrames = fadeInMs?.let { (it * c.sampleRate) / 1000L } ?: c.fadeInFrames,
                            fadeOutFrames = fadeOutMs?.let { (it * c.sampleRate) / 1000L } ?: c.fadeOutFrames,
                            groupId = groupId ?: c.groupId
                        )
                    } else c
                })
            }
        )
        _uiState.value = _uiState.value.copy(project = updated)
        if (_uiState.value.multitrackPreviewMode) playback.bindMultitrack(updated)
    }

    fun applyCrossfadeOnTrack(trackId: String, crossfadeMs: Long = 300L) {
        val proj = _uiState.value.project ?: return
        val trk = proj.tracks.firstOrNull { it.id == trackId } ?: return
        if (trk.clips.size < 2) return
        val sorted = trk.clips.sortedBy { it.timelineStartFrame }.toMutableList()
        val fadeFrames = (crossfadeMs * proj.sampleRate) / 1000L
        for (i in 0 until sorted.size - 1) {
            val a = sorted[i]
            val b = sorted[i + 1]
            val overlapTarget = max(0L, a.timelineStartFrame + a.lengthFrames - fadeFrames)
            sorted[i] = a.copy(fadeOutFrames = fadeFrames)
            sorted[i + 1] = b.copy(timelineStartFrame = overlapTarget, fadeInFrames = fadeFrames)
        }
        val updated = proj.copy(tracks = proj.tracks.map { if (it.id == trackId) it.copy(clips = sorted) else it })
        viewModelScope.launch {
            commitProjectChange(updated, "Crossfade clips")
            showBanner("Applied ${crossfadeMs}ms crossfade on ${trk.name}")
        }
    }

    fun createTrackGroup(name: String, trackIds: List<String>) {
        val proj = _uiState.value.project ?: return
        val grp = TrackGroup(id = UUID.randomUUID().toString(), name = name.ifBlank { "Group ${proj.trackGroups.size + 1}" })
        val updated = proj.copy(
            trackGroups = proj.trackGroups + grp,
            tracks = proj.tracks.map { if (it.id in trackIds) it.copy(groupId = grp.id) else it }
        )
        viewModelScope.launch {
            commitProjectChange(updated, "Group tracks: ${grp.name}")
        }
    }

    fun addAutomationPointAtPlayhead(trackId: String, volumeDb: Float?, pan: Float?) {
        val proj = _uiState.value.project ?: return
        val frame = playback.state.value.positionFrame
        val updated = proj.copy(
            tracks = proj.tracks.map { trk ->
                if (trk.id == trackId) {
                    val volPts = if (volumeDb != null) {
                        (trk.volumeAutomation.filterNot { kotlin.math.abs(it.frame - frame) < 400 } +
                            VolumeAutomationPoint(frame, volumeDb)).sortedBy { it.frame }
                    } else trk.volumeAutomation
                    val panPts = if (pan != null) {
                        (trk.panAutomation.filterNot { kotlin.math.abs(it.frame - frame) < 400 } +
                            PanAutomationPoint(frame, pan)).sortedBy { it.frame }
                    } else trk.panAutomation
                    trk.copy(volumeAutomation = volPts, panAutomation = panPts)
                } else trk
            }
        )
        viewModelScope.launch {
            commitProjectChange(updated, "Add automation point")
        }
    }

    fun toggleBeatGridAndMetronome(beatGrid: Boolean? = null, metronome: Boolean? = null, bpm: Float? = null, countInBars: Int? = null) {
        val proj = _uiState.value.project ?: return
        val updated = proj.copy(
            beatGridEnabled = beatGrid ?: proj.beatGridEnabled,
            metronomeEnabled = metronome ?: proj.metronomeEnabled,
            bpm = bpm?.coerceIn(40f, 240f) ?: proj.bpm,
            countInBars = countInBars?.coerceIn(0, 4) ?: proj.countInBars
        )
        _uiState.value = _uiState.value.copy(project = updated)
        if (_uiState.value.multitrackPreviewMode) playback.bindMultitrack(updated)
    }

    fun addMarkerAtPlayhead(label: String) {
        val proj = _uiState.value.project ?: return
        val frame = playback.state.value.positionFrame
        val marker = TimelineMarker(
            id = UUID.randomUUID().toString(),
            frame = frame,
            label = label.ifBlank { "Marker ${proj.markers.size + 1}" }
        )
        viewModelScope.launch {
            commitProjectChange(proj.copy(markers = (proj.markers + marker).sortedBy { it.frame }), "Add marker")
        }
    }

    fun addRegionFromSelection(label: String) {
        val proj = _uiState.value.project ?: return
        val s = _uiState.value.selectionStartFrame
        val e = _uiState.value.selectionEndFrame
        if (e <= s) return
        val region = TimelineRegion(
            id = UUID.randomUUID().toString(),
            startFrame = s,
            endFrame = e,
            label = label.ifBlank { "Region ${proj.regions.size + 1}" }
        )
        viewModelScope.launch {
            commitProjectChange(proj.copy(regions = proj.regions + region), "Create region")
        }
    }

    fun balancePodcastLevels() {
        val proj = _uiState.value.project ?: return
        val updated = proj.copy(
            tracks = proj.tracks.map { trk ->
                when (trk.role) {
                    TrackRole.VOICE_HOST, TrackRole.VOICE_GUEST -> trk.copy(volumeDb = 1.5f)
                    TrackRole.BGM_MUSIC -> trk.copy(volumeDb = -16.0f)
                    TrackRole.INTRO_OUTRO -> trk.copy(volumeDb = -4.0f)
                    else -> trk
                }
            }
        )
        viewModelScope.launch {
            commitProjectChange(updated, "Balance Podcast Voice & BGM levels")
            showBanner("Balanced Voice (+1.5 dB) & Background Music (-16 dB)")
        }
    }

    // ==================== RECORDING ====================

    fun startRecording(sampleRate: Int, stereo: Boolean, monitor: Boolean, overdub: Boolean) {
        viewModelScope.launch {
            var proj = _uiState.value.project
            if (proj == null) {
                proj = repo.createEmptyProject("Recording ${System.currentTimeMillis() % 10000}", sampleRate, if (stereo) 2 else 1)
                loadProjectIntoState(proj, clearHistory = true)
            }
            if (overdub) {
                playback.bindMultitrack(proj)
                playback.seekTo(0L)
                playback.play()
            } else {
                playback.pause()
            }
            recorder.startRecording(
                projectId = proj.id,
                requestedSampleRate = sampleRate,
                stereo = stereo,
                enableMonitoring = monitor,
                overdub = overdub
            )
        }
    }

    fun stopRecordingAndCommit(takeName: String = "Mic Take") {
        viewModelScope.launch {
            playback.pause()
            val clip = recorder.stopAndFinalizeClip(takeName) ?: return@launch
            val proj = _uiState.value.project ?: return@launch
            val trk = _uiState.value.activeTrack
            val updatedTracks = if (trk != null && trk.clips.isEmpty()) {
                proj.tracks.map { if (it.id == trk.id) it.copy(clips = listOf(clip)) else it }
            } else {
                proj.tracks + Track(
                    id = UUID.randomUUID().toString(),
                    name = clip.name,
                    role = TrackRole.RECORDING,
                    clips = listOf(clip)
                )
            }
            val next = proj.copy(
                tracks = updatedTracks,
                activeTrackId = updatedTracks.last().id,
                activeClipId = clip.id
            )
            commitProjectChange(next, "Record ${clip.name}")
            repo.saveProject(next)
            showBanner("Recorded \"${clip.name}\"")
        }
    }

    // ==================== STAGE 2: EFFECTS CHAIN & ANALYSIS ====================

    fun addEffectNode(type: EffectType) {
        val proj = _uiState.value.project ?: return
        val trk = _uiState.value.activeTrack ?: return
        val node = EffectNode(id = UUID.randomUUID().toString(), type = type)
        updateActiveTrackChain(trk.effectChain + node, "Add ${type.displayName}")
    }

    fun updateEffectNode(node: EffectNode) {
        val trk = _uiState.value.activeTrack ?: return
        val newChain = trk.effectChain.map { if (it.id == node.id) node else it }
        updateActiveTrackChain(newChain, saveUndo = false)
    }

    fun removeEffectNode(nodeId: String) {
        val trk = _uiState.value.activeTrack ?: return
        updateActiveTrackChain(trk.effectChain.filterNot { it.id == nodeId }, "Remove effect")
    }

    fun moveEffectNode(index: Int, delta: Int) {
        val trk = _uiState.value.activeTrack ?: return
        val target = index + delta
        if (index !in trk.effectChain.indices || target !in trk.effectChain.indices) return
        val mutable = trk.effectChain.toMutableList()
        val item = mutable.removeAt(index)
        mutable.add(target, item)
        updateActiveTrackChain(mutable, "Reorder effects")
    }

    fun applyEffectChainPreset(nodes: List<EffectNode>, label: String) {
        val cloned = nodes.map { it.copy(id = UUID.randomUUID().toString()) }
        updateActiveTrackChain(cloned, "Load preset: $label")
    }

    fun resetEffectChain() {
        updateActiveTrackChain(emptyList(), "Reset effects chain")
    }

    fun saveCustomEffectPreset(name: String) {
        val trk = _uiState.value.activeTrack ?: return
        if (name.isBlank()) return
        viewModelScope.launch {
            repo.saveCustomEffectPreset(name.trim(), trk.effectChain)
            showBanner("Saved preset \"$name\"")
        }
    }

    private fun updateActiveTrackChain(newChain: List<EffectNode>, label: String = "Update FX", saveUndo: Boolean = true) {
        val proj = _uiState.value.project ?: return
        val trk = _uiState.value.activeTrack ?: return
        val updated = proj.copy(
            tracks = proj.tracks.map { if (it.id == trk.id) it.copy(effectChain = newChain) else it }
        )
        if (saveUndo) {
            viewModelScope.launch { commitProjectChange(updated, label) }
        } else {
            _uiState.value = _uiState.value.copy(project = updated)
        }
        playback.updatePreviewEffects(newChain)
    }

    fun renderEffectsChainToClip() {
        val proj = _uiState.value.project ?: return
        val trk = _uiState.value.activeTrack ?: return
        val (clip, paged) = activePagedPcm() ?: return
        val chain = trk.effectChain.filter { it.enabled }
        if (chain.isEmpty()) {
            showBanner("No enabled effects in chain to apply.")
            return
        }
        val (s, e) = effectiveSelection(clip)
        viewModelScope.launch {
            setBusy(true, "Processing Effects Chain...", 0.2f)
            withContext(Dispatchers.Default) {
                val processor = EffectsChainProcessor()
                val dst = File(repo.editsDir(proj.id), "${clip.id}_fx_${System.currentTimeMillis()}.pcm32")
                dst.delete()
                val outPcm = PagedPcmFile(dst, paged.sampleRate, paged.channels)
                if (s > 0L) paged.streamChunks(0L, s) { chunk, _ -> outPcm.appendBuffer(chunk) }
                val targetFrames = (e - s).toInt()
                val regionBuf = paged.readFrames(s, targetFrames)
                val processed = processor.process(regionBuf, chain, realtimeStreaming = false)
                outPcm.appendBuffer(processed)
                if (e < paged.totalFrames) paged.streamChunks(e, paged.totalFrames) { chunk, _ -> outPcm.appendBuffer(chunk) }
                replaceActiveClipPcm(clip, outPcm, "Apply Effects Chain")
            }
            setBusy(false)
            showBanner("Applied ${chain.size} effect(s) to clip")
        }
    }

    fun updateStaticAnalysis() {
        val (_, paged) = activePagedPcm() ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val sampleSlice = paged.readFrames(0L, min(paged.totalFrames, paged.sampleRate * 10L).toInt())
            val snap = AnalysisEngine.analyze(sampleSlice)
            _uiState.value = _uiState.value.copy(staticAnalysis = snap)
        }
    }

    // ==================== STAGE 3: GENUINE AI VOICE STUDIO ====================

    fun runAiVoiceEnhancement(strength: Float = 0.90f) {
        val proj = _uiState.value.project ?: return
        val (clip, paged) = activePagedPcm() ?: return
        viewModelScope.launch {
            setBusy(true, "Running GTCRN Neural Voice Enhancement...", 0.05f)
            try {
                val dst = File(repo.editsDir(proj.id), "${clip.id}_ai_${System.currentTimeMillis()}.pcm32")
                val outPcm = aiManager.runVoiceEnhancement(paged, dst, strength) { p ->
                    _uiState.value = _uiState.value.copy(busyProgress = p)
                }
                replaceActiveClipPcm(clip, outPcm, "AI Voice Enhancement (GTCRN)")
                showBanner("AI Voice Enhancement applied using GTCRN ONNX model")
            } catch (e: Exception) {
                showBanner("AI enhancement error: ${e.message}")
            } finally {
                setBusy(false)
            }
        }
    }

    fun downloadAiModel(modelId: String) {
        viewModelScope.launch {
            val res = aiManager.downloadModel(modelId)
            res.onSuccess { showBanner("Downloaded AI model ready for offline inference") }
                .onFailure { showBanner("Model download failed: ${it.message}") }
        }
    }

    fun runAiVocalSeparation() {
        val proj = _uiState.value.project ?: return
        val (clip, paged) = activePagedPcm() ?: return
        viewModelScope.launch {
            setBusy(true, "Separating Vocals & Instrumental (UVR-MDX-NET)...", 0.05f)
            try {
                val vocId = UUID.randomUUID().toString()
                val instId = UUID.randomUUID().toString()
                val vocPcmFile = File(repo.editsDir(proj.id), "${vocId}.pcm32")
                val instPcmFile = File(repo.editsDir(proj.id), "${instId}.pcm32")

                val (vocPcm, instPcm) = aiManager.runUvrSeparation(
                    modelId = AiModelRegistry.MODEL_UVR_VOCAL,
                    source = paged,
                    primaryOutPcm = vocPcmFile,
                    residualOutPcm = instPcmFile
                ) { p ->
                    _uiState.value = _uiState.value.copy(busyProgress = p)
                }

                val vocPeaks = File(repo.peaksDir(proj.id), "${vocId}.peaks").absolutePath
                val instPeaks = File(repo.peaksDir(proj.id), "${instId}.peaks").absolutePath
                repo.saveWaveformPyramid(vocPeaks, vocPcm.buildWaveformPyramid())
                repo.saveWaveformPyramid(instPeaks, instPcm.buildWaveformPyramid())

                val vocClip = clip.copy(
                    id = vocId,
                    name = "${clip.name} (Vocals Stem)",
                    workingPcmPath = vocPcm.file.absolutePath,
                    peaksCachePath = vocPeaks,
                    totalSourceFrames = vocPcm.totalFrames,
                    lengthFrames = vocPcm.totalFrames
                )
                val instClip = clip.copy(
                    id = instId,
                    name = "${clip.name} (Instrumental Stem)",
                    workingPcmPath = instPcm.file.absolutePath,
                    peaksCachePath = instPeaks,
                    totalSourceFrames = instPcm.totalFrames,
                    lengthFrames = instPcm.totalFrames
                )
                val newTracks = proj.tracks + listOf(
                    Track(id = UUID.randomUUID().toString(), name = "AI Vocals", role = TrackRole.VOICE_HOST, clips = listOf(vocClip)),
                    Track(id = UUID.randomUUID().toString(), name = "AI Instrumental", role = TrackRole.BGM_MUSIC, clips = listOf(instClip))
                )
                commitProjectChange(proj.copy(tracks = newTracks, activeTrackId = newTracks.last().id), "AI Stem Separation")
                navigateTo(DawSection.MULTITRACK)
                showBanner("Separated Vocals and Instrumental stems onto new tracks")
            } catch (e: Exception) {
                showBanner("AI separation error: ${e.message}")
            } finally {
                setBusy(false)
            }
        }
    }

    fun runAiNeuralDeReverb() {
        val proj = _uiState.value.project ?: return
        val (clip, paged) = activePagedPcm() ?: return
        viewModelScope.launch {
            setBusy(true, "Running FoxJoy Neural De-Reverb...", 0.05f)
            try {
                val dstDry = File(repo.editsDir(proj.id), "${clip.id}_dry_${System.currentTimeMillis()}.pcm32")
                val tmpTail = File(app.cacheDir, "reverb_tail_${System.currentTimeMillis()}.pcm32")
                val (dryPcm, _) = aiManager.runUvrSeparation(
                    modelId = AiModelRegistry.MODEL_UVR_DEREVERB,
                    source = paged,
                    primaryOutPcm = dstDry,
                    residualOutPcm = tmpTail
                ) { p ->
                    _uiState.value = _uiState.value.copy(busyProgress = p)
                }
                tmpTail.delete()
                replaceActiveClipPcm(clip, dryPcm, "AI Neural De-Reverb")
                showBanner("Applied AI Neural De-Reverb")
            } catch (e: Exception) {
                showBanner("AI De-Reverb error: ${e.message}")
            } finally {
                setBusy(false)
            }
        }
    }

    // ==================== STAGE 3: SMART EDITING ====================

    fun previewSmartSilenceDetection(pausesOnly: Boolean = false, thresholdDb: Float = -42f) {
        val (_, paged) = activePagedPcm() ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val buf = paged.readFrames(0L, min(paged.totalFrames, paged.sampleRate * 300L).toInt())
            val found = if (pausesOnly) {
                SmartEditEngine.detectPauses(buf, thresholdDb = thresholdDb)
            } else {
                SmartEditEngine.detectSilences(buf, thresholdDb = thresholdDb)
            }
            _uiState.value = _uiState.value.copy(
                smartPreview = SmartPreviewState(
                    modeLabel = if (pausesOnly) "Detected Pauses (${found.size})" else "Detected Silences (${found.size})",
                    intervals = found,
                    selectedForAction = found.indices.toSet()
                )
            )
        }
    }

    fun toggleSmartIntervalSelection(index: Int) {
        val sp = _uiState.value.smartPreview ?: return
        val next = if (index in sp.selectedForAction) sp.selectedForAction - index else sp.selectedForAction + index
        _uiState.value = _uiState.value.copy(smartPreview = sp.copy(selectedForAction = next))
    }

    fun applySmartSilenceRemoval() {
        val proj = _uiState.value.project ?: return
        val sp = _uiState.value.smartPreview ?: return
        val (clip, paged) = activePagedPcm() ?: return
        val chosen = sp.intervals.filterIndexed { idx, _ -> idx in sp.selectedForAction }
        if (chosen.isEmpty()) return

        viewModelScope.launch {
            setBusy(true, "Removing ${chosen.size} silent segments...")
            withContext(Dispatchers.Default) {
                val buf = paged.readFrames(0L, paged.totalFrames.toInt())
                val compacted = SmartEditEngine.removeIntervals(buf, chosen)
                val dst = File(repo.editsDir(proj.id), "${clip.id}_smart_${System.currentTimeMillis()}.pcm32")
                val outPcm = PagedPcmFile(dst, paged.sampleRate, paged.channels).apply { writeAll(compacted) }
                replaceActiveClipPcm(clip, outPcm, "Smart Remove Silences")
            }
            _uiState.value = _uiState.value.copy(smartPreview = null)
            setBusy(false)
            showBanner("Removed ${chosen.size} silent segment(s)")
        }
    }

    fun dismissSmartPreview() {
        _uiState.value = _uiState.value.copy(smartPreview = null)
    }

    fun runSmartTrimPreview() {
        val (_, paged) = activePagedPcm() ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val buf = paged.readFrames(0L, min(paged.totalFrames, paged.sampleRate * 300L).toInt())
            val (s, e) = SmartEditEngine.smartTrimBounds(buf)
            setSelectionRange(s.toLong(), e.toLong())
            showBanner("Smart Trim selected active bounds (${s * 1000L / paged.sampleRate}ms – ${e * 1000L / paged.sampleRate}ms)")
        }
    }

    fun detectBeatsAndUpdateGrid() {
        val proj = _uiState.value.project ?: return
        val (_, paged) = activePagedPcm() ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val buf = paged.readFrames(0L, min(paged.totalFrames, paged.sampleRate * 90L).toInt())
            val res = SmartEditEngine.detectBeatsAndTempo(buf)
            val roundedBpm = kotlin.math.round(res.bpm * 10f) / 10f
            val next = proj.copy(bpm = roundedBpm, beatGridEnabled = true)
            _uiState.value = _uiState.value.copy(
                project = next,
                smartPreview = SmartPreviewState(
                    modeLabel = "Detected Tempo: $roundedBpm BPM (${(res.confidence * 100).toInt()}% conf)",
                    detectedBpm = roundedBpm,
                    beatFrames = res.beatFrames
                )
            )
            showBanner("Detected $roundedBpm BPM & enabled Beat Grid")
        }
    }

    fun detectRegionsAutomatically() {
        val proj = _uiState.value.project ?: return
        val (_, paged) = activePagedPcm() ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val buf = paged.readFrames(0L, min(paged.totalFrames, paged.sampleRate * 300L).toInt())
            val detected = SmartEditEngine.detectAudioRegions(buf)
            val regions = detected.mapIndexed { idx, iv ->
                TimelineRegion(
                    id = UUID.randomUUID().toString(),
                    startFrame = iv.startFrame,
                    endFrame = iv.endFrame,
                    label = "Region ${idx + 1}"
                )
            }
            commitProjectChange(proj.copy(regions = regions), "Auto-detect ${regions.size} regions")
            showBanner("Detected ${regions.size} audio region(s)")
        }
    }

    fun smartAlignActiveClipToTrack1() {
        val proj = _uiState.value.project ?: return
        val refClip = proj.tracks.firstOrNull()?.clips?.firstOrNull() ?: return
        val activeTrk = _uiState.value.activeTrack ?: return
        val activeClip = _uiState.value.activeClip ?: return
        if (refClip.id == activeClip.id) {
            showBanner("Select a clip on Track 2+ to align against Track 1.")
            return
        }
        viewModelScope.launch(Dispatchers.Default) {
            val refPaged = PagedPcmFile(File(refClip.workingPcmPath), refClip.sampleRate, refClip.channels)
            val tgtPaged = PagedPcmFile(File(activeClip.workingPcmPath), activeClip.sampleRate, activeClip.channels)
            val frames = min(refClip.sampleRate * 10, min(refPaged.totalFrames, tgtPaged.totalFrames).toInt())
            val refBuf = refPaged.readFrames(0L, frames)
            val tgtBuf = tgtPaged.readFrames(0L, frames)
            val shift = SmartEditEngine.findBestAlignmentOffset(refBuf, tgtBuf, refClip.sampleRate * 2)
            val newStart = max(0L, refClip.timelineStartFrame - shift)
            val updated = proj.copy(
                tracks = proj.tracks.map { t ->
                    if (t.id == activeTrk.id) {
                        t.copy(clips = t.clips.map { c ->
                            if (c.id == activeClip.id) c.copy(timelineStartFrame = newStart) else c
                        })
                    } else t
                }
            )
            commitProjectChange(updated, "Smart Align Clip")
            showBanner("Aligned \"${activeClip.name}\" by ${shift * 1000L / refClip.sampleRate} ms")
        }
    }

    // ==================== MASTERING & EXPORT ====================

    fun updateMasteringConfig(config: MasteringConfig) {
        val proj = _uiState.value.project ?: return
        val updated = proj.copy(masteringConfig = config)
        _uiState.value = _uiState.value.copy(project = updated)
        playback.updatePreviewMastering(config, config.bypass)
    }

    fun toggleMasteringAbComparison() {
        val proj = _uiState.value.project ?: return
        val cfg = proj.masteringConfig.copy(bypass = !proj.masteringConfig.bypass)
        updateMasteringConfig(cfg)
    }

    fun analyzeMasteringPreview() {
        val proj = _uiState.value.project ?: return
        viewModelScope.launch(Dispatchers.Default) {
            setBusy(true, "Analyzing Master Chain...")
            val mixer = MultitrackMixer()
            val mix = if (proj.tracks.any { it.clips.isNotEmpty() }) {
                mixer.bounceOffline(proj)
            } else {
                activePagedPcm()?.second?.let { it.readFrames(0L, it.totalFrames.toInt()) }
            }
            if (mix != null) {
                val (_, report) = MasteringEngine.master(mix, proj.masteringConfig.copy(bypass = false))
                _uiState.value = _uiState.value.copy(lastMasteringReport = report)
            }
            setBusy(false)
        }
    }

    fun updateExportConfig(config: ExportConfig) {
        _uiState.value = _uiState.value.copy(exportConfig = config)
    }

    fun saveCustomExportPreset(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            repo.saveCustomExportPreset(name.trim(), _uiState.value.exportConfig)
            showBanner("Saved export preset \"$name\"")
        }
    }

    fun startExport() {
        val proj = _uiState.value.project ?: return
        val cfg = _uiState.value.exportConfig
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isExporting = true, exportProgress = 0f, exportStatus = "Starting export...")
            try {
                val singleOverride = if (!_uiState.value.multitrackPreviewMode && proj.tracks.size == 1 && proj.tracks[0].clips.size == 1) {
                    activePagedPcm()?.second
                } else null

                val result = exporter.exportProject(proj, cfg, singleOverride) { p, msg ->
                    _uiState.value = _uiState.value.copy(exportProgress = p, exportStatus = msg)
                }
                _uiState.value = _uiState.value.copy(
                    isExporting = false,
                    lastExportResult = result,
                    lastMasteringReport = result.masteringReport ?: _uiState.value.lastMasteringReport
                )
                refreshStorageUsage()
                showBanner("Exported ${result.outputFile.name} (${result.fileSizeBytes / 1024} KB)")
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(isExporting = false, exportStatus = "Error: ${e.message}")
                showBanner("Export failed: ${e.message}")
            }
        }
    }

    fun saveLastExportToSafUri(uri: Uri) {
        val file = _uiState.value.lastExportResult?.outputFile ?: return
        viewModelScope.launch {
            runCatching { exporter.copyExportToSafUri(file, uri) }
                .onSuccess { showBanner("Saved ${file.name} to chosen location") }
                .onFailure { showBanner("Save to device failed: ${it.message}") }
        }
    }

    // ==================== SETTINGS & STORAGE ====================

    fun updateSettings(newSettings: AppSettings) {
        viewModelScope.launch {
            repo.saveSettings(newSettings)
            playback.updatePreferences(newSettings.backgroundPlaybackEnabled, newSettings.bufferSizeFrames)
            startAutosaveLoop(newSettings.autosaveIntervalSec)
            _uiState.value = _uiState.value.copy(settings = newSettings)
        }
    }

    fun refreshStorageUsage() {
        _uiState.value = _uiState.value.copy(storageUsage = repo.calculateStorageUsageBytes())
    }

    fun cleanupStorageCaches() {
        viewModelScope.launch {
            val freed = repo.cleanupOrphanedCaches()
            refreshStorageUsage()
            showBanner("Cleaned ${freed / 1024} KB of temporary cache")
        }
    }

    private fun setBusy(busy: Boolean, message: String = "", progress: Float = 0f) {
        _uiState.value = _uiState.value.copy(isBusy = busy, busyMessage = message, busyProgress = progress)
    }

    override fun onCleared() {
        playback.release()
        super.onCleared()
    }
}
