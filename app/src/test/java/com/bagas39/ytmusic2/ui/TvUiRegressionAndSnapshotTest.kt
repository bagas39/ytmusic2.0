package com.bagas39.ytmusic2.ui

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.bagas39.ytmusic2.audiofx.AudioFxState
import com.bagas39.ytmusic2.audiofx.EqualizerPreset
import com.bagas39.ytmusic2.player.AudioQuality
import com.bagas39.ytmusic2.ui.theme.YtmTheme
import com.bagas39.ytmusic2.ui.view.ControlMenuSheet
import com.bagas39.ytmusic2.ui.view.LyricsUiState
import com.bagas39.ytmusic2.ui.view.OledAmbientModeOverlay
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-television-xhdpi-notouch")
class TvUiRegressionAndSnapshotTest {

    private val composeRule = createComposeRule()

    private val tvEnvironmentRule = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                val context = ApplicationProvider.getApplicationContext<Context>()
                val shadowPm = Shadows.shadowOf(context.packageManager)
                shadowPm.setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
                shadowPm.setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, false)
                InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
                try {
                    base.evaluate()
                } finally {
                    shadowPm.setSystemFeature(PackageManager.FEATURE_LEANBACK, false)
                    shadowPm.setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
                    InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
                }
            }
        }
    }

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(tvEnvironmentRule).around(composeRule)

    private val snapshotOptions = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.02f)
    )

    @Test
    fun controlMenuSheet_androidTv_autoFocusesCloseButtonAndMatchesSnapshot() {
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
        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Menu & Pengaturan").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Tutup menu pengaturan").assertIsFocused()

        composeRule.onAllNodes(isRoot()).onLast().captureRoboImage(
            filePath = "src/test/snapshots/images/control_menu_tv.png",
            roborazziOptions = snapshotOptions
        )
    }

    @Test
    fun oledAmbientMode_androidTv_autoFocusesPlayButtonAndMatchesSnapshot() {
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
        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("20:30").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Jeda pemutaran").assertIsFocused()

        composeRule.onAllNodes(isRoot()).onLast().captureRoboImage(
            filePath = "src/test/snapshots/images/ambient_playing_tv.png",
            roborazziOptions = snapshotOptions
        )
    }
}
