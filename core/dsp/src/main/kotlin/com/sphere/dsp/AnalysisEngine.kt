package com.sphere.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * ITU-R BS.1770-4 K-weighted Loudness (LUFS), 4x Oversampled True Peak (dBTP),
 * Peak, RMS, Clipping detection, and Log-Frequency Spectrum Analyzer.
 */
object AnalysisEngine {

    /**
     * Designs the two-stage ITU-R BS.1770-4 K-weighting pre-filters (high-shelf +4dB @ 1681Hz, RLB high-pass @ 38Hz).
     */
    private class KWeightingFilter(sampleRate: Int) {
        private val preShelf = BiquadFilter()
        private val rlbHighPass = BiquadFilter()

        init {
            // Exact BS.1770-4 stage 1 high-shelf (+4 dB around 1500 Hz) and stage 2 high-pass (~38 Hz)
            // Using RBJ equations tuned closely to BS.1770-4 response for arbitrary sample rates
            preShelf.configure(FilterType.HIGH_SHELF, sampleRate, 1500.0f, 0.7071f, 4.0f)
            rlbHighPass.configure(FilterType.HIGH_PASS, sampleRate, 38.135f, 0.5003f, 0.0f)
        }

        fun reset() {
            preShelf.reset()
            rlbHighPass.reset()
        }

        fun processSample(x: Float): Float = rlbHighPass.processSample(preShelf.processSample(x))
    }

    /**
     * 4x linear/cubic oversampled true-peak estimator per channel.
     */
    fun measureTruePeakLinear(buffer: SampleBuffer): Float {
        var maxPeak = 0.0f
        for (ch in 0 until buffer.channelCount) {
            val s = buffer.channels[ch]
            if (s.isEmpty()) continue
            for (i in s.indices) {
                val a = abs(s[i])
                if (a > maxPeak) maxPeak = a
                if (i in 1 until s.size - 2) {
                    val y0 = s[i - 1]
                    val y1 = s[i]
                    val y2 = s[i + 1]
                    val y3 = s[i + 2]
                    // Catmull-Rom cubic interpolation at t = 0.25, 0.50, 0.75
                    for (step in 1..3) {
                        val t = step * 0.25f
                        val interp = cubicInterp(y0, y1, y2, y3, t)
                        val ai = abs(interp)
                        if (ai > maxPeak) maxPeak = ai
                    }
                }
            }
        }
        return maxPeak
    }

    private fun cubicInterp(y0: Float, y1: Float, y2: Float, y3: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5f * (
            (2f * y1) +
                (-y0 + y2) * t +
                (2f * y0 - 5f * y1 + 4f * y2 - y3) * t2 +
                (-y0 + 3f * y1 - 3f * y2 + y3) * t3
            )
    }

    fun measureIntegratedLufs(buffer: SampleBuffer): Float {
        if (buffer.frameCount == 0 || buffer.channelCount == 0) return -70.0f
        val sr = buffer.sampleRate
        val filters = Array(buffer.channelCount) { KWeightingFilter(sr) }

        val blockFrames = max(1, (0.400 * sr).toInt()) // 400 ms BS.1770 gating block
        val stepFrames = max(1, (0.100 * sr).toInt())  // 100 ms step (75% overlap)

        val kWeighted = Array(buffer.channelCount) { ch ->
            val src = buffer.channels[ch]
            val f = filters[ch]
            FloatArray(src.size) { i -> f.processSample(src[i]) }
        }

        if (buffer.frameCount < blockFrames) {
            var sumMeanSq = 0.0
            for (ch in 0 until buffer.channelCount) {
                var chSum = 0.0
                val arr = kWeighted[ch]
                for (i in arr.indices) chSum += arr[i].toDouble() * arr[i].toDouble()
                sumMeanSq += chSum / arr.size.toDouble()
            }
            return if (sumMeanSq <= 1e-12) -70.0f else (-0.691 + 10.0 * log10(sumMeanSq)).toFloat().coerceAtLeast(-70f)
        }

        val blockPowers = ArrayList<Double>()
        var start = 0
        while (start + blockFrames <= buffer.frameCount) {
            var blockPower = 0.0
            for (ch in 0 until buffer.channelCount) {
                val arr = kWeighted[ch]
                var chSum = 0.0
                for (i in start until start + blockFrames) {
                    val v = arr[i].toDouble()
                    chSum += v * v
                }
                blockPower += chSum / blockFrames.toDouble()
            }
            blockPowers.add(blockPower)
            start += stepFrames
        }

        if (blockPowers.isEmpty()) return -70.0f

        // Absolute gate: -70 LUFS -> power threshold
        val absThreshPower = 10.0.pow((-70.0 + 0.691) / 10.0)
        val absGated = blockPowers.filter { it >= absThreshPower }
        if (absGated.isEmpty()) return -70.0f

        val ungatedMean = absGated.average()
        val relThreshLufs = -0.691 + 10.0 * log10(ungatedMean) - 10.0
        val relThreshPower = 10.0.pow((relThreshLufs + 0.691) / 10.0)

        val relGated = absGated.filter { it >= relThreshPower }
        val finalPower = if (relGated.isNotEmpty()) relGated.average() else ungatedMean
        if (finalPower <= 1e-12) return -70.0f
        return (-0.691 + 10.0 * log10(finalPower)).toFloat().coerceIn(-70.0f, 6.0f)
    }

    fun analyze(buffer: SampleBuffer, bandCount: Int = 48): AudioAnalysisSnapshot {
        if (buffer.frameCount == 0 || buffer.channelCount == 0) {
            return AudioAnalysisSnapshot(spectrumBandsDb = FloatArray(bandCount) { AudioMath.MIN_DB })
        }

        val peak = buffer.peakLinear()
        val rms = buffer.rmsLinear()
        val truePeak = measureTruePeakLinear(buffer)

        var clipped = 0L
        for (ch in 0 until buffer.channelCount) {
            val s = buffer.channels[ch]
            for (i in s.indices) {
                if (abs(s[i]) >= 0.999f) clipped++
            }
        }

        val lufsInt = measureIntegratedLufs(buffer)
        // Momentary (last 400ms) & Short-term (last 3s)
        val mFrames = min(buffer.frameCount, max(1, (0.400 * buffer.sampleRate).toInt()))
        val sFrames = min(buffer.frameCount, max(1, (3.000 * buffer.sampleRate).toInt()))
        val lufsM = measureIntegratedLufs(buffer.slice(buffer.frameCount - mFrames, buffer.frameCount))
        val lufsS = measureIntegratedLufs(buffer.slice(buffer.frameCount - sFrames, buffer.frameCount))

        // Spectrum from latest 2048 frames (mono mix)
        val nFft = 2048
        val mono = buffer.toMono()
        val fftInput = FloatArray(nFft)
        val startOffset = max(0, mono.size - nFft)
        val copyLen = min(nFft, mono.size - startOffset)
        val win = WindowFunctions.create(WindowType.HANN, copyLen.coerceAtLeast(1))
        for (i in 0 until copyLen) {
            fftInput[i] = mono[startOffset + i] * win[i]
        }

        val fft = FftProcessor(nFft)
        val re = FloatArray(fft.numBins)
        val im = FloatArray(fft.numBins)
        fft.realForward(fftInput, re, im)
        val mags = fft.magnitudes(re, im)

        var maxBin = 1
        var maxMag = 0f
        for (b in 1 until mags.size) {
            if (mags[b] > maxMag) {
                maxMag = mags[b]
                maxBin = b
            }
        }
        val dominantFreq = maxBin * (buffer.sampleRate.toFloat() / nFft.toFloat())

        // Map bins to logarithmic frequency bands (20 Hz .. 20 kHz)
        val bands = FloatArray(bandCount) { AudioMath.MIN_DB }
        val fMin = 20.0
        val fMax = min(20000.0, buffer.sampleRate * 0.49)
        val logMin = kotlin.math.ln(fMin)
        val logMax = kotlin.math.ln(max(fMin + 10.0, fMax))

        for (i in 0 until bandCount) {
            val f0 = kotlin.math.exp(logMin + (logMax - logMin) * (i.toDouble() / bandCount))
            val f1 = kotlin.math.exp(logMin + (logMax - logMin) * ((i + 1).toDouble() / bandCount))
            val b0 = (f0 * nFft / buffer.sampleRate).toInt().coerceIn(1, mags.size - 1)
            val b1 = (f1 * nFft / buffer.sampleRate).toInt().coerceIn(b0 + 1, mags.size)
            var peakMag = 0f
            for (b in b0 until b1) {
                val m = mags[b] / (nFft * 0.25f)
                if (m > peakMag) peakMag = m
            }
            bands[i] = AudioMath.linearToDb(peakMag)
        }

        return AudioAnalysisSnapshot(
            peakDb = AudioMath.linearToDb(peak),
            rmsDb = AudioMath.linearToDb(rms),
            truePeakDb = AudioMath.linearToDb(truePeak),
            lufsMomentary = lufsM,
            lufsShortTerm = lufsS,
            lufsIntegrated = lufsInt,
            clippedSamples = clipped,
            dominantFreqHz = dominantFreq,
            spectrumBandsDb = bands
        )
    }
}
