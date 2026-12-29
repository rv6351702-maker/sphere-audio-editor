package com.sphere.dsp

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Serializable
data class NoiseReductionConfig(
    val reductionAmount: Float = 0.7f, // 0..1
    val sensitivityDb: Float = 6.0f,
    val floorDb: Float = -24.0f
)

@Serializable
data class HumRemovalConfig(
    val baseFreqHz: Float = 60.0f, // 50 Hz (EU/Asia) or 60 Hz (US)
    val harmonics: Int = 4,
    val q: Float = 20.0f
)

@Serializable
data class ClickRemovalConfig(
    val sensitivity: Float = 0.65f // 0..1
)

@Serializable
data class PopReductionConfig(
    val cutoffHz: Float = 115.0f,
    val sensitivity: Float = 0.6f
)

@Serializable
data class DeEsserConfig(
    val freqHz: Float = 6200.0f,
    val thresholdDb: Float = -22.0f,
    val maxReductionDb: Float = 9.0f
)

@Serializable
data class DeReverbConfig(
    val amount: Float = 0.55f,
    val tailDecayMs: Float = 180.0f
)

/**
 * Spectral subtraction + Wiener gain smoothing noise reducer.
 * Estimates stationary noise spectrum from lowest-energy STFT frames (or supplied profile).
 */
object NoiseReductionProcessor {
    fun process(
        buffer: SampleBuffer,
        config: NoiseReductionConfig,
        noiseProfile: FloatArray? = null
    ): SampleBuffer {
        if (buffer.frameCount < 512) return buffer.copy()
        val nFft = 1024
        val hop = 256
        val fft = FftProcessor(nFft)
        val channels = Array(buffer.channelCount) { ch ->
            processChannel(buffer.channels[ch], fft, hop, config, noiseProfile)
        }
        return SampleBuffer(buffer.sampleRate, channels)
    }

    fun estimateNoiseProfile(samples: FloatArray, nFft: Int = 1024, hop: Int = 256): FloatArray {
        val fft = FftProcessor(nFft)
        val stft = fft.stft(samples, nFft, hop, WindowType.SQRT_HANN, centerPad = true)
        val bins = stft.numBins
        val frameEnergies = FloatArray(stft.numFrames)
        for (f in 0 until stft.numFrames) {
            var e = 0f
            val base = f * bins
            for (b in 0 until bins) {
                val re = stft.real[base + b]
                val im = stft.imag[base + b]
                e += re * re + im * im
            }
            frameEnergies[f] = e
        }
        val sortedIdx = frameEnergies.indices.sortedBy { frameEnergies[it] }
        val noiseFrameCount = max(1, (stft.numFrames * 0.12f).toInt())
        val noiseMag = FloatArray(bins)
        for (k in 0 until noiseFrameCount) {
            val base = sortedIdx[k] * bins
            for (b in 0 until bins) {
                val re = stft.real[base + b]
                val im = stft.imag[base + b]
                noiseMag[b] += hypot(re, im)
            }
        }
        for (b in 0 until bins) {
            noiseMag[b] /= noiseFrameCount.toFloat()
        }
        return noiseMag
    }

    private fun processChannel(
        samples: FloatArray,
        fft: FftProcessor,
        hop: Int,
        config: NoiseReductionConfig,
        providedProfile: FloatArray?
    ): FloatArray {
        val stft = fft.stft(samples, fft.nFft, hop, WindowType.SQRT_HANN, centerPad = true)
        val bins = stft.numBins
        val noiseMag = if (providedProfile != null && providedProfile.size == bins) {
            providedProfile
        } else {
            estimateNoiseProfile(samples, fft.nFft, hop)
        }

        val alpha = 1.0f + config.reductionAmount.coerceIn(0f, 1f) * (config.sensitivityDb / 3.0f)
        val minGain = AudioMath.dbToLinear(config.floorDb.coerceIn(-48f, -3f))
        val prevGain = FloatArray(bins) { 1.0f }

        for (f in 0 until stft.numFrames) {
            val base = f * bins
            for (b in 0 until bins) {
                val re = stft.real[base + b]
                val im = stft.imag[base + b]
                val mag = hypot(re, im)
                val nMag = noiseMag[b] * alpha
                val rawGain = if (mag > 1e-9f) ((mag - nMag) / mag).coerceIn(minGain, 1.0f) else minGain
                // Temporal smoothing to eliminate musical noise
                val smoothGain = 0.65f * prevGain[b] + 0.35f * rawGain
                prevGain[b] = smoothGain
                stft.real[base + b] = re * smoothGain
                stft.imag[base + b] = im * smoothGain
            }
        }
        return fft.istft(stft, fft.nFft, WindowType.SQRT_HANN, centerPad = true)
    }
}

/**
 * Cascaded high-Q harmonic notch filters for 50/60 Hz mains hum removal.
 */
object HumRemovalProcessor {
    fun processInPlace(buffer: SampleBuffer, config: HumRemovalConfig) {
        val harmonics = config.harmonics.coerceIn(1, 8)
        for (ch in 0 until buffer.channelCount) {
            val samples = buffer.channels[ch]
            for (h in 1..harmonics) {
                val freq = config.baseFreqHz * h
                if (freq >= buffer.sampleRate * 0.45f) break
                val notch = BiquadFilter()
                notch.configure(FilterType.NOTCH, buffer.sampleRate, freq, config.q)
                notch.processInPlace(samples)
            }
        }
    }
}

/**
 * Impulse click/crackle detector and linear/cubic interpolation repair.
 */
object ClickRemovalProcessor {
    fun processInPlace(buffer: SampleBuffer, config: ClickRemovalConfig) {
        val threshFactor = (7.5f - config.sensitivity.coerceIn(0f, 1f) * 4.5f).coerceIn(2.5f, 8.0f)
        for (ch in 0 until buffer.channelCount) {
            val s = buffer.channels[ch]
            if (s.size < 16) continue
            var runningResid = 0.02f
            var i = 3
            while (i < s.size - 4) {
                val localResid = (abs(s[i - 2] - s[i - 3]) + abs(s[i + 3] - s[i + 2])) * 0.5f
                runningResid = 0.96f * runningResid + 0.04f * localResid
                val ref = max(runningResid, 0.015f)
                val diff = abs(s[i] - 0.5f * (s[i - 2] + s[i + 2]))
                if (diff > ref * threshFactor && abs(s[i]) > 0.05f) {
                    // Interpolate short click burst
                    val s0 = s[i - 2]
                    val s1 = s[i + 2]
                    s[i - 1] = s0 * 0.75f + s1 * 0.25f
                    s[i] = (s0 + s1) * 0.5f
                    s[i + 1] = s0 * 0.25f + s1 * 0.75f
                    i += 3
                } else {
                    i++
                }
            }
        }
    }
}

/**
 * Dynamic plosive pop reduction using low-band transient detector + high-pass filter.
 */
object PopReductionProcessor {
    fun processInPlace(buffer: SampleBuffer, config: PopReductionConfig) {
        val sr = buffer.sampleRate
        val sens = config.sensitivity.coerceIn(0f, 1f)
        val thresh = (0.35f - sens * 0.25f).coerceIn(0.05f, 0.5f)
        for (ch in 0 until buffer.channelCount) {
            val s = buffer.channels[ch]
            val lp = BiquadFilter().apply { configure(FilterType.LOW_PASS, sr, config.cutoffHz, 0.707f) }
            val hp = BiquadFilter().apply { configure(FilterType.HIGH_PASS, sr, config.cutoffHz, 0.707f) }
            var env = 0f
            for (i in s.indices) {
                val low = lp.processSample(s[i])
                val high = hp.processSample(s[i])
                env = 0.992f * env + 0.008f * abs(low)
                val gain = if (env > thresh) (thresh / env).coerceIn(0.15f, 1.0f) else 1.0f
                s[i] = low * gain + high
            }
        }
    }
}

/**
 * Split-band vocal de-esser attenuating harsh sibilance around 4-10 kHz.
 */
object DeEsserProcessor {
    fun processInPlace(buffer: SampleBuffer, config: DeEsserConfig) {
        val sr = buffer.sampleRate
        val maxAtten = AudioMath.dbToLinear(-config.maxReductionDb.coerceIn(1f, 24f))
        val threshLin = AudioMath.dbToLinear(config.thresholdDb)
        for (ch in 0 until buffer.channelCount) {
            val s = buffer.channels[ch]
            val sibFilter = BiquadFilter().apply { configure(FilterType.BAND_PASS, sr, config.freqHz, 1.5f) }
            val hfShelf = BiquadFilter().apply { configure(FilterType.HIGH_PASS, sr, config.freqHz * 0.75f, 0.707f) }
            var env = 0f
            for (i in s.indices) {
                val x = s[i]
                val sib = sibFilter.processSample(x)
                val hf = hfShelf.processSample(x)
                val lf = x - hf
                env = 0.985f * env + 0.015f * abs(sib)
                val gain = if (env > threshLin && env > 1e-6f) {
                    (threshLin / env).coerceIn(maxAtten, 1.0f)
                } else 1.0f
                s[i] = lf + hf * gain
            }
        }
    }
}

/**
 * Spectral late-reflection de-reverb processor suppressing decaying reverberant energy.
 */
object DeReverbProcessor {
    fun process(buffer: SampleBuffer, config: DeReverbConfig): SampleBuffer {
        if (buffer.frameCount < 512) return buffer.copy()
        val nFft = 1024
        val hop = 256
        val fft = FftProcessor(nFft)
        val framesPerTail = max(2, ((config.tailDecayMs * 0.001f) * buffer.sampleRate / hop).toInt())
        val decay = kotlin.math.exp(-1.0f / framesPerTail.toFloat())
        val suppression = config.amount.coerceIn(0f, 1f) * 0.85f

        val channels = Array(buffer.channelCount) { ch ->
            val stft = fft.stft(buffer.channels[ch], nFft, hop, WindowType.SQRT_HANN, centerPad = true)
            val bins = stft.numBins
            val reverbEst = FloatArray(bins)
            for (f in 0 until stft.numFrames) {
                val base = f * bins
                for (b in 0 until bins) {
                    val re = stft.real[base + b]
                    val im = stft.imag[base + b]
                    val mag = hypot(re, im)
                    reverbEst[b] = decay * reverbEst[b] + (1.0f - decay) * mag
                    val excess = (mag - reverbEst[b] * suppression).coerceAtLeast(mag * 0.12f)
                    val gain = if (mag > 1e-8f) (excess / mag).coerceIn(0.12f, 1.0f) else 1.0f
                    stft.real[base + b] = re * gain
                    stft.imag[base + b] = im * gain
                }
            }
            fft.istft(stft, nFft, WindowType.SQRT_HANN, centerPad = true)
        }
        return SampleBuffer(buffer.sampleRate, channels)
    }
}
