package com.bagas39.ytmusic2.ui.view

import com.bagas39.ytmusic2.audiofx.AudioFxState
import com.bagas39.ytmusic2.audiofx.SpeedPreset
import com.bagas39.ytmusic2.player.AudioQuality
import com.bagas39.ytmusic2.player.RepeatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerUiStateStoreTest {

    @Test
    fun initialState_hasExpectedDefaults() {
        val state = PlayerUiStateStore().state

        assertFalse(state.offlineVisible)
        assertEquals("Memutar File Offline", state.offlineTitle)
        assertEquals(0, state.offlineCurrentMs)
        assertEquals(1000, state.offlineTotalMs)
        assertEquals(0f, state.sliderDragValue)
        assertFalse(state.isDraggingSlider)
        assertFalse(state.offlineIsPlaying)
        assertTrue(state.isDockExpanded)
        assertEquals(PlayerOverlay.NONE, state.activeOverlay)
        assertEquals(AudioQuality.AUTO, state.audioQuality)
        assertFalse(state.isAnyOverlayVisible)
        assertFalse(state.isAnyLyricsSurfaceVisible)
        assertFalse(state.isTransportPlaying)
    }

    @Test
    fun showOverlay_isMutuallyExclusiveAcrossAllSheetsAndAmbientMode() {
        val store = PlayerUiStateStore()

        store.showOverlay(PlayerOverlay.CONTROL_MENU)
        assertTrue(store.state.isControlMenuSheetVisible)
        assertFalse(store.state.isAmbientModeVisible)
        assertFalse(store.state.isAnyLyricsSurfaceVisible)

        store.showOverlay(PlayerOverlay.LYRICS)
        assertFalse(store.state.isControlMenuSheetVisible)
        assertTrue(store.state.isLyricsSheetVisible)
        assertTrue(store.state.isAnyLyricsSurfaceVisible)

        store.showOverlay(PlayerOverlay.AMBIENT_MODE)
        assertFalse(store.state.isLyricsSheetVisible)
        assertTrue(store.state.isAmbientModeVisible)
        assertTrue(store.state.isAnyLyricsSurfaceVisible)
        assertTrue(store.state.isAnyOverlayVisible)
    }

    @Test
    fun hideOverlay_onlyClearsMatchingOverlayAndIgnoresStaleSiblingDismiss() {
        val store = PlayerUiStateStore()
        store.showOverlay(PlayerOverlay.AUDIO_FX)

        // Simulasi callback dismiss telat dari sheet sebelumnya saat overlay lain sudah aktif
        store.hideOverlay(PlayerOverlay.CONTROL_MENU)
        assertEquals(PlayerOverlay.AUDIO_FX, store.state.activeOverlay)

        store.hideOverlay(PlayerOverlay.AUDIO_FX)
        assertEquals(PlayerOverlay.NONE, store.state.activeOverlay)
        assertFalse(store.state.isAnyOverlayVisible)
    }

    @Test
    fun dismissTopOverlay_clearsActiveOverlayAndReturnsTrueOtherwiseFalse() {
        val store = PlayerUiStateStore()
        assertFalse(store.dismissTopOverlay())

        store.showOverlay(PlayerOverlay.WRAPPED)
        assertTrue(store.dismissTopOverlay())
        assertEquals(PlayerOverlay.NONE, store.state.activeOverlay)
        assertFalse(store.dismissTopOverlay())
    }

    @Test
    fun showOfflinePlayer_setsPlayingTrueClampsDurationExpandsDockAndResetsDrag() {
        val store = PlayerUiStateStore()
        store.setDockExpanded(false)
        store.beginOrUpdateSliderDrag(9_500f)

        store.showOfflinePlayer(title = "Hindia - Evaluasi.mp3", durationMs = 0)
        assertEquals(1000, store.state.offlineTotalMs)
        assertTrue(store.state.offlineVisible)
        assertTrue(store.state.offlineIsPlaying)
        assertTrue(store.state.isTransportPlaying)
        assertTrue(store.state.isDockExpanded)
        assertFalse(store.state.isDraggingSlider)
        assertEquals(0, store.state.offlineCurrentMs)
        assertEquals(0f, store.state.sliderDragValue)

        store.showOfflinePlayer(title = "Tulus - Monokrom.mp3", durationMs = 180_000)
        assertEquals("Tulus - Monokrom.mp3", store.state.offlineTitle)
        assertEquals(180_000, store.state.offlineTotalMs)
    }

    @Test
    fun hideOfflinePlayer_clearsVisibilityDragAndOfflinePlayingFlag() {
        val store = PlayerUiStateStore()
        store.showOfflinePlayer("Lagu.mp3", 120_000)
        store.beginOrUpdateSliderDrag(40_000f)

        store.hideOfflinePlayer()

        assertFalse(store.state.offlineVisible)
        assertFalse(store.state.isDraggingSlider)
        assertFalse(store.state.offlineIsPlaying)
    }

    @Test
    fun updateOfflinePlaying_togglesTransportPlayingWithoutStringComparison() {
        val store = PlayerUiStateStore()
        store.showOfflinePlayer("Lagu.mp3", 120_000)
        assertTrue(store.state.isTransportPlaying)

        store.updateOfflinePlaying(false)
        assertFalse(store.state.offlineIsPlaying)
        assertFalse(store.state.isTransportPlaying)

        store.updateOfflinePlaying(true)
        assertTrue(store.state.offlineIsPlaying)
        assertTrue(store.state.isTransportPlaying)
    }

    @Test
    fun isTransportPlaying_usesOfflineFlagWhenOfflineVisibleAndLyricsFlagWhenOnline() {
        val store = PlayerUiStateStore()
        store.updateLyricsTrackMeta(
            title = "Online",
            artist = "Artist",
            isPlaying = true,
            positionMs = 10_000L,
            durationMs = 200_000L,
            artworkSource = "",
            isOfflineMode = false
        )
        assertTrue(store.state.isTransportPlaying)

        // Saat offline terlihat, isTransportPlaying mengikuti status offline meskipun lirik online sempat true
        store.showOfflinePlayer("Offline.mp3", 90_000)
        store.updateOfflinePlaying(false)
        assertFalse(store.state.isTransportPlaying)

        store.hideOfflinePlayer()
        assertTrue(store.state.isTransportPlaying)
    }

    @Test
    fun sliderDrag_beginUpdateFinishCommitsTargetAndIgnoresRedundantFinish() {
        val store = PlayerUiStateStore()
        store.showOfflinePlayer("Lagu.mp3", 100_000)

        assertTrue(store.beginOrUpdateSliderDrag(25_000f))
        assertFalse(store.beginOrUpdateSliderDrag(32_500f))
        assertEquals(32_500, store.state.displayOfflinePositionMs)

        assertEquals(32_500, store.finishSliderDrag())
        assertEquals(32_500, store.state.offlineCurrentMs)
        assertFalse(store.state.isDraggingSlider)
        assertNull(store.finishSliderDrag())
    }

    @Test
    fun updateProgress_preservesDragValueWhileDraggingAndSyncsWhenIdle() {
        val store = PlayerUiStateStore()
        store.showOfflinePlayer("Lagu.mp3", 100_000)

        store.updateOfflineProgress(12_000)
        assertEquals(12_000, store.state.offlineCurrentMs)
        assertEquals(12_000f, store.state.sliderDragValue)

        store.beginOrUpdateSliderDrag(60_000f)
        store.updateOfflineProgress(15_000)
        assertEquals(15_000, store.state.offlineCurrentMs)
        assertEquals(60_000f, store.state.sliderDragValue)
        assertEquals(60_000, store.state.displayOfflinePositionMs)
    }

    @Test
    fun setDockExpanded_collapsingWhileDraggingCancelsDragAndSignalsTrackingStop() {
        val store = PlayerUiStateStore()
        store.showOfflinePlayer("Lagu.mp3", 100_000)

        assertFalse(store.setDockExpanded(false))
        assertFalse(store.setDockExpanded(true))

        store.beginOrUpdateSliderDrag(30_000f)
        assertTrue(store.setDockExpanded(false))
        assertFalse(store.state.isDockExpanded)
        assertFalse(store.state.isDraggingSlider)
        assertFalse(store.setDockExpanded(false))
    }

    @Test
    fun stepOfflineSeek_clampsWithinTrackBoundsAndUpdatesDragWhenIdle() {
        val store = PlayerUiStateStore()
        store.showOfflinePlayer("Lagu.mp3", 20_000)
        store.updateOfflineProgress(3_000)

        assertEquals(0, store.stepOfflineSeek(-5_000))
        assertEquals(0f, store.state.sliderDragValue)

        assertEquals(5_000, store.stepOfflineSeek(5_000))
        assertEquals(20_000, store.stepOfflineSeek(50_000))
        assertEquals(20_000f, store.state.sliderDragValue)
    }

    @Test
    fun adSkipPopup_recordIncrementsTriggerAndStoresTotals() {
        val store = PlayerUiStateStore()
        store.setInitialAdStats(totalSkipped = 4, totalSeconds = 60)

        store.recordAdSkipped(skippedCount = 2, skippedSeconds = 30, totalSkipped = 6, totalSeconds = 90)
        assertEquals(1, store.state.adSkipTriggerId)
        assertEquals(2, store.state.lastSkippedCount)
        assertEquals(30, store.state.lastSkippedSeconds)
        assertEquals(6, store.state.adSkipTotalCount)
        assertEquals(90, store.state.adSkipTotalSeconds)

        store.setAdSkipPopupVisible(true)
        assertTrue(store.state.adSkipPopupVisible)
        store.setAdSkipPopupVisible(false)
        assertFalse(store.state.adSkipPopupVisible)
    }

    @Test
    fun updateLyricsTrackMeta_clampsNegativeTimesAndPreservesDefaults() {
        val store = PlayerUiStateStore()

        store.updateLyricsTrackMeta(
            title = "Lagu",
            artist = "Artis",
            isPlaying = true,
            positionMs = -500L,
            durationMs = -10L,
            artworkSource = "https://img/cover.jpg",
            isOfflineMode = true
        )
        assertEquals(0L, store.state.lyricsPositionMs)
        assertEquals(0L, store.state.lyricsDurationMs)
        assertEquals("https://img/cover.jpg", store.state.ambientArtworkSource)
        assertTrue(store.state.ambientIsOfflineMode)

        store.updateLyricsTrackMeta(
            title = "Lagu",
            artist = "Artis",
            isPlaying = false,
            positionMs = 4_000L,
            durationMs = 150_000L
        )
        assertEquals("https://img/cover.jpg", store.state.ambientArtworkSource)
        assertTrue(store.state.ambientIsOfflineMode)
    }

    @Test
    fun updateLyricsPlaybackProgress_clampsPositionAndKeepsPositiveDuration() {
        val store = PlayerUiStateStore()
        store.updateLyricsPlaybackProgress(positionMs = -20L, durationMs = 180_000L)
        assertEquals(0L, store.state.lyricsPositionMs)
        assertEquals(180_000L, store.state.lyricsDurationMs)

        store.updateLyricsPlaybackProgress(positionMs = 45_000L, durationMs = 0L)
        assertEquals(45_000L, store.state.lyricsPositionMs)
        assertEquals(180_000L, store.state.lyricsDurationMs)
    }

    @Test
    fun activeSettingsFlags_reflectAudioFxSleepTimerAndDataSaver() {
        val store = PlayerUiStateStore()
        assertFalse(store.state.hasActiveMenuSettings)
        assertFalse(store.state.hasAnyActiveSetting)

        store.setDataSaverEnabled(true)
        assertFalse(store.state.hasActiveMenuSettings)
        assertTrue(store.state.hasAnyActiveSetting)

        store.updateSleepTimerRemaining(60_000L)
        assertTrue(store.state.hasActiveMenuSettings)

        store.updateSleepTimerRemaining(0L)
        store.updateAudioFxState(AudioFxState(speedPreset = SpeedPreset.NIGHTCORE))
        assertTrue(store.state.hasActiveMenuSettings)
    }

    @Test
    fun ambientSettings_updateCarModeAndMotionEnabled() {
        val store = PlayerUiStateStore()
        assertFalse(store.state.ambientCarMode)
        assertTrue(store.state.ambientMotionEnabled)

        store.setAmbientCarMode(true)
        store.setAmbientMotionEnabled(false)
        assertTrue(store.state.ambientCarMode)
        assertFalse(store.state.ambientMotionEnabled)
    }
}
