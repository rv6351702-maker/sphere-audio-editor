package com.sphere.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.sphere.dsp.FftProcessor
import com.sphere.dsp.Resampler
import com.sphere.dsp.SampleBuffer
import com.sphere.dsp.WindowType
import java.nio.FloatBuffer
import kotlin.math.min

/**
 * Genuine neural speech enhancement, noise suppression, and voice clarity processor
 * powered by GTCRN (gtcrn_simple.onnx) running on ONNX Runtime.
 */
class GtcrnSpeechEnhancer(
    private val modelBytes: ByteArray
) : AutoCloseable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val metaSampleRate: Int
    private val metaNFft: Int
    private val metaHopLength: Int
    private val metaWinLength: Int
    private val convCacheShape: LongArray
    private val traCacheShape: LongArray
    private val interCacheShape: LongArray
    private val inputNames: List<String>
    private val outputNames: List<String>

    init {
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
        }
        session = env.createSession(modelBytes, opts)
        val meta = session.metadata.customMetadata
        metaSampleRate = meta["sample_rate"]?.toIntOrNull() ?: 16000
        metaNFft = meta["n_fft"]?.toIntOrNull() ?: 512
        metaHopLength = meta["hop_length"]?.toIntOrNull() ?: 256
        metaWinLength = meta["window_length"]?.toIntOrNull() ?: 512

        convCacheShape = parseShape(meta["conv_cache_shape"], longArrayOf(2, 1, 16, 16, 33))
        traCacheShape = parseShape(meta["tra_cache_shape"], longArrayOf(2, 3, 1, 1, 16))
        interCacheShape = parseShape(meta["inter_cache_shape"], longArrayOf(2, 1, 33, 16))

        inputNames = session.inputNames.toList()
        outputNames = session.outputNames.toList()
    }

    private fun parseShape(raw: String?, fallback: LongArray): LongArray {
        if (raw.isNullOrBlank()) return fallback
        val parsed = raw.split(",", " ", "[", "]")
            .mapNotNull { it.trim().toLongOrNull() }
            .toLongArray()
        return if (parsed.isNotEmpty()) parsed else fallback
    }

    fun enhance(
        input: SampleBuffer,
        strength: Float = 1.0f,
        onProgress: (Float) -> Unit = {}
    ): SampleBuffer {
        if (input.frameCount == 0) return input.copy()
        val blend = strength.coerceIn(0f, 1f)
        if (blend <= 0.001f) return input.copy()

        val fft = FftProcessor(metaNFft)
        val bins = fft.numBins

        val outChannels = Array(input.channelCount) { ch ->
            val srcChannel = input.channels[ch]
            val at16k = if (input.sampleRate != metaSampleRate) {
                Resampler.resample(srcChannel, input.sampleRate, metaSampleRate)
            } else {
                srcChannel.copyOf()
            }

            val stft = fft.stft(
                samples = at16k,
                winLength = metaWinLength,
                hopSize = metaHopLength,
                windowType = WindowType.SQRT_HANN,
                centerPad = true
            )

            var convData = FloatArray(shapeProduct(convCacheShape))
            var traData = FloatArray(shapeProduct(traCacheShape))
            var interData = FloatArray(shapeProduct(interCacheShape))

            val outReal = FloatArray(stft.real.size)
            val outImag = FloatArray(stft.imag.size)
            val frameInput = FloatArray(bins * 2)
            val xShape = longArrayOf(1, bins.toLong(), 1, 2)

            for (f in 0 until stft.numFrames) {
                val base = f * bins
                for (b in 0 until bins) {
                    frameInput[2 * b] = stft.real[base + b]
                    frameInput[2 * b + 1] = stft.imag[base + b]
                }

                val xTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(frameInput), xShape)
                val convTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(convData), convCacheShape)
                val traTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(traData), traCacheShape)
                val interTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(interData), interCacheShape)

                val inputsMap = linkedMapOf<String, OnnxTensor>(
                    inputNames[0] to xTensor,
                    inputNames[1] to convTensor,
                    inputNames[2] to traTensor,
                    inputNames[3] to interTensor
                )

                val result = session.run(inputsMap)
                result.use { res ->
                    val outArr = (res[0] as OnnxTensor).floatBuffer
                    for (b in 0 until bins) {
                        outReal[base + b] = outArr.get(2 * b)
                        outImag[base + b] = outArr.get(2 * b + 1)
                    }
                    if (res.size() >= 4) {
                        convData = readFlatFloatBuffer(res[1] as OnnxTensor)
                        traData = readFlatFloatBuffer(res[2] as OnnxTensor)
                        interData = readFlatFloatBuffer(res[3] as OnnxTensor)
                    }
                }

                xTensor.close()
                convTensor.close()
                traTensor.close()
                interTensor.close()

                if (f % 16 == 0) {
                    val chBase = ch.toFloat() / input.channelCount
                    val frac = (f.toFloat() / stft.numFrames.coerceAtLeast(1)) / input.channelCount
                    onProgress((chBase + frac).coerceIn(0f, 0.99f))
                }
            }

            val enhancedStft = stft.copy(real = outReal, imag = outImag)
            val denoised16k = fft.istft(
                enhancedStft,
                winLength = metaWinLength,
                windowType = WindowType.SQRT_HANN,
                centerPad = true
            )

            val restoredRate = if (input.sampleRate != metaSampleRate) {
                Resampler.resample(denoised16k, metaSampleRate, input.sampleRate)
            } else {
                denoised16k
            }

            val finalChannel = FloatArray(srcChannel.size)
            val copyLen = min(finalChannel.size, restoredRate.size)
            for (i in 0 until copyLen) {
                finalChannel[i] = srcChannel[i] * (1.0f - blend) + restoredRate[i] * blend
            }
            finalChannel
        }

        onProgress(1.0f)
        return SampleBuffer(input.sampleRate, outChannels)
    }

    private fun readFlatFloatBuffer(tensor: OnnxTensor): FloatArray {
        val fb = tensor.floatBuffer
        val arr = FloatArray(fb.remaining())
        fb.get(arr)
        return arr
    }

    private fun shapeProduct(shape: LongArray): Int {
        var prod = 1L
        for (d in shape) prod *= d
        return prod.toInt()
    }

    override fun close() {
        session.close()
    }
}
