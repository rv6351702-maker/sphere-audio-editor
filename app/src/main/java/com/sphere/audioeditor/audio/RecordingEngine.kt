package com.sphere.audioeditor.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import com.sphere.audioeditor.project.AudioClip
import com.sphere.audioeditor.project.ProjectRepository
import com.sphere.dsp.AudioMath
import com.sphere.dsp.PagedPcmFile
import com.sphere.dsp.SampleBuffer
import com.sphere.dsp.StreamingWavWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import kotlin.math.abs

enum class RecordingStatus {
    IDLE,
    RECORDING,
    PAUSED
}

data class RecordingState(
    val status: RecordingStatus = RecordingStatus.IDLE,
    val sampleRate: Int = 48000,
    val channels: Int = 1,
    val durationMs: Long = 0L,
    val livePeakDb: Float = AudioMath.MIN_DB,
    val clipped: Boolean = false,
    val liveWaveformTail: List<Float> = emptyList(),
    val monitoringActive: Boolean = false,
    val overdubActive: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Real-time AudioRecord capture engine supporting:
 * - Selectable sample rates (16k / 44.1k / 48k / 96k with automatic hardware fallback)
 * - Mono / Stereo capture
 * - Pause and Resume recording seamlessly into a single continuous take
 * - Live waveform & dBFS peak/clip monitoring
 * - Optional headphone monitoring pass-through
 * - Overdub synchronization with playback engine
 */
class RecordingEngine(
    private val context: Context,
    private val repo: ProjectRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(RecordingState())
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    private var recordJob: Job? = null
    private var currentPcmFile: PagedPcmFile? = null
    private var currentWavFile: File? = null
    private var currentClipId: String = ""
    private var currentProjectId: String = ""
    private var wavWriter: StreamingWavWriter? = null

    @Volatile private var pausedFlag = false
    @Volatile private var stopRequested = false
    @Volatile private var monitorEnabled = false

    fun supportedSampleRates(): List<Int> {
        val candidates = listOf(16000, 44100, 48000, 96000)
        return candidates.filter { sr ->
            AudioRecord.getMinBufferSize(
                sr,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ) > 0
        }.ifEmpty { listOf(44100) }
    }

    @SuppressLint("MissingPermission")
    fun startRecording(
        projectId: String,
        requestedSampleRate: Int = 48000,
        stereo: Boolean = false,
        enableMonitoring: Boolean = false,
        overdub: Boolean = false
    ) {
        if (_state.value.status != RecordingStatus.IDLE) return

        val chMask = if (stereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val channels = if (stereo) 2 else 1
        var sr = requestedSampleRate
        var minBuf = AudioRecord.getMinBufferSize(sr, chMask, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) {
            sr = 44100
            minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        }
        if (minBuf <= 0) {
            _state.value = _state.value.copy(errorMessage = "Microphone hardware unavailable on this device.")
            return
        }

        currentProjectId = projectId
        currentClipId = UUID.randomUUID().toString()
        val wavOut = File(repo.sourcesDir(projectId), "rec_${currentClipId}.wav")
        val pcmOut = File(repo.editsDir(projectId), "${currentClipId}_work.pcm32")
        wavOut.delete()
        pcmOut.delete()

        currentWavFile = wavOut
        currentPcmFile = PagedPcmFile(pcmOut, sr, channels)
        wavWriter = StreamingWavWriter(wavOut, sr, channels, 16)

        pausedFlag = false
        stopRequested = false
        monitorEnabled = enableMonitoring

        _state.value = RecordingState(
            status = RecordingStatus.RECORDING,
            sampleRate = sr,
            channels = channels,
            monitoringActive = enableMonitoring,
            overdubActive = overdub
        )

        recordJob = scope.launch {
            val bufSamples = (minBuf / 2).coerceAtLeast(2048)
            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sr,
                    chMask,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    status = RecordingStatus.IDLE,
                    errorMessage = e.message ?: "Failed to initialize AudioRecord"
                )
                return@launch
            }

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                _state.value = _state.value.copy(
                    status = RecordingStatus.IDLE,
                    errorMessage = "AudioRecord failed to initialize (check microphone permission)"
                )
                return@launch
            }

            var monitorTrack: AudioTrack? = null
            if (enableMonitoring) {
                val outMask = if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
                val outMin = AudioTrack.getMinBufferSize(sr, outMask, AudioFormat.ENCODING_PCM_16BIT)
                    .coerceAtLeast(bufSamples * 2)
                monitorTrack = runCatching {
                    AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setSampleRate(sr)
                                .setChannelMask(outMask)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .build()
                        )
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .setBufferSizeInBytes(outMin)
                        .build().apply { play() }
                }.getOrNull()
            }

            val shortBuf = ShortArray(bufSamples)
            val waveTail = ArrayDeque<Float>(120)
            var totalFramesRecorded = 0L

            recorder.startRecording()
            try {
                while (isActive && !stopRequested) {
                    val read = recorder.read(shortBuf, 0, shortBuf.size)
                    if (read <= 0) continue
                    if (pausedFlag) continue

                    val chunk = SampleBuffer.fromInterleavedShorts(sr, channels, shortBuf, read)
                    currentPcmFile?.appendBuffer(chunk)
                    wavWriter?.writeBuffer(chunk)

                    if (monitorEnabled && monitorTrack != null) {
                        monitorTrack.write(shortBuf, 0, read, AudioTrack.WRITE_NON_BLOCKING)
                    }

                    totalFramesRecorded += chunk.frameCount
                    var peak = 0f
                    for (i in 0 until read) {
                        val a = abs(shortBuf[i] / 32768.0f)
                        if (a > peak) peak = a
                    }
                    if (waveTail.size >= 100) waveTail.removeFirst()
                    waveTail.addLast(peak)

                    _state.value = _state.value.copy(
                        durationMs = (totalFramesRecorded * 1000L) / sr,
                        livePeakDb = AudioMath.linearToDb(peak),
                        clipped = _state.value.clipped || peak >= 0.995f,
                        liveWaveformTail = waveTail.toList()
                    )
                }
            } finally {
                runCatching {
                    recorder.stop()
                    recorder.release()
                }
                runCatching {
                    monitorTrack?.stop()
                    monitorTrack?.release()
                }
            }
        }
    }

    fun pauseRecording() {
        if (_state.value.status == RecordingStatus.RECORDING) {
            pausedFlag = true
            _state.value = _state.value.copy(status = RecordingStatus.PAUSED)
        }
    }

    fun resumeRecording() {
        if (_state.value.status == RecordingStatus.PAUSED) {
            pausedFlag = false
            _state.value = _state.value.copy(status = RecordingStatus.RECORDING)
        }
    }

    fun toggleMonitoring(enabled: Boolean) {
        monitorEnabled = enabled
        _state.value = _state.value.copy(monitoringActive = enabled)
    }

    suspend fun stopAndFinalizeClip(clipName: String = "Recording"): AudioClip? {
        if (_state.value.status == RecordingStatus.IDLE) return null
        stopRequested = true
        recordJob?.join()
        recordJob = null
        runCatching { wavWriter?.close() }
        wavWriter = null

        val pcm = currentPcmFile
        val wav = currentWavFile
        _state.value = RecordingState(status = RecordingStatus.IDLE)

        if (pcm == null || wav == null || pcm.totalFrames == 0L) return null

        val peaksFile = File(repo.peaksDir(currentProjectId), "${currentClipId}.peaks")
        val pyramid = pcm.buildWaveformPyramid()
        repo.saveWaveformPyramid(peaksFile.absolutePath, pyramid)

        return AudioClip(
            id = currentClipId,
            name = clipName,
            sourceFilePath = wav.absolutePath,
            workingPcmPath = pcm.file.absolutePath,
            peaksCachePath = peaksFile.absolutePath,
            sampleRate = pcm.sampleRate,
            channels = pcm.channels,
            totalSourceFrames = pcm.totalFrames,
            timelineStartFrame = 0L,
            sourceOffsetFrame = 0L,
            lengthFrames = pcm.totalFrames,
            colorHex = 0xFFF43F5E
        )
    }
}
