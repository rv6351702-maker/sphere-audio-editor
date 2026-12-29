package com.sphere.audioeditor.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import com.sphere.audioeditor.project.AudioClip
import com.sphere.audioeditor.project.ProjectRepository
import com.sphere.dsp.PagedPcmFile
import com.sphere.dsp.Resampler
import com.sphere.dsp.SampleBuffer
import com.sphere.dsp.WaveFileCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteOrder
import java.util.UUID

data class DecodedAudioResult(
    val clip: AudioClip,
    val pagedPcm: PagedPcmFile
)

/**
 * Streaming audio importer & decoder supporting WAV, MP3, AAC, M4A, FLAC, and OGG.
 * Preserves original source files untouched and streams decoded PCM chunks to disk.
 */
object AndroidMediaDecoder {

    suspend fun importUri(
        context: Context,
        repo: ProjectRepository,
        projectId: String,
        uri: Uri,
        targetSampleRate: Int? = null,
        onProgress: (Float) -> Unit = {}
    ): DecodedAudioResult = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(context, uri)
        val ext = displayName.substringAfterLast('.', "audio").lowercase()
        val clipId = UUID.randomUUID().toString()
        val sourceFile = File(repo.sourcesDir(projectId), "${clipId}_$displayName")

        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(sourceFile).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        } ?: error("Cannot open input stream for URI: $uri")

        importFile(
            repo = repo,
            projectId = projectId,
            sourceFile = sourceFile,
            displayName = displayName.substringBeforeLast('.'),
            clipId = clipId,
            targetSampleRate = targetSampleRate,
            onProgress = onProgress
        )
    }

    suspend fun importFile(
        repo: ProjectRepository,
        projectId: String,
        sourceFile: File,
        displayName: String = sourceFile.nameWithoutExtension,
        clipId: String = UUID.randomUUID().toString(),
        targetSampleRate: Int? = null,
        onProgress: (Float) -> Unit = {}
    ): DecodedAudioResult = withContext(Dispatchers.IO) {
        val workingPcmFile = File(repo.editsDir(projectId), "${clipId}_work.pcm32")
        val peaksFile = File(repo.peaksDir(projectId), "${clipId}.peaks")
        workingPcmFile.delete()

        val isWav = isWavHeader(sourceFile)
        val paged = if (isWav) {
            decodeWavStreaming(sourceFile, workingPcmFile, targetSampleRate, onProgress)
        } else {
            decodeViaMediaCodec(sourceFile, workingPcmFile, targetSampleRate, onProgress)
        }

        val pyramid = paged.buildWaveformPyramid()
        repo.saveWaveformPyramid(peaksFile.absolutePath, pyramid)

        val clip = AudioClip(
            id = clipId,
            name = displayName,
            sourceFilePath = sourceFile.absolutePath,
            workingPcmPath = workingPcmFile.absolutePath,
            peaksCachePath = peaksFile.absolutePath,
            sampleRate = paged.sampleRate,
            channels = paged.channels,
            totalSourceFrames = paged.totalFrames,
            timelineStartFrame = 0L,
            sourceOffsetFrame = 0L,
            lengthFrames = paged.totalFrames
        )
        onProgress(1.0f)
        DecodedAudioResult(clip, paged)
    }

    private fun isWavHeader(file: File): Boolean {
        if (!file.exists() || file.length() < 12) return false
        return file.inputStream().use { ins ->
            val hdr = ByteArray(12)
            val r = ins.read(hdr)
            r == 12 &&
                String(hdr, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                String(hdr, 8, 4, Charsets.US_ASCII) == "WAVE"
        }
    }

    private fun decodeWavStreaming(
        wavFile: File,
        workingPcmFile: File,
        targetSampleRate: Int?,
        onProgress: (Float) -> Unit
    ): PagedPcmFile {
        val info = WaveFileCodec.inspectHeader(wavFile)
        val outSr = targetSampleRate ?: info.sampleRate
        val paged = PagedPcmFile(workingPcmFile, outSr, info.channels.coerceIn(1, 2))
        val total = info.totalFrames.coerceAtLeast(1L)
        WaveFileCodec.streamDecode(wavFile, chunkFrames = 16384) { chunk, startFrame ->
            val normalized = if (chunk.channelCount > 2) {
                SampleBuffer(chunk.sampleRate, arrayOf(chunk.channels[0], chunk.channels[1]))
            } else chunk
            val resampled = if (normalized.sampleRate != outSr) {
                Resampler.resample(normalized, outSr)
            } else normalized
            paged.appendBuffer(resampled)
            onProgress(((startFrame + chunk.frameCount).toFloat() / total * 0.85f).coerceIn(0f, 0.85f))
        }
        return paged
    }

    private fun decodeViaMediaCodec(
        sourceFile: File,
        workingPcmFile: File,
        targetSampleRate: Int?,
        onProgress: (Float) -> Unit
    ): PagedPcmFile {
        val extractor = MediaExtractor()
        extractor.setDataSource(sourceFile.absolutePath)

        var audioTrackIdx = -1
        var trackFormat: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val fmt = extractor.getTrackFormat(i)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith("audio/")) {
                audioTrackIdx = i
                trackFormat = fmt
                break
            }
        }
        require(audioTrackIdx >= 0 && trackFormat != null) {
            "No audio track found in ${sourceFile.name}"
        }

        extractor.selectTrack(audioTrackIdx)
        val mime = trackFormat.getString(MediaFormat.KEY_MIME)!!
        var sampleRate = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channelCount = trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
        val durationUs = if (trackFormat.containsKey(MediaFormat.KEY_DURATION)) {
            trackFormat.getLong(MediaFormat.KEY_DURATION)
        } else 0L

        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(trackFormat, null, null, 0)
        codec.start()

        val outSr = targetSampleRate ?: sampleRate
        val paged = PagedPcmFile(workingPcmFile, outSr, channelCount)

        val bufferInfo = MediaCodec.BufferInfo()
        var sawInputEos = false
        var sawOutputEos = false
        var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

        try {
            while (!sawOutputEos) {
                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEos = true
                        } else {
                            val pts = extractor.sampleTime
                            codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                            if (durationUs > 0L) {
                                onProgress(((pts.toFloat() / durationUs) * 0.85f).coerceIn(0f, 0.85f))
                            }
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val chunk = decodeOutputByteBuffer(
                                outBuf,
                                bufferInfo.size,
                                sampleRate,
                                channelCount,
                                pcmEncoding
                            )
                            if (chunk.frameCount > 0) {
                                val resampled = if (chunk.sampleRate != outSr) {
                                    Resampler.resample(chunk, outSr)
                                } else chunk
                                paged.appendBuffer(resampled)
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                    }
                }
            }
        } finally {
            codec.stop()
            codec.release()
            extractor.release()
        }

        return paged
    }

    private fun decodeOutputByteBuffer(
        buf: java.nio.ByteBuffer,
        byteSize: Int,
        sampleRate: Int,
        channels: Int,
        pcmEncoding: Int
    ): SampleBuffer {
        buf.order(ByteOrder.LITTLE_ENDIAN)
        return if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val floatCount = byteSize / 4
            val frames = floatCount / channels
            val chArr = Array(channels) { FloatArray(frames) }
            val fb = buf.asFloatBuffer()
            for (i in 0 until frames) {
                for (ch in 0 until channels) {
                    chArr[ch][i] = fb.get()
                }
            }
            SampleBuffer(sampleRate, chArr)
        } else {
            val shortCount = byteSize / 2
            val frames = shortCount / channels
            val chArr = Array(channels) { FloatArray(frames) }
            val sb = buf.asShortBuffer()
            for (i in 0 until frames) {
                for (ch in 0 until channels) {
                    chArr[ch][i] = sb.get() / 32768.0f
                }
            }
            SampleBuffer(sampleRate, chArr)
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = c.getString(idx)
                    if (!name.isNullOrBlank()) return name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                }
            }
        }
        return "imported_${System.currentTimeMillis()}.wav"
    }
}
