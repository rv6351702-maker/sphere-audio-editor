package com.sphere.dsp

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Serializable
data class AudioInterval(
    val startFrame: Long,
    val endFrame: Long,
    val sampleRate: Int,
    val label: String = ""
) {
    val startMs: Long get() = (startFrame * 1000L) / max(1, sampleRate)
    val endMs: Long get() = (endFrame * 1000L) / max(1, sampleRate)
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

@Serializable
data class BeatAnalysisResult(
    val bpm: Float,
    val confidence: Float,
    val beatFrames: List<Long>,
    val sampleRate: Int
)

/**
 * Smart Editing algorithms:
 * - Automatic Silence & Pause Detection (with non-destructive preview intervals)
 * - Smart Audio Trimming (leading/trailing silence detection)
 * - Beat & Tempo Detection (RMS energy flux + autocorrelation BPM estimator)
 * - Audio Region Detection (active speech/music segments)
 * - Intelligent Clip Alignment (normalized cross-correlation)
 */
object SmartEditEngine {

    /**
     * Detects intervals where signal RMS stays below [thresholdDb] for at least [minDurationMs].
     */
    fun detectSilences(
        buffer: SampleBuffer,
        thresholdDb: Float = -42.0f,
        minDurationMs: Long = 350L
    ): List<AudioInterval> {
        if (buffer.frameCount == 0) return emptyList()
        val sr = buffer.sampleRate
        val mono = buffer.toMono()
        val winFrames = max(1, (0.020 * sr).toInt()) // 20 ms analysis windows
        val minSilenceWindows = max(1, (minDurationMs / 20L).toInt())
        val threshLin = AudioMath.dbToLinear(thresholdDb)

        val silences = mutableListOf<AudioInterval>()
        var inSilence = false
        var silenceStartWin = 0
        val totalWins = (mono.size + winFrames - 1) / winFrames

        for (w in 0 until totalWins) {
            val s = w * winFrames
            val e = min(mono.size, s + winFrames)
            var sumSq = 0.0
            for (i in s until e) {
                val v = mono[i].toDouble()
                sumSq += v * v
            }
            val rms = sqrt(sumSq / max(1, e - s)).toFloat()
            if (rms < threshLin) {
                if (!inSilence) {
                    inSilence = true
                    silenceStartWin = w
                }
            } else {
                if (inSilence) {
                    val runWins = w - silenceStartWin
                    if (runWins >= minSilenceWindows) {
                        silences.add(
                            AudioInterval(
                                startFrame = silenceStartWin.toLong() * winFrames,
                                endFrame = s.toLong(),
                                sampleRate = sr,
                                label = "Silence"
                            )
                        )
                    }
                    inSilence = false
                }
            }
        }
        if (inSilence) {
            val runWins = totalWins - silenceStartWin
            if (runWins >= minSilenceWindows) {
                silences.add(
                    AudioInterval(
                        startFrame = silenceStartWin.toLong() * winFrames,
                        endFrame = mono.size.toLong(),
                        sampleRate = sr,
                        label = "Silence"
                    )
                )
            }
        }
        return silences
    }

    /**
     * Detects conversational pauses inside speech/podcast audio (typically shorter than long silence, e.g. 250-1500ms).
     */
    fun detectPauses(
        buffer: SampleBuffer,
        thresholdDb: Float = -38.0f,
        minPauseMs: Long = 280L
    ): List<AudioInterval> = detectSilences(buffer, thresholdDb, minPauseMs).mapIndexed { idx, it ->
        it.copy(label = "Pause ${idx + 1}")
    }

    /**
     * Returns [startFrame, endFrame) bounds trimming leading & trailing silence with a small safety pad.
     */
    fun smartTrimBounds(
        buffer: SampleBuffer,
        thresholdDb: Float = -45.0f,
        padMs: Long = 25L
    ): Pair<Int, Int> {
        if (buffer.frameCount == 0) return 0 to 0
        val mono = buffer.toMono()
        val threshLin = AudioMath.dbToLinear(thresholdDb)
        val padFrames = ((padMs * buffer.sampleRate) / 1000L).toInt()

        var first = 0
        while (first < mono.size && abs(mono[first]) < threshLin) first++
        var last = mono.size - 1
        while (last > first && abs(mono[last]) < threshLin) last--

        if (first >= last) return 0 to buffer.frameCount
        val start = (first - padFrames).coerceAtLeast(0)
        val end = (last + 1 + padFrames).coerceAtMost(buffer.frameCount)
        return start to end
    }

    /**
     * Removes the specified [intervals] from [buffer] (after user previews and confirms).
     */
    fun removeIntervals(buffer: SampleBuffer, intervals: List<AudioInterval>): SampleBuffer {
        if (intervals.isEmpty() || buffer.frameCount == 0) return buffer.copy()
        val sorted = intervals.sortedBy { it.startFrame }
        val keepRanges = mutableListOf<IntRange>()
        var cursor = 0
        for (iv in sorted) {
            val s = iv.startFrame.toInt().coerceIn(cursor, buffer.frameCount)
            val e = iv.endFrame.toInt().coerceIn(s, buffer.frameCount)
            if (s > cursor) keepRanges.add(cursor until s)
            cursor = e
        }
        if (cursor < buffer.frameCount) keepRanges.add(cursor until buffer.frameCount)

        val totalKept = keepRanges.sumOf { it.count() }
        if (totalKept == 0) return SampleBuffer(buffer.sampleRate, buffer.channelCount, 0)

        val outChannels = Array(buffer.channelCount) { FloatArray(totalKept) }
        var outPos = 0
        for (range in keepRanges) {
            val len = range.count()
            for (ch in 0 until buffer.channelCount) {
                System.arraycopy(buffer.channels[ch], range.first, outChannels[ch], outPos, len)
            }
            outPos += len
        }
        return SampleBuffer(buffer.sampleRate, outChannels)
    }

    /**
     * Detects active non-silent audio regions (useful for splitting takes or podcast chapters).
     */
    fun detectAudioRegions(
        buffer: SampleBuffer,
        thresholdDb: Float = -42.0f,
        minGapSilenceMs: Long = 450L,
        minRegionMs: Long = 250L
    ): List<AudioInterval> {
        val silences = detectSilences(buffer, thresholdDb, minGapSilenceMs)
        val sr = buffer.sampleRate
        val minFrames = (minRegionMs * sr) / 1000L
        val regions = mutableListOf<AudioInterval>()
        var cursor = 0L
        for (s in silences) {
            if (s.startFrame - cursor >= minFrames) {
                regions.add(AudioInterval(cursor, s.startFrame, sr, "Region ${regions.size + 1}"))
            }
            cursor = s.endFrame
        }
        if (buffer.frameCount.toLong() - cursor >= minFrames) {
            regions.add(AudioInterval(cursor, buffer.frameCount.toLong(), sr, "Region ${regions.size + 1}"))
        }
        return regions
    }

    /**
     * Estimates BPM tempo and beat locations using spectral/energy onset flux + lag autocorrelation.
     */
    fun detectBeatsAndTempo(buffer: SampleBuffer): BeatAnalysisResult {
        val sr = buffer.sampleRate
        if (buffer.frameCount < sr / 2) {
            return BeatAnalysisResult(120.0f, 0.0f, emptyList(), sr)
        }
        val mono = buffer.toMono()
        val hop = max(128, sr / 100) // ~10ms frames (100 fps onset envelope)
        val numFrames = mono.size / hop
        if (numFrames < 20) return BeatAnalysisResult(120.0f, 0.0f, emptyList(), sr)

        val energy = FloatArray(numFrames)
        for (f in 0 until numFrames) {
            val s = f * hop
            var sum = 0f
            for (i in 0 until hop) {
                val v = mono[s + i]
                sum += v * v
            }
            energy[f] = sqrt(sum / hop)
        }

        // Half-wave rectified onset flux
        val onset = FloatArray(numFrames)
        for (f in 1 until numFrames) {
            onset[f] = max(0f, energy[f] - energy[f - 1])
        }

        val fps = sr.toDouble() / hop.toDouble()
        val minBpm = 60.0
        val maxBpm = 190.0
        val minLag = max(1, ((60.0 / maxBpm) * fps).toInt())
        val maxLag = min(numFrames / 2, ((60.0 / minBpm) * fps).toInt())

        var bestLag = max(minLag, (0.5 * fps).toInt())
        var bestCorr = 0.0
        var totalEnergy = 0.0
        for (v in onset) totalEnergy += v * v

        for (lag in minLag..maxLag) {
            var corr = 0.0
            for (i in 0 until numFrames - lag) {
                corr += onset[i] * onset[i + lag]
            }
            // Prefer mid-range tempos slightly (octave disambiguation around 120 BPM)
            val bpm = (60.0 * fps) / lag
            val weight = 1.0 - 0.15 * abs(bpm - 115.0) / 80.0
            val weighted = corr * weight
            if (weighted > bestCorr) {
                bestCorr = weighted
                bestLag = lag
            }
        }

        val bpm = ((60.0 * fps) / bestLag).toFloat().coerceIn(50f, 200f)
        val confidence = if (totalEnergy > 1e-9) (bestCorr / totalEnergy).toFloat().coerceIn(0f, 1f) else 0f

        // Find beat phase maximizing onset sum on beat grid
        var bestPhase = 0
        var bestPhaseScore = Double.NEGATIVE_INFINITY
        for (p in 0 until bestLag) {
            var score = 0.0
            var idx = p
            while (idx < numFrames) {
                score += onset[idx]
                idx += bestLag
            }
            if (score > bestPhaseScore) {
                bestPhaseScore = score
                bestPhase = p
            }
        }

        val beatFrames = mutableListOf<Long>()
        var f = bestPhase
        while (f < numFrames) {
            beatFrames.add(f.toLong() * hop)
            f += bestLag
        }

        return BeatAnalysisResult(
            bpm = bpm,
            confidence = confidence,
            beatFrames = beatFrames,
            sampleRate = sr
        )
    }

    /**
     * Finds optimal sample shift in [-maxShiftFrames, +maxShiftFrames] to align [target] with [reference]
     * using decimated normalized cross-correlation (great for multi-mic or overdub synchronization).
     */
    fun findBestAlignmentOffset(
        reference: SampleBuffer,
        target: SampleBuffer,
        maxShiftFrames: Int
    ): Int {
        val refMono = reference.toMono()
        val tgtMono = target.toMono()
        if (refMono.isEmpty() || tgtMono.isEmpty()) return 0

        // Downsample by 4x for fast coarse alignment, then refine locally
        val step = 4
        val len = min(refMono.size, tgtMono.size)
        val maxShift = min(maxShiftFrames, len / 2)

        var bestShift = 0
        var bestCorr = Double.NEGATIVE_INFINITY

        for (shift in -maxShift..maxShift step step) {
            var dot = 0.0
            var refSq = 0.0
            var tgtSq = 0.0
            for (i in 0 until len step step) {
                val j = i + shift
                if (j < 0 || j >= tgtMono.size) continue
                val r = refMono[i].toDouble()
                val t = tgtMono[j].toDouble()
                dot += r * t
                refSq += r * r
                tgtSq += t * t
            }
            val denom = sqrt(refSq * tgtSq)
            val normCorr = if (denom > 1e-12) dot / denom else 0.0
            if (normCorr > bestCorr) {
                bestCorr = normCorr
                bestShift = shift
            }
        }

        // Fine 1-sample refinement around bestShift
        val fineStart = (bestShift - step).coerceAtLeast(-maxShift)
        val fineEnd = (bestShift + step).coerceAtMost(maxShift)
        for (shift in fineStart..fineEnd) {
            var dot = 0.0
            var refSq = 0.0
            var tgtSq = 0.0
            for (i in 0 until min(len, reference.sampleRate * 5)) {
                val j = i + shift
                if (j < 0 || j >= tgtMono.size) continue
                val r = refMono[i].toDouble()
                val t = tgtMono[j].toDouble()
                dot += r * t
                refSq += r * r
                tgtSq += t * t
            }
            val denom = sqrt(refSq * tgtSq)
            val normCorr = if (denom > 1e-12) dot / denom else 0.0
            if (normCorr > bestCorr) {
                bestCorr = normCorr
                bestShift = shift
            }
        }
        return bestShift
    }
}
