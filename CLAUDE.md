# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

DownTube is a single-module Android app (`:app`, package `com.example.downtube`) written in Kotlin with Jetpack Compose (Material 3). It searches YouTube, plays video/audio, and downloads video or audio (audio gets tagged with cover art via jaudiotagger). UI strings and code comments are in Spanish.

## Commands

Run from the repo root (on Windows use `gradlew.bat` or `./gradlew` in Git Bash):

```
./gradlew assembleDebug            # build debug APK
./gradlew installDebug             # install on connected device/emulator
./gradlew testDebugUnitTest        # JVM unit tests (app/src/test)
./gradlew testDebugUnitTest --tests "com.example.downtube.ExampleUnitTest"   # single test class
./gradlew connectedDebugAndroidTest   # instrumented tests (needs device/emulator)
./gradlew lintDebug
```

`local.properties` (SDK path) is machine-specific and gitignored; Android Studio regenerates it.

## Architecture

- **`AppDownloader`** (the `Application` class, set via `android:name` in the manifest) initializes **NewPipeExtractor** with `NewPipe.init(CustomDownloader(), Localization("GB","en"))`. All YouTube search/stream extraction depends on this having run.
- **`CustomDownloader`** adapts NewPipe's `Downloader` interface onto OkHttp (in-memory cookie jar, 30s timeouts). It must forward the exact HTTP method and body NewPipe requests (POST etc.), otherwise YouTube returns 405.
- **`MainActivity.kt`** (~700 lines) holds nearly all UI and logic: `SearchScreen`, `VideoCard`, `DetailScreen`, `VideoPlayer`, the `VideoItem`/`StreamOption` models, and the download helpers `startDownload` (video) and `downloadAndTagAudio` (audio + cover art tagging). Navigation is handled inside the activity rather than via a nav library.
- **`PlaybackService`** is a Media3 `MediaSessionService` (foreground service, `mediaPlayback` type) owning an `ExoPlayer`; the UI connects to it through `MediaController`/`SessionToken` so audio keeps playing in the background with a system notification.
- `ui/theme/` is the standard Compose theme (Color/Type/Theme).

## Build configuration notes

- Dependency versions are split: the version catalog `gradle/libs.versions.toml` (AGP, Kotlin, Compose BOM, androidx) and **hard-coded coordinates** in `app/build.gradle.kts` (NewPipeExtractor, OkHttp, Coil, Media3 1.2.0, jaudiotagger). NewPipeExtractor comes from **JitPack**, declared in `settings.gradle.kts`; `RepositoriesMode.FAIL_ON_PROJECT_REPOS` means repositories must be added there, not in module scripts.
- `compileSdk`/`targetSdk` 37, `minSdk` 24, Java 11 source/target. The Gradle daemon JVM is pinned to toolchain 25 via `gradle/gradle-daemon-jvm.properties`. Configuration cache is enabled.
- Release build has `optimization.enable = false` (no R8/minification).
