# Contributing to YTMusic 2.0

Thank you for your interest in contributing to **YTMusic 2.0**! Contributions, bug reports, and feature improvements are always welcome.

---

## Development Setup

### Prerequisites
- **JDK**: Java 21 (matches the CI workflow)
- **Android SDK**: `compileSdk 36`, `targetSdk 34`, `minSdk 24` (Android 7.0+)
- **Android Studio**: Ladybug or newer recommended

### Building and Verifying Locally
1. Clone the repository:
   ```bash
   git clone https://github.com/bagas39/ytmusic2.0.git
   cd ytmusic2.0
   ```
2. Run custom Gradle plugin tests:
   ```bash
   ./gradlew -p buildSrc test
   ```
3. Run unit tests and Compose UI snapshot checks:
   ```bash
   ./gradlew testDebugUnitTest verifyRoborazziDebug
   ```
   Run `recordRoborazziDebug` only when UI visuals intentionally change.
4. Build the Debug APK, R8-minified Release APK, and run Android Lint:
   ```bash
   ./gradlew assembleDebug assembleRelease lintDebug
   ```
5. The compiled Debug APK is generated in `app/build/outputs/apk/debug/app-debug.apk`.

---

## Codebase Structure

Keep responsibilities separated across focused packages when adding features or fixing bugs:
- `MainActivity.kt`: Thin activity host that delegates lifecycle and window events to `AppCoordinator`.
- `coordinator/AppCoordinator.kt`: Coordinates UI state, WebView playback, offline player, downloader, lyrics, Audio FX, and background service.
- `webview/`: `YtmWebManager` plus isolated JS/CSS script modules (`YtmPromoDismissalScript`, `YtmAdInterceptionScript`, `YtmPlaybackWatchdogScript`, `YtmWebStyleScripts`, `YtmMediaControlScripts`, `YtmOfflineErrorPage`).
- `player/`: `PlaybackSession` (playback arbitration and audio focus) and `OfflinePlayerManager` (local playback and queue).
- `lyrics/`: `SyncedLyricsSession`, `LyricsRepository`, and `LrcParser`.
- `downloader/`: `OfflineLibraryWorkflow` and `SongDownloader` (`yt-dlp` and `FFmpeg` audio extraction).
- `audiofx/`: Equalizer, Bass Boost, Volume Normalizer, and speed/pitch presets.
- `stats/`: Local listening tracking and ad-skip savings counters.
- `ambient/`: OLED Ambient & Car Mode helpers and burn-in pixel-shift calculations.
- `ui/`: `PlayerUiStateStore`, `PlayerViewController`, shared components in `ui/components/`, Compose screens and sheets, and `AppDialogManager`.

---

## Compatibility Notes

- Injected WebView JavaScript must use strict ES5 syntax (`var`, `function`) with no `let`, `const`, arrow functions, `async`/`await`, template literals, or `Node.isConnected` so Android 7.0 (`minSdk 24` / Chromium 51) devices continue working.
- Injected WebView CSS must avoid `:has()`, `inset:`, and flexbox `gap:`.
- Gate D-pad focus rings and programmatic `requestFocus()` behind Android TV detection so touch devices do not show unexpected focus borders.

---

## Submitting a Pull Request

1. Fork the repository and create a new branch from `main`.
2. Keep each pull request focused on a single bug fix, feature, or refactor.
3. Run the verification commands above before opening the pull request.
4. Fill out the [pull request template](pull_request_template.md) with a clear summary of what changed and why.
