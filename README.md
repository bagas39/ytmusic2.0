<div align="center">

<h1>YTMusic 2.0</h1>

<p><strong>Open-source YouTube Music client for Android 7.0+ and Android TV with background playback, ad skipping, synced karaoke lyrics, offline MP3 downloads, Audio FX, and OLED Ambient &amp; Car Mode.</strong></p>

<p>
  <a href="https://github.com/bagas39/ytmusic2.0/releases"><img src="https://img.shields.io/github/v/tag/bagas39/ytmusic2.0?color=D4002A&labelColor=181818&label=Release&logo=github&logoColor=white&style=flat-square" alt="Latest Release"></a>
  <a href="https://github.com/bagas39/ytmusic2.0/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/bagas39/ytmusic2.0/build.yml?branch=main&labelColor=181818&label=Build&logo=githubactions&logoColor=white&style=flat-square" alt="Build Status"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0--only-181818?labelColor=D4002A&style=flat-square&logo=gnu&logoColor=white" alt="License: GPL-3.0-only"></a>
  <a href="https://developer.android.com"><img src="https://img.shields.io/badge/Android-7.0%2B%20%7C%20API%2024--37-2E7D32?labelColor=181818&style=flat-square&logo=android&logoColor=white" alt="Android 7.0+ (API 24-37)"></a>
  <a href="https://github.com/bagas39/ytmusic2.0/releases"><img src="https://img.shields.io/github/downloads/bagas39/ytmusic2.0/total?color=444444&labelColor=181818&label=Downloads&logo=googleplay&logoColor=white&style=flat-square" alt="Total Downloads"></a>
</p>

<p>
  <a href="https://github.com/bagas39/ytmusic2.0/releases/latest"><img src="https://img.shields.io/badge/Download%20Latest%20APK-v1.3.5-D4002A?labelColor=181818&style=for-the-badge&logo=android&logoColor=white" alt="Download Latest APK v1.3.5"></a>
</p>

<p>
  <a href="#what-is-ytmusic-20">Overview</a> ·
  <a href="#screenshots">Screenshots</a> ·
  <a href="#key-features">Features</a> ·
  <a href="#how-does-ytmusic-20-compare-to-official-youtube-music">Comparison</a> ·
  <a href="#how-to-install-ytmusic-20-on-android">Install</a> ·
  <a href="#architecture-and-how-it-works">Architecture</a> ·
  <a href="#frequently-asked-questions">FAQ</a> ·
  <a href="#license">License</a>
</p>

</div>

---

## What is YTMusic 2.0?

**YTMusic 2.0** (`v1.3.5`) is an open-source Android and Android TV YouTube Music player built for devices running Android 7.0 Nougat (API 24) through Android 17 (API 37). It combines a Chromium `KeepAliveWebView` runtime with a native Android foreground playback service and an embedded `yt-dlp` plus `FFmpeg` pipeline, allowing continuous screen-off listening, ad skipping, real-time synced `.lrc` karaoke lyrics, local MP3 extraction, Audio FX processing, local Room SQLite listening analytics, and a full-screen `#000000` OLED Ambient & Car Mode without root access or a mandatory Google login.

### Quick Facts

| Specification | Detail |
| :--- | :--- |
| Current Release | `v1.3.5` (`versionCode 11`) |
| Supported Platforms | Android 7.0+ (`minSdk 24`, `targetSdk 34`, `compileSdk 36`) and Android TV |
| Supported ABIs | `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64` |
| Root or Google Account | Not required (Google sign-in is optional for personal playlists) |
| Offline Media Engine | On-device `yt-dlp` and `FFmpeg` extraction to local MP3, `.lrc`, and cover art |
| Storage Directories | `Download/YTMusic2/Downloads/`, `Download/YTMusic2/Lyrics/`, `Download/YTMusic2/Covers/` |
| Telemetry & Privacy | Listening stats, ad savings, and lyrics caches remain 100% local on device |
| License | GNU General Public License v3.0 (`GPL-3.0-only`) |

---

## Screenshots

<table>
  <tr>
    <td width="50%" align="center" valign="top">
      <img src="https://github.com/user-attachments/assets/43f31896-e5ec-453e-b1b0-323195ae4b05" alt="YTMusic 2.0 main player with Compose Control Dock and YTM Shield ad-skip counter" width="260"><br>
      <strong>Main Player &amp; Control Dock</strong><br>
      <sub>YouTube Music WebView player with bottom Control Dock (Download, Lyrics, Offline, Menu) and live YTM Shield ad-skip counter.</sub>
    </td>
    <td width="50%" align="center" valign="top">
      <img src="https://github.com/user-attachments/assets/977d4a1c-e10a-412a-b411-2508731e8763" alt="YTMusic 2.0 real-time synced karaoke lyrics bottom sheet with tap-to-seek" width="260"><br>
      <strong>Synced Karaoke Lyrics</strong><br>
      <sub>Time-synced .lrc lyrics with active line highlight, tap-to-seek timestamps, manual search, and icon-only transport controls.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center" valign="top">
      <img src="https://github.com/user-attachments/assets/59732772-be6a-40bf-bb2d-675d6fca4146" alt="YTMusic 2.0 portrait OLED Ambient Mode with spinning vinyl cover and active lyric spotlight" width="260"><br>
      <strong>OLED Ambient Mode (Portrait)</strong><br>
      <sub>Pure #000000 AMOLED overlay with spinning vinyl artwork, visualizer bars, digital clock, active lyric spotlight, and large controls.</sub>
    </td>
    <td width="50%" align="center" valign="top">
      <img src="https://github.com/user-attachments/assets/4485c2e9-0d86-4131-b8be-33f12dfb74f8" alt="YTMusic 2.0 Audio FX Studio with 5-band Equalizer, Bass Boost, Volume Normalizer, and speed presets" width="260"><br>
      <strong>Audio FX Studio</strong><br>
      <sub>5-band Equalizer (60 Hz to 14 kHz), Bass Boost, Volume Normalizer, and Normal, Nightcore, or Slowed speed presets.</sub>
    </td>
  </tr>
  <tr>
    <td colspan="2" align="center" valign="top">
      <img src="https://github.com/user-attachments/assets/542eac31-98a5-4046-8305-b458e44cecb9" alt="YTMusic 2.0 landscape two-column OLED Ambient and Car Mode" width="580"><br>
      <strong>OLED Ambient &amp; Car Mode (Landscape)</strong><br>
      <sub>Two-column #000000 landscape layout pairing the spinning vinyl and clock on the left with active lyrics and large controls on the right.</sub>
    </td>
  </tr>
</table>

---

## Key Features

<table>
  <tr>
    <td width="50%" valign="top">
      <h3>Background Playback &amp; Ad Skipping</h3>
      <p>Keeps WebView audio running with the screen locked via <code>RENDERER_PRIORITY_IMPORTANT</code>, CPU <code>PARTIAL_WAKE_LOCK</code>, and high-performance Wi-Fi locks, strips ad payloads from <code>/youtubei/v1/player</code> responses, locks streams to 144p in Audio-Only mode, offers 4 audio bitrate tiers, and injects a Previous button into the mobile web mini player.</p>
    </td>
    <td width="50%" valign="top">
      <h3>Synced Karaoke Lyrics</h3>
      <p>Displays time-synced <code>.lrc</code> lyrics anchored to live online or offline playback progress with tap-to-seek, auto-scroll pause on manual scrolling, inline search, offline fallback recovery, and OkHttp-cached lookup across LRCLIB, NetEase, KuGou, and Lyrics.ovh.</p>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>Offline MP3 &amp; Built-in Player</h3>
      <p>Queues sequential background downloads that extract MP3 audio alongside companion <code>.lrc</code> and cover files. The local player supports scrubbing seek bars, shuffle, repeat modes (<code>Off</code>, <code>All</code>, <code>One</code>), and single or batch delete.</p>
    </td>
    <td width="50%" valign="top">
      <h3>Audio FX Studio</h3>
      <p>Applies real-time DSP to both Chromium WebAudio and offline <code>MediaPlayer</code> streams using a 5-band Equalizer (<code>60 Hz</code> to <code>14 kHz</code>), Bass Boost, Volume Normalizer, and speed/pitch sliders with Nightcore (<code>1.12x</code>) and Slowed (<code>0.85x</code>) presets.</p>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>Local Wrapped &amp; Smart Auto-Download</h3>
      <p>Tracks play counts, listening hours, Top 5 songs and artists (7-day and all-time windows), and YTM Shield ad savings in local Room SQLite storage (with automatic one-time migration from earlier versions). Smart Auto-Download triggers on the fourth play in <code>Suggest</code>, <code>Automatic</code>, or <code>Off</code> mode.</p>
    </td>
    <td width="50%" valign="top">
      <h3>OLED Ambient &amp; Car Mode</h3>
      <p>Renders an in-window <code>#000000</code> AMOLED overlay with spinning vinyl artwork, real-time clock, active lyric spotlight, 45-second 9-point burn-in pixel shift, motion pause controls, landscape two-column layout, and oversized Car Mode buttons.</p>
    </td>
  </tr>
</table>

### Detail Summary by Capability

- **Audio quality tiers**: Choose between `Auto` (Adaptive), `Low` (`~50-70 kbps`), `Normal` (`~128 kbps`), and `High` (`~160 kbps`) for both streaming and MP3 downloads.
- **Equalizer and pitch presets**: Select `Flat`, `Bass Boost`, `Vocal`, `Rock`, `Pop`, or `Custom` across `60 Hz`, `230 Hz`, `910 Hz`, `3.6 kHz`, and `14 kHz` bands, or switch playback character with `Normal (1.0x)`, `Nightcore (1.12x)`, and `Slowed / Chill (0.85x)`.
- **Android TV, car, and headset controls**: Hardware media buttons (`MediaSessionCompat` and `MainActivity.dispatchKeyEvent`), automatic pause when headphones disconnect (`ACTION_AUDIO_BECOMING_NOISY`), Sleep Timer presets with live countdown, and high-contrast D-Pad focus rings work out of the box.

---

## How Does YTMusic 2.0 Compare to Official YouTube Music?

YTMusic 2.0 unlocks background playback, local MP3 downloading, synced `.lrc` lyrics, Audio FX presets, and an AMOLED Ambient & Car Mode on free accounts without modifying system partitions or requiring a subscription.

| Capability | Official YouTube Music (Free) | Official YouTube Music (Premium) | YTMusic 2.0 (`v1.3.5`) |
| :--- | :--- | :--- | :--- |
| Screen-off background playback | No | Yes | Yes (Foreground service + WakeLock) |
| Ad-free streaming | No | Yes | Yes (`fetch` sanitization + observer skip) |
| Audio quality selection | Limited | High bitrate unlocked | 4 tiers (`Auto`, `~50-70`, `~128`, `~160 kbps`) |
| Audio-Only data saver | Partial | Partial | Yes (144p video lock + YTM Shield stats) |
| Synced karaoke lyrics (`.lrc`) | Static only | Timed catalog | Yes (Tap-to-seek + 4 providers + local `.lrc`) |
| Offline MP3 downloads | No | Encrypted app cache | Yes (Portable MP3 + cover + `.lrc` files) |
| Local file player & manager | No | In-app cache only | Yes (Seek bar, shuffle, repeat, batch delete) |
| Equalizer, Bass Boost & Nightcore | No | No | Yes (5-band EQ, Normalizer, `1.12x` / `0.85x`) |
| Listening stats & auto-download | No | Yearly cloud recap | Yes (Local Music Wrapped + 4th-play download) |
| OLED Ambient & Car Mode | No | No | Yes (`#000000` AMOLED + 45s burn-in shift) |
| Android TV D-Pad & media keys | Limited | Yes | Yes (`MediaSessionCompat` + focus navigation) |
| Google account required | For playlists | Yes | Optional |
| Pricing and license | Ad-supported | Monthly subscription | Free, `GPL-3.0-only` |

---

## How to Install YTMusic 2.0 on Android

1. Open the [GitHub Releases](https://github.com/bagas39/ytmusic2.0/releases) page on your Android phone, tablet, or Android TV.
2. Download the matching split APK for your device (for example `YTMusic2.0-v1.3.5-arm64-v8a.apk` on modern 64-bit phones, or `YTMusic2.0-v1.3.5-universal.apk` if unsure) and optionally verify it against `SHA256SUMS.txt`.
3. Tap the downloaded APK and grant **Install Unknown Apps** permission to your browser or file manager if requested.
4. Launch YTMusic 2.0, start any track or sign in optionally, and grant notification or storage permissions when saving songs offline.

> [!TIP]
> On OEM skins with aggressive background killers (such as Xiaomi HyperOS, Samsung OneUI, or Transsion HiOS), accept the optional battery optimization exemption prompt inside Settings so foreground playback remains stable overnight.

---

## Architecture and How It Works

YTMusic 2.0 routes WebView and offline playback, extraction workflows, lyrics sessions, DSP audio effects, and local stats through `AppCoordinator` over focused domain modules (`PlaybackSession`, `SyncedLyricsSession`, `OfflineLibraryWorkflow`) and isolated WebView script modules. Persistence, networking, and image loading run asynchronously via Coroutines over Room SQLite (`YtmDatabase`), Jetpack DataStore (`AppPreferencesRepository`), OkHttp + `kotlinx.serialization` (`YtmNetworkClient`), and a shared Coil artwork cache (`SharedArtworkLoader`), while `PlayerUiViewModel` and `PlayerUiStateStore` feed immutable `StateFlow` state to Compose views via `PlayerViewController` and shared `ui/components/`.

```mermaid
flowchart TB
    subgraph Host["Activity & Background Service"]
        Main["MainActivity"]
        Svc["MusicBackgroundService & BackgroundLockController"]
    end

    Coord["AppCoordinator"]
    Main --> Coord
    Svc --> Coord

    subgraph Domain["Domain Sessions & Engines"]
        Play["PlaybackSession"]
        Web["YtmWebManager & 6 JS/CSS Modules"]
        Off["OfflinePlayerManager"]
        Lyr["SyncedLyricsSession & LyricsRepository"]
        Dl["OfflineLibraryWorkflow & SongDownloader"]
        Media["StreamMediaOptimizer & AdSkipObserver"]
        FxStat["AudioFxManager & ListeningStatsManager"]
    end

    subgraph Infra["Persistence, Network & Artwork"]
        Db["Room SQLite (YtmDatabase) & DataStore"]
        Net["YtmNetworkClient (OkHttp, Serialization, Coil)"]
        Art["SharedArtworkLoader"]
    end

    Coord --> Play
    Play --> Web
    Play --> Off
    Coord --> Lyr
    Coord --> Dl
    Coord --> Media
    Coord --> FxStat
    FxStat --> Db
    Lyr --> Net
    Svc --> Art
    Art --> Net

    subgraph UI["Compose UI & Dialogs"]
        Vm["PlayerUiViewModel & PlayerUiStateStore"]
        Ctrl["PlayerViewController"]
        Views["ControlDockView, 5 Sheets & OledAmbientModeOverlay"]
        Comp["ui/components (YtmSheetScaffold, YtmSeekSlider, TvFocus)"]
        Dlg["AppDialogManager"]
    end

    Coord --> Vm
    Vm --> Ctrl
    Ctrl --> Views
    Views --> Comp
    Coord --> Dlg
```

### Core Engineering Mechanisms

1. **Screen-off playback resilience**: `YtmWebManager` sets `WebView.RENDERER_PRIORITY_IMPORTANT` on API 26+, `KeepAliveWebView` suppresses hidden visibility across `onWindowVisibilityChanged`, `dispatchWindowVisibilityChanged`, and `onVisibilityChanged` until teardown, `MainActivity` omits `webView.onPause()` / `webView.pauseTimers()` during background transitions, and `MusicBackgroundService` holds a foreground media notification alongside CPU `PARTIAL_WAKE_LOCK` and `WifiManager.WIFI_MODE_FULL_HIGH_PERF` across transient pauses via a 30-second grace controller (`BackgroundLockController`).
2. **ES5 payload sanitization and offline isolation**: `YtmWebManager` delegates its ES5/Chromium 51 hooks and offline fallback card to dedicated script modules (`YtmAdInterceptionScript`, `YtmOfflineErrorPage`, and sibling modules under `webview/`), stripping `adPlacements`, `playerAds`, and `adSlots` from `/youtubei/v1/player` responses and isolating main-frame network errors (`ERROR_HOST_LOOKUP`, `ERROR_CONNECT`, `ERROR_TIMEOUT`, `ERROR_IO`) with a local retry and offline playback page (`baseUrl = null`).
3. **Host-window AMOLED overlay and shared Coil cache**: Selecting **Ambient & Car Mode** renders `OledAmbientModeOverlay` in an edge-to-edge `ComposeView` layer directly inside `MainActivity` rather than a floating dialog, trapping D-Pad focus cleanly while keeping `KeepAliveWebView` audio uninterrupted across portrait and landscape rotations. Both Ambient Mode and notification metadata share one Coil RAM and disk cache through `SharedArtworkLoader` (`544px`, `Precision.INEXACT`) with off-main-thread local cover keying (`Dispatchers.IO`).

<details>
<summary>Browse full Kotlin source tree (66 files)</summary>

```text
app/src/main/java/com/bagas39/ytmusic2/
├── MainActivity.kt                      # Host activity, window theme, predictive back, and media/TV key dispatch
├── KeepAliveWebView.kt                  # Chromium visibility override and text-selection safeguard
├── MusicBackgroundService.kt            # Foreground service, CPU/Wi-Fi locks, MediaSessionCompat, noisy-audio pause
│
├── ambient/
│   ├── AmbientArtworkLoader.kt          # Suspending Ambient Mode artwork facade backed by SharedArtworkLoader
│   └── AmbientModeModels.kt             # Burn-in 45s 9-point pixel shift calculator and ambient lyric resolver
│
├── artwork/
│   └── SharedArtworkLoader.kt           # Shared Coil RAM/disk artwork pipeline for Notification and Ambient Mode
│
├── audiofx/
│   ├── AudioFxManager.kt                # Equalizer, BassBoost, Normalizer, Nightcore/Slowed controller
│   └── AudioFxModels.kt                 # EQ bands, speed/pitch bounds, and preset models
│
├── coordinator/
│   └── AppCoordinator.kt                # Lifecycle and domain orchestrator connecting Host, Domain, and UI layers
│
├── data/
│   ├── local/
│   │   ├── db/
│   │   │   ├── ListeningStatsDao.kt     # Room DAO for play events, ad skip events, and stats metadata
│   │   │   ├── TrackDao.kt              # Room DAO for unified online/offline track identity and metadata
│   │   │   ├── YtmDatabase.kt           # Room SQLite database (ytmusic_local.db) with exported schemas
│   │   │   └── YtmEntities.kt           # Room entities for tracks, play events, ad events, and meta
│   │   ├── ListeningStatsRoomRepository.kt # Room stats repository with one-time legacy TSV migration
│   │   ├── OfflineTrackMetadataResolver.kt # Async ID3/filename artist & duration resolver cached in Room
│   │   └── TrackIdentity.kt             # Canonical online/offline track identity and matching keys
│   └── preferences/
│       ├── AppPreferencesRepository.kt  # Centralized Jetpack DataStore settings repository + legacy migration
│       └── AppSettings.kt               # Typed DataStore preference keys and immutable AppSettings snapshot
│
├── downloader/
│   ├── DownloadTask.kt                  # FIFO download queue item model
│   ├── OfflineLibraryWorkflow.kt        # Unified download capture, Smart Auto-Download, and offline file actions
│   └── SongDownloader.kt                # yt-dlp and FFmpeg MP3/cover/.lrc extraction pipeline
│
├── lyrics/
│   ├── LrcParser.kt                     # Synchronized [mm:ss.xx] parser and active line index finder
│   ├── LyricLine.kt                     # Lyric line and query result data classes
│   ├── LyricsApiModels.kt               # kotlinx.serialization DTO models and provider endpoint config
│   ├── LyricsMatcher.kt                 # Duration-aware track title and artist similarity matcher
│   ├── LyricsRepository.kt              # OkHttp + kotlinx.serialization multi-provider lyrics client and .lrc cache
│   └── SyncedLyricsSession.kt           # Playback-aware lyrics state machine and offline recovery coordinator
│
├── network/
│   └── YtmNetworkClient.kt              # Shared OkHttp pool, HTTP lyrics cache, Json config, and Coil ImageLoader
│
├── player/
│   ├── AudioQuality.kt                  # Quality tiers (Auto, Low ~50-70, Normal ~128, High ~160 kbps)
│   ├── BackgroundLockController.kt      # 30s grace-period coordinator for CPU WakeLock and Wi-Fi High-Perf lock
│   ├── OfflinePlayerManager.kt          # Local MediaPlayer engine with wake mode, shuffle, repeat, progress ticks
│   ├── PlaybackSession.kt               # Online/offline source arbitration, audio focus, and transport routing
│   └── RepeatMode.kt                    # Repeat state enum (OFF, ALL, ONE)
│
├── stats/
│   ├── ListeningStatsManager.kt         # Playback tracking, ad savings stats, and 4th-play auto-download trigger
│   ├── ListeningStatsModels.kt          # Stats summary, Top 5 rankings, and formatting helpers
│   └── ListeningStatsStore.kt           # In-memory stats snapshot store and legacy TSV parser
│
├── ui/
│   ├── components/
│   │   ├── TvFocusComponents.kt         # Android TV focus tracking modifiers and high-contrast focus borders
│   │   ├── YtmSeekSlider.kt             # Shared seek slider with TV D-Pad Left/Right stepping
│   │   └── YtmSheetScaffold.kt          # Reusable modal bottom sheet scaffold with TV focus and Escape handling
│   ├── dialog/
│   │   └── AppDialogManager.kt          # Native dark dialogs (sleep timer, offline list, batch delete, prompts)
│   ├── theme/
│   │   ├── Color.kt                     # Obsidian Crimson WCAG AA palette tokens
│   │   ├── Theme.kt                     # Material 3 dark theme wrapper, isAndroidTvDevice(), LocalIsAndroidTv
│   │   └── Type.kt                      # Typography tokens
│   └── view/
│       ├── AudioFxStudioSheet.kt        # Audio FX Studio controls for EQ, Bass Boost, Normalizer, Speed/Pitch
│       ├── ControlDockView.kt           # Stateless Jetpack Compose bottom control dock rendered from PlayerUiState
│       ├── ControlMenuSheet.kt          # Unified control sheet (Ambient, Audio FX, Wrapped, Sleep Timer, Quality)
│       ├── LyricsBottomSheet.kt         # Synced karaoke lyrics sheet with tap-to-seek and manual search
│       ├── OledAmbientModeScreen.kt     # Full-screen #000000 Ambient and Car Mode composable overlay
│       ├── PersonalMusicWrappedSheet.kt # Local Wrapped dashboard and Smart Auto-Download mode toggles
│       ├── PlayerUiStateStore.kt        # Single-source-of-truth UI and overlay stack state holder
│       ├── PlayerUiViewModel.kt         # Lifecycle-aware ViewModel exposing StateFlow<PlayerUiState>
│       ├── PlayerViewController.kt      # Thin Compose dock and Ambient overlay host inside MainActivity
│       └── YtmShieldStatsSheet.kt       # YTM Shield telemetry and Audio-Only 144p toggle sheet
│
├── util/
│   ├── FileUtils.kt                     # Public storage folders (Downloads, Lyrics, Covers) and companion cleanup
│   ├── FormatUtils.kt                   # Duration and byte size formatting utilities
│   └── PermissionHelper.kt              # Runtime notifications, storage, and battery exemption helpers
│
└── webview/
    ├── AdSkipObserver.kt                # Ad placement auditor and time/count savings telemetry
    ├── SongMetadata.kt                  # Active track metadata model
    ├── StreamMediaOptimizer.kt          # 144p audio-only mode, visual bars, ES5 quality interceptor
    ├── YtmAdInterceptionScript.kt       # Isolated ES5 fetch/XHR ad payload sanitizer module
    ├── YtmMediaControlScripts.kt        # Isolated ES5 playback progress, seek, and web transport bridges
    ├── YtmOfflineErrorPage.kt           # Isolated dark offline error page HTML generator
    ├── YtmPlaybackWatchdogScript.kt     # Isolated ES5 playback keepalive and stall recovery watchdog
    ├── YtmPromoDismissalScript.kt       # Isolated ES5 WebView modal and upsell promo dismisser
    ├── YtmWebManager.kt                 # WebSettings coordinator, WebViewClient routing, and JS bridge
    └── YtmWebStyleScripts.kt            # Isolated Chromium 51 CSS layout and mini-player injection scripts
```

</details>

---

## Building from Source

Requirements:
- JDK 17, 21, or 22 configured in `JAVA_HOME`
- Android SDK with `compileSdk = 36`, `targetSdk = 34`, `minSdk = 24`

Windows PowerShell commands:

```powershell
# Set Java runtime path
$env:JAVA_HOME = "C:\Program Files\Java\jdk-22"

# Run JVM unit tests
.\gradlew.bat testDebugUnitTest

# Build debug APK
.\gradlew.bat assembleDebug

# Build release APK
.\gradlew.bat assembleRelease
```

APK outputs:
- Debug: `app/build/outputs/apk/debug/app-debug.apk`
- Release: `app/build/outputs/apk/release/app-release-unsigned.apk` (or signed via your keystore configuration)

---

## Frequently Asked Questions

### Does YTMusic 2.0 require root access or a Google account?

No. Background playback, ad skipping, synced `.lrc` lyrics, Audio FX presets, local Music Wrapped stats, OLED Ambient & Car Mode, and MP3 downloading all work without root permissions or signing in. Google account sign-in is optional if you want to load your personal playlists.

### How does YTMusic 2.0 keep playing YouTube Music with the screen off?

`YtmWebManager` sets `WebView.RENDERER_PRIORITY_IMPORTANT` on Android 8.0+ so the OS does not freeze Chromium when the display locks, `KeepAliveWebView` suppresses hidden visibility callbacks, and `MusicBackgroundService` anchors the process with a foreground media notification alongside both a partial CPU wake lock (`PARTIAL_WAKE_LOCK`) and a high-performance Wi-Fi lock (`WIFI_MODE_FULL_HIGH_PERF`) managed through a 30-second grace period (`BackgroundLockController`).

### Where are downloaded MP3 files, synced lyrics, and cover art stored?

Downloaded audio files are written to `Download/YTMusic2/Downloads/`, synced `.lrc` lyrics to `Download/YTMusic2/Lyrics/`, and companion album covers to `Download/YTMusic2/Covers/`. Deleting a track inside the app deletes its companion lyric and cover files together.

### Does YTMusic 2.0 work on Android TV and in a car?

Yes. All Compose sheets and docks include D-Pad and keyboard focus rings (`MainActivity.dispatchKeyEvent`), hardware media keys map through `MediaSessionCompat`, and Ambient & Car Mode provides an enlarged high-contrast layout with automatic landscape two-column reflow.

### Does YTMusic 2.0 collect or upload my listening history?

No. Play counts, Top 5 tracks, artists, and YTM Shield ad-skip counters are stored 100% locally on your device in a Room SQLite database (`ytmusic_local.db`) with preferences persisted in Jetpack DataStore, and can be wiped anytime from the Music Wrapped sheet.

### How does Smart Auto-Download decide when to save a song offline?

Smart Auto-Download counts repeated listens of online tracks and activates on the fourth play (after more than three listens). Depending on your selection in Music Wrapped (`Suggest`, `Automatic`, or `Off`), it either prompts you to download or queues the MP3 and `.lrc` extraction automatically.

### Which audio quality tiers and Audio FX controls are included?

YTMusic 2.0 supports `Auto` (Adaptive), `Low` (`~50-70 kbps`), `Normal` (`~128 kbps`), and `High` (`~160 kbps`) bitrate modes alongside a 5-band Equalizer (`60 Hz` to `14 kHz`), Bass Boost, Volume Normalizer, and speed/pitch presets (`Normal 1.0x`, `Nightcore 1.12x`, and `Slowed / Chill 0.85x`).

---

## License

YTMusic 2.0 is free software licensed under the **GNU General Public License v3.0** (`GPL-3.0-only`). Read the complete legal text in [LICENSE](LICENSE).

| Category | Terms under GNU GPL v3.0 |
| :--- | :--- |
| Permissions | Commercial use, private use, source modification, distribution, and patent grant from contributors |
| Conditions | Must release modified source code and derivatives under `GPL-3.0`, preserve copyright/license notices, and state changes |
| Limitations | Distributed without any warranty (`AS IS`) and without contributor liability for damages |

### Third-Party Components

Because YTMusic 2.0 embeds GPL-3.0 copyleft libraries (`youtubedl-android` and GPL-3.0 builds of `FFmpeg`), the entire application source repository is distributed under `GPL-3.0-only` in compliance with those terms.

| Component | Source | License | Role in YTMusic 2.0 |
| :--- | :--- | :--- | :--- |
| `youtubedl-android` | [junkfood02/youtubedl-android](https://github.com/junkfood02/youtubedl-android) | GPL-3.0 | Embedded Android Python runtime and wrapper for media extraction |
| `yt-dlp` | [yt-dlp/yt-dlp](https://github.com/yt-dlp/yt-dlp) | The Unlicense (Public Domain) | Stream URL and metadata extractor invoked on device |
| `ffmpeg-android-audio` | [bagas39/ffmpeg-android-audio](https://github.com/bagas39/ffmpeg-android-audio) | GPL-3.0-only | Audio-only FFmpeg 7.1.1 and LAME 3.100 16 KB aligned native binaries for MP3 conversion and artwork embedding |

---

## Disclaimer

YTMusic 2.0 is an independent open-source project built for personal listening and technical study. It is not affiliated with, endorsed by, or sponsored by YouTube or Google LLC. All product names and trademarks belong to their respective owners.
