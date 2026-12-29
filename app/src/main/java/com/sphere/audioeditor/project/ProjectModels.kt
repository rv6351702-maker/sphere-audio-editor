package com.sphere.audioeditor.project

import com.sphere.dsp.AudioInterval
import com.sphere.dsp.EffectNode
import com.sphere.dsp.MasteringConfig
import kotlinx.serialization.Serializable

@Serializable
data class VolumeAutomationPoint(
    val frame: Long,
    val gainDb: Float // -48..+12 dB
)

@Serializable
data class PanAutomationPoint(
    val frame: Long,
    val pan: Float // -1..+1
)

@Serializable
data class AudioClip(
    val id: String,
    val name: String,
    val sourceFilePath: String,        // Original preserved source file or imported reference
    val workingPcmPath: String,        // Disk-backed PagedPcmFile (.pcm32)
    val peaksCachePath: String,        // Serialized WaveformPyramid cache
    val sampleRate: Int = 44100,
    val channels: Int = 2,
    val totalSourceFrames: Long = 0L,
    val timelineStartFrame: Long = 0L,
    val sourceOffsetFrame: Long = 0L,
    val lengthFrames: Long = 0L,
    val clipGainDb: Float = 0.0f,
    val fadeInFrames: Long = 0L,
    val fadeOutFrames: Long = 0L,
    val groupId: String? = null,
    val colorHex: Long = 0xFF22D3EE
)

@Serializable
enum class TrackRole {
    STANDARD,
    VOICE_HOST,
    VOICE_GUEST,
    INTRO_OUTRO,
    BGM_MUSIC,
    RECORDING
}

@Serializable
data class Track(
    val id: String,
    val name: String,
    val role: TrackRole = TrackRole.STANDARD,
    val clips: List<AudioClip> = emptyList(),
    val volumeDb: Float = 0.0f,
    val pan: Float = 0.0f,
    val muted: Boolean = false,
    val solo: Boolean = false,
    val armedForRecord: Boolean = false,
    val groupId: String? = null,
    val effectChain: List<EffectNode> = emptyList(),
    val volumeAutomation: List<VolumeAutomationPoint> = emptyList(),
    val panAutomation: List<PanAutomationPoint> = emptyList()
)

@Serializable
data class TrackGroup(
    val id: String,
    val name: String,
    val colorHex: Long = 0xFF8B5CF6,
    val muted: Boolean = false,
    val solo: Boolean = false,
    val volumeDb: Float = 0.0f
)

@Serializable
data class TimelineMarker(
    val id: String,
    val frame: Long,
    val label: String,
    val colorHex: Long = 0xFF22D3EE
)

@Serializable
data class TimelineRegion(
    val id: String,
    val startFrame: Long,
    val endFrame: Long,
    val label: String,
    val colorHex: Long = 0xFF3B82F6
)

@Serializable
data class SphereProject(
    val id: String,
    val name: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val sampleRate: Int = 44100,
    val channels: Int = 2,
    val bpm: Float = 120.0f,
    val beatGridEnabled: Boolean = false,
    val metronomeEnabled: Boolean = false,
    val countInBars: Int = 1,
    val tracks: List<Track> = emptyList(),
    val trackGroups: List<TrackGroup> = emptyList(),
    val markers: List<TimelineMarker> = emptyList(),
    val regions: List<TimelineRegion> = emptyList(),
    val masterChain: List<EffectNode> = emptyList(),
    val masteringConfig: MasteringConfig = MasteringConfig(),
    val activeTrackId: String? = null,
    val activeClipId: String? = null,
    val isPodcastTemplate: Boolean = false
)

@Serializable
enum class ExportFormat(val extension: String, val mimeType: String, val displayName: String) {
    WAV("wav", "audio/wav", "WAV (Lossless PCM)"),
    MP3("mp3", "audio/mpeg", "MP3 (LAME)"),
    AAC_M4A("m4a", "audio/mp4", "AAC / M4A"),
    FLAC("flac", "audio/flac", "FLAC (Lossless)")
}

@Serializable
data class ExportConfig(
    val fileName: String = "Sphere_Mix",
    val format: ExportFormat = ExportFormat.WAV,
    val sampleRate: Int = 44100,
    val bitrateKbps: Int = 256,
    val wavBitDepth: Int = 16,
    val mono: Boolean = false,
    val applyMastering: Boolean = true,
    val exportSelectedRegionOnly: Boolean = false
)

@Serializable
enum class AppAccentTheme(val label: String, val primaryHex: Long, val secondaryHex: Long) {
    CYAN_COBALT("Cyan & Cobalt", 0xFF22D3EE, 0xFF3B82F6),
    VIOLET_NEON("Electric Violet", 0xFFA855F7, 0xFF22D3EE),
    EMERALD_STUDIO("Studio Emerald", 0xFF10B981, 0xFF06B6D4)
}

@Serializable
data class AppSettings(
    val accentTheme: AppAccentTheme = AppAccentTheme.CYAN_COBALT,
    val highContrastDark: Boolean = false,
    val defaultSampleRate: Int = 44100,
    val defaultExportFormat: ExportFormat = ExportFormat.WAV,
    val defaultBitrateKbps: Int = 256,
    val recordingQualityLabel: String = "Studio (48kHz / 16-bit)",
    val recordingSampleRate: Int = 48000,
    val recordingStereo: Boolean = false,
    val enableHeadphoneMonitor: Boolean = false,
    val backgroundPlaybackEnabled: Boolean = true,
    val autosaveIntervalSec: Int = 20,
    val bufferSizeFrames: Int = 2048
)

data class SmartPreviewState(
    val modeLabel: String = "",
    val intervals: List<AudioInterval> = emptyList(),
    val selectedForAction: Set<Int> = emptySet(),
    val detectedBpm: Float? = null,
    val beatFrames: List<Long> = emptyList()
)
