package com.sphere.audioeditor.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import com.sphere.audioeditor.project.ExportConfig
import com.sphere.audioeditor.project.ExportFormat
import com.sphere.audioeditor.project.ProjectRepository
import com.sphere.audioeditor.project.SphereProject
import com.sphere.dsp.AnalysisEngine
import com.sphere.dsp.AudioAnalysisSnapshot
import com.sphere.dsp.EffectsChainProcessor
import com.sphere.dsp.MasteringEngine
import com.sphere.dsp.MasteringReport
import com.sphere.dsp.Mp3Encoder
import com.sphere.dsp.PagedPcmFile
import com.sphere.dsp.Resampler
import com.sphere.dsp.SampleBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

data class ExportResult(
    val outputFile: File,
    val format: ExportFormat,
    val fileSizeBytes: Long,
    val analysis: AudioAnalysisSnapshot,
    val masteringReport: MasteringReport?
)

/**
 * Background export engine supporting WAV (16/24/32-bit), MP3 (LAME jump3r),
 * AAC/M4A (MediaCodec + MediaMuxer), and FLAC (MediaCodec audio/flac where supported).
 */
class ExportEngine(
    private val context: Context,
    private val repo: ProjectRepository
) {
    fun isFlacEncoderSupported(): Boolean {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        return list.codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_AUDIO_FLAC, ignoreCase = true) }
        }
    }

    suspend fun exportProject(
        project: SphereProject,
        config: ExportConfig,
        singleSourceOverride: PagedPcmFile? = null,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): ExportResult = withContext(Dispatchers.IO) {
        onProgress(0.05f, "Rendering mixdown...")
        val tmpMixPcm = File(context.cacheDir, "export_mix_${System.currentTimeMillis()}.pcm32")
        tmpMixPcm.delete()

        try {
            val outSr = config.sampleRate
            val outCh = if (config.mono) 1 else 2

            var mixedBuffer: SampleBuffer = if (singleSourceOverride != null) {
                val all = singleSourceOverride.readFrames(0L, singleSourceOverride.totalFrames.toInt())
                val chain = EffectsChainProcessor()
                val activeClipEffects = project.tracks.firstOrNull { it.id == project.activeTrackId }?.effectChain.orEmpty()
                val fxApplied = if (activeClipEffects.any { it.enabled }) {
                    chain.process(all, activeClipEffects, realtimeStreaming = false)
                } else all
                fxApplied
            } else {
                val mixer = MultitrackMixer()
                val bounced = mixer.bounceOffline(project) { p ->
                    onProgress(0.05f + p * 0.40f, "Mixing tracks...")
                }
                val masterChain = EffectsChainProcessor()
                if (project.masterChain.any { it.enabled }) {
                    masterChain.process(bounced, project.masterChain, realtimeStreaming = false)
                } else bounced
            }

            // Resample & adjust channels
            if (mixedBuffer.sampleRate != outSr) {
                onProgress(0.50f, "Resampling to ${outSr} Hz...")
                mixedBuffer = Resampler.resample(mixedBuffer, outSr)
            }
            mixedBuffer = if (outCh == 1) {
                SampleBuffer.fromMono(outSr, mixedBuffer.toMono())
            } else {
                mixedBuffer.toStereo()
            }

            // Optional Mastering Stage
            var masteringReport: MasteringReport? = null
            if (config.applyMastering && !project.masteringConfig.bypass) {
                onProgress(0.58f, "Applying Mastering (${project.masteringConfig.targetLufs} LUFS)...")
                val (mastered, report) = MasteringEngine.master(mixedBuffer, project.masteringConfig)
                mixedBuffer = mastered
                masteringReport = report
            }

            val finalAnalysis = AnalysisEngine.analyze(mixedBuffer)
            val pagedMix = PagedPcmFile(tmpMixPcm, mixedBuffer.sampleRate, mixedBuffer.channelCount)
            pagedMix.writeAll(mixedBuffer)

            val cleanName = config.fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "Sphere_Mix" }
            val outFile = File(repo.exportsDir, "${cleanName}.${config.format.extension}")
            outFile.delete()

            when (config.format) {
                ExportFormat.WAV -> {
                    onProgress(0.65f, "Encoding WAV (${config.wavBitDepth}-bit)...")
                    PagedPcmFile.exportToWav(pagedMix, outFile, config.wavBitDepth) { p ->
                        onProgress(0.65f + p * 0.35f, "Writing WAV...")
                    }
                }
                ExportFormat.MP3 -> {
                    onProgress(0.65f, "Encoding MP3 (${config.bitrateKbps} kbps)...")
                    Mp3Encoder.encode(
                        source = pagedMix,
                        outFile = outFile,
                        bitrateKbps = config.bitrateKbps,
                        targetSampleRate = outSr,
                        mono = outCh == 1
                    ) { p ->
                        onProgress(0.65f + p * 0.35f, "Encoding MP3...")
                    }
                }
                ExportFormat.AAC_M4A -> {
                    onProgress(0.65f, "Encoding AAC / M4A (${config.bitrateKbps} kbps)...")
                    encodeAacM4a(pagedMix, outFile, config.bitrateKbps) { p ->
                        onProgress(0.65f + p * 0.35f, "Encoding AAC / M4A...")
                    }
                }
                ExportFormat.FLAC -> {
                    require(isFlacEncoderSupported()) {
                        "Hardware/OS FLAC encoder is not available on this device. Please export as Lossless WAV."
                    }
                    onProgress(0.65f, "Encoding FLAC...")
                    encodeFlac(pagedMix, outFile) { p ->
                        onProgress(0.65f + p * 0.35f, "Encoding FLAC...")
                    }
                }
            }

            onProgress(1.0f, "Export complete")
            ExportResult(
                outputFile = outFile,
                format = config.format,
                fileSizeBytes = outFile.length(),
                analysis = finalAnalysis,
                masteringReport = masteringReport
            )
        } finally {
            tmpMixPcm.delete()
        }
    }

    suspend fun copyExportToSafUri(sourceFile: File, targetUri: Uri) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(targetUri)?.use { out ->
            FileInputStream(sourceFile).use { inp ->
                inp.copyTo(out, bufferSize = 64 * 1024)
            }
        } ?: error("Unable to open destination URI for writing")
    }

    private fun encodeAacM4a(
        source: PagedPcmFile,
        outFile: File,
        bitrateKbps: Int,
        onProgress: (Float) -> Unit
    ) {
        val sr = source.sampleRate
        val ch = source.channels
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sr, ch).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps * 1000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32768)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()

        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerTrackIdx = -1
        var muxerStarted = false

        val totalFrames = source.totalFrames.coerceAtLeast(1L)
        var frameCursor = 0L
        var inputDone = false
        var outputDone = false
        val info = MediaCodec.BufferInfo()

        try {
            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        if (frameCursor >= source.totalFrames) {
                            codec.queueInputBuffer(inIdx, 0, 0, (frameCursor * 1_000_000L) / sr, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val maxFrames = min(1024L, min(source.totalFrames - frameCursor, (inBuf.capacity() / (ch * 2)).toLong())).toInt()
                            val chunk = source.readFrames(frameCursor, maxFrames)
                            val shorts = chunk.toInterleavedShorts()
                            val bytes = ByteBuffer.allocate(shorts.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                            bytes.asShortBuffer().put(shorts)
                            inBuf.put(bytes.array())
                            val ptsUs = (frameCursor * 1_000_000L) / sr
                            codec.queueInputBuffer(inIdx, 0, shorts.size * 2, ptsUs, 0)
                            frameCursor += chunk.frameCount
                            onProgress((frameCursor.toFloat() / totalFrames).coerceIn(0f, 0.95f))
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        muxerTrackIdx = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            muxer.writeSampleData(muxerTrackIdx, outBuf, info)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
        } finally {
            codec.stop()
            codec.release()
            if (muxerStarted) {
                runCatching { muxer.stop() }
            }
            muxer.release()
        }
        onProgress(1.0f)
    }

    private fun encodeFlac(
        source: PagedPcmFile,
        outFile: File,
        onProgress: (Float) -> Unit
    ) {
        val sr = source.sampleRate
        val ch = source.channels
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_FLAC, sr, ch).apply {
            setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32768)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_FLAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()

        val totalFrames = source.totalFrames.coerceAtLeast(1L)
        var frameCursor = 0L
        var inputDone = false
        var outputDone = false
        val info = MediaCodec.BufferInfo()

        outFile.outputStream().use { fos ->
            try {
                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)!!
                            inBuf.clear()
                            if (frameCursor >= source.totalFrames) {
                                codec.queueInputBuffer(inIdx, 0, 0, (frameCursor * 1_000_000L) / sr, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val maxFrames = min(4096L, min(source.totalFrames - frameCursor, (inBuf.capacity() / (ch * 2)).toLong())).toInt()
                                val chunk = source.readFrames(frameCursor, maxFrames)
                                val shorts = chunk.toInterleavedShorts()
                                val bytes = ByteBuffer.allocate(shorts.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                                bytes.asShortBuffer().put(shorts)
                                inBuf.put(bytes.array())
                                codec.queueInputBuffer(inIdx, 0, shorts.size * 2, (frameCursor * 1_000_000L) / sr, 0)
                                frameCursor += chunk.frameCount
                                onProgress((frameCursor.toFloat() / totalFrames).coerceIn(0f, 0.95f))
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                    if (outIdx >= 0) {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val chunkBytes = ByteArray(info.size)
                            outBuf.get(chunkBytes)
                            fos.write(chunkBytes)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            } finally {
                codec.stop()
                codec.release()
            }
        }
        onProgress(1.0f)
    }
}
