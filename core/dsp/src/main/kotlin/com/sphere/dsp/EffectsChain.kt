package com.sphere.dsp

import kotlinx.serialization.Serializable

@Serializable
enum class EffectType(val displayName: String, val category: String) {
    EQ_10_BAND("10-Band EQ", "Equalizer"),
    EQ_31_BAND("31-Band EQ", "Equalizer"),
    EQ_PARAMETRIC("Parametric EQ", "Equalizer"),
    COMPRESSOR("Compressor", "Dynamics"),
    LIMITER("Brickwall Limiter", "Dynamics"),
    NOISE_GATE("Noise Gate", "Dynamics"),
    EXPANDER("Expander", "Dynamics"),
    MULTIBAND_COMP("Multiband Comp", "Dynamics"),
    REVERB("Studio Reverb", "Space & Time"),
    DELAY("Echo / Delay", "Space & Time"),
    CHORUS("Stereo Chorus", "Modulation"),
    FLANGER("Flanger", "Modulation"),
    DISTORTION("Distortion / Warmth", "Color"),
    STEREO_WIDTH("Stereo Width & Pan", "Stereo"),
    PITCH_SHIFT("Pitch Shift", "Pitch & Time"),
    TEMPO_STRETCH("Tempo Adjust", "Pitch & Time"),
    NORMALIZE("Normalize", "Utility"),
    NOISE_REDUCTION("Noise Reduction", "Cleaning"),
    HUM_REMOVAL("Hum Removal", "Cleaning"),
    CLICK_REMOVAL("Click Removal", "Cleaning"),
    POP_REDUCTION("Pop Reduction", "Cleaning"),
    DE_ESSER("De-esser", "Cleaning"),
    DE_REVERB("De-reverb", "Cleaning")
}

@Serializable
data class EffectNode(
    val id: String,
    val type: EffectType,
    val enabled: Boolean = true,
    val wetDry: Float = 1.0f,
    val tenBandEq: TenBandEqConfig = TenBandEqConfig(),
    val thirtyOneBandEq: ThirtyOneBandEqConfig = ThirtyOneBandEqConfig(),
    val parametricEq: ParametricEqConfig = ParametricEqConfig(),
    val compressor: CompressorConfig = CompressorConfig(),
    val limiter: LimiterConfig = LimiterConfig(),
    val noiseGate: NoiseGateConfig = NoiseGateConfig(),
    val expander: ExpanderConfig = ExpanderConfig(),
    val multibandComp: MultibandCompressorConfig = MultibandCompressorConfig(),
    val reverb: ReverbConfig = ReverbConfig(),
    val delay: DelayConfig = DelayConfig(),
    val chorus: ChorusConfig = ChorusConfig(),
    val flanger: FlangerConfig = FlangerConfig(),
    val distortion: DistortionConfig = DistortionConfig(),
    val stereo: StereoConfig = StereoConfig(),
    val pitchTempo: PitchTempoConfig = PitchTempoConfig(),
    val normalizeTargetDb: Float = -1.0f,
    val noiseReduction: NoiseReductionConfig = NoiseReductionConfig(),
    val humRemoval: HumRemovalConfig = HumRemovalConfig(),
    val clickRemoval: ClickRemovalConfig = ClickRemovalConfig(),
    val popReduction: PopReductionConfig = PopReductionConfig(),
    val deEsser: DeEsserConfig = DeEsserConfig(),
    val deReverb: DeReverbConfig = DeReverbConfig()
)

@Serializable
data class EffectChainPreset(
    val name: String,
    val nodes: List<EffectNode>
)

/**
 * Non-destructive stateful/offline Effects Chain processor.
 * Supports real-time chunked streaming (for IIR/time-domain nodes) and full-region rendering.
 */
class EffectsChainProcessor {
    private val eqProcessors = mutableMapOf<String, EqualizerProcessor>()
    private val compProcessors = mutableMapOf<String, CompressorProcessor>()
    private val limiterProcessors = mutableMapOf<String, LimiterProcessor>()
    private val gateProcessors = mutableMapOf<String, NoiseGateProcessor>()
    private val expanderProcessors = mutableMapOf<String, ExpanderProcessor>()
    private val multibandProcessors = mutableMapOf<String, MultibandCompressorProcessor>()
    private val reverbProcessors = mutableMapOf<String, ReverbProcessor>()
    private val delayProcessors = mutableMapOf<String, DelayEchoProcessor>()
    private val chorusProcessors = mutableMapOf<String, ChorusProcessor>()
    private val flangerProcessors = mutableMapOf<String, FlangerProcessor>()
    private val distortionProcessors = mutableMapOf<String, DistortionProcessor>()

    fun reset() {
        eqProcessors.clear()
        compProcessors.clear()
        limiterProcessors.clear()
        gateProcessors.clear()
        expanderProcessors.clear()
        multibandProcessors.clear()
        reverbProcessors.clear()
        delayProcessors.clear()
        chorusProcessors.clear()
        flangerProcessors.clear()
        distortionProcessors.clear()
    }

    /**
     * Processes a buffer through all enabled nodes in order.
     * When [realtimeStreaming] is true, heavy offline pitch/tempo resampling is skipped during live buffer preview
     * while all real-time EQ, dynamics, modulation, reverb, delay, distortion, stereo, and cleaning filters run live!
     */
    fun process(
        input: SampleBuffer,
        nodes: List<EffectNode>,
        realtimeStreaming: Boolean = false
    ): SampleBuffer {
        var current = input.copy()
        for (node in nodes) {
            if (!node.enabled) continue
            val dryRef = if (node.wetDry < 0.999f) current.copy() else null
            current = applySingleNode(current, node, realtimeStreaming)
            if (dryRef != null && current.frameCount == dryRef.frameCount) {
                val wet = node.wetDry.coerceIn(0f, 1f)
                val dry = 1.0f - wet
                for (ch in 0 until minOf(current.channelCount, dryRef.channelCount)) {
                    val cArr = current.channels[ch]
                    val dArr = dryRef.channels[ch]
                    for (i in cArr.indices) {
                        cArr[i] = dArr[i] * dry + cArr[i] * wet
                    }
                }
            }
        }
        return current
    }

    private fun applySingleNode(
        buffer: SampleBuffer,
        node: EffectNode,
        realtimeStreaming: Boolean
    ): SampleBuffer {
        when (node.type) {
            EffectType.EQ_10_BAND -> {
                val p = eqProcessors.getOrPut(node.id) { EqualizerProcessor() }
                p.configureTenBand(buffer.sampleRate, buffer.channelCount, node.tenBandEq)
                p.processInPlace(buffer)
            }
            EffectType.EQ_31_BAND -> {
                val p = eqProcessors.getOrPut(node.id) { EqualizerProcessor() }
                p.configureThirtyOneBand(buffer.sampleRate, buffer.channelCount, node.thirtyOneBandEq)
                p.processInPlace(buffer)
            }
            EffectType.EQ_PARAMETRIC -> {
                val p = eqProcessors.getOrPut(node.id) { EqualizerProcessor() }
                p.configureParametric(buffer.sampleRate, buffer.channelCount, node.parametricEq)
                p.processInPlace(buffer)
            }
            EffectType.COMPRESSOR -> {
                val p = compProcessors.getOrPut(node.id) { CompressorProcessor(node.compressor) }
                p.updateConfig(node.compressor)
                p.processInPlace(buffer)
            }
            EffectType.LIMITER -> {
                val p = limiterProcessors.getOrPut(node.id) { LimiterProcessor(node.limiter) }
                p.updateConfig(node.limiter)
                p.processInPlace(buffer)
            }
            EffectType.NOISE_GATE -> {
                val p = gateProcessors.getOrPut(node.id) { NoiseGateProcessor(node.noiseGate) }
                p.updateConfig(node.noiseGate)
                p.processInPlace(buffer)
            }
            EffectType.EXPANDER -> {
                val p = expanderProcessors.getOrPut(node.id) { ExpanderProcessor(node.expander) }
                p.updateConfig(node.expander)
                p.processInPlace(buffer)
            }
            EffectType.MULTIBAND_COMP -> {
                val p = multibandProcessors.getOrPut(node.id) { MultibandCompressorProcessor(node.multibandComp) }
                p.updateConfig(node.multibandComp)
                p.processInPlace(buffer)
            }
            EffectType.REVERB -> {
                val p = reverbProcessors.getOrPut(node.id) { ReverbProcessor(node.reverb) }
                p.updateConfig(node.reverb)
                p.processInPlace(buffer)
            }
            EffectType.DELAY -> {
                val p = delayProcessors.getOrPut(node.id) { DelayEchoProcessor(node.delay) }
                p.updateConfig(node.delay)
                p.processInPlace(buffer)
            }
            EffectType.CHORUS -> {
                val p = chorusProcessors.getOrPut(node.id) { ChorusProcessor(node.chorus) }
                p.updateConfig(node.chorus)
                p.processInPlace(buffer)
            }
            EffectType.FLANGER -> {
                val p = flangerProcessors.getOrPut(node.id) { FlangerProcessor(node.flanger) }
                p.updateConfig(node.flanger)
                p.processInPlace(buffer)
            }
            EffectType.DISTORTION -> {
                val p = distortionProcessors.getOrPut(node.id) { DistortionProcessor(node.distortion) }
                p.updateConfig(node.distortion)
                p.processInPlace(buffer)
            }
            EffectType.STEREO_WIDTH -> {
                StereoProcessor.processInPlace(buffer, node.stereo)
            }
            EffectType.PITCH_SHIFT -> {
                if (!realtimeStreaming) {
                    return PhaseVocoderPitchShifter.shift(buffer, node.pitchTempo.pitchSemitones)
                }
            }
            EffectType.TEMPO_STRETCH -> {
                if (!realtimeStreaming) {
                    return WsolaTimeStretcher.stretch(buffer, node.pitchTempo.tempoFactor)
                }
            }
            EffectType.NORMALIZE -> {
                if (!realtimeStreaming) {
                    return Normalizer.peakNormalize(buffer, node.normalizeTargetDb)
                }
            }
            EffectType.NOISE_REDUCTION -> {
                return NoiseReductionProcessor.process(buffer, node.noiseReduction)
            }
            EffectType.HUM_REMOVAL -> {
                HumRemovalProcessor.processInPlace(buffer, node.humRemoval)
            }
            EffectType.CLICK_REMOVAL -> {
                ClickRemovalProcessor.processInPlace(buffer, node.clickRemoval)
            }
            EffectType.POP_REDUCTION -> {
                PopReductionProcessor.processInPlace(buffer, node.popReduction)
            }
            EffectType.DE_ESSER -> {
                DeEsserProcessor.processInPlace(buffer, node.deEsser)
            }
            EffectType.DE_REVERB -> {
                return DeReverbProcessor.process(buffer, node.deReverb)
            }
        }
        return buffer
    }

    companion object {
        val defaultChainPresets: List<EffectChainPreset> = listOf(
            EffectChainPreset(
                name = "Podcast Voice Pro",
                nodes = listOf(
                    EffectNode("p1", EffectType.HUM_REMOVAL),
                    EffectNode("p2", EffectType.NOISE_GATE, noiseGate = NoiseGateConfig(-48f)),
                    EffectNode("p3", EffectType.EQ_10_BAND, tenBandEq = TenBandEqConfig(EqPresets.tenBandPresets["Warm Podcast"]!!)),
                    EffectNode("p4", EffectType.DE_ESSER),
                    EffectNode("p5", EffectType.COMPRESSOR, compressor = CompressorConfig(-18f, 3.5f, 8f, 110f, 4f, 3f)),
                    EffectNode("p6", EffectType.LIMITER, limiter = LimiterConfig(-1.0f))
                )
            ),
            EffectChainPreset(
                name = "Vocal Studio Presence",
                nodes = listOf(
                    EffectNode("v1", EffectType.POP_REDUCTION),
                    EffectNode("v2", EffectType.EQ_10_BAND, tenBandEq = TenBandEqConfig(EqPresets.tenBandPresets["Vocal Presence"]!!)),
                    EffectNode("v3", EffectType.DE_ESSER),
                    EffectNode("v4", EffectType.COMPRESSOR, compressor = CompressorConfig(-16f, 4f, 6f, 90f, 3f, 2.5f)),
                    EffectNode("v5", EffectType.REVERB, reverb = ReverbConfig(0.45f, 0.5f, 0.8f, 20f, 0.16f)),
                    EffectNode("v6", EffectType.LIMITER, limiter = LimiterConfig(-1.0f))
                )
            ),
            EffectChainPreset(
                name = "Audio Restoration Clean",
                nodes = listOf(
                    EffectNode("r1", EffectType.HUM_REMOVAL),
                    EffectNode("r2", EffectType.CLICK_REMOVAL),
                    EffectNode("r3", EffectType.NOISE_REDUCTION),
                    EffectNode("r4", EffectType.DE_REVERB),
                    EffectNode("r5", EffectType.LIMITER, limiter = LimiterConfig(-1.0f))
                )
            )
        )
    }
}
