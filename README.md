# Liner for Android

An unofficial, native Android client for **Liner** built from the ground up in Kotlin. Designed for high-fidelity audio playback, authentic album artwork, and real-time synchronized lyrics with a completely bespoke user interface.

![Kotlin](https://img.shields.io/badge/Kotlin-2.0+-7F52FF?style=flat-square&logo=kotlin&logoColor=white)
![Android](https://img.shields.io/badge/Android-API_26+-3DDC84?style=flat-square&logo=android&logoColor=white)
![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)

<img width="200" alt="image" src="https://github.com/user-attachments/assets/6a80cf00-d00b-4b20-a017-f10329b72aa6" />


## Features

- **Custom UI from Scratch:** Zero generic templates or standard design libraries. Every component, transition, and shader is custom-built for fluid navigation and dynamic visual feedback.
- **High-Fidelity Audio Engine:** Built on top of AndroidX Media3 (ExoPlayer) supporting lossless streaming, gapless playback, and background service management.
- **Real-Time Synchronized Lyrics:** Line-by-line and word-level lyric tracking synced directly to the playback timeline.
- **Authentic Metadata & Artwork:** High-resolution cover art rendering with dynamic color extraction for an immersive player view.
- **Offline Caching:** Smart local caching for tracks, artwork, and lyrics to ensure uninterrupted playback on the go.

## Tech Stack

- **Language:** Kotlin (100%)
- **UI & Graphics:** Jetpack Compose (Custom Canvas, Layouts, and Shaders — zero Material 3 dependencies)
- **Audio & Media:** AndroidX Media3 / ExoPlayer
- **Concurrency:** Kotlin Coroutines & StateFlow
- **Networking:** OkHttp & Retrofit / Ktor

## Getting Started

### Prerequisites

- Android Studio Ladybug (or newer)
- JDK 21+
- Android SDK 26+ (Android 8.0 Oreo minimum)

### Installation

1. Clone the repository:
   ```bash
   git clone https://github.com/nslkp/liner-android.git
   cd liner-android
   ```

2. Open the project in Android Studio and let Gradle sync the dependencies.

3. Build and run on your device or emulator:
   ```bash
   ./gradlew assembleDebug
   ```

## Project Structure

```text
app/
├── src/main/java/com/nslkp/liner/
│   ├── audio/          # Media3 service, ExoPlayer wrapper, and audio focus
│   ├── data/           # API client, repositories, and local Room cache
│   ├── domain/         # Core models (Track, Album, Lyrics, Playlist)
│   └── ui/             # Custom design system, shaders, and screen composables
└── build.gradle.kts
```

## Disclaimer

This is an independent, unofficial client and is not affiliated with, endorsed, or sponsored by Liner. All trademarks, service marks, and music content belong to their respective owners.

## License

Distributed under the MIT License. See `LICENSE` for more information.
