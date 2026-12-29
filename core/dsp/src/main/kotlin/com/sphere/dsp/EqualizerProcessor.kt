package com.sphere.dsp

import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
data class ParametricBand(
    val id: Int,
    val freqHz: Float,
    val gainDb: Float = 0.0f,
    val q: Float = 1.0f,
    val type: FilterType = FilterType.PEAKING,
    val enabled: Boolean = true
)

@Serializable
data class TenBandEqConfig(
    val gainsDb: List<Float> = List(10) { 0.0f },
    val q: Float = 1.414f
) {
    companion object {
        val FREQUENCIES = floatArrayOf(
            31.25f, 62.5f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
        )
        val LABELS = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    }
}

@Serializable
data class ThirtyOneBandEqConfig(
    val gainsDb: List<Float> = List(31) { 0.0f },
    val q: Float = 4.318f // ISO 1/3 octave Q
) {
    companion object {
        val FREQUENCIES = floatArrayOf(
            20f, 25f, 31.5f, 40f, 50f, 63f, 80f, 100f, 125f, 160f,
            200f, 250f, 315f, 400f, 500f, 630f, 800f, 1000f, 1250f, 1600f,
            2000f, 2500f, 3150f, 4000f, 5000f, 6300f, 8000f, 10000f, 12500f, 16000f, 20000f
        )
    }
}

@Serializable
data class ParametricEqConfig(
    val bands: List<ParametricBand> = defaultBands()
) {
    companion object {
        fun defaultBands(): List<ParametricBand> = listOf(
            ParametricBand(0, 80f, 0f, 0.707f, FilterType.HIGH_PASS, enabled = false),
            ParametricBand(1, 120f, 0f, 0.8f, FilterType.LOW_SHELF, enabled = true),
            ParametricBand(2, 320f, 0f, 1.2f, FilterType.PEAKING, enabled = true),
            ParametricBand(3, 1000f, 0f, 1.2f, FilterType.PEAKING, enabled = true),
            ParametricBand(4, 3200f, 0f, 1.2f, FilterType.PEAKING, enabled = true),
            ParametricBand(5, 8000f, 0f, 0.8f, FilterType.HIGH_SHELF, enabled = true)
        )
    }
}

object EqPresets {
    val tenBandPresets: Map<String, List<Float>> = linkedMapOf(
        "Flat" to List(10) { 0f },
        "Vocal Presence" to listOf(-4f, -2f, -1f, -2f, 0f, 2.5f, 4f, 4.5f, 3f, 1.5f),
        "Warm Podcast" to listOf(-6f, -2f, 2f, 1.5f, -1.5f, 0.5f, 2f, 3f, 2f, 0.5f),
        "Bass Boost" to listOf(5.5f, 4.5f, 3f, 1f, 0f, 0f, 0f, 0.5f, 1f, 1f),
        "Air & Clarity" to listOf(-2f, -1f, 0f, 0f, 0f, 1f, 2.5f, 4f, 5.5f, 6f),
        "De-Mud" to listOf(-3f, -1f, -2f, -4.5f, -3f, 1f, 2f, 2.5f, 1.5f, 0f),
        "Broadcast Crisp" to listOf(-8f, -3f, 1f, -2f, 0f, 2f, 4f, 5f, 3.5f, 1f)
    )
}

/**
 * Multi-channel cascaded biquad equalizer supporting 10-band, 31-band, and Parametric EQ.
 */
class EqualizerProcessor {
    private var channelFilters: Array<Array<BiquadFilter>> = emptyArray()
    private var lastSampleRate = 0
    private var lastChannels = 0

    fun configureTenBand(sampleRate: Int, channels: Int, config: TenBandEqConfig) {
        val freqs = TenBandEqConfig.FREQUENCIES
        ensureFilterBank(channels, freqs.size)
        for (ch in 0 until channels) {
            for (b in freqs.indices) {
                val gain = config.gainsDb.getOrElse(b) { 0f }.coerceIn(-24f, 24f)
                val type = when (b) {
                    0 -> FilterType.LOW_SHELF
                    freqs.lastIndex -> FilterType.HIGH_SHELF
                    else -> FilterType.PEAKING
                }
                channelFilters[ch][b].configure(type, sampleRate, freqs[b], config.q, gain)
            }
        }
        lastSampleRate = sampleRate
        lastChannels = channels
    }

    fun configureThirtyOneBand(sampleRate: Int, channels: Int, config: ThirtyOneBandEqConfig) {
        val freqs = ThirtyOneBandEqConfig.FREQUENCIES
        ensureFilterBank(channels, freqs.size)
        for (ch in 0 until channels) {
            for (b in freqs.indices) {
                val gain = config.gainsDb.getOrElse(b) { 0f }.coerceIn(-24f, 24f)
                channelFilters[ch][b].configure(FilterType.PEAKING, sampleRate, freqs[b], config.q, gain)
            }
        }
        lastSampleRate = sampleRate
        lastChannels = channels
    }

    fun configureParametric(sampleRate: Int, channels: Int, config: ParametricEqConfig) {
        val activeBands = config.bands.filter { it.enabled && (it.type == FilterType.LOW_PASS || it.type == FilterType.HIGH_PASS || it.type == FilterType.NOTCH || it.type == FilterType.BAND_PASS || abs(it.gainDb) > 0.01f) }
        ensureFilterBank(channels, activeBands.size)
        for (ch in 0 until channels) {
            for (i in activeBands.indices) {
                val band = activeBands[i]
                channelFilters[ch][i].configure(
                    type = band.type,
                    sampleRate = sampleRate,
                    freqHz = band.freqHz,
                    q = band.q,
                    gainDb = band.gainDb.coerceIn(-24f, 24f)
                )
            }
        }
        lastSampleRate = sampleRate
        lastChannels = channels
    }

    private fun ensureFilterBank(channels: Int, bandCount: Int) {
        if (channelFilters.size != channels || (channels > 0 && channelFilters[0].size != bandCount)) {
            channelFilters = Array(channels) { Array(bandCount) { BiquadFilter() } }
        }
    }

    fun reset() {
        for (ch in channelFilters) {
            for (f in ch) f.reset()
        }
    }

    fun processInPlace(buffer: SampleBuffer) {
        for (ch in 0 until minOf(buffer.channelCount, channelFilters.size)) {
            val samples = buffer.channels[ch]
            val filters = channelFilters[ch]
            if (filters.isEmpty()) continue
            for (f in filters) {
                f.processInPlace(samples)
            }
        }
    }
}
