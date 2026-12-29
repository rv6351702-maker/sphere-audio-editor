package com.sphere.dsp

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable
data class ReverbConfig(
    val roomSize: Float = 0.55f,
    val damping: Float = 0.45f,
    val width: Float = 0.85f,
    val preDelayMs: Float = 15.0f,
    val wetMix: Float = 0.25f
)

@Serializable
data class DelayConfig(
    val delayMs: Float = 280.0f,
    val feedback: Float = 0.35f,
    val dampingHz: Float = 4500.0f,
    val pingPong: Boolean = false,
    val wetMix: Float = 0.25f
)

@Serializable
data class ChorusConfig(
    val rateHz: Float = 1.2f,
    val depthMs: Float = 4.0f,
    val baseDelayMs: Float = 12.0f,
    val wetMix: Float = 0.35f
)

@Serializable
data class FlangerConfig(
    val rateHz: Float = 0.45f,
    val depthMs: Float = 2.5f,
    val feedback: Float = 0.5f,
    val wetMix: Float = 0.4f
)

@Serializable
enum class DistortionType {
    SOFT_CLIP,
    TUBE_WARM,
    HARD_CLIP,
    BITCRUSH
}

@Serializable
data class DistortionConfig(
    val type: DistortionType = DistortionType.TUBE_WARM,
    val drive: Float = 3.0f,
    val toneHz: Float = 6000.0f,
    val wetMix: Float = 0.6f
)

@Serializable
data class StereoConfig(
    val width: Float = 1.0f, // 0 = mono, 1 = normal, 2 = ultra-wide
    val pan: Float = 0.0f    // -1 left .. +1 right
)

@Serializable
data class PitchTempoConfig(
    val pitchSemitones: Float = 0.0f,
    val tempoFactor: Float = 1.0f
)

/**
 * Schroeder / Freeverb-architecture algorithmic stereo reverb.
 */
class ReverbProcessor(private var config: ReverbConfig = ReverbConfig()) {
    private val combTunings = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
    private val allpassTunings = intArrayOf(556, 441, 341, 225)
    private val stereoSpread = 23

    private var sampleRate = 0
    private var combsL: Array<FloatArray> = emptyArray()
    private var combsR: Array<FloatArray> = emptyArray()
    private var combIdxL = IntArray(8)
    private var combIdxR = IntArray(8)
    private var combFilterL = FloatArray(8)
    private var combFilterR = FloatArray(8)

    private var allpassL: Array<FloatArray> = emptyArray()
    private var allpassR: Array<FloatArray> = emptyArray()
    private var allpassIdxL = IntArray(4)
    private var allpassIdxR = IntArray(4)

    private var preDelayBufL = FloatArray(1)
    private var preDelayBufR = FloatArray(1)
    private var preDelayIdx = 0

    fun updateConfig(newConfig: ReverbConfig) {
        config = newConfig
    }

    fun reset() {
        sampleRate = 0
    }

    private fun initBuffers(sr: Int) {
        sampleRate = sr
        val scale = sr / 44100.0f
        combsL = Array(8) { i -> FloatArray(max(16, (combTunings[i] * scale).toInt())) }
        combsR = Array(8) { i -> FloatArray(max(16, ((combTunings[i] + stereoSpread) * scale).toInt())) }
        allpassL = Array(4) { i -> FloatArray(max(16, (allpassTunings[i] * scale).toInt())) }
        allpassR = Array(4) { i -> FloatArray(max(16, ((allpassTunings[i] + stereoSpread) * scale).toInt())) }
        combIdxL = IntArray(8)
        combIdxR = IntArray(8)
        combFilterL = FloatArray(8)
        combFilterR = FloatArray(8)
        allpassIdxL = IntArray(4)
        allpassIdxR = IntArray(4)
        val maxPre = max(1, (0.25f * sr).toInt())
        preDelayBufL = FloatArray(maxPre)
        preDelayBufR = FloatArray(maxPre)
        preDelayIdx = 0
    }

    fun processInPlace(buffer: SampleBuffer) {
        if (buffer.frameCount == 0) return
        if (sampleRate != buffer.sampleRate) initBuffers(buffer.sampleRate)

        val feedback = (0.28f + config.roomSize.coerceIn(0f, 1f) * 0.7f).coerceIn(0.1f, 0.98f)
        val damp1 = config.damping.coerceIn(0f, 0.95f) * 0.4f
        val damp2 = 1.0f - damp1
        val wet = config.wetMix.coerceIn(0f, 1f)
        val dry = 1.0f - wet * 0.5f
        val width = config.width.coerceIn(0f, 1f)
        val wet1 = wet * (width * 0.5f + 0.5f)
        val wet2 = wet * ((1.0f - width) * 0.5f)
        val preSamples = ((config.preDelayMs.coerceIn(0f, 200f) * 0.001f) * sampleRate).toInt()
            .coerceIn(0, preDelayBufL.size - 1)

        val isStereo = buffer.channelCount >= 2
        val left = buffer.channels[0]
        val right = if (isStereo) buffer.channels[1] else buffer.channels[0]

        for (i in 0 until buffer.frameCount) {
            val inL = left[i]
            val inR = right[i]

            val readPreIdx = (preDelayIdx - preSamples + preDelayBufL.size) % preDelayBufL.size
            val preL = preDelayBufL[readPreIdx]
            val preR = preDelayBufR[readPreIdx]
            preDelayBufL[preDelayIdx] = inL
            preDelayBufR[preDelayIdx] = inR
            preDelayIdx = (preDelayIdx + 1) % preDelayBufL.size

            val inputMono = (preL + preR) * 0.015f
            var outL = 0.0f
            var outR = 0.0f

            for (c in 0 until 8) {
                val bufL = combsL[c]
                val idxL = combIdxL[c]
                val yL = bufL[idxL]
                combFilterL[c] = yL * damp2 + combFilterL[c] * damp1
                bufL[idxL] = inputMono + combFilterL[c] * feedback
                combIdxL[c] = (idxL + 1) % bufL.size
                outL += yL

                val bufR = combsR[c]
                val idxR = combIdxR[c]
                val yR = bufR[idxR]
                combFilterR[c] = yR * damp2 + combFilterR[c] * damp1
                bufR[idxR] = inputMono + combFilterR[c] * feedback
                combIdxR[c] = (idxR + 1) % bufR.size
                outR += yR
            }

            for (a in 0 until 4) {
                val bufL = allpassL[a]
                val idxL = allpassIdxL[a]
                val bufOutL = bufL[idxL]
                val newOutL = -outL + bufOutL
                bufL[idxL] = outL + bufOutL * 0.5f
                allpassIdxL[a] = (idxL + 1) % bufL.size
                outL = newOutL

                val bufR = allpassR[a]
                val idxR = allpassIdxR[a]
                val bufOutR = bufR[idxR]
                val newOutR = -outR + bufOutR
                bufR[idxR] = outR + bufOutR * 0.5f
                allpassIdxR[a] = (idxR + 1) % bufR.size
                outR = newOutR
            }

            if (isStereo) {
                left[i] = inL * dry + outL * wet1 + outR * wet2
                right[i] = inR * dry + outR * wet1 + outL * wet2
            } else {
                left[i] = inL * dry + (outL + outR) * 0.5f * wet
            }
        }
    }
}

class DelayEchoProcessor(private var config: DelayConfig = DelayConfig()) {
    private var bufL = FloatArray(1)
    private var bufR = FloatArray(1)
    private var writeIdx = 0
    private var srInit = 0
    private val dampL = BiquadFilter()
    private val dampR = BiquadFilter()

    fun updateConfig(newConfig: DelayConfig) {
        config = newConfig
        if (srInit > 0) {
            dampL.configure(FilterType.LOW_PASS, srInit, config.dampingHz, 0.707f)
            dampR.configure(FilterType.LOW_PASS, srInit, config.dampingHz, 0.707f)
        }
    }

    fun reset() {
        srInit = 0
        dampL.reset()
        dampR.reset()
    }

    fun processInPlace(buffer: SampleBuffer) {
        val sr = buffer.sampleRate
        if (srInit != sr) {
            srInit = sr
            val maxLen = max(2, sr * 2) // up to 2 seconds
            bufL = FloatArray(maxLen)
            bufR = FloatArray(maxLen)
            writeIdx = 0
            dampL.configure(FilterType.LOW_PASS, sr, config.dampingHz, 0.707f)
            dampR.configure(FilterType.LOW_PASS, sr, config.dampingHz, 0.707f)
        }
        val delaySamples = ((config.delayMs.coerceIn(5f, 1900f) * 0.001f) * sr).toInt()
            .coerceIn(1, bufL.size - 1)
        val fb = config.feedback.coerceIn(0f, 0.92f)
        val wet = config.wetMix.coerceIn(0f, 1f)
        val dry = 1.0f - wet * 0.4f

        val isStereo = buffer.channelCount >= 2
        val left = buffer.channels[0]
        val right = if (isStereo) buffer.channels[1] else buffer.channels[0]

        for (i in 0 until buffer.frameCount) {
            val readIdx = (writeIdx - delaySamples + bufL.size) % bufL.size
            val dL = dampL.processSample(bufL[readIdx])
            val dR = dampR.processSample(bufR[readIdx])

            val inL = left[i]
            val inR = right[i]

            if (config.pingPong && isStereo) {
                bufL[writeIdx] = inL + dR * fb
                bufR[writeIdx] = inR + dL * fb
            } else {
                bufL[writeIdx] = inL + dL * fb
                bufR[writeIdx] = inR + dR * fb
            }

            if (isStereo) {
                left[i] = inL * dry + dL * wet
                right[i] = inR * dry + dR * wet
            } else {
                left[i] = inL * dry + dL * wet
            }
            writeIdx = (writeIdx + 1) % bufL.size
        }
    }
}

class ChorusProcessor(private var config: ChorusConfig = ChorusConfig()) {
    private var ring = Array(2) { FloatArray(4096) }
    private var writeIdx = 0
    private var phase = 0.0

    fun updateConfig(newConfig: ChorusConfig) { config = newConfig }
    fun reset() { writeIdx = 0; phase = 0.0; ring.forEach { it.fill(0f) } }

    fun processInPlace(buffer: SampleBuffer) {
        val sr = buffer.sampleRate
        val maxSize = max(4096, sr / 4)
        if (ring[0].size != maxSize || ring.size < buffer.channelCount) {
            ring = Array(buffer.channelCount) { FloatArray(maxSize) }
            writeIdx = 0
        }
        val baseDelay = (config.baseDelayMs.coerceIn(2f, 40f) * 0.001f) * sr
        val depthSamples = (config.depthMs.coerceIn(0.2f, 15f) * 0.001f) * sr
        val phaseInc = 2.0 * PI * config.rateHz.coerceIn(0.05f, 8f) / sr
        val wet = config.wetMix.coerceIn(0f, 1f)
        val dry = 1.0f - wet * 0.5f

        for (i in 0 until buffer.frameCount) {
            for (ch in 0 until buffer.channelCount) {
                val r = ring[ch]
                val x = buffer.channels[ch][i]
                r[writeIdx] = x

                val chPhase = phase + ch * (PI * 0.5)
                val lfo = (0.5 * (1.0 + sin(chPhase))).toFloat()
                val delay = (baseDelay + lfo * depthSamples).coerceIn(1f, (r.size - 3).toFloat())
                val delayed = readFractional(r, writeIdx, delay)
                buffer.channels[ch][i] = x * dry + delayed * wet
            }
            writeIdx = (writeIdx + 1) % ring[0].size
            phase += phaseInc
            if (phase > 2.0 * PI) phase -= 2.0 * PI
        }
    }
}

class FlangerProcessor(private var config: FlangerConfig = FlangerConfig()) {
    private var ring = Array(2) { FloatArray(4096) }
    private var writeIdx = 0
    private var phase = 0.0
    private var lastOut = FloatArray(2)

    fun updateConfig(newConfig: FlangerConfig) { config = newConfig }
    fun reset() { writeIdx = 0; phase = 0.0; ring.forEach { it.fill(0f) }; lastOut.fill(0f) }

    fun processInPlace(buffer: SampleBuffer) {
        val sr = buffer.sampleRate
        val maxSize = max(4096, sr / 4)
        if (ring[0].size != maxSize || ring.size < buffer.channelCount) {
            ring = Array(buffer.channelCount) { FloatArray(maxSize) }
            lastOut = FloatArray(buffer.channelCount)
            writeIdx = 0
        }
        val depthSamples = (config.depthMs.coerceIn(0.2f, 8f) * 0.001f) * sr
        val minSamples = max(1.0f, 0.0005f * sr)
        val fb = config.feedback.coerceIn(-0.85f, 0.85f)
        val wet = config.wetMix.coerceIn(0f, 1f)
        val phaseInc = 2.0 * PI * config.rateHz.coerceIn(0.05f, 5f) / sr

        for (i in 0 until buffer.frameCount) {
            for (ch in 0 until buffer.channelCount) {
                val r = ring[ch]
                val x = buffer.channels[ch][i]
                r[writeIdx] = x + lastOut[ch] * fb

                val lfo = (0.5 * (1.0 + sin(phase + ch * 0.4))).toFloat()
                val delay = (minSamples + lfo * depthSamples).coerceIn(1f, (r.size - 3).toFloat())
                val delayed = readFractional(r, writeIdx, delay)
                lastOut[ch] = delayed
                buffer.channels[ch][i] = x * (1.0f - wet * 0.5f) + delayed * wet
            }
            writeIdx = (writeIdx + 1) % ring[0].size
            phase += phaseInc
            if (phase > 2.0 * PI) phase -= 2.0 * PI
        }
    }
}

private fun readFractional(ring: FloatArray, writeIdx: Int, delaySamples: Float): Float {
    val size = ring.size
    val pos = writeIdx - delaySamples
    val idx0 = ((floor(pos.toDouble()).toInt() % size) + size) % size
    val idx1 = (idx0 + 1) % size
    val frac = pos - floor(pos.toDouble()).toFloat()
    return ring[idx0] * (1.0f - frac) + ring[idx1] * frac
}

class DistortionProcessor(private var config: DistortionConfig = DistortionConfig()) {
    private val toneFilters = Array(2) { BiquadFilter() }
    private var lastSr = 0

    fun updateConfig(newConfig: DistortionConfig) {
        config = newConfig
        lastSr = 0
    }

    fun processInPlace(buffer: SampleBuffer) {
        if (lastSr != buffer.sampleRate) {
            lastSr = buffer.sampleRate
            toneFilters.forEach { it.configure(FilterType.LOW_PASS, lastSr, config.toneHz, 0.707f) }
        }
        val drive = config.drive.coerceIn(1f, 25f)
        val wet = config.wetMix.coerceIn(0f, 1f)
        val dry = 1.0f - wet

        for (ch in 0 until buffer.channelCount) {
            val arr = buffer.channels[ch]
            val filter = toneFilters.getOrNull(ch)
            for (i in arr.indices) {
                val x = arr[i]
                val driven = x * drive
                val shaped = when (config.type) {
                    DistortionType.SOFT_CLIP -> AudioMath.softClipTanh(driven)
                    DistortionType.TUBE_WARM -> {
                        val asym = driven + 0.15f * driven * driven
                        AudioMath.softClipTanh(asym) * 0.9f
                    }
                    DistortionType.HARD_CLIP -> driven.coerceIn(-0.85f, 0.85f)
                    DistortionType.BITCRUSH -> {
                        val steps = max(4f, 64f / drive)
                        (kotlin.math.round(x * steps) / steps).coerceIn(-1f, 1f)
                    }
                }
                val toned = filter?.processSample(shaped) ?: shaped
                arr[i] = x * dry + toned * wet
            }
        }
    }
}

object StereoProcessor {
    fun processInPlace(buffer: SampleBuffer, config: StereoConfig) {
        if (buffer.channelCount < 2) return
        val left = buffer.channels[0]
        val right = buffer.channels[1]
        val width = config.width.coerceIn(0f, 2f)
        val pan = config.pan.coerceIn(-1f, 1f)

        // Constant-power pan law
        val angle = (pan + 1.0f) * (PI.toFloat() * 0.25f)
        val gainL = cos(angle.toDouble()).toFloat() * sqrt(2.0).toFloat()
        val gainR = sin(angle.toDouble()).toFloat() * sqrt(2.0).toFloat()

        for (i in 0 until buffer.frameCount) {
            val l = left[i]
            val r = right[i]
            val mid = 0.5f * (l + r)
            val side = 0.5f * (l - r) * width
            left[i] = (mid + side) * gainL
            right[i] = (mid - side) * gainR
        }
    }
}

/**
 * STFT Phase Vocoder + resampling pitch shifter (changes pitch without altering duration).
 */
object PhaseVocoderPitchShifter {
    fun shift(buffer: SampleBuffer, semitones: Float): SampleBuffer {
        if (abs(semitones) < 0.05f || buffer.frameCount == 0) return buffer.copy()
        val pitchFactor = 2.0.pow(semitones / 12.0).toFloat()
        val channels = Array(buffer.channelCount) { ch ->
            val stretched = WsolaTimeStretcher.stretchChannel(buffer.channels[ch], buffer.sampleRate, pitchFactor)
            val resampled = Resampler.resample(
                stretched,
                (buffer.sampleRate * pitchFactor).toInt().coerceIn(8000, 192000),
                buffer.sampleRate
            )
            // Match exact original frame count
            val out = FloatArray(buffer.frameCount)
            System.arraycopy(resampled, 0, out, 0, min(out.size, resampled.size))
            out
        }
        return SampleBuffer(buffer.sampleRate, channels)
    }
}

/**
 * WSOLA (Waveform Similarity Overlap-Add) time-stretcher: changes tempo without changing pitch.
 */
object WsolaTimeStretcher {
    fun stretch(buffer: SampleBuffer, tempoFactor: Float): SampleBuffer {
        val factor = tempoFactor.coerceIn(0.25f, 4.0f)
        if (abs(factor - 1.0f) < 0.01f || buffer.frameCount == 0) return buffer.copy()
        // tempoFactor > 1 means faster (shorter output -> stretchRatio = 1/tempoFactor)
        val stretchRatio = 1.0f / factor
        val channels = Array(buffer.channelCount) { ch ->
            stretchChannel(buffer.channels[ch], buffer.sampleRate, stretchRatio)
        }
        return SampleBuffer(buffer.sampleRate, channels)
    }

    fun stretchChannel(input: FloatArray, sampleRate: Int, stretchRatio: Float): FloatArray {
        if (input.size < 1024 || abs(stretchRatio - 1.0f) < 0.01f) return input.copyOf()
        val winSize = max(512, (0.040f * sampleRate).toInt() and 0x7FFFFFFE)
        val ha = winSize / 4
        val hs = max(16, (ha * stretchRatio).toInt())
        val searchRadius = ha / 2
        val window = WindowFunctions.create(WindowType.HANN, winSize)

        val expectedOutLen = max(winSize, (input.size * stretchRatio).toInt())
        val out = FloatArray(expectedOutLen + winSize)
        val norm = FloatArray(expectedOutLen + winSize)

        var inPos = 0
        var outPos = 0

        // Copy first window
        for (i in 0 until min(winSize, input.size)) {
            out[i] = input[i] * window[i]
            norm[i] = window[i]
        }
        outPos += hs
        inPos += ha

        while (inPos + winSize < input.size && outPos + winSize < out.size) {
            val bestOffset = findBestCorrelationOffset(input, inPos, out, outPos, winSize / 2, searchRadius)
            val srcStart = (inPos + bestOffset).coerceIn(0, input.size - winSize)
            for (i in 0 until winSize) {
                val w = window[i]
                out[outPos + i] += input[srcStart + i] * w
                norm[outPos + i] += w
            }
            outPos += hs
            inPos = srcStart + ha
        }

        val finalLen = min(expectedOutLen, outPos + winSize / 2)
        val result = FloatArray(finalLen)
        for (i in 0 until finalLen) {
            result[i] = if (norm[i] > 1e-5f) out[i] / norm[i] else out[i]
        }
        return result
    }

    private fun findBestCorrelationOffset(
        input: FloatArray,
        inPos: Int,
        out: FloatArray,
        outPos: Int,
        overlapLen: Int,
        radius: Int
    ): Int {
        var bestOff = 0
        var bestScore = Double.NEGATIVE_INFINITY
        for (off in -radius..radius step 2) {
            val s = inPos + off
            if (s < 0 || s + overlapLen >= input.size) continue
            var corr = 0.0
            for (i in 0 until overlapLen step 2) {
                corr += input[s + i] * out[outPos + i]
            }
            if (corr > bestScore) {
                bestScore = corr
                bestOff = off
            }
        }
        return bestOff
    }
}

object Normalizer {
    fun peakNormalize(buffer: SampleBuffer, targetPeakDb: Float = -0.5f): SampleBuffer {
        val out = buffer.copy()
        val peak = out.peakLinear()
        if (peak <= 1e-7f) return out
        val targetLin = AudioMath.dbToLinear(targetPeakDb.coerceIn(-24f, 0f))
        val gain = targetLin / peak
        for (ch in 0 until out.channelCount) {
            val arr = out.channels[ch]
            for (i in arr.indices) {
                arr[i] *= gain
            }
        }
        return out
    }
}
