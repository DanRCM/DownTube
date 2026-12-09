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
- **`MainActivity.kt`** contains the Compose UI only: search/home screen (history + recommendations), `DetailScreen`, `PlayerSurface` (overlay buttons for back/quality/audio/subtitles/reload, fullscreen) and `MiniPlayer`. Navigation is a `showDetail` flag, not a nav library.
- **`PlayerViewModel`** (activity-scoped) owns the `MediaController` connection and all player state (current `VideoDetails`, selected quality/audio/subtitle, playback error + 12 s watchdog auto-reload, "load more" suggestions). The mini player works because this state outlives the detail screen.
- **`Models.kt`** — data classes plus `extractDetails()`, which maps NewPipe streams into playback qualities, audio tracks, subtitles and `DownloadOption`s. Only `PROGRESSIVE_HTTP` streams are used; live streams fall back to the HLS manifest (`media3-exoplayer-hls`). Videos >720p are *video-only* and must be paired with a separate audio stream.
- **`PlaybackService`** is a Media3 `MediaSessionService` owning the `ExoPlayer`. Its `MergingSourceFactory` merges the video URL with an optional audio URL passed via `mediaMetadata.extras[EXTRA_AUDIO_URL]`; subtitles are attached to the `MediaItem` (only the selected one, to avoid loading all).
- **`DownloadService`** is a `dataSync` foreground service with a static queue (`DownloadService.enqueue`), 2 concurrent downloads, per-download notification with Cancel. `FastDownloader` downloads in 8 MB `Range` chunks, 4 in parallel (avoids YouTube throttling). `MERGED` options download video+audio in parallel and join them with `Muxer` (MediaMuxer, no re-encoding: MP4/H.264+AAC or WebM/VP9+Opus). Results are saved via MediaStore to `Movies|Music/DownTube`.
- **`SearchHistory`** stores recent searches in SharedPreferences; `loadHomeFeed()` gets non-live trending videos with a search fallback.
- `ui/theme/` is the standard Compose theme (Color/Type/Theme).

## Build configuration notes

- Dependency versions are split: the version catalog `gradle/libs.versions.toml` (AGP, Kotlin, Compose BOM, androidx) and **hard-coded coordinates** in `app/build.gradle.kts` (NewPipeExtractor, OkHttp, Coil, Media3 1.2.0 (exoplayer, ui, session, hls), jaudiotagger). NewPipeExtractor comes from **JitPack**, declared in `settings.gradle.kts`; `RepositoriesMode.FAIL_ON_PROJECT_REPOS` means repositories must be added there, not in module scripts.
- `compileSdk`/`targetSdk` 37, `minSdk` 24, Java 11 source/target. The Gradle daemon JVM is pinned to toolchain 25 via `gradle/gradle-daemon-jvm.properties`. Configuration cache is enabled.
- Release build has `optimization.enable = false` (no R8/minification).
