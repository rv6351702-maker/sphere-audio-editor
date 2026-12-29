package com.sphere.dsp

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

@Serializable
data class PcmFormat(
    val sampleRate: Int = 44100,
    val channels: Int = 2,
    val bitDepth: Int = 16
) {
    init {
        require(sampleRate in 8000..192000) { "Unsupported sample rate: $sampleRate" }
        require(channels in 1..2) { "Unsupported channel count: $channels" }
    }
}

/**
 * Planar float32 audio buffer where each channel is normalized to [-1.0f, 1.0f].
 * Used for block-based DSP processing and unit segments; large files stream via [PagedPcmFile].
 */
class SampleBuffer(
    val sampleRate: Int,
    val channels: FloatArrayArray
) {
    val channelCount: Int get() = channels.size
    val frameCount: Int get() = if (channels.isEmpty()) 0 else channels[0].size
    val durationSeconds: Double get() = if (sampleRate <= 0) 0.0 else frameCount.toDouble() / sampleRate
    val durationMs: Long get() = ((durationSeconds * 1000.0) + 0.5).toLong()

    constructor(sampleRate: Int, channelCount: Int, frameCount: Int) : this(
        sampleRate,
        Array(channelCount) { FloatArray(frameCount) }
    )

    fun copy(): SampleBuffer = SampleBuffer(
        sampleRate = sampleRate,
        channels = Array(channelCount) { ch -> channels[ch].copyOf() }
    )

    fun slice(startFrame: Int, endFrame: Int): SampleBuffer {
        val s = startFrame.coerceIn(0, frameCount)
        val e = endFrame.coerceIn(s, frameCount)
        val len = e - s
        return SampleBuffer(
            sampleRate = sampleRate,
            channels = Array(channelCount) { ch ->
                val out = FloatArray(len)
                if (len > 0) System.arraycopy(channels[ch], s, out, 0, len)
                out
            }
        )
    }

    fun toMono(): FloatArray {
        if (channelCount == 1) return channels[0].copyOf()
        val out = FloatArray(frameCount)
        val scale = 1.0f / channelCount.toFloat()
        for (i in 0 until frameCount) {
            var sum = 0f
            for (ch in 0 until channelCount) {
                sum += channels[ch][i]
            }
            out[i] = sum * scale
        }
        return out
    }

    fun toStereo(): SampleBuffer {
        if (channelCount == 2) return copy()
        val mono = channels[0]
        return SampleBuffer(sampleRate, arrayOf(mono.copyOf(), mono.copyOf()))
    }

    fun toInterleavedShorts(): ShortArray {
        val out = ShortArray(frameCount * channelCount)
        var idx = 0
        for (i in 0 until frameCount) {
            for (ch in 0 until channelCount) {
                val clamped = channels[ch][i].coerceIn(-1.0f, 1.0f)
                out[idx++] = (clamped * 32767.0f).toInt().coerceIn(-32768, 32767).toShort()
            }
        }
        return out
    }

    fun peakLinear(): Float {
        var peak = 0f
        for (ch in 0 until channelCount) {
            val arr = channels[ch]
            for (i in arr.indices) {
                val a = abs(arr[i])
                if (a > peak) peak = a
            }
        }
        return peak
    }

    fun rmsLinear(): Float {
        if (frameCount == 0 || channelCount == 0) return 0f
        var sumSq = 0.0
        for (ch in 0 until channelCount) {
            val arr = channels[ch]
            for (i in arr.indices) {
                val v = arr[i].toDouble()
                sumSq += v * v
            }
        }
        return sqrt(sumSq / (frameCount.toDouble() * channelCount.toDouble())).toFloat()
    }

    companion object {
        fun fromMono(sampleRate: Int, samples: FloatArray): SampleBuffer =
            SampleBuffer(sampleRate, arrayOf(samples.copyOf()))

        fun fromInterleavedShorts(sampleRate: Int, channels: Int, pcm: ShortArray, count: Int = pcm.size): SampleBuffer {
            val frames = count / channels
            val chArrays = Array(channels) { FloatArray(frames) }
            var idx = 0
            for (i in 0 until frames) {
                for (ch in 0 until channels) {
                    chArrays[ch][i] = pcm[idx++] / 32768.0f
                }
            }
            return SampleBuffer(sampleRate, chArrays)
        }
    }
}

typealias FloatArrayArray = Array<FloatArray>

object AudioMath {
    const val MIN_DB = -120.0f
    const val EPSILON = 1e-12f

    fun linearToDb(linear: Float): Float {
        val a = abs(linear)
        return if (a <= 1e-6f) MIN_DB else (20.0f * log10(a)).coerceAtLeast(MIN_DB)
    }

    fun dbToLinear(db: Float): Float {
        return if (db <= MIN_DB) 0.0f else 10.0f.pow(db / 20.0f)
    }

    fun softClipTanh(x: Float): Float = kotlin.math.tanh(x.toDouble()).toFloat()

    fun clampSample(x: Float): Float = min(1.0f, max(-1.0f, x))
}

@Serializable
data class WaveformLevel(
    val samplesPerBucket: Int,
    val mins: FloatArray,
    val maxs: FloatArray
) {
    val bucketCount: Int get() = mins.size
}

@Serializable
data class WaveformPyramid(
    val sampleRate: Int,
    val totalFrames: Long,
    val levels: List<WaveformLevel>
) {
    fun getOverview(targetBuckets: Int): Pair<FloatArray, FloatArray> {
        if (levels.isEmpty() || totalFrames <= 0L || targetBuckets <= 0) {
            return FloatArray(0) to FloatArray(0)
        }
        val desiredSamplesPerBucket = max(1L, totalFrames / targetBuckets)
        val level = levels.lastOrNull { it.samplesPerBucket <= desiredSamplesPerBucket } ?: levels.first()
        if (level.bucketCount <= targetBuckets) {
            return level.mins to level.maxs
        }
        val mins = FloatArray(targetBuckets)
        val maxs = FloatArray(targetBuckets)
        val step = level.bucketCount.toDouble() / targetBuckets
        for (i in 0 until targetBuckets) {
            val s = (i * step).toInt().coerceIn(0, level.bucketCount - 1)
            val e = (((i + 1) * step).toInt()).coerceIn(s + 1, level.bucketCount)
            var lo = 1.0f
            var hi = -1.0f
            for (j in s until e) {
                if (level.mins[j] < lo) lo = level.mins[j]
                if (level.maxs[j] > hi) hi = level.maxs[j]
            }
            mins[i] = lo
            maxs[i] = hi
        }
        return mins to maxs
    }

    fun getWindow(startFrame: Long, endFrame: Long, targetBuckets: Int): Pair<FloatArray, FloatArray> {
        if (levels.isEmpty() || totalFrames <= 0L || targetBuckets <= 0 || endFrame <= startFrame) {
            return FloatArray(targetBuckets) to FloatArray(targetBuckets)
        }
        val span = (endFrame - startFrame).coerceAtLeast(1L)
        val desiredSamplesPerBucket = max(1L, span / targetBuckets)
        val level = levels.lastOrNull { it.samplesPerBucket <= desiredSamplesPerBucket } ?: levels.first()
        val mins = FloatArray(targetBuckets)
        val maxs = FloatArray(targetBuckets)
        val framesPerBucket = level.samplesPerBucket.toDouble()
        for (i in 0 until targetBuckets) {
            val f0 = startFrame + (span * i.toDouble() / targetBuckets)
            val f1 = startFrame + (span * (i + 1).toDouble() / targetBuckets)
            val b0 = (f0 / framesPerBucket).toInt().coerceIn(0, level.bucketCount - 1)
            val b1 = (f1 / framesPerBucket).toInt().coerceIn(b0 + 1, level.bucketCount)
            var lo = 1.0f
            var hi = -1.0f
            for (b in b0 until b1) {
                if (level.mins[b] < lo) lo = level.mins[b]
                if (level.maxs[b] > hi) hi = level.maxs[b]
            }
            mins[i] = lo
            maxs[i] = hi
        }
        return mins to maxs
    }
}

@Serializable
data class AudioAnalysisSnapshot(
    val peakDb: Float = AudioMath.MIN_DB,
    val rmsDb: Float = AudioMath.MIN_DB,
    val truePeakDb: Float = AudioMath.MIN_DB,
    val lufsMomentary: Float = -70.0f,
    val lufsShortTerm: Float = -70.0f,
    val lufsIntegrated: Float = -70.0f,
    val clippedSamples: Long = 0L,
    val dominantFreqHz: Float = 0.0f,
    val spectrumBandsDb: FloatArray = FloatArray(48) { AudioMath.MIN_DB }
)
