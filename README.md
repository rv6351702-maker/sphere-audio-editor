# Sphere Audio Editor

Native Android Digital Audio Workstation (DAW) built with Kotlin, Jetpack Compose, Room, MediaCodec, AudioRecord/AudioTrack, streaming DSP, and On-Device ONNX Runtime AI.

## Direct Download
- **Android Release APK (v1.0.0, signed):** [Download SphereAudioEditor-v1.0.0.apk](https://github.com/rv6351702-maker/sphere-audio-editor/raw/main/releases/SphereAudioEditor-v1.0.0.apk)
- **Complete Source Code Zip:** Available via repository ZIP download or `git clone https://github.com/rv6351702-maker/sphere-audio-editor.git`

## Key Features
- **Waveform Editor:** Zoom/pan waveform pyramid, selection markers, 14 editing operations (Cut, Copy, Paste, Delete, Trim, Split, Merge, Duplicate, Reverse, Fade In/Out, Silence, Undo/Redo)
- **Multitrack Studio:** Multi-track mixing, mute/solo/groups, clip move/dup/crossfade, volume & pan automation, beat grid, metronome, podcast voice/BGM balance
- **Recording Studio:** AudioRecord capture (16k–96kHz), mono/stereo, pause/resume, live monitoring, overdub
- **Effects & AI Studio:** 10/31-band & Parametric EQ, Compressor, Limiter, Gate, Expander, Multiband Comp, Reverb, Delay, Chorus, Flanger, Distortion, Stereo Width/Pan, Pitch/Tempo, Spectral Cleaning, real-time LUFS/True Peak/FFT Spectrum, and **bundled offline GTCRN ONNX Neural Voice Enhancement** + optional UVR-MDX-Net stem separation & de-reverb
- **Mastering & Export:** LUFS target mastering with A/B comparison, WAV (16/24/32-bit), MP3 (LAME), AAC/M4A, FLAC (where device-supported)
