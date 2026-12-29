package com.sphere.dsp

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

data class WavHeaderInfo(
    val sampleRate: Int,
    val channels: Int,
    val bitDepth: Int,
    val audioFormat: Int, // 1 = PCM, 3 = IEEE float
    val dataOffset: Long,
    val dataSizeBytes: Long
) {
    val bytesPerFrame: Int get() = channels * (bitDepth / 8)
    val totalFrames: Long get() = if (bytesPerFrame > 0) dataSizeBytes / bytesPerFrame else 0L
}

/**
 * Streaming WAV codec supporting 16-bit PCM, 24-bit PCM, and 32-bit IEEE Float WAV files.
 * Never loads entire large files into RAM.
 */
object WaveFileCodec {

    fun inspectHeader(file: File): WavHeaderInfo {
        RandomAccessFile(file, "r").use { raf ->
            val riff = ByteArray(12)
            raf.readFully(riff)
            val riffTag = String(riff, 0, 4, Charsets.US_ASCII)
            val waveTag = String(riff, 8, 4, Charsets.US_ASCII)
            require(riffTag == "RIFF" && waveTag == "WAVE") { "Not a valid RIFF/WAVE file" }

            var audioFormat = 1
            var channels = 2
            var sampleRate = 44100
            var bitDepth = 16
            var dataOffset = -1L
            var dataSize = 0L

            val chunkHeader = ByteArray(8)
            while (raf.filePointer + 8 <= raf.length()) {
                raf.readFully(chunkHeader)
                val id = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(chunkHeader, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                when (id) {
                    "fmt " -> {
                        val fmt = ByteArray(min(size, 64L).toInt())
                        raf.readFully(fmt)
                        val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = bb.short.toInt() and 0xFFFF
                        channels = bb.short.toInt() and 0xFFFF
                        sampleRate = bb.int
                        bb.int // byteRate
                        bb.short // blockAlign
                        bitDepth = bb.short.toInt() and 0xFFFF
                        if (audioFormat == 0xFFFE && fmt.size >= 26) {
                            // WAVE_FORMAT_EXTENSIBLE subformat GUID first 2 bytes
                            val subFmt = bb.getShort(24).toInt() and 0xFFFF
                            audioFormat = subFmt
                        }
                        if (size > fmt.size) raf.seek(raf.filePointer + (size - fmt.size))
                    }
                    "data" -> {
                        dataOffset = raf.filePointer
                        dataSize = min(size, raf.length() - dataOffset)
                        break
                    }
                    else -> {
                        val skip = size + (size and 1L)
                        raf.seek(min(raf.length(), raf.filePointer + skip))
                    }
                }
            }

            require(dataOffset >= 0) { "WAV file missing 'data' chunk" }
            require(audioFormat == 1 || audioFormat == 3) { "Unsupported WAV format code: $audioFormat" }
            return WavHeaderInfo(sampleRate, channels, bitDepth, audioFormat, dataOffset, dataSize)
        }
    }

    fun readAll(file: File): SampleBuffer {
        val info = inspectHeader(file)
        val totalFrames = info.totalFrames.toInt()
        val channels = Array(info.channels) { FloatArray(totalFrames) }
        streamDecode(file) { chunk, startFrame ->
            for (ch in 0 until info.channels) {
                System.arraycopy(chunk.channels[ch], 0, channels[ch], startFrame.toInt(), chunk.frameCount)
            }
        }
        return SampleBuffer(info.sampleRate, channels)
    }

    fun streamDecode(
        file: File,
        chunkFrames: Int = 16384,
        onChunk: (buffer: SampleBuffer, startFrame: Long) -> Unit
    ): WavHeaderInfo {
        val info = inspectHeader(file)
        val bytesPerFrame = info.bytesPerFrame
        val rawBuf = ByteArray(chunkFrames * bytesPerFrame)
        val bb = ByteBuffer.wrap(rawBuf).order(ByteOrder.LITTLE_ENDIAN)

        RandomAccessFile(file, "r").use { raf ->
            raf.seek(info.dataOffset)
            var framePos = 0L
            while (framePos < info.totalFrames) {
                val toReadFrames = min(chunkFrames.toLong(), info.totalFrames - framePos).toInt()
                val toReadBytes = toReadFrames * bytesPerFrame
                var readTotal = 0
                while (readTotal < toReadBytes) {
                    val r = raf.read(rawBuf, readTotal, toReadBytes - readTotal)
                    if (r < 0) break
                    readTotal += r
                }
                val actualFrames = readTotal / bytesPerFrame
                if (actualFrames <= 0) break

                val outChannels = Array(info.channels) { FloatArray(actualFrames) }
                bb.position(0)
                for (i in 0 until actualFrames) {
                    for (ch in 0 until info.channels) {
                        outChannels[ch][i] = when {
                            info.audioFormat == 3 && info.bitDepth == 32 -> bb.float
                            info.bitDepth == 16 -> bb.short / 32768.0f
                            info.bitDepth == 24 -> {
                                val b0 = bb.get().toInt() and 0xFF
                                val b1 = bb.get().toInt() and 0xFF
                                val b2 = bb.get().toInt() // signed MSB
                                val sample24 = (b2 shl 16) or (b1 shl 8) or b0
                                sample24 / 8388608.0f
                            }
                            info.bitDepth == 32 -> bb.int / 2147483648.0f
                            info.bitDepth == 8 -> ((bb.get().toInt() and 0xFF) - 128) / 128.0f
                            else -> 0.0f
                        }
                    }
                }
                onChunk(SampleBuffer(info.sampleRate, outChannels), framePos)
                framePos += actualFrames
            }
        }
        return info
    }

    fun writeAll(file: File, buffer: SampleBuffer, bitDepth: Int = 16) {
        val writer = StreamingWavWriter(file, buffer.sampleRate, buffer.channelCount, bitDepth)
        writer.use {
            it.writeBuffer(buffer)
        }
    }
}

class StreamingWavWriter(
    private val file: File,
    private val sampleRate: Int,
    private val channels: Int,
    private val bitDepth: Int = 16
) : AutoCloseable {
    private val raf: RandomAccessFile
    private var totalDataBytes = 0L
    private val audioFormat = if (bitDepth == 32) 3 else 1 // 32-bit writes IEEE Float WAV
    private val bytesPerSample = bitDepth / 8
    private var byteBuf = ByteArray(16384 * channels * bytesPerSample)

    init {
        file.parentFile?.mkdirs()
        raf = RandomAccessFile(file, "rw")
        raf.setLength(0)
        raf.write(ByteArray(44)) // reserve header
    }

    fun writeBuffer(buffer: SampleBuffer) {
        val frames = buffer.frameCount
        if (frames <= 0) return
        val needed = frames * channels * bytesPerSample
        if (byteBuf.size < needed) {
            byteBuf = ByteArray(needed)
        }
        val bb = ByteBuffer.wrap(byteBuf, 0, needed).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            for (ch in 0 until channels) {
                val srcCh = min(ch, buffer.channelCount - 1)
                val s = buffer.channels[srcCh][i].coerceIn(-1.0f, 1.0f)
                when (bitDepth) {
                    16 -> {
                        val v = (s * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
                        bb.putShort(v)
                    }
                    24 -> {
                        val v = (s * 8388607.0f).toInt().coerceIn(-8388608, 8388607)
                        bb.put((v and 0xFF).toByte())
                        bb.put(((v shr 8) and 0xFF).toByte())
                        bb.put(((v shr 16) and 0xFF).toByte())
                    }
                    32 -> {
                        bb.putFloat(s)
                    }
                    else -> {
                        val v = (s * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
                        bb.putShort(v)
                    }
                }
            }
        }
        raf.write(byteBuf, 0, needed)
        totalDataBytes += needed
    }

    override fun close() {
        val byteRate = sampleRate * channels * bytesPerSample
        val blockAlign = channels * bytesPerSample
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt((36L + totalDataBytes).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(audioFormat.toShort())
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitDepth.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(totalDataBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        }.array()
        raf.seek(0)
        raf.write(header)
        raf.close()
    }
}
