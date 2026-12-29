package com.sphere.audioeditor.audio

import android.content.Context
import com.sphere.ai.AiModelInfo
import com.sphere.ai.AiModelRegistry
import com.sphere.ai.AiModelSpec
import com.sphere.ai.AiModelState
import com.sphere.ai.GtcrnSpeechEnhancer
import com.sphere.ai.SeparatedStems
import com.sphere.ai.UvrMdxSeparator
import com.sphere.audioeditor.project.ProjectRepository
import com.sphere.dsp.PagedPcmFile
import com.sphere.dsp.SampleBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Manages genuine ONNX AI audio models:
 * - gtcrn_simple.onnx (bundled in APK assets for offline AI Voice Enhancement, Noise Suppression, Clarity)
 * - UVR-MDX-NET-Voc_FT.onnx & Reverb_HQ_By_FoxJoy.onnx (on-demand download for Vocal/Stem Separation & Neural De-reverb)
 */
class AiModelManager(
    private val context: Context,
    private val repo: ProjectRepository
) {
    private val _models = MutableStateFlow<List<AiModelInfo>>(emptyList())
    val models: StateFlow<List<AiModelInfo>> = _models.asStateFlow()

    init {
        refreshCatalog()
    }

    fun refreshCatalog() {
        val currentMap = _models.value.associateBy { it.spec.id }
        _models.value = AiModelRegistry.specs.map { spec ->
            val existing = currentMap[spec.id]
            if (existing?.state == AiModelState.DOWNLOADING) {
                existing
            } else if (spec.assetPath != null) {
                AiModelInfo(spec = spec, state = AiModelState.BUNDLED_READY, localPath = "assets://${spec.assetPath}")
            } else {
                val localFile = File(repo.aiModelsDir, spec.fileName)
                if (localFile.exists() && localFile.length() > 1_000_000L) {
                    AiModelInfo(spec = spec, state = AiModelState.DOWNLOADED_READY, localPath = localFile.absolutePath)
                } else {
                    AiModelInfo(spec = spec, state = AiModelState.NOT_DOWNLOADED)
                }
            }
        }
    }

    suspend fun downloadModel(modelId: String): Result<File> = withContext(Dispatchers.IO) {
        val spec = AiModelRegistry.specs.firstOrNull { it.id == modelId }
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown model: $modelId"))
        val urlStr = spec.downloadUrl
            ?: return@withContext Result.failure(IllegalStateException("Model has no download URL"))

        updateModelState(modelId, AiModelState.DOWNLOADING, 0f, null)
        val targetFile = File(repo.aiModelsDir, spec.fileName)
        val tmpFile = File(repo.aiModelsDir, "${spec.fileName}.part")
        tmpFile.delete()

        return@withContext try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            conn.connect()
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Download failed with HTTP $code")
            }
            val totalBytes = conn.contentLengthLong.takeIf { it > 0 } ?: spec.sizeBytes
            var downloaded = 0L
            conn.inputStream.use { inp ->
                FileOutputStream(tmpFile).use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val r = inp.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        downloaded += r
                        updateModelState(
                            modelId,
                            AiModelState.DOWNLOADING,
                            (downloaded.toFloat() / totalBytes).coerceIn(0f, 0.99f),
                            null
                        )
                    }
                }
            }
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
            }
            refreshCatalog()
            Result.success(targetFile)
        } catch (e: Exception) {
            tmpFile.delete()
            updateModelState(modelId, AiModelState.ERROR, 0f, e.message ?: "Download error")
            Result.failure(e)
        }
    }

    fun deleteDownloadedModel(modelId: String) {
        val spec = AiModelRegistry.specs.firstOrNull { it.id == modelId } ?: return
        File(repo.aiModelsDir, spec.fileName).delete()
        refreshCatalog()
    }

    suspend fun runVoiceEnhancement(
        source: PagedPcmFile,
        dstPcmFile: File,
        strength: Float = 0.90f,
        onProgress: (Float) -> Unit = {}
    ): PagedPcmFile = withContext(Dispatchers.Default) {
        val assetBytes = context.assets.open("models/gtcrn_simple.onnx").use { it.readBytes() }
        dstPcmFile.delete()
        val dst = PagedPcmFile(dstPcmFile, source.sampleRate, source.channels)

        GtcrnSpeechEnhancer(assetBytes).use { enhancer ->
            // Stream in 15-second chunks to keep RAM bounded even on huge recordings
            val chunkFrames = source.sampleRate * 15
            val total = source.totalFrames.coerceAtLeast(1L)
            source.streamChunks(chunkFrames = chunkFrames) { chunk, startFrame ->
                val enhanced = enhancer.enhance(chunk, strength) { p ->
                    val overall = (startFrame.toFloat() / total) + (p * chunk.frameCount / total)
                    onProgress(overall.coerceIn(0f, 0.99f))
                }
                dst.appendBuffer(enhanced)
            }
        }
        onProgress(1.0f)
        dst
    }

    suspend fun runUvrSeparation(
        modelId: String,
        source: PagedPcmFile,
        primaryOutPcm: File,
        residualOutPcm: File,
        onProgress: (Float) -> Unit = {}
    ): Pair<PagedPcmFile, PagedPcmFile> = withContext(Dispatchers.Default) {
        val spec = AiModelRegistry.specs.first { it.id == modelId }
        val modelFile = File(repo.aiModelsDir, spec.fileName)
        require(modelFile.exists()) {
            "${spec.name} is not downloaded yet. Please download it in AI Voice Studio first."
        }

        primaryOutPcm.delete()
        residualOutPcm.delete()
        val primaryDst = PagedPcmFile(primaryOutPcm, source.sampleRate, source.channels)
        val residualDst = PagedPcmFile(residualOutPcm, source.sampleRate, source.channels)

        UvrMdxSeparator(modelFile).use { separator ->
            val chunkFrames = source.sampleRate * 20 // 20s segments for bounded memory
            val total = source.totalFrames.coerceAtLeast(1L)
            source.streamChunks(chunkFrames = chunkFrames) { chunk, startFrame ->
                val stems: SeparatedStems = separator.separate(chunk) { p ->
                    val overall = (startFrame.toFloat() / total) + (p * chunk.frameCount / total)
                    onProgress(overall.coerceIn(0f, 0.99f))
                }
                primaryDst.appendBuffer(stems.primaryStem)
                residualDst.appendBuffer(stems.residualStem)
            }
        }
        onProgress(1.0f)
        primaryDst to residualDst
    }

    private fun updateModelState(id: String, state: AiModelState, progress: Float, error: String?) {
        _models.value = _models.value.map { info ->
            if (info.spec.id == id) {
                info.copy(state = state, downloadProgress = progress, errorMessage = error)
            } else info
        }
    }
}
