package com.sphere.ai

import kotlinx.serialization.Serializable

@Serializable
enum class AiCapability(val title: String, val description: String) {
    VOICE_ENHANCEMENT(
        "AI Voice Enhancement",
        "Neural speech enhancement using GTCRN (Grouped Temporal Convolutional Recurrent Network) ONNX model."
    ),
    NOISE_SUPPRESSION(
        "AI Background Noise Suppression",
        "Real-time & offline neural noise masking via GTCRN ONNX inference."
    ),
    VOICE_CLARITY(
        "AI Voice Clarity & Restoration",
        "Neural speech reconstruction with harmonic clarity preservation."
    ),
    VOCAL_ISOLATION(
        "AI Vocal Isolation",
        "Deep-learning vocal extraction using UVR-MDX-NET-Voc_FT ONNX stem separator."
    ),
    STEM_SEPARATION(
        "AI Voice & Instrument Separation",
        "Separates lead vocals and instrumental accompaniment stems using UVR-MDX-NET ONNX."
    ),
    AI_DE_REVERB(
        "AI Neural De-Reverb",
        "Removes room echo and reverb reflections using FoxJoy UVR-MDX-NET Reverb HQ ONNX model."
    )
}

@Serializable
data class AiModelSpec(
    val id: String,
    val name: String,
    val architecture: String,
    val license: String,
    val assetPath: String?,
    val downloadUrl: String?,
    val fileName: String,
    val sizeBytes: Long,
    val minRamMb: Int,
    val sampleRateHz: Int,
    val requiresInternetToDownload: Boolean,
    val capabilities: List<AiCapability>,
    val notes: String
)

enum class AiModelState {
    BUNDLED_READY,
    DOWNLOADED_READY,
    NOT_DOWNLOADED,
    DOWNLOADING,
    ERROR
}

data class AiModelInfo(
    val spec: AiModelSpec,
    val state: AiModelState,
    val localPath: String? = null,
    val downloadProgress: Float = 0f,
    val errorMessage: String? = null
)

object AiModelRegistry {
    const val MODEL_GTCRN = "gtcrn_simple"
    const val MODEL_UVR_VOCAL = "uvr_mdx_voc_ft"
    const val MODEL_UVR_DEREVERB = "uvr_reverb_hq"

    val specs: List<AiModelSpec> = listOf(
        AiModelSpec(
            id = MODEL_GTCRN,
            name = "GTCRN Speech Enhancer",
            architecture = "Grouped Temporal Convolutional Recurrent Network (ONNX)",
            license = "MIT / Apache-2.0 (k2-fsa/sherpa-onnx)",
            assetPath = "models/gtcrn_simple.onnx",
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models/gtcrn_simple.onnx",
            fileName = "gtcrn_simple.onnx",
            sizeBytes = 535_638L,
            minRamMb = 256,
            sampleRateHz = 16000,
            requiresInternetToDownload = false,
            capabilities = listOf(
                AiCapability.VOICE_ENHANCEMENT,
                AiCapability.NOISE_SUPPRESSION,
                AiCapability.VOICE_CLARITY
            ),
            notes = "Bundled inside APK. Runs 100% offline on CPU via ONNX Runtime."
        ),
        AiModelSpec(
            id = MODEL_UVR_VOCAL,
            name = "UVR MDX-Net Vocal FT",
            architecture = "Kuielab MDX-Net Dual-Stream Complex Spectrogram UNet (ONNX)",
            license = "MIT (Anjok07 / TRvlvr UVR)",
            assetPath = null,
            downloadUrl = "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/UVR-MDX-NET-Voc_FT.onnx",
            fileName = "UVR-MDX-NET-Voc_FT.onnx",
            sizeBytes = 66_000_000L,
            minRamMb = 1536,
            sampleRateHz = 44100,
            requiresInternetToDownload = true,
            capabilities = listOf(
                AiCapability.VOCAL_ISOLATION,
                AiCapability.STEM_SEPARATION
            ),
            notes = "Optional 66 MB download. Separates Vocals & Instrumental stems cleanly on-device (requires 64-bit Android with >= 2 GB RAM)."
        ),
        AiModelSpec(
            id = MODEL_UVR_DEREVERB,
            name = "UVR Reverb HQ (FoxJoy)",
            architecture = "MDX-Net Stereo De-Reverb Separation Model (ONNX)",
            license = "MIT (FoxJoy / TRvlvr UVR)",
            assetPath = null,
            downloadUrl = "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/Reverb_HQ_By_FoxJoy.onnx",
            fileName = "Reverb_HQ_By_FoxJoy.onnx",
            sizeBytes = 66_000_000L,
            minRamMb = 1536,
            sampleRateHz = 44100,
            requiresInternetToDownload = true,
            capabilities = listOf(AiCapability.AI_DE_REVERB),
            notes = "Optional 66 MB download. Separates dry direct signal from room reverberation tail on-device."
        )
    )
}
