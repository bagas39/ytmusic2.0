package com.bagas39.ytmusic2.ui

import android.content.Context
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.bagas39.ytmusic2.R
import com.bagas39.ytmusic2.audiofx.AudioFxState
import com.bagas39.ytmusic2.audiofx.EqualizerPreset
import com.bagas39.ytmusic2.audiofx.SpeedPreset
import com.bagas39.ytmusic2.lyrics.LyricLine
import com.bagas39.ytmusic2.lyrics.LyricsResult
import com.bagas39.ytmusic2.player.AudioQuality
import com.bagas39.ytmusic2.player.RepeatMode
import com.bagas39.ytmusic2.stats.ArtistStatEntry
import com.bagas39.ytmusic2.stats.ListeningStatsSummary
import com.bagas39.ytmusic2.stats.SmartAutoDownloadMode
import com.bagas39.ytmusic2.stats.StatsTimeWindow
import com.bagas39.ytmusic2.stats.TrackStatEntry
import com.bagas39.ytmusic2.ui.theme.YtmTheme
import com.bagas39.ytmusic2.ui.view.AudioFxStudioSheet
import com.bagas39.ytmusic2.ui.view.ControlMenuSheet
import com.bagas39.ytmusic2.ui.view.KaraokeLyricsBottomSheet
import com.bagas39.ytmusic2.ui.view.LyricsUiState
import com.bagas39.ytmusic2.ui.view.OledAmbientModeOverlay
import com.bagas39.ytmusic2.ui.view.PersonalMusicWrappedSheet
import com.bagas39.ytmusic2.ui.view.PlayerViewController
import com.bagas39.ytmusic2.ui.view.YtmShieldStatsSheet
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal fun sampleWrappedSummary(): ListeningStatsSummary {
    return ListeningStatsSummary(
        window = StatsTimeWindow.LAST_7_DAYS,
        totalListenMs = 5_400_000L,
        totalPlays = 24,
        uniqueTracksCount = 12,
        uniqueArtistsCount = 6,
        topTracks = listOf(
            TrackStatEntry(
                trackKey = "lagu senja|hindia",
                title = "Lagu Senja",
                artist = "Hindia",
                playCount = 9,
                totalListenMs = 2_100_000L
            ),
            TrackStatEntry(
                trackKey = "eval|hindia",
                title = "Evaluasi",
                artist = "Hindia",
                playCount = 6,
                totalListenMs = 1_400_000L
            )
        ),
        topArtists = listOf(
            ArtistStatEntry(
                artistKey = "hindia",
                artist = "Hindia",
                playCount = 15,
                totalListenMs = 3_500_000L,
                uniqueTrackCount = 2
            )
        ),
        adsSkipped = 14,
        adSecondsSaved = 210,
        allTimeTotalListenMs = 18_000_000L,
        allTimeTotalPlays = 80,
        allTimeAdsSkipped = 42,
        allTimeAdSecondsSaved = 630,
        smartAutoDownloadMode = SmartAutoDownloadMode.SUGGEST,
        smartAutoDownloadThreshold = 4
    )
}

internal fun sampleLyricsResult(): LyricsResult {
    val lines = listOf(
        LyricLine(0L, "Langit sore mulai meredup"),
        LyricLine(12_000L, "Kita berjalan tanpa ragu"),
        LyricLine(24_000L, "Nada pelan mengalun di kepala")
    )
    return LyricsResult(
        title = "Evaluasi",
        artist = "Hindia",
        isSynced = true,
        lines = lines,
        rawLrc = "[00:00.00]Langit sore mulai meredup\n[00:12.00]Kita berjalan tanpa ragu\n[00:24.00]Nada pelan mengalun di kepala"
    )
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class UiRegressionAndSnapshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val snapshotOptions = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.02f)
    )

    @Test
    fun controlMenuSheet_phone_hasNoAutoFocusAndMatchesSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            YtmTheme {
                ControlMenuSheet(
                    visible = true,
                    audioFxState = AudioFxState(equalizerPreset = EqualizerPreset.POP),
                    wrappedSummary = sampleWrappedSummary(),
                    sleepTimerRemainingMs = 600_000L,
                    audioQuality = AudioQuality.HIGH,
                    showAllFilesAccessOption = false,
                    onDismiss = {},
                    onOpenAmbientMode = {},
                    onOpenAudioFx = {},
                    onOpenWrapped = {},
                    onOpenSleepTimer = {},
                    onAudioQualitySelected = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Menu & Pengaturan").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Tutup menu pengaturan").assertIsNotFocused()
        composeRule.onNodeWithContentDescription("${AudioQuality.HIGH.displayName}, ${AudioQuality.HIGH.bitrateLabel}")
            .assertIsSelected()

        composeRule.onAllNodes(isRoot()).onLast().captureRoboImage(
            filePath = "src/test/snapshots/images/control_menu_phone.png",
            roborazziOptions = snapshotOptions
        )
    }

    @Test
    fun audioFxStudioSheet_phone_hasNoAutoFocusAndMatchesSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            YtmTheme {
                AudioFxStudioSheet(
                    visible = true,
                    state = AudioFxState(
                        speedPreset = SpeedPreset.NIGHTCORE,
                        customSpeed = 1.12f,
                        customPitch = 1.12f,
                        bassBoostStrength = 350,
                        equalizerPreset = EqualizerPreset.BASS_BOOST,
                        volumeNormalizerEnabled = true
                    ),
                    onDismiss = {},
                    onSelectSpeedPreset = {},
                    onBassBoostChanged = {},
                    onSelectEqualizerPreset = {},
                    onEqualizerBandChanged = { _, _ -> },
                    onVolumeNormalizerToggled = {},
                    onResetAll = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Audio FX Studio").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Tutup Audio FX Studio").assertIsNotFocused()

        composeRule.onAllNodes(isRoot()).onLast().captureRoboImage(
            filePath = "src/test/snapshots/images/audio_fx_phone.png",
            roborazziOptions = snapshotOptions
        )
    }

    @Test
    fun lyricsBottomSheet_phone_usesIconTransportAndNoAutoFocus() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            YtmTheme {
                KaraokeLyricsBottomSheet(
                    visible = true,
                    uiState = LyricsUiState.Ready(
                        result = sampleLyricsResult(),
                        isOfflineMode = false,
                        isSavedLocally = false
                    ),
                    trackTitle = "Evaluasi",
                    trackArtist = "Hindia",
                    currentPositionMs = 15_000L,
                    durationMs = 180_000L,
                    isPlaying = true,
                    onDismiss = {},
                    onRetry = {},
                    onManualSearch = { _, _ -> },
                    onSeekTo = {},
                    onPrevious = {},
                    onPlayPause = {},
                    onNext = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("Tutup panel lirik").assertIsNotFocused()
        composeRule.onNodeWithText("Prev").assertDoesNotExist()
        composeRule.onNodeWithText("Next").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Lagu sebelumnya").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Jeda pemutaran").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Lagu berikutnya").assertIsDisplayed()

        composeRule.onAllNodes(isRoot()).onLast().captureRoboImage(
            filePath = "src/test/snapshots/images/lyrics_synced_playing_phone.png",
            roborazziOptions = snapshotOptions
        )
    }

    @Test
    fun oledAmbientMode_phone_playingSnapshotAndNoAutoFocus() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            YtmTheme {
                OledAmbientModeOverlay(
                    visible = true,
                    trackTitle = "Evaluasi",
                    trackArtist = "Hindia",
                    artworkSource = "",
                    isOfflineMode = false,
                    isPlaying = true,
                    currentPositionMs = 15_000L,
                    durationMs = 180_000L,
                    lyricsUiState = LyricsUiState.Ready(
                        result = sampleLyricsResult(),
                        isOfflineMode = false,
                        isSavedLocally = false
                    ),
                    onDismiss = {},
                    onPrevious = {},
                    onPlayPause = {},
                    onNext = {},
                    onSeekTo = {},
                    onRetryLyrics = {},
                    clockProvider = { "20:30" to "Sel, 8 Des" }
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("Jeda pemutaran").assertIsNotFocused()
        composeRule.onNodeWithText("20:30").assertIsDisplayed()

        composeRule.onAllNodes(isRoot()).onLast().captureRoboImage(
            filePath = "src/test/snapshots/images/ambient_playing_phone.png",
            roborazziOptions = snapshotOptions
        )
    }

    @Test
    fun oledAmbientMode_phone_pausedSnapshotAndNoAutoFocus() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            YtmTheme {
                OledAmbientModeOverlay(
                    visible = true,
                    trackTitle = "Evaluasi",
                    trackArtist = "Hindia",
                    artworkSource = "",
                    isOfflineMode = true,
                    isPlaying = false,
                    currentPositionMs = 15_000L,
                    durationMs = 180_000L,
                    lyricsUiState = LyricsUiState.Ready(
                        result = sampleLyricsResult(),
                        isOfflineMode = true,
                        isSavedLocally = true
                    ),
                    onDismiss = {},
                    onPrevious = {},
                    onPlayPause = {},
                    onNext = {},
                    onSeekTo = {},
                    onRetryLyrics = {},
                    clockProvider = { "20:30" to "Sel, 8 Des" }
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("Putar lagu").assertIsNotFocused()

        composeRule.onAllNodes(isRoot()).onLast().captureRoboImage(
            filePath = "src/test/snapshots/images/ambient_paused_phone.png",
            roborazziOptions = snapshotOptions
        )
    }

    @Test
    fun ytmShieldStatsSheet_phone_hasNoAutoFocusAndMatchesSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            YtmTheme {
                YtmShieldStatsSheet(
                    visible = true,
                    totalAdsSkipped = 14,
                    totalSecondsSaved = 210,
                    formattedSavedTime = "3m 30d",
                    dataSaverEnabled = true,
                    onDismiss = {},
                    onDataSaverToggled = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("YTM Shield").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Tutup panel YTM Shield").assertIsNotFocused()

        composeRule.onAllNodes(isRoot()).onLast().captureRoboImage(
            filePath = "src/test/snapshots/images/shield_stats_phone.png",
            roborazziOptions = snapshotOptions
        )
    }

    @Test
    fun personalMusicWrappedSheet_phone_hasNoAutoFocusAndMatchesSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            YtmTheme {
                PersonalMusicWrappedSheet(
                    visible = true,
                    summary = sampleWrappedSummary(),
                    onDismiss = {},
                    onSelectWindow = {},
                    onSelectSmartAutoDownloadMode = {},
                    onClearHistoryClicked = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Music Wrapped").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Tutup panel Music Wrapped").assertIsNotFocused()

        composeRule.onAllNodes(isRoot()).onLast().captureRoboImage(
            filePath = "src/test/snapshots/images/wrapped_phone.png",
            roborazziOptions = snapshotOptions
        )
    }

    @Test
    fun controlDockOffline_phone_usesIconTransportNoAutoFocusAndMatchesSnapshot() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = FrameLayout(context).apply {
            addView(ComposeView(context).apply { id = R.id.composeControlDock })
        }
        val controller = PlayerViewController(root).apply {
            showOfflinePlayer("Hindia - Evaluasi.mp3", 180_000)
            updateProgress(45_000)
            updatePlayPauseButton(true)
            updatePlaybackModes(isShuffle = true, repeatMode = RepeatMode.ALL)
            setOfflineHasLocalLyrics(true)
            setInitialAdStats(14, 210)
        }

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            YtmTheme {
                controller.YtmModernControlDock()
            }
        }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Pemutar Offline").assertIsDisplayed()
        composeRule.onNodeWithText("Hindia - Evaluasi.mp3").assertIsDisplayed()
        composeRule.onNodeWithText("Acak: Aktif").assertIsDisplayed()
        composeRule.onNodeWithText("Ulang Semua").assertIsDisplayed()
        composeRule.onNodeWithText("Prev").assertDoesNotExist()
        composeRule.onNodeWithText("Next").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Lagu sebelumnya").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Jeda pemutaran").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Lagu berikutnya").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Tutup pemutar offline").assertIsNotFocused()

        composeRule.onAllNodes(isRoot()).onLast().captureRoboImage(
            filePath = "src/test/snapshots/images/control_dock_offline_phone.png",
            roborazziOptions = snapshotOptions
        )
    }
}
