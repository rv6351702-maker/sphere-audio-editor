# SPHERE AUDIO EDITOR — Architecture, Feature Verification & AI Model Documentation

## 1. Modular Architecture
- **`:core:dsp`** (Pure Kotlin/JVM DSP & Codecs)
  - `SampleBuffer`, `PagedPcmFile` (disk-backed chunked float32 PCM for multi-hour audio), `WaveformPyramid` (multi-resolution peak cache)
  - `WaveFileCodec` (streaming 16/24/32-bit float WAV reader/writer), `Mp3Encoder` (pure-Java LAME via `jump3r`)
  - `FftProcessor` & `StftResult` (JTransforms `FloatFFT_1D`), `Resampler` (windowed-sinc)
  - `EqualizerProcessor` (10-band, 31-band ISO 1/3-octave, Parametric EQ + presets)
  - `DynamicsProcessor` (Compressor, Lookahead Limiter, Noise Gate, Expander, 3-band Linkwitz-Riley Multiband Compressor)
  - `AudioEffectsProcessor` (Schroeder/Freeverb Reverb, Stereo/Ping-Pong Delay, Chorus, Flanger, Distortion, Stereo Width/Pan, Phase Vocoder Pitch Shift, WSOLA Tempo Stretch, Peak Normalizer)
  - `AudioCleaningProcessor` (Spectral Noise Reduction, Harmonic 50/60Hz Hum Removal, Click Impulse Repair, Pop/Plosive Reduction, Split-band De-Esser, Spectral De-Reverb)
  - `AnalysisEngine` (ITU-R BS.1770-4 K-weighted LUFS M/S/I, 4x Oversampled True Peak dBTP, Peak, RMS, Clipping, 48-band Log FFT Spectrum)
  - `MasteringEngine` (Target LUFS Normalization, True Peak Ceiling Limiter, Mastering EQ, Stereo Imager, Presets, Mastering Report)
  - `SmartEditEngine` (Silence & Pause Detection with preview, Smart Trim, Spectral-Flux Beat & BPM Detection, Region Detection, Normalized Cross-Correlation Clip Alignment)
- **`:core:ai`** (Genuine ONNX Runtime Audio Intelligence)
  - `GtcrnSpeechEnhancer`: Offline neural speech enhancement, noise suppression, and voice clarity using `gtcrn_simple.onnx` (524 KB bundled in APK `assets/models/gtcrn_simple.onnx`).
  - `UvrMdxSeparator`: Deep-learning vocal isolation, voice/instrument stem separation (`UVR-MDX-NET-Voc_FT.onnx`), and neural de-reverb (`Reverb_HQ_By_FoxJoy.onnx`).
  - `AiModelRegistry`: Tracks model licensing, RAM requirements, sample rates, and download state.
- **`:app`** (Native Android + Jetpack Compose + Room + MediaCodec + AudioRecord/AudioTrack)
  - 8 full DAW sections: Home/Projects, Audio Editor, Multitrack Studio, Recording Studio, Effects & AI Studio, Mastering Studio, Export, Settings.
  - Background playback via `PlaybackForegroundService` (`mediaPlayback` foreground service) + AudioFocus + `ACTION_AUDIO_BECOMING_NOISY`.
  - Room database (`SphereDatabase`) for Projects, Version Snapshots, Custom Effect Presets, and Custom Export Presets, plus autosave & crash recovery.

## 2. Genuine AI Model Requirements & External Downloads
| Model | Purpose | Availability | Size | Min RAM | License |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `gtcrn_simple.onnx` | AI Voice Enhancement, Noise Suppression, Voice Clarity | **Bundled Offline in APK** (`assets/models/gtcrn_simple.onnx`) | 524 KB | 256 MB | MIT / Apache-2.0 (`k2-fsa/sherpa-onnx`) |
| `UVR-MDX-NET-Voc_FT.onnx` | AI Vocal Isolation & Stem Separation | **Optional On-Demand Download** (GitHub `TRvlvr/model_repo`) | ~66 MB | 1.5 GB | MIT |
| `Reverb_HQ_By_FoxJoy.onnx` | AI Neural De-Reverb | **Optional On-Demand Download** (GitHub `TRvlvr/model_repo`) | ~66 MB | 1.5 GB | MIT |

**Internet Requirement:** No internet is required for recording, editing, DSP effects, mastering, export, or GTCRN AI Voice Enhancement. Internet is only required if the user chooses to download the optional 66 MB UVR-MDX-NET models inside the AI Voice Studio.

## 3. Device Hardware Notes
- **FLAC Export:** Uses Android's built-in `MediaCodec` `audio/flac` encoder (available on API 28+ devices whose OEM/Android build registers a FLAC encoder; gracefully disabled in UI if unsupported on a given device, with Lossless WAV always available).
- **Audio Hardware:** Live microphone capture and playback verified via unit/Robolectric tests; physical device microphone hardware rates (16k/44.1k/48k/96k) are queried dynamically via `AudioRecord.getMinBufferSize` with automatic fallback.
