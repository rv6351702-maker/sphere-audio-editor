package com.sphere.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.sphere.dsp.SampleBuffer
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class AiCoreTest {

    @Test
    fun gtcrnOnnxModelRunsRealNeuralInference() {
        val modelStream = javaClass.classLoader.getResourceAsStream("gtcrn_simple.onnx")
        requireNotNull(modelStream) { "Bundled gtcrn_simple.onnx must exist in test resources" }
        val modelBytes = modelStream.use { it.readBytes() }

        val sr = 16000
        val frames = sr * 1 // 1 second
        val rng = Random(7)
        val samples = FloatArray(frames) { i ->
            val voiceLike = (0.35f * sin(2.0 * PI * 220.0 * i / sr) +
                0.2f * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
            val noise = (rng.nextFloat() * 2f - 1f) * 0.08f
            voiceLike + noise
        }
        val input = SampleBuffer.fromMono(sr, samples)

        GtcrnSpeechEnhancer(modelBytes).use { enhancer ->
            val enhanced = enhancer.enhance(input, strength = 1.0f)
            assertEquals(input.frameCount, enhanced.frameCount)
            assertEquals(input.sampleRate, enhanced.sampleRate)
            assertTrue("Output must contain valid non-zero audio", enhanced.rmsLinear() > 0.01f)
            assertTrue("Output must not NaN/clip wildly", enhanced.peakLinear() <= 2.0f)
        }
    }

    @Test
    fun gtcrnResamples48kAudioAutomatically() {
        val modelStream = javaClass.classLoader.getResourceAsStream("gtcrn_simple.onnx")!!
        val modelBytes = modelStream.use { it.readBytes() }
        val sr = 48000
        val frames = sr / 2
        val samples = FloatArray(frames) { i ->
            (0.4f * sin(2.0 * PI * 300.0 * i / sr)).toFloat()
        }
        val input = SampleBuffer(sr, arrayOf(samples, samples.copyOf()))
        GtcrnSpeechEnhancer(modelBytes).use { enhancer ->
            val enhanced = enhancer.enhance(input, strength = 0.85f)
            assertEquals(48000, enhanced.sampleRate)
            assertEquals(2, enhanced.channelCount)
            assertEquals(frames, enhanced.frameCount)
        }
    }
}
