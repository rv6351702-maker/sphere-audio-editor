package com.sphere.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import com.sphere.dsp.FftProcessor
import com.sphere.dsp.Resampler
import com.sphere.dsp.SampleBuffer
import com.sphere.dsp.WindowType
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.min

data class SeparatedStems(
    val primaryStem: SampleBuffer,   // Vocals or Dry Direct signal
    val residualStem: SampleBuffer   // Instrumental accompaniment or Reverb tail
)

/**
 * Genuine ONNX neural audio source separation & de-reverb runner compatible with
 * UVR-MDX-Net architecture models (e.g., UVR-MDX-NET-Voc_FT.onnx, Reverb_HQ_By_FoxJoy.onnx).
 */
class UvrMdxSeparator(modelFile: File) : AutoCloseable {
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inputName: String
    private val dimF: Int
    private val dimT: Int
    private val nFft: Int
    private val hopSize: Int = 1024
    private val modelSampleRate: Int = 44100

    init {
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
        }
        session = env.createSession(modelFile.absolutePath, opts)
        inputName = session.inputNames.first()
        val info = session.inputInfo[inputName]?.info as? TensorInfo
        val shape = info?.shape ?: longArrayOf(1, 4, 3072, 256)
        dimF = (shape.getOrNull(2)?.takeIf { it > 0 } ?: 3072L).toInt()
        dimT = (shape.getOrNull(3)?.takeIf { it > 0 } ?: 256L).toInt()
        // Standard UVR-MDX-Net mapping: n_fft = 6144 when dimF=2048/3072, n_fft = 7680 when dimF=3072/3840
        nFft = when (dimF) {
            2048 -> 4096
            3072 -> 6144
            else -> dimF * 2
        }
    }

    fun separate(
        input: SampleBuffer,
        onProgress: (Float) -> Unit = {}
    ): SeparatedStems {
        val stereo = input.toStereo()
        val at44k = if (stereo.sampleRate != modelSampleRate) {
            Resampler.resample(stereo, modelSampleRate)
        } else {
            stereo
        }

        val fft = FftProcessor(nFft)
        val stftL = fft.stft(at44k.channels[0], nFft, hopSize, WindowType.HANN, centerPad = true)
        val stftR = fft.stft(at44k.channels[1], nFft, hopSize, WindowType.HANN, centerPad = true)

        val totalFrames = stftL.numFrames
        val bins = stftL.numBins
        val usedBins = min(dimF, bins)

        val outLReal = FloatArray(stftL.real.size)
        val outLImag = FloatArray(stftL.imag.size)
        val outRReal = FloatArray(stftR.real.size)
        val outRImag = FloatArray(stftR.imag.size)

        val chunkStep = (dimT / 2).coerceAtLeast(1)
        val tensorShape = longArrayOf(1, 4, dimF.toLong(), dimT.toLong())
        val planeSize = dimF * dimT
        val inputTensorBuf = FloatArray(4 * planeSize)
        val weightSum = FloatArray(totalFrames)

        var startFrame = 0
        while (startFrame < totalFrames) {
            inputTensorBuf.fill(0f)
            for (t in 0 until dimT) {
                val f = startFrame + t
                if (f >= totalFrames) break
                val srcBase = f * bins
                for (b in 0 until usedBins) {
                    val idx = b * dimT + t
                    inputTensorBuf[0 * planeSize + idx] = stftL.real[srcBase + b]
                    inputTensorBuf[1 * planeSize + idx] = stftL.imag[srcBase + b]
                    inputTensorBuf[2 * planeSize + idx] = stftR.real[srcBase + b]
                    inputTensorBuf[3 * planeSize + idx] = stftR.imag[srcBase + b]
                }
            }

            val tensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(inputTensorBuf), tensorShape)
            val res = session.run(mapOf(inputName to tensor))
            res.use { r ->
                val outBuf = (r[0] as OnnxTensor).floatBuffer
                val outArr = FloatArray(outBuf.remaining())
                outBuf.get(outArr)

                for (t in 0 until dimT) {
                    val f = startFrame + t
                    if (f >= totalFrames) break
                    // Triangular cross-fade weight across overlapping chunks
                    val w = if (t < dimT / 2) (t + 1).toFloat() / (dimT / 2) else (dimT - t).toFloat() / (dimT / 2)
                    val dstBase = f * bins
                    weightSum[f] += w
                    for (b in 0 until usedBins) {
                        val idx = b * dimT + t
                        outLReal[dstBase + b] += outArr[0 * planeSize + idx] * w
                        outLImag[dstBase + b] += outArr[1 * planeSize + idx] * w
                        outRReal[dstBase + b] += outArr[2 * planeSize + idx] * w
                        outRImag[dstBase + b] += outArr[3 * planeSize + idx] * w
                    }
                }
            }
            tensor.close()

            onProgress(((startFrame + dimT).toFloat() / totalFrames.coerceAtLeast(1)).coerceIn(0f, 0.96f))
            if (startFrame + dimT >= totalFrames) break
            startFrame += chunkStep
        }

        for (f in 0 until totalFrames) {
            val norm = weightSum[f].takeIf { it > 1e-6f } ?: 1.0f
            val base = f * bins
            for (b in 0 until usedBins) {
                outLReal[base + b] /= norm
                outLImag[base + b] /= norm
                outRReal[base + b] /= norm
                outRImag[base + b] /= norm
            }
        }

        val primaryL = fft.istft(stftL.copy(real = outLReal, imag = outLImag), nFft, WindowType.HANN, centerPad = true)
        val primaryR = fft.istft(stftR.copy(real = outRReal, imag = outRImag), nFft, WindowType.HANN, centerPad = true)
        val primary44 = SampleBuffer(modelSampleRate, arrayOf(primaryL, primaryR))
        val primaryFinal = if (input.sampleRate != modelSampleRate) {
            Resampler.resample(primary44, input.sampleRate)
        } else {
            primary44
        }

        // Residual stem = original - primary
        val resL = FloatArray(stereo.frameCount)
        val resR = FloatArray(stereo.frameCount)
        val primL = FloatArray(stereo.frameCount)
        val primR = FloatArray(stereo.frameCount)
        val copyLen = min(stereo.frameCount, primaryFinal.frameCount)
        for (i in 0 until copyLen) {
            primL[i] = primaryFinal.channels[0][i]
            primR[i] = primaryFinal.channels[1][i]
            resL[i] = stereo.channels[0][i] - primL[i]
            resR[i] = stereo.channels[1][i] - primR[i]
        }

        val outPrimary = if (input.channelCount == 1) {
            SampleBuffer.fromMono(input.sampleRate, SampleBuffer(input.sampleRate, arrayOf(primL, primR)).toMono())
        } else {
            SampleBuffer(input.sampleRate, arrayOf(primL, primR))
        }
        val outResidual = if (input.channelCount == 1) {
            SampleBuffer.fromMono(input.sampleRate, SampleBuffer(input.sampleRate, arrayOf(resL, resR)).toMono())
        } else {
            SampleBuffer(input.sampleRate, arrayOf(resL, resR))
        }

        onProgress(1.0f)
        return SeparatedStems(outPrimary, outResidual)
    }

    override fun close() {
        session.close()
    }
}
