package com.sphere.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/**
 * High-quality windowed-sinc / polyphase audio resampler for arbitrary sample rates.
 */
object Resampler {
    private const val SINC_HALF_WIDTH = 16

    fun resample(input: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (srcRate == dstRate || input.isEmpty()) return input.copyOf()
        val ratio = dstRate.toDouble() / srcRate.toDouble()
        val outLen = maxOf(1, (input.size * ratio + 0.5).toInt())
        val output = FloatArray(outLen)
        val cutoff = min(1.0, ratio) * 0.92
        val invRatio = srcRate.toDouble() / dstRate.toDouble()

        for (n in 0 until outLen) {
            val center = n * invRatio
            val idx0 = floor(center).toInt()
            var acc = 0.0
            var norm = 0.0
            val kMin = -SINC_HALF_WIDTH
            val kMax = SINC_HALF_WIDTH
            for (k in kMin..kMax) {
                val srcIdx = idx0 + k
                if (srcIdx < 0 || srcIdx >= input.size) continue
                val x = (center - srcIdx) * cutoff
                val sinc = if (kotlin.math.abs(x) < 1e-8) 1.0 else sin(PI * x) / (PI * x)
                // Blackman-like taper over [-SINC_HALF_WIDTH, SINC_HALF_WIDTH]
                val u = (center - srcIdx) / SINC_HALF_WIDTH.toDouble()
                if (kotlin.math.abs(u) <= 1.0) {
                    val win = 0.5 * (1.0 + cos(PI * u))
                    val w = sinc * win
                    acc += input[srcIdx] * w
                    norm += w
                }
            }
            output[n] = if (norm > 1e-9) (acc / norm).toFloat() else 0.0f
        }
        return output
    }

    fun resample(buffer: SampleBuffer, dstRate: Int): SampleBuffer {
        if (buffer.sampleRate == dstRate) return buffer.copy()
        val channels = Array(buffer.channelCount) { ch ->
            resample(buffer.channels[ch], buffer.sampleRate, dstRate)
        }
        return SampleBuffer(dstRate, channels)
    }
}
