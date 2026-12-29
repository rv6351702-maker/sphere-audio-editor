package com.sphere.dsp

import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.GetAudio
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Parse
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.PsyModel
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

/**
 * Pure-Java/Kotlin LAME MP3 encoder using de.sciss.jump3r.mp3.Lame directly
 * (bypassing javax.sound.sampled dependencies for full Android compatibility).
 */
object Mp3Encoder {

    private fun createInitializedLame(): Pair<Lame, LameGlobalFlags> {
        val lame = Lame()
        val gaud = GetAudio()
        val ga = GainAnalysis()
        val bs = BitStream()
        val p = Presets()
        val qupvt = QuantizePVT()
        val qu = Quantize()
        val vbr = VBRTag()
        val ver = Version()
        val id3 = ID3Tag()
        val rv = Reservoir()
        val tak = Takehiro()
        val parse = Parse()
        val mpg = MPGLib()
        val intf = Interface()
        val common = Common()
        val psy = PsyModel()

        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        p.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)
        gaud.setModules(parse, mpg)
        parse.setModules(ver, id3, p)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)

        val gfp = lame.lame_init()
        id3.id3tag_init(gfp)
        return lame to gfp
    }

    fun encode(
        source: PagedPcmFile,
        outFile: File,
        bitrateKbps: Int = 192,
        targetSampleRate: Int = source.sampleRate,
        mono: Boolean = source.channels == 1,
        onProgress: (Float) -> Unit = {}
    ) {
        val outChannels = if (mono) 1 else 2
        val effectiveSr = when {
            targetSampleRate in listOf(32000, 44100, 48000, 16000, 22050, 24000) -> targetSampleRate
            targetSampleRate > 46000 -> 48000
            else -> 44100
        }

        val (lame, gfp) = createInitializedLame()
        gfp.num_channels = outChannels
        gfp.in_samplerate = effectiveSr
        gfp.out_samplerate = effectiveSr
        gfp.brate = bitrateKbps.coerceIn(64, 320)
        gfp.quality = 2
        gfp.mode = if (outChannels == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO

        val initRc = lame.lame_init_params(gfp)
        require(initRc >= 0) { "LAME initialization failed with code $initRc" }

        outFile.parentFile?.mkdirs()
        val mp3Buffer = ByteArray(16384 * 2)
        val total = max(1L, source.totalFrames)

        BufferedOutputStream(FileOutputStream(outFile)).use { fos ->
            source.streamChunks(chunkFrames = 8192) { chunk, start ->
                val srAligned = if (chunk.sampleRate != effectiveSr) Resampler.resample(chunk, effectiveSr) else chunk
                val frames = srAligned.frameCount
                if (frames > 0) {
                    val leftInt = IntArray(frames)
                    val rightInt = IntArray(frames)
                    if (outChannels == 1) {
                        val m = srAligned.toMono()
                        for (i in 0 until frames) {
                            val s32 = ((m[i].coerceIn(-1f, 1f) * 32767f).toInt()) shl 16
                            leftInt[i] = s32
                            rightInt[i] = s32
                        }
                    } else {
                        val lArr = srAligned.channels[0]
                        val rArr = if (srAligned.channelCount >= 2) srAligned.channels[1] else srAligned.channels[0]
                        for (i in 0 until frames) {
                            leftInt[i] = ((lArr[i].coerceIn(-1f, 1f) * 32767f).toInt()) shl 16
                            rightInt[i] = ((rArr[i].coerceIn(-1f, 1f) * 32767f).toInt()) shl 16
                        }
                    }

                    val neededMp3 = max(mp3Buffer.size, (1.25 * frames + 7200).toInt())
                    val outBuf = if (neededMp3 > mp3Buffer.size) ByteArray(neededMp3) else mp3Buffer
                    val encodedBytes = lame.lame_encode_buffer_int(gfp, leftInt, rightInt, frames, outBuf, 0, outBuf.size)
                    if (encodedBytes > 0) {
                        fos.write(outBuf, 0, encodedBytes)
                    }
                }
                onProgress(((start + chunk.frameCount).toFloat() / total).coerceIn(0f, 0.98f))
            }

            val flushBytes = lame.lame_encode_flush_nogap(gfp, mp3Buffer, mp3Buffer.size)
            if (flushBytes > 0) {
                fos.write(mp3Buffer, 0, flushBytes)
            }
            fos.flush()
        }
        onProgress(1.0f)
    }
}
