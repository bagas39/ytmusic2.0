package com.bagas39.ytmusic2.ui.view

import com.bagas39.ytmusic2.audiofx.AudioFxState
import com.bagas39.ytmusic2.data.local.db.PlaylistTrackEntity
import com.bagas39.ytmusic2.data.local.db.PlaylistWithCount
import com.bagas39.ytmusic2.player.AudioQuality
import com.bagas39.ytmusic2.player.RepeatMode
import com.bagas39.ytmusic2.playlist.HybridQueueState
import com.bagas39.ytmusic2.stats.ListeningStatsSummary
import com.bagas39.ytmusic2.stats.SmartAutoDownloadMode
import com.bagas39.ytmusic2.stats.StatsTimeWindow

enum class PlayerOverlay {
    NONE,
    AMBIENT_MODE,
    AUDIO_FX,
    SHIELD_STATS,
    WRAPPED,
    CONTROL_MENU,
    PLAYLIST_MANAGER,
    LYRICS
}

data class ActiveTrackSummary(
    val title: String,
    val artist: String,
    val isOffline: Boolean,
    val videoId: String = "",
    val localFilePath: String = "",
    val durationMs: Long = 0L,
    val artworkSource: String = ""
)

data class PlaylistSheetUiState(
    val playlists: List<PlaylistWithCount> = emptyList(),
    val selectedPlaylistId: String? = null,
    val selectedPlaylistTracks: List<PlaylistTrackEntity> = emptyList(),
    val hybridQueueState: HybridQueueState = HybridQueueState(),
    val activeTrack: ActiveTrackSummary? = null,
    val isBackupBusy: Boolean = false
) {
    val selectedPlaylist: PlaylistWithCount?
        get() = playlists.firstOrNull { it.playlistId == selectedPlaylistId }
}

data class PlayerUiState(
    val offlineVisible: Boolean = false,
    val offlineTitle: String = "Memutar File Offline",
    val offlineCurrentMs: Int = 0,
    val offlineTotalMs: Int = 1000,
    val sliderDragValue: Float = 0f,
    val isDraggingSlider: Boolean = false,
    val offlineIsPlaying: Boolean = false,
    val isShuffle: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val offlineHasLocalLyrics: Boolean = false,
    val isDockExpanded: Boolean = true,
    val sleepTimerRemainingMs: Long = 0L,
    val showAllFilesAccessOption: Boolean = false,
    val dataSaverEnabled: Boolean = false,
    val audioQuality: AudioQuality = AudioQuality.AUTO,
    val audioFxState: AudioFxState = AudioFxState(),
    val wrappedSummary: ListeningStatsSummary = defaultEmptyWrappedSummary(),
    val adSkipPopupVisible: Boolean = false,
    val lastSkippedCount: Int = 1,
    val lastSkippedSeconds: Int = 15,
    val adSkipTotalCount: Int = 0,
    val adSkipTotalSeconds: Int = 0,
    val adSkipTriggerId: Int = 0,
    val lyricsContent: LyricsUiState = LyricsUiState.Idle,
    val lyricsTrackTitle: String = "",
    val lyricsTrackArtist: String = "",
    val lyricsPositionMs: Long = 0L,
    val lyricsDurationMs: Long = 0L,
    val lyricsIsPlaying: Boolean = false,
    val ambientArtworkSource: String = "",
    val ambientIsOfflineMode: Boolean = false,
    val ambientCarMode: Boolean = false,
    val ambientMotionEnabled: Boolean = true,
    val playlistSheetState: PlaylistSheetUiState = PlaylistSheetUiState(),
    val activeOverlay: PlayerOverlay = PlayerOverlay.NONE
) {
    val isAmbientModeVisible: Boolean
        get() = activeOverlay == PlayerOverlay.AMBIENT_MODE

    val isAudioFxSheetVisible: Boolean
        get() = activeOverlay == PlayerOverlay.AUDIO_FX

    val isShieldStatsSheetVisible: Boolean
        get() = activeOverlay == PlayerOverlay.SHIELD_STATS

    val isWrappedSheetVisible: Boolean
        get() = activeOverlay == PlayerOverlay.WRAPPED

    val isControlMenuSheetVisible: Boolean
        get() = activeOverlay == PlayerOverlay.CONTROL_MENU

    val isPlaylistManagerSheetVisible: Boolean
        get() = activeOverlay == PlayerOverlay.PLAYLIST_MANAGER

    val isLyricsSheetVisible: Boolean
        get() = activeOverlay == PlayerOverlay.LYRICS

    val isAnyOverlayVisible: Boolean
        get() = activeOverlay != PlayerOverlay.NONE

    val isAnyLyricsSurfaceVisible: Boolean
        get() = isLyricsSheetVisible || isAmbientModeVisible

    val isTransportPlaying: Boolean
        get() = if (offlineVisible) offlineIsPlaying else lyricsIsPlaying

    val displayOfflinePositionMs: Int
        get() = if (isDraggingSlider) sliderDragValue.toInt() else offlineCurrentMs

    val hasActiveMenuSettings: Boolean
        get() = audioFxState.isAnyEffectActive || sleepTimerRemainingMs > 0L

    val hasAnyActiveSetting: Boolean
        get() = hasActiveMenuSettings || dataSaverEnabled
}

/**
 * Pure-JVM state store managing immutable [PlayerUiState] transitions for the control dock,
 * seek slider drag state, playback metadata, and mutually exclusive overlay presentation.
 */
class PlayerUiStateStore(
    initialState: PlayerUiState = PlayerUiState()
) {
    var state: PlayerUiState = initialState
        private set

    fun showOverlay(overlay: PlayerOverlay) {
        state = state.copy(activeOverlay = overlay)
    }

    fun hideOverlay(overlay: PlayerOverlay) {
        if (state.activeOverlay == overlay) {
            state = state.copy(activeOverlay = PlayerOverlay.NONE)
        }
    }

    fun dismissTopOverlay(): Boolean {
        if (state.activeOverlay == PlayerOverlay.NONE) return false
        state = state.copy(activeOverlay = PlayerOverlay.NONE)
        return true
    }

    fun setDockExpanded(expanded: Boolean): Boolean {
        val stoppedDragging = !expanded && state.isDraggingSlider
        state = state.copy(
            isDockExpanded = expanded,
            isDraggingSlider = if (stoppedDragging) false else state.isDraggingSlider
        )
        return stoppedDragging
    }

    fun beginOrUpdateSliderDrag(newValue: Float): Boolean {
        val started = !state.isDraggingSlider
        state = state.copy(
            isDraggingSlider = true,
            sliderDragValue = newValue
        )
        return started
    }

    fun finishSliderDrag(): Int? {
        if (!state.isDraggingSlider) return null
        val targetMs = state.sliderDragValue.toInt()
        state = state.copy(
            offlineCurrentMs = targetMs,
            isDraggingSlider = false
        )
        return targetMs
    }

    fun stepOfflineSeek(deltaMs: Int): Int {
        val maxMs = state.offlineTotalMs.coerceAtLeast(0)
        val targetMs = (state.offlineCurrentMs + deltaMs).coerceIn(0, maxMs)
        state = state.copy(
            offlineCurrentMs = targetMs,
            sliderDragValue = if (!state.isDraggingSlider) targetMs.toFloat() else state.sliderDragValue
        )
        return targetMs
    }

    fun showOfflinePlayer(title: String, durationMs: Int) {
        val safeDuration = if (durationMs > 0) durationMs else 1000
        state = state.copy(
            offlineTitle = title,
            offlineTotalMs = safeDuration,
            offlineCurrentMs = 0,
            sliderDragValue = 0f,
            isDraggingSlider = false,
            isDockExpanded = true,
            offlineIsPlaying = true,
            offlineVisible = true
        )
    }

    fun hideOfflinePlayer() {
        state = state.copy(
            offlineVisible = false,
            isDraggingSlider = false,
            offlineIsPlaying = false
        )
    }

    fun updateOfflinePlaying(isPlaying: Boolean) {
        state = state.copy(offlineIsPlaying = isPlaying)
    }

    fun updateOfflineProgress(currentMs: Int) {
        state = state.copy(
            offlineCurrentMs = currentMs,
            sliderDragValue = if (!state.isDraggingSlider) currentMs.toFloat() else state.sliderDragValue
        )
    }

    fun updatePlaybackModes(isShuffle: Boolean, repeatMode: RepeatMode) {
        state = state.copy(
            isShuffle = isShuffle,
            repeatMode = repeatMode
        )
    }

    fun updateSleepTimerRemaining(remainingMs: Long) {
        state = state.copy(sleepTimerRemainingMs = remainingMs)
    }

    fun setInitialAdStats(totalSkipped: Int, totalSeconds: Int) {
        state = state.copy(
            adSkipTotalCount = totalSkipped,
            adSkipTotalSeconds = totalSeconds
        )
    }

    fun recordAdSkipped(
        skippedCount: Int,
        skippedSeconds: Int,
        totalSkipped: Int,
        totalSeconds: Int
    ) {
        state = state.copy(
            lastSkippedCount = skippedCount,
            lastSkippedSeconds = skippedSeconds,
            adSkipTotalCount = totalSkipped,
            adSkipTotalSeconds = totalSeconds,
            adSkipTriggerId = state.adSkipTriggerId + 1
        )
    }

    fun setAdSkipPopupVisible(visible: Boolean) {
        state = state.copy(adSkipPopupVisible = visible)
    }

    fun setDataSaverEnabled(enabled: Boolean) {
        state = state.copy(dataSaverEnabled = enabled)
    }

    fun setAudioQuality(quality: AudioQuality) {
        state = state.copy(audioQuality = quality)
    }

    fun setAmbientCarMode(enabled: Boolean) {
        state = state.copy(ambientCarMode = enabled)
    }

    fun setAmbientMotionEnabled(enabled: Boolean) {
        state = state.copy(ambientMotionEnabled = enabled)
    }

    fun setShowAllFilesAccessOption(show: Boolean) {
        state = state.copy(showAllFilesAccessOption = show)
    }

    fun updateAudioFxState(audioFxState: AudioFxState) {
        state = state.copy(audioFxState = audioFxState)
    }

    fun updateWrappedSummary(summary: ListeningStatsSummary) {
        state = state.copy(wrappedSummary = summary)
    }

    fun setLyricsUiState(lyricsUiState: LyricsUiState) {
        state = state.copy(lyricsContent = lyricsUiState)
    }

    fun setOfflineHasLocalLyrics(hasLyrics: Boolean) {
        state = state.copy(offlineHasLocalLyrics = hasLyrics)
    }

    fun updateLyricsTrackMeta(
        title: String,
        artist: String,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        artworkSource: String = state.ambientArtworkSource,
        isOfflineMode: Boolean = state.ambientIsOfflineMode
    ) {
        state = state.copy(
            lyricsTrackTitle = title,
            lyricsTrackArtist = artist,
            lyricsIsPlaying = isPlaying,
            lyricsPositionMs = positionMs.coerceAtLeast(0L),
            lyricsDurationMs = durationMs.coerceAtLeast(0L),
            ambientArtworkSource = artworkSource,
            ambientIsOfflineMode = isOfflineMode
        )
    }

    fun updateLyricsPlaybackProgress(positionMs: Long, durationMs: Long) {
        state = state.copy(
            lyricsPositionMs = positionMs.coerceAtLeast(0L),
            lyricsDurationMs = if (durationMs > 0L) durationMs else state.lyricsDurationMs
        )
    }

    fun updatePlaylists(playlists: List<PlaylistWithCount>) {
        val currentSelected = state.playlistSheetState.selectedPlaylistId
        val stillExists = currentSelected != null && playlists.any { it.playlistId == currentSelected }
        state = state.copy(
            playlistSheetState = state.playlistSheetState.copy(
                playlists = playlists,
                selectedPlaylistId = if (stillExists) currentSelected else null,
                selectedPlaylistTracks = if (stillExists) {
                    state.playlistSheetState.selectedPlaylistTracks
                } else {
                    emptyList()
                }
            )
        )
    }

    fun selectPlaylist(playlistId: String?) {
        val changed = state.playlistSheetState.selectedPlaylistId != playlistId
        state = state.copy(
            playlistSheetState = state.playlistSheetState.copy(
                selectedPlaylistId = playlistId,
                selectedPlaylistTracks = if (changed) {
                    emptyList()
                } else {
                    state.playlistSheetState.selectedPlaylistTracks
                }
            )
        )
    }

    fun updateSelectedPlaylistTracks(tracks: List<PlaylistTrackEntity>) {
        state = state.copy(
            playlistSheetState = state.playlistSheetState.copy(
                selectedPlaylistTracks = tracks
            )
        )
    }

    fun updateHybridQueueState(queueState: HybridQueueState) {
        state = state.copy(
            playlistSheetState = state.playlistSheetState.copy(
                hybridQueueState = queueState
            )
        )
    }

    fun updateActiveTrackForPlaylist(activeTrack: ActiveTrackSummary?) {
        state = state.copy(
            playlistSheetState = state.playlistSheetState.copy(
                activeTrack = activeTrack
            )
        )
    }

    fun setBackupBusy(busy: Boolean) {
        state = state.copy(
            playlistSheetState = state.playlistSheetState.copy(
                isBackupBusy = busy
            )
        )
    }
}

internal fun defaultEmptyWrappedSummary(): ListeningStatsSummary {
    return ListeningStatsSummary(
        window = StatsTimeWindow.LAST_7_DAYS,
        totalListenMs = 0L,
        totalPlays = 0,
        uniqueTracksCount = 0,
        uniqueArtistsCount = 0,
        topTracks = emptyList(),
        topArtists = emptyList(),
        adsSkipped = 0,
        adSecondsSaved = 0,
        allTimeTotalListenMs = 0L,
        allTimeTotalPlays = 0,
        allTimeAdsSkipped = 0,
        allTimeAdSecondsSaved = 0,
        smartAutoDownloadMode = SmartAutoDownloadMode.SUGGEST,
        smartAutoDownloadThreshold = 4
    )
}
