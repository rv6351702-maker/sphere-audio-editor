package com.sphere.dsp

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Disk-backed random-access float32 interleaved PCM storage.
 * Keeps memory footprint O(chunkSize) regardless of audio duration (supports multi-hour audio).
 */
class PagedPcmFile(
    val file: File,
    val sampleRate: Int,
    val channels: Int
) {
    val bytesPerFrame: Int = channels * 4

    val totalFrames: Long
        get() = if (!file.exists()) 0L else file.length() / bytesPerFrame

    val durationMs: Long
        get() = if (sampleRate <= 0) 0L else (totalFrames * 1000L) / sampleRate

    fun appendBuffer(buffer: SampleBuffer) {
        if (buffer.frameCount <= 0) return
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(raf.length())
            writeFramesAt(raf, buffer)
        }
    }

    fun writeAll(buffer: SampleBuffer) {
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            writeFramesAt(raf, buffer)
        }
    }

    fun readFrames(startFrame: Long, frameCount: Int): SampleBuffer {
        val total = totalFrames
        val s = startFrame.coerceIn(0L, total)
        val count = min(frameCount.toLong(), total - s).toInt().coerceAtLeast(0)
        if (count == 0) return SampleBuffer(sampleRate, channels, 0)

        val byteCount = count * bytesPerFrame
        val raw = ByteArray(byteCount)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(s * bytesPerFrame)
            var off = 0
            while (off < byteCount) {
                val r = raf.read(raw, off, byteCount - off)
                if (r < 0) break
                off += r
            }
        }
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val chArrays = Array(channels) { FloatArray(count) }
        for (i in 0 until count) {
            for (ch in 0 until channels) {
                chArrays[ch][i] = bb.float
            }
        }
        return SampleBuffer(sampleRate, chArrays)
    }

    fun streamChunks(
        startFrame: Long = 0L,
        endFrame: Long = totalFrames,
        chunkFrames: Int = 32768,
        onChunk: (buffer: SampleBuffer, chunkStartFrame: Long) -> Unit
    ) {
        val end = endFrame.coerceIn(startFrame, totalFrames)
        var cursor = startFrame.coerceAtLeast(0L)
        while (cursor < end) {
            val len = min(chunkFrames.toLong(), end - cursor).toInt()
            val buf = readFrames(cursor, len)
            onChunk(buf, cursor)
            cursor += len
        }
    }

    /**
     * Builds a multi-resolution WaveformPyramid in a single streaming pass over disk.
     */
    fun buildWaveformPyramid(): WaveformPyramid {
        val total = totalFrames
        if (total <= 0L) {
            return WaveformPyramid(sampleRate, 0L, emptyList())
        }
        val bucketSizes = listOf(64, 256, 1024, 4096)
        val builders = bucketSizes.map { bs ->
            val count = max(1, ((total + bs - 1) / bs).toInt())
            Triple(bs, FloatArray(count) { 1.0f }, FloatArray(count) { -1.0f })
        }

        streamChunks(chunkFrames = 32768) { buf, start ->
            val frames = buf.frameCount
            for (i in 0 until frames) {
                var lo = 1.0f
                var hi = -1.0f
                for (ch in 0 until buf.channelCount) {
                    val v = buf.channels[ch][i]
                    if (v < lo) lo = v
                    if (v > hi) hi = v
                }
                val globalFrame = start + i
                for ((bs, mins, maxs) in builders) {
                    val bIdx = (globalFrame / bs).toInt().coerceIn(0, mins.size - 1)
                    if (lo < mins[bIdx]) mins[bIdx] = lo
                    if (hi > maxs[bIdx]) maxs[bIdx] = hi
                }
            }
        }

        val levels = builders.map { (bs, mins, maxs) ->
            for (k in mins.indices) {
                if (mins[k] > maxs[k]) {
                    mins[k] = 0f
                    maxs[k] = 0f
                }
            }
            WaveformLevel(bs, mins, maxs)
        }
        return WaveformPyramid(sampleRate, total, levels)
    }

    private fun writeFramesAt(raf: RandomAccessFile, buffer: SampleBuffer) {
        val frames = buffer.frameCount
        val raw = ByteArray(frames * bytesPerFrame)
        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            for (ch in 0 until channels) {
                val srcCh = min(ch, buffer.channelCount - 1)
                bb.putFloat(buffer.channels[srcCh][i])
            }
        }
        raf.write(raw)
    }

    companion object {
        fun fromWavFile(wavFile: File, targetPcmFile: File): PagedPcmFile {
            val info = WaveFileCodec.inspectHeader(wavFile)
            val paged = PagedPcmFile(targetPcmFile, info.sampleRate, info.channels)
            targetPcmFile.delete()
            WaveFileCodec.streamDecode(wavFile) { chunk, _ ->
                paged.appendBuffer(chunk)
            }
            return paged
        }

        /**
         * Streaming non-destructive editing operations producing a new [PagedPcmFile] on disk.
         */
        fun deleteRange(src: PagedPcmFile, startFrame: Long, endFrame: Long, dstFile: File): PagedPcmFile {
            val s = startFrame.coerceIn(0L, src.totalFrames)
            val e = endFrame.coerceIn(s, src.totalFrames)
            dstFile.delete()
            val dst = PagedPcmFile(dstFile, src.sampleRate, src.channels)
            if (s > 0L) {
                src.streamChunks(0L, s) { chunk, _ -> dst.appendBuffer(chunk) }
            }
            if (e < src.totalFrames) {
                src.streamChunks(e, src.totalFrames) { chunk, _ -> dst.appendBuffer(chunk) }
            }
            return dst
        }

        fun trimRange(src: PagedPcmFile, startFrame: Long, endFrame: Long, dstFile: File): PagedPcmFile {
            val s = startFrame.coerceIn(0L, src.totalFrames)
            val e = endFrame.coerceIn(s, src.totalFrames)
            dstFile.delete()
            val dst = PagedPcmFile(dstFile, src.sampleRate, src.channels)
            src.streamChunks(s, e) { chunk, _ -> dst.appendBuffer(chunk) }
            return dst
        }

        fun insertBuffer(src: PagedPcmFile, insertAtFrame: Long, clip: SampleBuffer, dstFile: File): PagedPcmFile {
            val pos = insertAtFrame.coerceIn(0L, src.totalFrames)
            val alignedClip = if (clip.sampleRate != src.sampleRate) Resampler.resample(clip, src.sampleRate) else clip
            dstFile.delete()
            val dst = PagedPcmFile(dstFile, src.sampleRate, src.channels)
            if (pos > 0L) {
                src.streamChunks(0L, pos) { chunk, _ -> dst.appendBuffer(chunk) }
            }
            dst.appendBuffer(alignedClip)
            if (pos < src.totalFrames) {
                src.streamChunks(pos, src.totalFrames) { chunk, _ -> dst.appendBuffer(chunk) }
            }
            return dst
        }

        fun insertSilence(src: PagedPcmFile, insertAtFrame: Long, durationFrames: Long, dstFile: File): PagedPcmFile {
            val pos = insertAtFrame.coerceIn(0L, src.totalFrames)
            dstFile.delete()
            val dst = PagedPcmFile(dstFile, src.sampleRate, src.channels)
            if (pos > 0L) {
                src.streamChunks(0L, pos) { chunk, _ -> dst.appendBuffer(chunk) }
            }
            var rem = durationFrames.coerceAtLeast(0L)
            while (rem > 0L) {
                val len = min(32768L, rem).toInt()
                dst.appendBuffer(SampleBuffer(src.sampleRate, src.channels, len))
                rem -= len
            }
            if (pos < src.totalFrames) {
                src.streamChunks(pos, src.totalFrames) { chunk, _ -> dst.appendBuffer(chunk) }
            }
            return dst
        }

        fun reverseRange(src: PagedPcmFile, startFrame: Long, endFrame: Long, dstFile: File): PagedPcmFile {
            val s = startFrame.coerceIn(0L, src.totalFrames)
            val e = endFrame.coerceIn(s, src.totalFrames)
            dstFile.delete()
            val dst = PagedPcmFile(dstFile, src.sampleRate, src.channels)
            if (s > 0L) {
                src.streamChunks(0L, s) { chunk, _ -> dst.appendBuffer(chunk) }
            }
            // Stream backwards in chunks from e down to s
            val chunkSize = 32768L
            var cursor = e
            while (cursor > s) {
                val start = max(s, cursor - chunkSize)
                val len = (cursor - start).toInt()
                val buf = src.readFrames(start, len)
                for (ch in 0 until buf.channelCount) {
                    val arr = buf.channels[ch]
                    var l = 0
                    var r = arr.size - 1
                    while (l < r) {
                        val tmp = arr[l]
                        arr[l] = arr[r]
                        arr[r] = tmp
                        l++
                        r--
                    }
                }
                dst.appendBuffer(buf)
                cursor = start
            }
            if (e < src.totalFrames) {
                src.streamChunks(e, src.totalFrames) { chunk, _ -> dst.appendBuffer(chunk) }
            }
            return dst
        }

        fun fadeRange(
            src: PagedPcmFile,
            startFrame: Long,
            endFrame: Long,
            fadeIn: Boolean,
            dstFile: File
        ): PagedPcmFile {
            val s = startFrame.coerceIn(0L, src.totalFrames)
            val e = endFrame.coerceIn(s, src.totalFrames)
            val span = max(1L, e - s).toDouble()
            dstFile.delete()
            val dst = PagedPcmFile(dstFile, src.sampleRate, src.channels)
            if (s > 0L) {
                src.streamChunks(0L, s) { chunk, _ -> dst.appendBuffer(chunk) }
            }
            src.streamChunks(s, e) { chunk, chunkStart ->
                for (i in 0 until chunk.frameCount) {
                    val t = ((chunkStart + i) - s) / span
                    // Smooth equal-power cosine S-curve fade
                    val gain = if (fadeIn) {
                        sin(t * PI * 0.5).toFloat()
                    } else {
                        sin((1.0 - t) * PI * 0.5).toFloat()
                    }
                    for (ch in 0 until chunk.channelCount) {
                        chunk.channels[ch][i] *= gain
                    }
                }
                dst.appendBuffer(chunk)
            }
            if (e < src.totalFrames) {
                src.streamChunks(e, src.totalFrames) { chunk, _ -> dst.appendBuffer(chunk) }
            }
            return dst
        }

        fun applyGainRange(
            src: PagedPcmFile,
            startFrame: Long,
            endFrame: Long,
            gainDb: Float,
            dstFile: File
        ): PagedPcmFile {
            val s = startFrame.coerceIn(0L, src.totalFrames)
            val e = endFrame.coerceIn(s, src.totalFrames)
            val gainLin = AudioMath.dbToLinear(gainDb)
            dstFile.delete()
            val dst = PagedPcmFile(dstFile, src.sampleRate, src.channels)
            if (s > 0L) src.streamChunks(0L, s) { chunk, _ -> dst.appendBuffer(chunk) }
            src.streamChunks(s, e) { chunk, _ ->
                for (ch in 0 until chunk.channelCount) {
                    val arr = chunk.channels[ch]
                    for (i in arr.indices) arr[i] *= gainLin
                }
                dst.appendBuffer(chunk)
            }
            if (e < src.totalFrames) src.streamChunks(e, src.totalFrames) { chunk, _ -> dst.appendBuffer(chunk) }
            return dst
        }

        fun mergeFiles(sources: List<PagedPcmFile>, dstFile: File): PagedPcmFile {
            require(sources.isNotEmpty()) { "Cannot merge empty source list" }
            val sr = sources.first().sampleRate
            val ch = sources.first().channels
            dstFile.delete()
            val dst = PagedPcmFile(dstFile, sr, ch)
            for (src in sources) {
                src.streamChunks { chunk, _ ->
                    val converted = if (chunk.sampleRate != sr) Resampler.resample(chunk, sr) else chunk
                    dst.appendBuffer(converted)
                }
            }
            return dst
        }

        fun exportToWav(src: PagedPcmFile, wavOut: File, bitDepth: Int = 16, onProgress: (Float) -> Unit = {}) {
            val total = max(1L, src.totalFrames)
            StreamingWavWriter(wavOut, src.sampleRate, src.channels, bitDepth).use { writer ->
                src.streamChunks { chunk, start ->
                    writer.writeBuffer(chunk)
                    onProgress(((start + chunk.frameCount).toFloat() / total).coerceIn(0f, 1f))
                }
            }
            onProgress(1.0f)
        }
    }
}
