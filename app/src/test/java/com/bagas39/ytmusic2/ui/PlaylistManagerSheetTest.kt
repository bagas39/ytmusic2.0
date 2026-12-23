package com.bagas39.ytmusic2.ui

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.bagas39.ytmusic2.audiofx.AudioFxState
import com.bagas39.ytmusic2.data.local.db.PlaylistTrackEntity
import com.bagas39.ytmusic2.data.local.db.PlaylistWithCount
import com.bagas39.ytmusic2.player.AudioQuality
import com.bagas39.ytmusic2.player.RepeatMode
import com.bagas39.ytmusic2.playlist.HybridQueueState
import com.bagas39.ytmusic2.ui.theme.YtmTheme
import com.bagas39.ytmusic2.ui.theme.isAndroidTvDevice
import com.bagas39.ytmusic2.ui.view.ActiveTrackSummary
import com.bagas39.ytmusic2.ui.view.ControlMenuSheet
import com.bagas39.ytmusic2.ui.view.PlaylistManagerSheet
import com.bagas39.ytmusic2.ui.view.PlaylistSheetUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class PlaylistManagerSheetTest {

    private val composeRule = createComposeRule()

    // AndroidManifest marks touchscreen optional for TV compatibility, so Robolectric needs
    // explicit phone hardware features to exercise the non-TV focus-free path deterministically.
    private val phoneEnvironmentRule = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                val context = ApplicationProvider.getApplicationContext<Context>()
                val pm = context.packageManager
                val shadowPm = Shadows.shadowOf(pm)
                val hadLeanback = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
                val hadTouchscreen = pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
                shadowPm.setSystemFeature(PackageManager.FEATURE_LEANBACK, false)
                shadowPm.setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, true)
                InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
                try {
                    base.evaluate()
                } finally {
                    shadowPm.setSystemFeature(PackageManager.FEATURE_LEANBACK, hadLeanback)
                    shadowPm.setSystemFeature(PackageManager.FEATURE_TOUCHSCREEN, hadTouchscreen)
                }
            }
        }
    }

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(phoneEnvironmentRule).around(composeRule)

    private val samplePlaylist = PlaylistWithCount(
        playlistId = "pl-1",
        name = "Mix Harian",
        normalizedName = "mix harian",
        description = "Campuran online dan offline",
        createdAtMs = 1_000L,
        updatedAtMs = 2_000L,
        trackCount = 2
    )

    private val sampleTracks = listOf(
        PlaylistTrackEntity(
            entryId = 10L,
            playlistId = "pl-1",
            trackId = "t-10",
            canonicalKey = "muse::hysteria",
            sourceType = PlaylistTrackEntity.SOURCE_ONLINE,
            title = "Hysteria",
            artist = "Muse",
            videoId = "3dm_5qWWDV8",
            durationMs = 227_000L,
            sortOrder = 0
        ),
        PlaylistTrackEntity(
            entryId = 11L,
            playlistId = "pl-1",
            trackId = "t-11",
            canonicalKey = "hindia::evaluasi",
            sourceType = PlaylistTrackEntity.SOURCE_OFFLINE,
            title = "Evaluasi",
            artist = "Hindia",
            localFilePath = "/storage/emulated/0/Music/Hindia - Evaluasi.mp3",
            durationMs = 195_000L,
            sortOrder = 1
        )
    )

    @Test
    fun playlistManagerSheet_listView_hasNoAutoFocusAndTriggersBackupAndQueueCallbacks() {
        var playedPair: Pair<String, Int>? = null
        var addedToId: String? = null
        var exportJsonCalled = false
        var importJsonCalled = false
        var exportM3uTarget: String? = "unset"
        var importM3uCalled = false
        var shuffleToggled = false
        var repeatCycled = false
        var queueStopped = false

        val uiState = PlaylistSheetUiState(
            playlists = listOf(samplePlaylist),
            selectedPlaylistId = null,
            hybridQueueState = HybridQueueState(
                isActive = true,
                playlistId = "pl-1",
                playlistName = "Mix Harian",
                items = sampleTracks,
                currentIndex = 0,
                isShuffle = true,
                repeatMode = RepeatMode.ALL
            ),
            activeTrack = ActiveTrackSummary(
                title = "Starlight",
                artist = "Muse",
                isOffline = false,
                videoId = "Pgum6OT_VH8"
            )
        )

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            YtmTheme {
                PlaylistManagerSheet(
                    visible = true,
                    state = uiState,
                    onDismiss = {},
                    onSelectPlaylist = {},
                    onCreatePlaylist = { _, _ -> },
                    onRenamePlaylist = { _, _, _ -> },
                    onDeletePlaylist = {},
                    onPlayPlaylist = { id, idx -> playedPair = id to idx },
                    onAddActiveTrackToPlaylist = { id -> addedToId = id },
                    onMoveTrackUp = { _, _ -> },
                    onMoveTrackDown = { _, _ -> },
                    onRemoveTrack = { _, _ -> },
                    onHybridToggleShuffle = { shuffleToggled = true },
                    onHybridCycleRepeat = { repeatCycled = true },
                    onHybridStopQueue = { queueStopped = true },
                    onExportJson = { exportJsonCalled = true },
                    onImportJson = { importJsonCalled = true },
                    onExportM3u = { id -> exportM3uTarget = id },
                    onImportM3u = { importM3uCalled = true }
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()

        assertFalse(ApplicationProvider.getApplicationContext<Context>().isAndroidTvDevice())
        composeRule.onNodeWithText("Playlist Campuran").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Tutup pengelola playlist").assertIsNotFocused()
        composeRule.onNodeWithText("Antrean Aktif: Mix Harian").assertIsDisplayed()
        composeRule.onNodeWithText("Starlight · Muse").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Putar playlist Mix Harian").performClick()
        assertEquals("pl-1" to 0, playedPair)

        composeRule.onNodeWithContentDescription("Tambah lagu aktif ke Mix Harian").performClick()
        assertEquals("pl-1", addedToId)

        composeRule.onNodeWithContentDescription("Ubah mode acak antrean campuran").performClick()
        composeRule.onNodeWithContentDescription("Ubah mode ulang antrean campuran").performClick()
        composeRule.onNodeWithContentDescription("Hentikan antrean playlist campuran").performClick()
        assertTrue(shuffleToggled)
        assertTrue(repeatCycled)
        assertTrue(queueStopped)

        composeRule.onNodeWithContentDescription("Ekspor backup JSON").performClick()
        composeRule.onNodeWithContentDescription("Impor backup JSON").performClick()
        composeRule.onNodeWithContentDescription("Ekspor semua playlist ke M3U").performClick()
        composeRule.onNodeWithContentDescription("Impor playlist dari M3U").performClick()
        assertTrue(exportJsonCalled)
        assertTrue(importJsonCalled)
        assertEquals(null, exportM3uTarget)
        assertTrue(importM3uCalled)
    }

    @Test
    fun playlistManagerSheet_detailView_showsMixedBadgesAndReorderControls() {
        var movedUpEntry: Long? = null
        var movedDownEntry: Long? = null
        var removedEntry: Long? = null
        var playedFromIndex: Int? = null

        val uiState = PlaylistSheetUiState(
            playlists = listOf(samplePlaylist),
            selectedPlaylistId = "pl-1",
            selectedPlaylistTracks = sampleTracks
        )

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            YtmTheme {
                PlaylistManagerSheet(
                    visible = true,
                    state = uiState,
                    onDismiss = {},
                    onSelectPlaylist = {},
                    onCreatePlaylist = { _, _ -> },
                    onRenamePlaylist = { _, _, _ -> },
                    onDeletePlaylist = {},
                    onPlayPlaylist = { _, idx -> playedFromIndex = idx },
                    onAddActiveTrackToPlaylist = {},
                    onMoveTrackUp = { _, id -> movedUpEntry = id },
                    onMoveTrackDown = { _, id -> movedDownEntry = id },
                    onRemoveTrack = { _, id -> removedEntry = id },
                    onHybridToggleShuffle = {},
                    onHybridCycleRepeat = {},
                    onHybridStopQueue = {},
                    onExportJson = {},
                    onImportJson = {},
                    onExportM3u = {},
                    onImportM3u = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("ONLINE").assertIsDisplayed()
        composeRule.onNodeWithText("OFFLINE").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Geser naik Hysteria").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Geser turun Evaluasi").assertIsNotEnabled()

        composeRule.onNodeWithContentDescription("Geser turun Hysteria").performClick()
        assertEquals(10L, movedDownEntry)

        composeRule.onNodeWithContentDescription("Geser naik Evaluasi").performClick()
        assertEquals(11L, movedUpEntry)

        composeRule.onNodeWithContentDescription("Hapus lagu Evaluasi dari playlist").performClick()
        assertEquals(11L, removedEntry)

        composeRule.onNodeWithContentDescription("Evaluasi, Offline").performClick()
        assertEquals(1, playedFromIndex)
    }

    @Test
    fun controlMenuSheet_withPlaylistCallback_rendersPlaylistEntries() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            YtmTheme {
                ControlMenuSheet(
                    visible = true,
                    audioFxState = AudioFxState(),
                    wrappedSummary = sampleWrappedSummary(),
                    sleepTimerRemainingMs = 0L,
                    audioQuality = AudioQuality.AUTO,
                    playlistSummary = "2 playlist campuran online & offline",
                    onDismiss = {},
                    onOpenAmbientMode = {},
                    onOpenAudioFx = {},
                    onOpenWrapped = {},
                    onOpenSleepTimer = {},
                    onAudioQualitySelected = {},
                    onOpenPlaylists = {},
                    onAddCurrentTrackToPlaylist = {}
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()

        assertFalse(ApplicationProvider.getApplicationContext<Context>().isAndroidTvDevice())
        composeRule.onNodeWithText("Playlist Campuran").assertIsDisplayed()
        composeRule.onNodeWithText("2 playlist campuran online & offline").assertIsDisplayed()
        composeRule.onNodeWithText("Tambah Lagu Aktif ke Playlist").assertIsDisplayed()
    }
}
