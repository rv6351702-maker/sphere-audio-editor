package com.sphere.audioeditor.audio

import com.sphere.audioeditor.project.PanAutomationPoint
import com.sphere.audioeditor.project.SphereProject
import com.sphere.audioeditor.project.Track
import com.sphere.audioeditor.project.VolumeAutomationPoint
import com.sphere.dsp.AudioMath
import com.sphere.dsp.EffectsChainProcessor
import com.sphere.dsp.PagedPcmFile
import com.sphere.dsp.Resampler
import com.sphere.dsp.SampleBuffer
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Sample-accurate multitrack audio mixer supporting:
 * - Multiple tracks & multiple clips per track
 * - Track mute, solo, and track groups
 * - Clip gain, fade-in, fade-out & crossfade overlaps
 * - Piecewise-linear Volume Automation & Pan Automation envelopes
 * - Per-track non-destructive EffectsChainProcessor
 * - Synthesized Metronome click track & Count-in
 */
class MultitrackMixer {

    private val trackEffects = mutableMapOf<String, EffectsChainProcessor>()

    fun resetEffects() {
        trackEffects.values.forEach { it.reset() }
        trackEffects.clear()
    }

    fun computeTotalFrames(project: SphereProject): Long {
        return project.tracks.flatMap { it.clips }
            .maxOfOrNull { it.timelineStartFrame + it.lengthFrames } ?: 0L
    }

    fun renderWindow(
        project: SphereProject,
        startFrame: Long,
        frameCount: Int,
        includeMetronome: Boolean = project.metronomeEnabled,
        realtimeStreaming: Boolean = true
    ): SampleBuffer {
        val sr = project.sampleRate
        val outCh = project.channels.coerceIn(1, 2)
        val mixL = FloatArray(frameCount)
        val mixR = FloatArray(frameCount)

        val anyTrackSolo = project.tracks.any { it.solo } || project.trackGroups.any { it.solo }
        val groupMap = project.trackGroups.associateBy { it.id }

        val windowEnd = startFrame + frameCount

        for (track in project.tracks) {
            val group = track.groupId?.let { groupMap[it] }
            val isMuted = track.muted || (group?.muted == true)
            val isSoloed = track.solo || (group?.solo == true)
            if (isMuted) continue
            if (anyTrackSolo && !isSoloed) continue

            val overlapping = track.clips.filter { clip ->
                val cStart = clip.timelineStartFrame
                val cEnd = cStart + clip.lengthFrames
                cEnd > startFrame && cStart < windowEnd && clip.lengthFrames > 0L
            }
            if (overlapping.isEmpty()) continue

            val trkL = FloatArray(frameCount)
            val trkR = FloatArray(frameCount)

            for (clip in overlapping) {
                val clipStart = clip.timelineStartFrame
                val clipEnd = clipStart + clip.lengthFrames
                val overlapStart = max(startFrame, clipStart)
                val overlapEnd = min(windowEnd, clipEnd)
                val len = (overlapEnd - overlapStart).toInt()
                if (len <= 0) continue

                val pcmFile = File(clip.workingPcmPath)
                if (!pcmFile.exists()) continue

                val paged = PagedPcmFile(pcmFile, clip.sampleRate, clip.channels)
                val srcReadStart = clip.sourceOffsetFrame + (overlapStart - clipStart)

                // Handle potential sample-rate difference between clip and project
                val rawChunk = if (clip.sampleRate != sr) {
                    val ratio = clip.sampleRate.toDouble() / sr.toDouble()
                    val srcPos = (srcReadStart * ratio).toLong()
                    val srcLen = max(1, (len * ratio).toInt() + 8)
                    val decoded = paged.readFrames(srcPos, srcLen)
                    Resampler.resample(decoded, sr)
                } else {
                    paged.readFrames(srcReadStart, len)
                }

                val clipGainLin = AudioMath.dbToLinear(clip.clipGainDb)
                val dstOffset = (overlapStart - startFrame).toInt()
                val copyFrames = min(len, rawChunk.frameCount)

                for (i in 0 until copyFrames) {
                    val posInClip = (overlapStart - clipStart) + i
                    var env = clipGainLin
                    if (clip.fadeInFrames > 0 && posInClip < clip.fadeInFrames) {
                        val t = posInClip.toDouble() / clip.fadeInFrames.toDouble()
                        env *= sin(t * PI * 0.5).toFloat()
                    }
                    val remFromEnd = clip.lengthFrames - posInClip
                    if (clip.fadeOutFrames > 0 && remFromEnd <= clip.fadeOutFrames) {
                        val t = (remFromEnd.coerceAtLeast(0L)).toDouble() / clip.fadeOutFrames.toDouble()
                        env *= sin(t * PI * 0.5).toFloat()
                    }

                    val sL = rawChunk.channels[0][i] * env
                    val sR = (if (rawChunk.channelCount >= 2) rawChunk.channels[1][i] else rawChunk.channels[0][i]) * env
                    trkL[dstOffset + i] += sL
                    trkR[dstOffset + i] += sR
                }
            }

            // Apply per-track effect chain
            var trackBuf = if (outCh == 1) {
                SampleBuffer(sr, arrayOf(FloatArray(frameCount) { i -> (trkL[i] + trkR[i]) * 0.5f }))
            } else {
                SampleBuffer(sr, arrayOf(trkL, trkR))
            }

            if (track.effectChain.any { it.enabled }) {
                val proc = trackEffects.getOrPut(track.id) { EffectsChainProcessor() }
                trackBuf = proc.process(trackBuf, track.effectChain, realtimeStreaming = realtimeStreaming)
            }

            // Mix into master bus with track volume, group volume, pan, and automation envelopes
            val groupVolDb = group?.volumeDb ?: 0f
            val baseVolDb = track.volumeDb + groupVolDb
            val framesOut = min(frameCount, trackBuf.frameCount)

            for (i in 0 until framesOut) {
                val absFrame = startFrame + i
                val autoVolDb = interpolateVolumeDb(track.volumeAutomation, absFrame)
                val volLin = AudioMath.dbToLinear(baseVolDb + autoVolDb)
                val pan = (track.pan + interpolatePan(track.panAutomation, absFrame)).coerceIn(-1f, 1f)

                val angle = (pan + 1.0f) * (PI.toFloat() * 0.25f)
                val gainL = cos(angle.toDouble()).toFloat() * sqrt(2.0).toFloat()
                val gainR = sin(angle.toDouble()).toFloat() * sqrt(2.0).toFloat()

                val sL = trackBuf.channels[0][i] * volLin
                val sR = (if (trackBuf.channelCount >= 2) trackBuf.channels[1][i] else trackBuf.channels[0][i]) * volLin

                if (outCh == 1) {
                    mixL[i] += (sL + sR) * 0.5f
                } else {
                    mixL[i] += sL * gainL
                    mixR[i] += sR * gainR
                }
            }
        }

        if (includeMetronome) {
            mixMetronomeClick(
                mixL = mixL,
                mixR = if (outCh >= 2) mixR else null,
                startFrame = startFrame,
                frameCount = frameCount,
                sampleRate = sr,
                bpm = project.bpm
            )
        }

        return if (outCh == 1) {
            SampleBuffer(sr, arrayOf(mixL))
        } else {
            SampleBuffer(sr, arrayOf(mixL, mixR))
        }
    }

    fun bounceOffline(
        project: SphereProject,
        onProgress: (Float) -> Unit = {}
    ): SampleBuffer {
        resetEffects()
        val totalFrames = computeTotalFrames(project).toInt().coerceAtLeast(1)
        val chunkFrames = 8192
        val outChannels = Array(project.channels.coerceIn(1, 2)) { FloatArray(totalFrames) }
        var pos = 0
        while (pos < totalFrames) {
            val len = min(chunkFrames, totalFrames - pos)
            val chunk = renderWindow(
                project = project,
                startFrame = pos.toLong(),
                frameCount = len,
                includeMetronome = false,
                realtimeStreaming = false
            )
            for (ch in outChannels.indices) {
                val srcCh = min(ch, chunk.channelCount - 1)
                System.arraycopy(chunk.channels[srcCh], 0, outChannels[ch], pos, min(len, chunk.frameCount))
            }
            pos += len
            onProgress((pos.toFloat() / totalFrames).coerceIn(0f, 1f))
        }
        return SampleBuffer(project.sampleRate, outChannels)
    }

    private fun interpolateVolumeDb(points: List<VolumeAutomationPoint>, frame: Long): Float {
        if (points.isEmpty()) return 0f
        if (points.size == 1) return points[0].gainDb
        if (frame <= points.first().frame) return points.first().gainDb
        if (frame >= points.last().frame) return points.last().gainDb
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            if (frame in a.frame..b.frame) {
                val span = max(1L, b.frame - a.frame).toFloat()
                val t = (frame - a.frame).toFloat() / span
                return a.gainDb + (b.gainDb - a.gainDb) * t
            }
        }
        return 0f
    }

    private fun interpolatePan(points: List<PanAutomationPoint>, frame: Long): Float {
        if (points.isEmpty()) return 0f
        if (points.size == 1) return points[0].pan
        if (frame <= points.first().frame) return points.first().pan
        if (frame >= points.last().frame) return points.last().pan
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            if (frame in a.frame..b.frame) {
                val span = max(1L, b.frame - a.frame).toFloat()
                val t = (frame - a.frame).toFloat() / span
                return a.pan + (b.pan - a.pan) * t
            }
        }
        return 0f
    }

    companion object {
        fun mixMetronomeClick(
            mixL: FloatArray,
            mixR: FloatArray?,
            startFrame: Long,
            frameCount: Int,
            sampleRate: Int,
            bpm: Float,
            amplitude: Float = 0.28f
        ) {
            val safeBpm = bpm.coerceIn(40f, 240f)
            val beatFrames = ((60.0 / safeBpm) * sampleRate).toLong().coerceAtLeast(1L)
            val clickLen = min((0.035 * sampleRate).toInt(), beatFrames.toInt())

            for (i in 0 until frameCount) {
                val absFrame = startFrame + i
                if (absFrame < 0L) continue
                val beatIndex = absFrame / beatFrames
                val offsetInBeat = (absFrame % beatFrames).toInt()
                if (offsetInBeat < clickLen) {
                    val isDownbeat = (beatIndex % 4L) == 0L
                    val freq = if (isDownbeat) 1320.0 else 880.0
                    val env = exp(-offsetInBeat / (0.008 * sampleRate)).toFloat()
                    val sample = (sin(2.0 * PI * freq * offsetInBeat / sampleRate) * env * amplitude).toFloat()
                    mixL[i] += sample
                    if (mixR != null) mixR[i] += sample
                }
            }
        }
    }
}
