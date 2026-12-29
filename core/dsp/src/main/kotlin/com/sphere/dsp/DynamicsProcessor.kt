package com.sphere.dsp

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

@Serializable
data class CompressorConfig(
    val thresholdDb: Float = -18.0f,
    val ratio: Float = 4.0f,
    val attackMs: Float = 10.0f,
    val releaseMs: Float = 120.0f,
    val kneeDb: Float = 4.0f,
    val makeupGainDb: Float = 0.0f
)

@Serializable
data class LimiterConfig(
    val ceilingDb: Float = -1.0f,
    val releaseMs: Float = 60.0f,
    val lookaheadMs: Float = 4.0f
)

@Serializable
data class NoiseGateConfig(
    val thresholdDb: Float = -45.0f,
    val attackMs: Float = 5.0f,
    val holdMs: Float = 60.0f,
    val releaseMs: Float = 150.0f,
    val rangeDb: Float = -60.0f
)

@Serializable
data class ExpanderConfig(
    val thresholdDb: Float = -35.0f,
    val ratio: Float = 2.0f,
    val attackMs: Float = 8.0f,
    val releaseMs: Float = 140.0f
)

@Serializable
data class MultibandCompressorConfig(
    val lowCrossoverHz: Float = 200f,
    val highCrossoverHz: Float = 2500f,
    val lowBand: CompressorConfig = CompressorConfig(-20f, 3.5f, 15f, 150f, 4f, 1.5f),
    val midBand: CompressorConfig = CompressorConfig(-18f, 3.0f, 8f, 100f, 4f, 1.0f),
    val highBand: CompressorConfig = CompressorConfig(-22f, 2.5f, 4f, 80f, 4f, 1.0f)
)

class CompressorProcessor(private var config: CompressorConfig = CompressorConfig()) {
    private var envDb = AudioMath.MIN_DB
    var lastGainReductionDb: Float = 0.0f
        private set

    fun updateConfig(newConfig: CompressorConfig) {
        config = newConfig
    }

    fun reset() {
        envDb = AudioMath.MIN_DB
        lastGainReductionDb = 0.0f
    }

    fun processInPlace(buffer: SampleBuffer) {
        val sr = buffer.sampleRate.toFloat()
        val attackCoeff = exp(-1.0f / (max(0.1f, config.attackMs) * 0.001f * sr))
        val releaseCoeff = exp(-1.0f / (max(1.0f, config.releaseMs) * 0.001f * sr))
        val makeupLin = AudioMath.dbToLinear(config.makeupGainDb)
        val ratio = config.ratio.coerceAtLeast(1.0f)
        val knee = config.kneeDb.coerceAtLeast(0.0f)
        val halfKnee = knee * 0.5f

        val frames = buffer.frameCount
        val chCount = buffer.channelCount
        for (i in 0 until frames) {
            var peak = 0.0f
            for (ch in 0 until chCount) {
                val a = abs(buffer.channels[ch][i])
                if (a > peak) peak = a
            }
            val inDb = AudioMath.linearToDb(peak)
            val coeff = if (inDb > envDb) attackCoeff else releaseCoeff
            envDb = coeff * envDb + (1.0f - coeff) * inDb

            val over = envDb - config.thresholdDb
            val reductionDb = when {
                knee > 0.01f && over > -halfKnee && over < halfKnee -> {
                    val x = over + halfKnee
                    ((1.0f / ratio) - 1.0f) * (x * x) / (2.0f * knee)
                }
                over >= halfKnee -> {
                    over * ((1.0f / ratio) - 1.0f)
                }
                else -> 0.0f
            }
            lastGainReductionDb = -reductionDb
            val gainLin = AudioMath.dbToLinear(reductionDb) * makeupLin
            for (ch in 0 until chCount) {
                buffer.channels[ch][i] *= gainLin
            }
        }
    }
}

/**
 * Lookahead brickwall limiter with smooth release envelope.
 */
class LimiterProcessor(private var config: LimiterConfig = LimiterConfig()) {
    private var envGain = 1.0f
    private var delayBuffers: Array<FloatArray> = emptyArray()
    private var delayWriteIdx = 0
    private var delayLen = 1

    fun updateConfig(newConfig: LimiterConfig) {
        config = newConfig
    }

    fun reset() {
        envGain = 1.0f
        delayBuffers = emptyArray()
        delayWriteIdx = 0
    }

    fun processInPlace(buffer: SampleBuffer) {
        val sr = buffer.sampleRate
        val targetDelay = max(1, ((config.lookaheadMs * 0.001f) * sr).toInt())
        if (delayBuffers.size != buffer.channelCount || delayLen != targetDelay) {
            delayLen = targetDelay
            delayBuffers = Array(buffer.channelCount) { FloatArray(delayLen) }
            delayWriteIdx = 0
        }

        val ceilingLin = AudioMath.dbToLinear(config.ceilingDb.coerceIn(-24f, 0f))
        val releaseCoeff = exp(-1.0f / (max(1.0f, config.releaseMs) * 0.001f * sr))

        val frames = buffer.frameCount
        val chCount = buffer.channelCount
        for (i in 0 until frames) {
            var peak = 0.0f
            for (ch in 0 until chCount) {
                val sample = buffer.channels[ch][i]
                val a = abs(sample)
                if (a > peak) peak = a
            }
            val neededGain = if (peak > ceilingLin && peak > 1e-6f) ceilingLin / peak else 1.0f
            envGain = if (neededGain < envGain) {
                neededGain // instantaneous lookahead attack
            } else {
                releaseCoeff * envGain + (1.0f - releaseCoeff) * neededGain
            }

            for (ch in 0 until chCount) {
                val delayed = delayBuffers[ch][delayWriteIdx]
                delayBuffers[ch][delayWriteIdx] = buffer.channels[ch][i]
                buffer.channels[ch][i] = (delayed * envGain).coerceIn(-ceilingLin, ceilingLin)
            }
            delayWriteIdx = (delayWriteIdx + 1) % delayLen
        }
    }
}

class NoiseGateProcessor(private var config: NoiseGateConfig = NoiseGateConfig()) {
    private var gateGain = 1.0f
    private var holdCounter = 0

    fun updateConfig(newConfig: NoiseGateConfig) {
        config = newConfig
    }

    fun reset() {
        gateGain = 1.0f
        holdCounter = 0
    }

    fun processInPlace(buffer: SampleBuffer) {
        val sr = buffer.sampleRate.toFloat()
        val attackCoeff = exp(-1.0f / (max(0.2f, config.attackMs) * 0.001f * sr))
        val releaseCoeff = exp(-1.0f / (max(1.0f, config.releaseMs) * 0.001f * sr))
        val holdSamples = ((config.holdMs * 0.001f) * sr).toInt().coerceAtLeast(0)
        val floorLin = AudioMath.dbToLinear(config.rangeDb.coerceIn(-96f, 0f))

        for (i in 0 until buffer.frameCount) {
            var peak = 0f
            for (ch in 0 until buffer.channelCount) {
                val a = abs(buffer.channels[ch][i])
                if (a > peak) peak = a
            }
            val db = AudioMath.linearToDb(peak)
            val target = if (db >= config.thresholdDb) {
                holdCounter = holdSamples
                1.0f
            } else if (holdCounter > 0) {
                holdCounter--
                1.0f
            } else {
                floorLin
            }
            val coeff = if (target > gateGain) attackCoeff else releaseCoeff
            gateGain = coeff * gateGain + (1.0f - coeff) * target
            for (ch in 0 until buffer.channelCount) {
                buffer.channels[ch][i] *= gateGain
            }
        }
    }
}

class ExpanderProcessor(private var config: ExpanderConfig = ExpanderConfig()) {
    private var envDb = AudioMath.MIN_DB

    fun updateConfig(newConfig: ExpanderConfig) {
        config = newConfig
    }

    fun reset() {
        envDb = AudioMath.MIN_DB
    }

    fun processInPlace(buffer: SampleBuffer) {
        val sr = buffer.sampleRate.toFloat()
        val attackCoeff = exp(-1.0f / (max(0.2f, config.attackMs) * 0.001f * sr))
        val releaseCoeff = exp(-1.0f / (max(1.0f, config.releaseMs) * 0.001f * sr))
        val ratio = config.ratio.coerceIn(1.0f, 10.0f)

        for (i in 0 until buffer.frameCount) {
            var peak = 0f
            for (ch in 0 until buffer.channelCount) {
                val a = abs(buffer.channels[ch][i])
                if (a > peak) peak = a
            }
            val db = AudioMath.linearToDb(peak)
            val coeff = if (db > envDb) attackCoeff else releaseCoeff
            envDb = coeff * envDb + (1.0f - coeff) * db

            val gainDb = if (envDb < config.thresholdDb) {
                ((envDb - config.thresholdDb) * (ratio - 1.0f)).coerceAtLeast(-60.0f)
            } else 0.0f
            val gainLin = AudioMath.dbToLinear(gainDb)
            for (ch in 0 until buffer.channelCount) {
                buffer.channels[ch][i] *= gainLin
            }
        }
    }
}

/**
 * 3-Band Multiband Compressor using cascaded Linkwitz-Riley 4th-order style crossovers.
 */
class MultibandCompressorProcessor(private var config: MultibandCompressorConfig = MultibandCompressorConfig()) {
    private val lowComp = CompressorProcessor(config.lowBand)
    private val midComp = CompressorProcessor(config.midBand)
    private val highComp = CompressorProcessor(config.highBand)

    fun updateConfig(newConfig: MultibandCompressorConfig) {
        config = newConfig
        lowComp.updateConfig(newConfig.lowBand)
        midComp.updateConfig(newConfig.midBand)
        highComp.updateConfig(newConfig.highBand)
    }

    fun reset() {
        lowComp.reset()
        midComp.reset()
        highComp.reset()
    }

    fun processInPlace(buffer: SampleBuffer) {
        val sr = buffer.sampleRate
        val chCount = buffer.channelCount
        val frames = buffer.frameCount
        if (frames == 0) return

        val lowBuf = SampleBuffer(sr, chCount, frames)
        val midBuf = SampleBuffer(sr, chCount, frames)
        val highBuf = SampleBuffer(sr, chCount, frames)

        val lowF1 = Array(chCount) { BiquadFilter().apply { configure(FilterType.LOW_PASS, sr, config.lowCrossoverHz, 0.7071f) } }
        val lowF2 = Array(chCount) { BiquadFilter().apply { configure(FilterType.LOW_PASS, sr, config.lowCrossoverHz, 0.7071f) } }

        val highF1 = Array(chCount) { BiquadFilter().apply { configure(FilterType.HIGH_PASS, sr, config.highCrossoverHz, 0.7071f) } }
        val highF2 = Array(chCount) { BiquadFilter().apply { configure(FilterType.HIGH_PASS, sr, config.highCrossoverHz, 0.7071f) } }

        for (ch in 0 until chCount) {
            val src = buffer.channels[ch]
            for (i in 0 until frames) {
                val x = src[i]
                val l = lowF2[ch].processSample(lowF1[ch].processSample(x))
                val h = highF2[ch].processSample(highF1[ch].processSample(x))
                val m = x - l - h
                lowBuf.channels[ch][i] = l
                midBuf.channels[ch][i] = m
                highBuf.channels[ch][i] = h
            }
        }

        lowComp.processInPlace(lowBuf)
        midComp.processInPlace(midBuf)
        highComp.processInPlace(highBuf)

        for (ch in 0 until chCount) {
            val dst = buffer.channels[ch]
            for (i in 0 until frames) {
                dst[i] = lowBuf.channels[ch][i] + midBuf.channels[ch][i] + highBuf.channels[ch][i]
            }
        }
    }
}
