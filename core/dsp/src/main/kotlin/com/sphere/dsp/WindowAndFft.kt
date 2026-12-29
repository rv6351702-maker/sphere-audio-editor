package com.sphere.dsp

import org.jtransforms.fft.FloatFFT_1D
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

enum class WindowType {
    HANN,
    SQRT_HANN,
    HAMMING,
    BLACKMAN_HARRIS
}

object WindowFunctions {
    fun create(type: WindowType, size: Int): FloatArray {
        if (size <= 1) return FloatArray(size) { 1.0f }
        return FloatArray(size) { n ->
            val ratio = n.toDouble() / size.toDouble()
            when (type) {
                WindowType.HANN -> (0.5 * (1.0 - cos(2.0 * PI * ratio))).toFloat()
                WindowType.SQRT_HANN -> sqrt(0.5 * (1.0 - cos(2.0 * PI * ratio))).toFloat()
                WindowType.HAMMING -> (0.54 - 0.46 * cos(2.0 * PI * ratio)).toFloat()
                WindowType.BLACKMAN_HARRIS -> {
                    val a0 = 0.35875
                    val a1 = 0.48829
                    val a2 = 0.14128
                    val a3 = 0.01168
                    (a0 - a1 * cos(2.0 * PI * ratio) +
                        a2 * cos(4.0 * PI * ratio) -
                        a3 * cos(6.0 * PI * ratio)).toFloat()
                }
            }
        }
    }
}

data class StftResult(
    val nFft: Int,
    val hopSize: Int,
    val numFrames: Int,
    val numBins: Int,
    val real: FloatArray,
    val imag: FloatArray,
    val originalLength: Int
)

/**
 * Thread-safe reusable FFT / STFT processor backed by JTransforms FloatFFT_1D.
 */
class FftProcessor(val nFft: Int) {
    init {
        require(nFft >= 32 && nFft % 2 == 0) {
            "nFft must be an even integer >= 32, got $nFft"
        }
    }

    val numBins: Int = nFft / 2 + 1
    private val fft = FloatFFT_1D(nFft.toLong())

    /**
     * Computes real forward FFT of [input] (length >= nFft).
     * Outputs [outReal] and [outImag] of length [numBins].
     * JTransforms realForward layout:
     * a[0]=Re[0], a[1]=Re[n/2], a[2*k]=Re[k], a[2*k+1]=Im[k] for 1 <= k < n/2.
     */
    fun realForward(input: FloatArray, outReal: FloatArray, outImag: FloatArray) {
        val buf = FloatArray(nFft)
        val copyLen = minOf(input.size, nFft)
        System.arraycopy(input, 0, buf, 0, copyLen)
        fft.realForward(buf)
        outReal[0] = buf[0]
        outImag[0] = 0.0f
        outReal[nFft / 2] = buf[1]
        outImag[nFft / 2] = 0.0f
        for (k in 1 until nFft / 2) {
            outReal[k] = buf[2 * k]
            outImag[k] = buf[2 * k + 1]
        }
    }

    /**
     * Computes inverse real FFT from [inReal], [inImag] (length [numBins]) into [output] (length >= nFft).
     * Applies 1/nFft scaling automatically via JTransforms realInverse(buf, true).
     */
    fun realInverse(inReal: FloatArray, inImag: FloatArray, output: FloatArray) {
        val buf = FloatArray(nFft)
        buf[0] = inReal[0]
        buf[1] = inReal[nFft / 2]
        for (k in 1 until nFft / 2) {
            buf[2 * k] = inReal[k]
            buf[2 * k + 1] = inImag[k]
        }
        fft.realInverse(buf, true)
        System.arraycopy(buf, 0, output, 0, minOf(output.size, nFft))
    }

    fun magnitudes(real: FloatArray, imag: FloatArray): FloatArray {
        return FloatArray(numBins) { k -> hypot(real[k], imag[k]) }
    }

    /**
     * Center-padded or standard STFT compatible with Torch / Kaldi / Sherpa-ONNX models.
     */
    fun stft(
        samples: FloatArray,
        winLength: Int = nFft,
        hopSize: Int = nFft / 2,
        windowType: WindowType = WindowType.SQRT_HANN,
        centerPad: Boolean = true
    ): StftResult {
        val window = WindowFunctions.create(windowType, winLength)
        val pad = if (centerPad) nFft / 2 else 0
        val padded = FloatArray(samples.size + pad * 2)
        // Reflect pad edges if centerPad and samples is long enough
        System.arraycopy(samples, 0, padded, pad, samples.size)
        if (centerPad && samples.size > 1) {
            for (i in 0 until pad) {
                val leftIdx = (pad - i).coerceIn(0, samples.size - 1)
                val rightIdx = (samples.size - 2 - i).coerceIn(0, samples.size - 1)
                padded[i] = samples[leftIdx]
                padded[pad + samples.size + i] = samples[rightIdx]
            }
        }

        val numFrames = if (padded.size < winLength) 1 else ((padded.size - winLength) / hopSize) + 1
        val realAll = FloatArray(numFrames * numBins)
        val imagAll = FloatArray(numFrames * numBins)

        val frameBuf = FloatArray(nFft)
        val re = FloatArray(numBins)
        val im = FloatArray(numBins)
        val winOffset = (nFft - winLength) / 2

        for (f in 0 until numFrames) {
            frameBuf.fill(0.0f)
            val start = f * hopSize
            for (i in 0 until winLength) {
                val idx = start + i
                val s = if (idx < padded.size) padded[idx] else 0.0f
                frameBuf[winOffset + i] = s * window[i]
            }
            realForward(frameBuf, re, im)
            System.arraycopy(re, 0, realAll, f * numBins, numBins)
            System.arraycopy(im, 0, imagAll, f * numBins, numBins)
        }

        return StftResult(
            nFft = nFft,
            hopSize = hopSize,
            numFrames = numFrames,
            numBins = numBins,
            real = realAll,
            imag = imagAll,
            originalLength = samples.size
        )
    }

    fun istft(
        stft: StftResult,
        winLength: Int = nFft,
        windowType: WindowType = WindowType.SQRT_HANN,
        centerPad: Boolean = true
    ): FloatArray {
        val window = WindowFunctions.create(windowType, winLength)
        val hopSize = stft.hopSize
        val totalLen = (stft.numFrames - 1) * hopSize + nFft
        val out = FloatArray(totalLen)
        val winNorm = FloatArray(totalLen)

        val re = FloatArray(numBins)
        val im = FloatArray(numBins)
        val frameBuf = FloatArray(nFft)
        val winOffset = (nFft - winLength) / 2

        for (f in 0 until stft.numFrames) {
            System.arraycopy(stft.real, f * numBins, re, 0, numBins)
            System.arraycopy(stft.imag, f * numBins, im, 0, numBins)
            realInverse(re, im, frameBuf)
            val start = f * hopSize
            for (i in 0 until winLength) {
                val w = window[i]
                out[start + i] += frameBuf[winOffset + i] * w
                winNorm[start + i] += w * w
            }
        }

        for (i in out.indices) {
            if (winNorm[i] > 1e-6f) {
                out[i] /= winNorm[i]
            }
        }

        val pad = if (centerPad) nFft / 2 else 0
        val targetLen = stft.originalLength
        val trimmed = FloatArray(targetLen)
        val avail = minOf(targetLen, (out.size - pad).coerceAtLeast(0))
        if (avail > 0) {
            System.arraycopy(out, pad, trimmed, 0, avail)
        }
        return trimmed
    }
}
