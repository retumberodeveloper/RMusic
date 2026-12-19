<div align="center">

  <img src="app/src/main/res/drawable-nodpi/rmusic_logo.png" alt="RMusic logo" width="132">

  <h1>RMusic</h1>
  <p><strong>Advanced Android Music Player</strong></p>
  <p>High-quality audio, intelligent playback and deep customization.</p>

  <p>
    <img src="https://img.shields.io/badge/Platform-Android-3DDC84?logo=android&logoColor=white" alt="Android">
    <img src="https://img.shields.io/badge/Version-1.32.75-6C63FF" alt="Version 1.32.75">
    <img src="https://img.shields.io/badge/Min%20SDK-26-4C8BF5" alt="Minimum SDK 26">
    <img src="https://img.shields.io/badge/Architecture-ARM64-007ACC" alt="ARM64">
    <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-blue.svg" alt="GPL-3.0 license"></a>
  </p>

  <p>
    <a href="https://github.com/Retumberodeveloper/RMusic/releases">Releases</a>
    ·
    <a href="https://github.com/Retumberodeveloper/RMusic/issues">Report an issue</a>
    ·
    <a href="https://github.com/Retumberodeveloper/RMusic">Source code</a>
  </p>

</div>

---

## About

RMusic is an Android music player focused on high-quality audio, intelligent playback, advanced sound processing and deep customization. Its goal is to bring playback tools, audio technologies and a configurable interface together in one application.

## Screenshots

The following images are actual application screenshots stored in this repository.

<div align="center">
  <img src="screenshots/Screenshot_2026-12-18-12-27-43-692_com.retum.music.jpg" alt="RMusic screenshot 1" width="180">
  <img src="screenshots/Screenshot_2026-12-18-12-28-24-279_com.retum.music.jpg" alt="RMusic screenshot 2" width="180">
  <img src="screenshots/Screenshot_2026-12-18-12-28-37-989_com.retum.music.jpg" alt="RMusic screenshot 3" width="180">
  <img src="screenshots/Screenshot_2026-12-18-12-33-53-136_com.retum.music.jpg" alt="RMusic screenshot 4" width="180">
  <img src="screenshots/Screenshot_2026-12-18-12-34-10-969_com.retum.music.jpg" alt="RMusic screenshot 5" width="180">
</div>

## Features

- **Hi-Res Audio:** high-resolution PCM audio processing with support for 24-bit and 32-bit sources.
- **Automatic Audio Quality Routing:** selects an appropriate playback path based on Android and connected DAC capabilities.
- **Advanced Equalizer:** PCM-based equalizer and Bass Boost processing.
- **HRTF & Spatial Audio:** binaural processing and stereo enhancement.
- **MatchMix:** intelligent music transitions and crossfade.
- **Auto DJ:** automated playback and track transitions.
- **Lyrics System:** display, editing and customization of lyrics.
- **Animated Artwork:** animated album artwork.
- **Custom Player Designs:** multiple player layouts and visual experiences.
- **Local Music Library:** browse and play music stored on the device.
- **Android Auto:** integration with compatible automotive systems.
- **Home Screen Widgets:** playback controls and multiple music widgets.
- **Backup & Data Management:** tools for managing application data and playlists.

## Audio Technology

RMusic is built around an audio-processing pipeline rather than visual-only sound effects.

The project includes:

- PCM audio pipeline.
- High-resolution audio handling.
- Automatic Bit-Perfect eligibility detection.
- HRTF binaural processing.
- Spectral analysis and audio fingerprinting.
- Intelligent crossfade calculations.
- ReplayGain support.

Actual audio capabilities can depend on the Android version, device hardware, audio route and connected DAC.

## Technology Stack

| Technology | Use |
|---|---|
| Kotlin | Main application language |
| Jetpack Compose | User interface |
| AndroidX Media3 / ExoPlayer | Audio playback |
| Room | Local data storage |
| Kotlin Symbol Processing (KSP) | Room code generation |
| Android SDK | Android platform |

## Compatibility

- **Minimum Android version:** Android 8.0 (API 26).
- **Target SDK:** API 35.
- **Supported native architecture:** ARM64 (`arm64-v8a`).
- **Java compatibility:** Java 17.

The current application configuration targets ARM64 devices. Other processor architectures are not included in the configured native ABI filters.

## Installation

1. Open the [Releases page](https://github.com/Retumberodeveloper/RMusic/releases).
2. Choose an available RMusic release.
3. Download the APK asset provided with that release.
4. Install it on a compatible Android device.

If no release is published yet, the Releases page may not contain an installable APK.

## Build from Source

The repository uses Gradle and Kotlin DSL.

1. Clone the repository:

   ```bash
   git clone https://github.com/Retumberodeveloper/RMusic.git
   ```
2. Open the project in Android Studio.
3. Allow Gradle to sync and resolve the project dependencies.
4. Build the debug APK:

   ```bash
   gradle assembleDebug
   ```

The generated debug APK is normally located at `app/build/outputs/apk/debug/`.

## Project Status

**Current project version: 1.32.75**  
**Version code: 134**

RMusic is actively developed. Playback, audio processing, interface design and application features may change between releases.

## License

RMusic is distributed under the **GNU General Public License v3.0 (GPL-3.0)**. See the [LICENSE](LICENSE) file for the full license text.

## Developer

<div align="center">

  **Retumbero**

  [GitHub Profile](https://github.com/Retumberodeveloper)

  <sub>RMusic — Beyond ordinary music playback.</sub>

</div>
