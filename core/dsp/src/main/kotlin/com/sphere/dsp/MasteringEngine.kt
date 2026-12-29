package com.sphere.dsp

import kotlinx.serialization.Serializable

@Serializable
data class MasteringConfig(
    val presetName: String = "Streaming (-14 LUFS)",
    val targetLufs: Float = -14.0f,
    val truePeakCeilingDb: Float = -1.0f,
    val stereoWidth: Float = 1.08f,
    val lowWarmthDb: Float = 0.5f,
    val airBoostDb: Float = 1.0f,
    val glueCompression: Float = 0.35f,
    val bypass: Boolean = false
)

@Serializable
data class MasteringReport(
    val inputLufs: Float,
    val outputLufs: Float,
    val inputTruePeakDb: Float,
    val outputTruePeakDb: Float,
    val appliedGainDb: Float,
    val dynamicRangeDb: Float,
    val clippedSamples: Long
)

object MasteringPresets {
    val all: List<MasteringConfig> = listOf(
        MasteringConfig(
            presetName = "Streaming (-14 LUFS)",
            targetLufs = -14.0f,
            truePeakCeilingDb = -1.0f,
            stereoWidth = 1.08f,
            lowWarmthDb = 0.5f,
            airBoostDb = 1.2f,
            glueCompression = 0.30f
        ),
        MasteringConfig(
            presetName = "Podcast (-16 LUFS)",
            targetLufs = -16.0f,
            truePeakCeilingDb = -1.5f,
            stereoWidth = 1.0f,
            lowWarmthDb = 1.0f,
            airBoostDb = 1.8f,
            glueCompression = 0.50f
        ),
        MasteringConfig(
            presetName = "Club & Punchy (-9 LUFS)",
            targetLufs = -9.5f,
            truePeakCeilingDb = -0.5f,
            stereoWidth = 1.22f,
            lowWarmthDb = 2.0f,
            airBoostDb = 1.5f,
            glueCompression = 0.65f
        ),
        MasteringConfig(
            presetName = "Warm Analog (-12 LUFS)",
            targetLufs = -12.0f,
            truePeakCeilingDb = -1.0f,
            stereoWidth = 1.12f,
            lowWarmthDb = 1.8f,
            airBoostDb = 0.4f,
            glueCompression = 0.40f
        ),
        MasteringConfig(
            presetName = "Broadcast EBU R128 (-23 LUFS)",
            targetLufs = -23.0f,
            truePeakCeilingDb = -1.0f,
            stereoWidth = 1.0f,
            lowWarmthDb = 0.0f,
            airBoostDb = 0.5f,
            glueCompression = 0.25f
        )
    )
}

/**
 * Full mastering chain:
 * 1. Linear-feel Mastering EQ (sub-rumble HPF + low-shelf warmth + high-shelf air)
 * 2. Gentle Glue Compressor
 * 3. Stereo Enhancement (M/S width)
 * 4. Loudness Normalization to target Integrated LUFS
 * 5. Lookahead True Peak Brickwall Limiter
 */
object MasteringEngine {
    fun master(input: SampleBuffer, config: MasteringConfig): Pair<SampleBuffer, MasteringReport> {
        val inAnalysis = AnalysisEngine.analyze(input)
        if (config.bypass || input.frameCount == 0) {
            return input.copy() to MasteringReport(
                inputLufs = inAnalysis.lufsIntegrated,
                outputLufs = inAnalysis.lufsIntegrated,
                inputTruePeakDb = inAnalysis.truePeakDb,
                outputTruePeakDb = inAnalysis.truePeakDb,
                appliedGainDb = 0.0f,
                dynamicRangeDb = (inAnalysis.peakDb - inAnalysis.rmsDb).coerceAtLeast(0f),
                clippedSamples = inAnalysis.clippedSamples
            )
        }

        val work = input.copy()

        // 1. Mastering EQ
        val eq = EqualizerProcessor()
        eq.configureParametric(
            work.sampleRate,
            work.channelCount,
            ParametricEqConfig(
                listOf(
                    ParametricBand(0, 28f, 0f, 0.707f, FilterType.HIGH_PASS, true),
                    ParametricBand(1, 95f, config.lowWarmthDb, 0.75f, FilterType.LOW_SHELF, true),
                    ParametricBand(2, 10500f, config.airBoostDb, 0.707f, FilterType.HIGH_SHELF, true)
                )
            )
        )
        eq.processInPlace(work)

        // 2. Glue Compressor
        if (config.glueCompression > 0.02f) {
            val comp = CompressorProcessor(
                CompressorConfig(
                    thresholdDb = -16f - config.glueCompression * 8f,
                    ratio = 1.5f + config.glueCompression * 2.5f,
                    attackMs = 20f,
                    releaseMs = 180f,
                    kneeDb = 6f,
                    makeupGainDb = 0f
                )
            )
            comp.processInPlace(work)
        }

        // 3. Stereo Enhancement
        StereoProcessor.processInPlace(work, StereoConfig(width = config.stereoWidth, pan = 0f))

        // 4. LUFS Loudness Normalization
        val preNormLufs = AnalysisEngine.measureIntegratedLufs(work)
        val gainDb = if (preNormLufs > -65f) {
            (config.targetLufs - preNormLufs).coerceIn(-24f, 24f)
        } else {
            0.0f
        }
        val gainLin = AudioMath.dbToLinear(gainDb)
        for (ch in 0 until work.channelCount) {
            val arr = work.channels[ch]
            for (i in arr.indices) arr[i] *= gainLin
        }

        // 5. True Peak Ceiling Limiter (2-pass safety for strict ceiling compliance)
        val limiter = LimiterProcessor(
            LimiterConfig(ceilingDb = config.truePeakCeilingDb, releaseMs = 70f, lookaheadMs = 5f)
        )
        limiter.processInPlace(work)

        // Final true-peak safety trim if inter-sample cubic overshoot exceeds ceiling
        val tp = AnalysisEngine.measureTruePeakLinear(work)
        val ceilingLin = AudioMath.dbToLinear(config.truePeakCeilingDb)
        if (tp > ceilingLin && tp > 1e-6f) {
            val trim = ceilingLin / tp
            for (ch in 0 until work.channelCount) {
                val arr = work.channels[ch]
                for (i in arr.indices) arr[i] *= trim
            }
        }

        val outAnalysis = AnalysisEngine.analyze(work)
        return work to MasteringReport(
            inputLufs = inAnalysis.lufsIntegrated,
            outputLufs = outAnalysis.lufsIntegrated,
            inputTruePeakDb = inAnalysis.truePeakDb,
            outputTruePeakDb = outAnalysis.truePeakDb,
            appliedGainDb = gainDb,
            dynamicRangeDb = (outAnalysis.peakDb - outAnalysis.rmsDb).coerceAtLeast(0f),
            clippedSamples = outAnalysis.clippedSamples
        )
    }
}
