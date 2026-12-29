package com.sphere.audioeditor.ui

import com.sphere.audioeditor.audio.ExportResult
import com.sphere.audioeditor.project.AppSettings
import com.sphere.audioeditor.project.AudioClip
import com.sphere.audioeditor.project.ExportConfig
import com.sphere.audioeditor.project.SmartPreviewState
import com.sphere.audioeditor.project.SphereProject
import com.sphere.dsp.AudioAnalysisSnapshot
import com.sphere.dsp.MasteringReport
import com.sphere.dsp.SampleBuffer
import com.sphere.dsp.WaveformPyramid

enum class DawSection(val title: String, val shortLabel: String) {
    HOME("Projects", "Home"),
    EDITOR("Waveform Editor", "Editor"),
    MULTITRACK("Multitrack Studio", "Tracks"),
    RECORD("Recording Studio", "Record"),
    EFFECTS("Effects & AI Studio", "FX / AI"),
    MASTERING("Mastering Studio", "Master"),
    EXPORT("Export Mix", "Export"),
    SETTINGS("Settings", "Settings")
}

data class EditSnapshot(
    val project: SphereProject,
    val description: String
)

data class SphereUiState(
    val section: DawSection = DawSection.HOME,
    val project: SphereProject? = null,
    val recoverableProject: SphereProject? = null,
    val settings: AppSettings = AppSettings(),
    val activeWaveform: WaveformPyramid? = null,
    val selectionStartFrame: Long = 0L,
    val selectionEndFrame: Long = 0L,
    val zoomLevel: Float = 1.0f,
    val scrollOffsetRatio: Float = 0.0f,
    val clipboardBuffer: SampleBuffer? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val undoLabel: String = "",
    val redoLabel: String = "",
    val multitrackPreviewMode: Boolean = false,
    val smartPreview: SmartPreviewState? = null,
    val exportConfig: ExportConfig = ExportConfig(),
    val exportProgress: Float = 0f,
    val exportStatus: String = "",
    val isExporting: Boolean = false,
    val lastExportResult: ExportResult? = null,
    val isBusy: Boolean = false,
    val busyMessage: String = "",
    val busyProgress: Float = 0f,
    val lastMasteringReport: MasteringReport? = null,
    val staticAnalysis: AudioAnalysisSnapshot = AudioAnalysisSnapshot(),
    val storageUsage: Triple<Long, Long, Long> = Triple(0L, 0L, 0L),
    val flacSupported: Boolean = false,
    val statusBanner: String? = null
) {
    val activeTrack get() = project?.tracks?.firstOrNull { it.id == project.activeTrackId }
        ?: project?.tracks?.firstOrNull()

    val activeClip: AudioClip?
        get() {
            val trk = activeTrack ?: return null
            return trk.clips.firstOrNull { it.id == project?.activeClipId } ?: trk.clips.firstOrNull()
        }
}
