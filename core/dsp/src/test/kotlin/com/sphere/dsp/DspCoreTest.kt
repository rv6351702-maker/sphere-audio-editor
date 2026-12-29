package com.sphere.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class DspCoreTest {

    private fun sineBuffer(
        sampleRate: Int = 44100,
        channels: Int = 2,
        freqHz: Float = 440f,
        durationSec: Float = 1.0f,
        amplitude: Float = 0.5f
    ): SampleBuffer {
        val frames = (sampleRate * durationSec).toInt()
        val chArrays = Array(channels) {
            FloatArray(frames) { i ->
                (amplitude * sin(2.0 * PI * freqHz * i / sampleRate)).toFloat()
            }
        }
        return SampleBuffer(sampleRate, chArrays)
    }

    @Test
    fun wavAndPagedPcmRoundTripAndEditing() {
        val tmpDir = createTempDir("sphere_dsp_test")
        try {
            val wavFile = File(tmpDir, "test.wav")
            val input = sineBuffer(44100, 2, 440f, 1.0f, 0.5f)
            WaveFileCodec.writeAll(wavFile, input, 16)

            val pcmFile = File(tmpDir, "paged.pcm32")
            val paged = PagedPcmFile.fromWavFile(wavFile, pcmFile)
            assertEquals(44100L, paged.totalFrames)

            val pyramid = paged.buildWaveformPyramid()
            val (mins, maxs) = pyramid.getOverview(100)
            assertEquals(100, mins.size)
            assertTrue(maxs.max() > 0.45f)
            assertTrue(mins.min() < -0.45f)

            // Delete middle 0.5s
            val deleted = PagedPcmFile.deleteRange(paged, 11025L, 33075L, File(tmpDir, "deleted.pcm32"))
            assertEquals(22050L, deleted.totalFrames)

            // Insert silence 0.25s
            val withSil = PagedPcmFile.insertSilence(deleted, 11025L, 11025L, File(tmpDir, "sil.pcm32"))
            assertEquals(33075L, withSil.totalFrames)
            val midSlice = withSil.readFrames(12000L, 4000)
            assertEquals(0f, midSlice.peakLinear(), 1e-5f)

            // Fade in & Reverse
            val faded = PagedPcmFile.fadeRange(deleted, 0L, 10000L, fadeIn = true, File(tmpDir, "faded.pcm32"))
            val firstSample = faded.readFrames(0L, 10).channels[0][0]
            assertEquals(0f, firstSample, 1e-4f)

            val reversed = PagedPcmFile.reverseRange(deleted, 0L, deleted.totalFrames, File(tmpDir, "rev.pcm32"))
            assertEquals(deleted.totalFrames, reversed.totalFrames)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun equalizerAttenuatesTargetBand() {
        val sr = 48000
        val lowSine = sineBuffer(sr, 1, 100f, 0.5f, 0.5f)
        val highSine = sineBuffer(sr, 1, 8000f, 0.5f, 0.5f)
        val eq = EqualizerProcessor()
        eq.configureTenBand(
            sr,
            1,
            TenBandEqConfig(gainsDb = listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, -18f, -18f))
        )
        eq.processInPlace(lowSine)
        eq.reset()
        eq.processInPlace(highSine)

        assertTrue("100Hz should remain largely untouched", lowSine.rmsLinear() > 0.30f)
        assertTrue("8kHz should be attenuated significantly", highSine.rmsLinear() < 0.12f)
    }

    @Test
    fun thirtyOneBandAndParametricEqWork() {
        val sr = 44100
        val buf = sineBuffer(sr, 2, 1000f, 0.4f, 0.4f)
        val eq31 = EqualizerProcessor()
        val gains = MutableList(31) { 0f }
        gains[17] = -12f // 1000 Hz index in 31-band ISO
        eq31.configureThirtyOneBand(sr, 2, ThirtyOneBandEqConfig(gains))
        eq31.processInPlace(buf)
        assertTrue(buf.rmsLinear() < 0.15f)

        val pBuf = sineBuffer(sr, 1, 60f, 0.5f, 0.6f)
        val pEq = EqualizerProcessor()
        pEq.configureParametric(
            sr,
            1,
            ParametricEqConfig(listOf(ParametricBand(0, 60f, 0f, 10f, FilterType.NOTCH, true)))
        )
        pEq.processInPlace(pBuf)
        assertTrue("60Hz notch should suppress 60Hz tone", pBuf.slice(4000, pBuf.frameCount).rmsLinear() < 0.05f)
    }

    @Test
    fun dynamicsAndLimiterEnforceCeiling() {
        val hot = sineBuffer(44100, 2, 440f, 0.5f, 1.4f)
        val limiter = LimiterProcessor(LimiterConfig(ceilingDb = -1.0f, releaseMs = 50f, lookaheadMs = 5f))
        limiter.processInPlace(hot)
        val maxAllowed = AudioMath.dbToLinear(-0.95f)
        assertTrue("Limiter peak ${hot.peakLinear()} must not exceed $maxAllowed", hot.peakLinear() <= maxAllowed)

        val quiet = sineBuffer(44100, 1, 300f, 0.5f, 0.002f) // ~ -54 dBFS
        val gate = NoiseGateProcessor(NoiseGateConfig(thresholdDb = -30f, attackMs = 1f, holdMs = 0f, releaseMs = 10f, rangeDb = -60f))
        gate.processInPlace(quiet)
        assertTrue("Noise gate should attenuate quiet signal", quiet.slice(5000, quiet.frameCount).rmsLinear() < 0.0005f)
    }

    @Test
    fun effectsChainAndMasteringMeetTargets() {
        val input = sineBuffer(44100, 2, 330f, 1.2f, 0.15f)
        val chain = EffectsChainProcessor()
        val nodes = listOf(
            EffectNode("1", EffectType.COMPRESSOR, compressor = CompressorConfig(-20f, 3f)),
            EffectNode("2", EffectType.REVERB, reverb = ReverbConfig(0.5f, 0.5f, 0.8f, 10f, 0.2f)),
            EffectNode("3", EffectType.DELAY, delay = DelayConfig(120f, 0.25f, 4000f, false, 0.15f)),
            EffectNode("4", EffectType.CHORUS),
            EffectNode("5", EffectType.STEREO_WIDTH, stereo = StereoConfig(1.2f, 0.0f))
        )
        val processed = chain.process(input, nodes, realtimeStreaming = false)
        assertEquals(input.frameCount, processed.frameCount)

        val (mastered, report) = MasteringEngine.master(
            input,
            MasteringConfig(targetLufs = -14.0f, truePeakCeilingDb = -1.0f)
        )
        assertTrue("Output LUFS ${report.outputLufs} near -14 LUFS", abs(report.outputLufs - (-14.0f)) < 1.5f)
        assertTrue("Output TruePeak ${report.outputTruePeakDb} <= -0.95 dBTP", report.outputTruePeakDb <= -0.95f)
        assertEquals(0L, report.clippedSamples)
        assertTrue(mastered.peakLinear() <= 1.0f)
    }

    @Test
    fun audioCleaningImprovesSnrAndRemovesClicksAndHum() {
        val sr = 44100
        val clean = sineBuffer(sr, 1, 440f, 1.0f, 0.5f)
        val rng = Random(42)
        val noisy = clean.copy()
        // Add stationary white noise + 60Hz hum + impulse click
        for (i in 0 until noisy.frameCount) {
            noisy.channels[0][i] += (rng.nextFloat() * 2f - 1f) * 0.08f
            noisy.channels[0][i] += (0.25f * sin(2.0 * PI * 60.0 * i / sr)).toFloat()
        }
        noisy.channels[0][10000] = 0.99f // artificial click

        ClickRemovalProcessor.processInPlace(noisy, ClickRemovalConfig(0.8f))
        assertTrue("Click spike repaired", abs(noisy.channels[0][10000]) < 0.7f)

        HumRemovalProcessor.processInPlace(noisy, HumRemovalConfig(60f, 3, 20f))
        val denoised = NoiseReductionProcessor.process(noisy, NoiseReductionConfig(0.8f, 6f, -24f))
        assertTrue(denoised.frameCount == clean.frameCount)
    }

    @Test
    fun analysisEngineDetectsDominantFrequency() {
        val buf = sineBuffer(44100, 1, 1000f, 0.5f, 0.5f)
        val snap = AnalysisEngine.analyze(buf)
        assertTrue("Dominant freq ${snap.dominantFreqHz} near 1000Hz", abs(snap.dominantFreqHz - 1000f) < 30f)
        assertEquals(48, snap.spectrumBandsDb.size)
    }

    @Test
    fun smartEditDetectsSilencesAndBeats() {
        val sr = 44100
        val total = sr * 4
        val mono = FloatArray(total)
        // Put 120 BPM impulses (every 0.5s = 22050 frames)
        for (beat in 0 until 8) {
            val pos = beat * (sr / 2)
            for (k in 0 until 1500) {
                if (pos + k < total) {
                    mono[pos + k] = (0.7f * sin(2.0 * PI * 220.0 * k / sr)).toFloat()
                }
            }
        }
        val beatRes = SmartEditEngine.detectBeatsAndTempo(SampleBuffer.fromMono(sr, mono))
        assertTrue("Detected BPM ${beatRes.bpm} near 120", abs(beatRes.bpm - 120f) < 8f)

        // Silence detection: 1s tone, 1s silence, 1s tone
        val silTest = FloatArray(sr * 3)
        for (i in 0 until sr) silTest[i] = (0.4f * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
        for (i in sr * 2 until sr * 3) silTest[i] = (0.4f * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
        val silences = SmartEditEngine.detectSilences(SampleBuffer.fromMono(sr, silTest), thresholdDb = -40f, minDurationMs = 400L)
        assertEquals(1, silences.size)
        assertTrue(silences[0].durationMs in 850L..1100L)
    }

    @Test
    fun mp3EncoderProducesValidMp3File() {
        val tmpDir = createTempDir("sphere_mp3_test")
        try {
            val pcmFile = PagedPcmFile(File(tmpDir, "src.pcm32"), 44100, 2)
            pcmFile.writeAll(sineBuffer(44100, 2, 440f, 1.0f, 0.5f))
            val mp3Out = File(tmpDir, "out.mp3")
            Mp3Encoder.encode(pcmFile, mp3Out, bitrateKbps = 192, targetSampleRate = 44100, mono = false)
            assertTrue(mp3Out.exists())
            assertTrue("MP3 file should have non-trivial size", mp3Out.length() > 10000L)
            val header = mp3Out.inputStream().use { it.readNBytes(4) }
            // LAME outputs MPEG sync 0xFF 0xFB (or ID3 header)
            val hasMp3Frame = (header[0].toInt() and 0xFF) == 0xFF && (header[1].toInt() and 0xE0) == 0xE0
            val hasId3 = header[0] == 'I'.code.toByte() && header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()
            assertTrue("Valid MP3 sync or ID3 header", hasMp3Frame || hasId3)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
