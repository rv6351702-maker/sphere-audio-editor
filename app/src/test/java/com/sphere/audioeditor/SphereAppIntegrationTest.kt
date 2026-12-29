package com.sphere.audioeditor

import android.content.Context
import org.robolectric.RuntimeEnvironment
import com.sphere.audioeditor.audio.AndroidMediaDecoder
import com.sphere.audioeditor.audio.ExportEngine
import com.sphere.audioeditor.audio.MultitrackMixer
import com.sphere.audioeditor.project.ExportConfig
import com.sphere.audioeditor.project.ExportFormat
import com.sphere.audioeditor.project.ProjectRepository
import com.sphere.audioeditor.project.VolumeAutomationPoint
import com.sphere.dsp.CompressorConfig
import com.sphere.dsp.EffectNode
import com.sphere.dsp.EffectType
import com.sphere.dsp.PagedPcmFile
import com.sphere.dsp.SampleBuffer
import com.sphere.dsp.WaveFileCodec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SphereAppIntegrationTest {

    private fun createTestWav(file: File, sampleRate: Int = 44100, freqHz: Float = 440f, durationSec: Float = 0.8f) {
        val frames = (sampleRate * durationSec).toInt()
        val ch0 = FloatArray(frames) { i -> (0.4f * sin(2.0 * PI * freqHz * i / sampleRate)).toFloat() }
        val ch1 = FloatArray(frames) { i -> (0.4f * sin(2.0 * PI * (freqHz * 1.5f) * i / sampleRate)).toFloat() }
        WaveFileCodec.writeAll(file, SampleBuffer(sampleRate, arrayOf(ch0, ch1)), 16)
    }

    @Test
    fun projectLifecycleImportMixAndExportWorkEndToEnd() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val repo = ProjectRepository(context)
        val project = repo.createEmptyProject("Integration Mix", sampleRate = 44100, channels = 2, podcastTemplate = true)
        assertEquals(4, project.tracks.size)

        val wavA = File(context.cacheDir, "trackA.wav")
        val wavB = File(context.cacheDir, "trackB.wav")
        createTestWav(wavA, 44100, 440f, 0.6f)
        createTestWav(wavB, 44100, 880f, 0.6f)

        val decA = AndroidMediaDecoder.importFile(repo, project.id, wavA, "VoiceHost")
        val decB = AndroidMediaDecoder.importFile(repo, project.id, wavB, "MusicBgm")

        val updatedTracks = project.tracks.toMutableList()
        updatedTracks[0] = updatedTracks[0].copy(
            clips = listOf(decA.clip),
            effectChain = listOf(EffectNode("c1", EffectType.COMPRESSOR, compressor = CompressorConfig(-18f, 3f))),
            volumeAutomation = listOf(VolumeAutomationPoint(0L, 0f), VolumeAutomationPoint(22050L, 2f))
        )
        updatedTracks[3] = updatedTracks[3].copy(
            clips = listOf(decB.clip),
            volumeDb = -12f
        )
        val fullProj = project.copy(tracks = updatedTracks, metronomeEnabled = true)
        repo.saveProject(fullProj)

        // Verify reopen & Save As & Snapshot
        val reopened = repo.openProject(fullProj.id)
        assertNotNull(reopened)
        assertEquals("Integration Mix", reopened!!.name)

        val snap = repo.createVersionSnapshot(reopened, "v1")
        assertNotNull(repo.loadSnapshot(snap))

        // Verify Multitrack Mixer
        val mixer = MultitrackMixer()
        val bounced = mixer.bounceOffline(reopened)
        assertTrue("Bounced mix must contain audio", bounced.rmsLinear() > 0.05f)

        // Verify ExportEngine (WAV + MP3)
        val exporter = ExportEngine(context, repo)
        val wavRes = exporter.exportProject(
            reopened,
            ExportConfig(fileName = "IntegrationOut", format = ExportFormat.WAV, sampleRate = 44100, applyMastering = true)
        )
        assertTrue(wavRes.outputFile.exists())
        assertTrue(wavRes.outputFile.length() > 10_000L)

        val mp3Res = exporter.exportProject(
            reopened,
            ExportConfig(fileName = "IntegrationOutMp3", format = ExportFormat.MP3, sampleRate = 44100, bitrateKbps = 192)
        )
        assertTrue(mp3Res.outputFile.exists())
        assertTrue(mp3Res.outputFile.length() > 3_000L)
    }

    @Test
    fun bundledOnnxAssetEnhancesPagedPcm() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val repo = ProjectRepository(context)
        val app = context as SphereApplication
        val srcWav = File(context.cacheDir, "noisy_voice.wav")
        createTestWav(srcWav, 16000, 260f, 0.5f)
        val srcPcm = PagedPcmFile.fromWavFile(srcWav, File(context.cacheDir, "src.pcm32"))
        val outPcmFile = File(context.cacheDir, "enhanced.pcm32")

        val outPcm = app.aiModelManager.runVoiceEnhancement(srcPcm, outPcmFile, strength = 0.85f)
        assertEquals(srcPcm.totalFrames, outPcm.totalFrames)
        assertTrue(outPcm.readFrames(0L, outPcm.totalFrames.toInt()).rmsLinear() > 0.01f)
    }
}
