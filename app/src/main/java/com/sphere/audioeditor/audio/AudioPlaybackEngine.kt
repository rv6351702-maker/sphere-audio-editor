package com.sphere.audioeditor.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.PlaybackParams
import com.sphere.audioeditor.project.SphereProject
import com.sphere.dsp.AnalysisEngine
import com.sphere.dsp.AudioAnalysisSnapshot
import com.sphere.dsp.EffectNode
import com.sphere.dsp.EffectsChainProcessor
import com.sphere.dsp.MasteringConfig
import com.sphere.dsp.MasteringEngine
import com.sphere.dsp.PagedPcmFile
import com.sphere.dsp.SampleBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

data class PlaybackState(
    val isPlaying: Boolean = false,
    val positionFrame: Long = 0L,
    val totalFrames: Long = 0L,
    val sampleRate: Int = 44100,
    val speed: Float = 1.0f,
    val loopEnabled: Boolean = false,
    val loopStartFrame: Long = 0L,
    val loopEndFrame: Long = 0L,
    val masteringAbBypass: Boolean = false
)

/**
 * Low-latency streaming AudioTrack playback engine supporting:
 * - Single-clip PagedPcmFile playback OR full MultitrackMixer live mixdown
 * - Live non-destructive EffectsChain + Mastering A/B preview
 * - Playback speed (0.5x..2.0x), A-B loop, Seek
 * - Android AudioFocus & ACTION_AUDIO_BECOMING_NOISY handling
 * - Real-time AnalysisEngine metering (LUFS, Peak, RMS, True Peak, Spectrum)
 */
class AudioPlaybackEngine(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val _analysis = MutableStateFlow(AudioAnalysisSnapshot())
    val analysis: StateFlow<AudioAnalysisSnapshot> = _analysis.asStateFlow()

    private var playJob: Job? = null
    private var audioTrack: AudioTrack? = null
    private var focusRequest: AudioFocusRequest? = null

    @Volatile private var currentSource: PagedPcmFile? = null
    @Volatile private var currentProject: SphereProject? = null
    @Volatile private var useMultitrackMode: Boolean = false
    @Volatile private var previewEffects: List<EffectNode> = emptyList()
    @Volatile private var previewMastering: MasteringConfig? = null
    @Volatile private var backgroundEnabled: Boolean = true
    @Volatile private var projectTitle: String = "Sphere Audio Editor"
    @Volatile private var bufferFrames: Int = 2048

    private val liveChainProcessor = EffectsChainProcessor()
    private val multitrackMixer = MultitrackMixer()

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                pause()
            }
        }
    }
    private var noisyRegistered = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                audioTrack?.setVolume(0.25f)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                audioTrack?.setVolume(1.0f)
            }
        }
    }

    init {
        scope.launch {
            PlaybackForegroundService.transportActions.collect { action ->
                when (action) {
                    PlaybackForegroundService.ACTION_TOGGLE -> togglePlayPause()
                    PlaybackForegroundService.ACTION_STOP -> stop()
                }
            }
        }
    }

    fun bindSingleSource(
        source: PagedPcmFile?,
        title: String = "Audio Editor",
        effects: List<EffectNode> = emptyList()
    ) {
        currentSource = source
        useMultitrackMode = false
        projectTitle = title
        previewEffects = effects
        val total = source?.totalFrames ?: 0L
        val sr = source?.sampleRate ?: 44100
        _state.value = _state.value.copy(
            totalFrames = total,
            sampleRate = sr,
            positionFrame = _state.value.positionFrame.coerceIn(0L, total),
            loopEndFrame = if (_state.value.loopEndFrame <= 0L || _state.value.loopEndFrame > total) total else _state.value.loopEndFrame
        )
    }

    fun bindMultitrack(project: SphereProject) {
        currentProject = project
        useMultitrackMode = true
        projectTitle = project.name
        val total = multitrackMixer.computeTotalFrames(project)
        _state.value = _state.value.copy(
            totalFrames = total,
            sampleRate = project.sampleRate,
            positionFrame = _state.value.positionFrame.coerceIn(0L, total),
            loopEndFrame = if (_state.value.loopEndFrame <= 0L || _state.value.loopEndFrame > total) total else _state.value.loopEndFrame
        )
    }

    fun updatePreviewEffects(effects: List<EffectNode>) {
        previewEffects = effects
    }

    fun updatePreviewMastering(config: MasteringConfig?, bypass: Boolean) {
        previewMastering = config
        _state.value = _state.value.copy(masteringAbBypass = bypass)
    }

    fun updatePreferences(backgroundPlayback: Boolean, bufferSizeFrames: Int) {
        backgroundEnabled = backgroundPlayback
        bufferFrames = bufferSizeFrames.coerceIn(512, 8192)
    }

    fun setLoop(enabled: Boolean, startFrame: Long = _state.value.loopStartFrame, endFrame: Long = _state.value.loopEndFrame) {
        val total = _state.value.totalFrames
        val s = startFrame.coerceIn(0L, total)
        val e = endFrame.coerceIn(s, total)
        _state.value = _state.value.copy(
            loopEnabled = enabled,
            loopStartFrame = s,
            loopEndFrame = if (e > s) e else total
        )
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.0f)
        _state.value = _state.value.copy(speed = clamped)
        runCatching {
            audioTrack?.playbackParams = PlaybackParams().setSpeed(clamped)
        }
    }

    fun seekTo(frame: Long) {
        val clamped = frame.coerceIn(0L, _state.value.totalFrames)
        _state.value = _state.value.copy(positionFrame = clamped)
    }

    fun togglePlayPause() {
        if (_state.value.isPlaying) pause() else play()
    }

    fun play() {
        if (_state.value.isPlaying) return
        val total = _state.value.totalFrames
        if (total <= 0L) return

        if (_state.value.positionFrame >= total) {
            _state.value = _state.value.copy(positionFrame = 0L)
        }

        if (!requestAudioFocus()) return
        registerNoisy()

        liveChainProcessor.reset()
        multitrackMixer.resetEffects()

        _state.value = _state.value.copy(isPlaying = true)
        if (backgroundEnabled) {
            PlaybackForegroundService.updateNotification(context, projectTitle, isPlaying = true)
        }

        playJob?.cancel()
        playJob = scope.launch {
            val sr = _state.value.sampleRate.coerceIn(8000, 192000)
            val chunkSize = bufferFrames
            val minBufBytes = AudioTrack.getMinBufferSize(
                sr,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(chunkSize * 4 * 2)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sr)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(minBufBytes)
                .build()

            audioTrack = track
            runCatching {
                if (_state.value.speed != 1.0f) {
                    track.playbackParams = PlaybackParams().setSpeed(_state.value.speed)
                }
            }
            track.play()

            try {
                while (isActive && _state.value.isPlaying) {
                    val curState = _state.value
                    val pos = curState.positionFrame
                    val endLimit = if (curState.loopEnabled && curState.loopEndFrame > curState.loopStartFrame) {
                        curState.loopEndFrame
                    } else {
                        curState.totalFrames
                    }

                    if (pos >= endLimit) {
                        if (curState.loopEnabled) {
                            _state.value = curState.copy(positionFrame = curState.loopStartFrame)
                            continue
                        } else {
                            break
                        }
                    }

                    val toRead = min(chunkSize.toLong(), endLimit - pos).toInt().coerceAtLeast(1)
                    var buffer: SampleBuffer = if (useMultitrackMode) {
                        val proj = currentProject ?: break
                        multitrackMixer.renderWindow(proj, pos, toRead, realtimeStreaming = true)
                    } else {
                        val src = currentSource ?: break
                        src.readFrames(pos, toRead)
                    }

                    if (buffer.frameCount == 0) break

                    // Apply live preview effects chain (for single-track editor or master bus)
                    val activeEffects = if (useMultitrackMode) {
                        currentProject?.masterChain.orEmpty()
                    } else {
                        previewEffects
                    }
                    if (activeEffects.any { it.enabled }) {
                        buffer = liveChainProcessor.process(buffer, activeEffects, realtimeStreaming = true)
                    }

                    // Live Mastering A/B preview (when enabled & not bypassed)
                    val masterCfg = previewMastering
                    if (masterCfg != null && !curState.masteringAbBypass) {
                        buffer = MasteringEngine.master(buffer, masterCfg).first
                    }

                    // Ensure stereo PCM16 for AudioTrack
                    val stereo = buffer.toStereo()
                    _analysis.value = AnalysisEngine.analyze(stereo)

                    val pcm16 = stereo.toInterleavedShorts()
                    track.write(pcm16, 0, pcm16.size, AudioTrack.WRITE_BLOCKING)

                    val nextPos = pos + buffer.frameCount
                    _state.value = _state.value.copy(positionFrame = nextPos)
                }
            } finally {
                runCatching {
                    track.pause()
                    track.flush()
                    track.release()
                }
                if (audioTrack === track) audioTrack = null
                _state.value = _state.value.copy(isPlaying = false)
                abandonAudioFocus()
                unregisterNoisy()
                if (backgroundEnabled) {
                    PlaybackForegroundService.stop(context)
                }
            }
        }
    }

    fun pause() {
        val wasPlaying = _state.value.isPlaying
        _state.value = _state.value.copy(isPlaying = false)
        playJob?.cancel()
        playJob = null
        if (wasPlaying && backgroundEnabled) {
            PlaybackForegroundService.updateNotification(context, projectTitle, isPlaying = false)
        }
    }

    fun stop() {
        pause()
        _state.value = _state.value.copy(positionFrame = 0L)
        PlaybackForegroundService.stop(context)
    }

    fun release() {
        stop()
        unregisterNoisy()
    }

    private fun requestAudioFocus(): Boolean {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(true)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        focusRequest = req
        return audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    private fun registerNoisy() {
        if (!noisyRegistered) {
            runCatching {
                ContextCompat.registerReceiver(
                    context,
                    noisyReceiver,
                    IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                    ContextCompat.RECEIVER_EXPORTED
                )
                noisyRegistered = true
            }
        }
    }

    private fun unregisterNoisy() {
        if (noisyRegistered) {
            runCatching { context.unregisterReceiver(noisyReceiver) }
            noisyRegistered = false
        }
    }
}
