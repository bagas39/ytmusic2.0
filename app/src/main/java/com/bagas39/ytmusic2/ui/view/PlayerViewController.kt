package com.bagas39.ytmusic2.ui.view

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.bagas39.ytmusic2.R
import com.bagas39.ytmusic2.audiofx.AudioFxState
import com.bagas39.ytmusic2.audiofx.EqualizerPreset
import com.bagas39.ytmusic2.audiofx.SpeedPreset
import com.bagas39.ytmusic2.data.local.db.PlaylistTrackEntity
import com.bagas39.ytmusic2.data.local.db.PlaylistWithCount
import com.bagas39.ytmusic2.player.AudioQuality
import com.bagas39.ytmusic2.player.RepeatMode
import com.bagas39.ytmusic2.playlist.HybridQueueState
import com.bagas39.ytmusic2.stats.ListeningStatsFormatter
import com.bagas39.ytmusic2.stats.ListeningStatsSummary
import com.bagas39.ytmusic2.stats.SmartAutoDownloadMode
import com.bagas39.ytmusic2.stats.StatsTimeWindow
import com.bagas39.ytmusic2.ui.theme.YtmTheme
import com.bagas39.ytmusic2.ui.theme.isAndroidTvDevice
import kotlinx.coroutines.flow.StateFlow

class PlayerViewController(
    private val rootView: View,
    private val viewModel: PlayerUiViewModel = PlayerUiViewModel()
) {

    constructor(
        activity: Activity,
        viewModel: PlayerUiViewModel = PlayerUiViewModel()
    ) : this(activity.findViewById<View>(android.R.id.content), viewModel)

    private val composeControlDock: ComposeView = rootView.findViewById(R.id.composeControlDock)
    private val mainContentContainer: ViewGroup? = rootView.findViewById(R.id.mainContentContainer)
    private val composeAmbientOverlay: ComposeView? = rootView.findViewById(R.id.composeAmbientOverlay)

    val uiStateFlow: StateFlow<PlayerUiState>
        get() = viewModel.uiState

    internal val uiState: PlayerUiState
        get() = viewModel.currentState

    var onPreviousClicked: (() -> Unit)? = null
    var onPlayPauseClicked: (() -> Unit)? = null
    var onNextClicked: (() -> Unit)? = null
    var onDownloadClicked: (() -> Unit)? = null
    var onOfflineClicked: (() -> Unit)? = null
    var onSleepTimerClicked: (() -> Unit)? = null
    var onOfflineCloseClicked: (() -> Unit)? = null
    var onShuffleClicked: (() -> Unit)? = null
    var onRepeatClicked: (() -> Unit)? = null
    var onSeekTrackingChanged: ((isTracking: Boolean) -> Unit)? = null
    var onSeekTo: ((progressMs: Int) -> Unit)? = null
    var onDataSaverToggled: ((Boolean) -> Unit)? = null
    var onAudioQualityChanged: ((AudioQuality) -> Unit)? = null
    var onLyricsClicked: (() -> Unit)? = null
    var onLyricsRetryClicked: (() -> Unit)? = null
    var onLyricsManualSearch: ((title: String, artist: String) -> Unit)? = null
    var onLyricsSeekTo: ((positionMs: Long) -> Unit)? = null
    var onAudioFxClicked: (() -> Unit)? = null
    var onAudioFxSpeedPresetSelected: ((SpeedPreset) -> Unit)? = null
    var onAudioFxBassBoostChanged: ((Int) -> Unit)? = null
    var onAudioFxEqualizerPresetSelected: ((EqualizerPreset) -> Unit)? = null
    var onAudioFxEqualizerBandChanged: ((bandIndex: Int, gainDb: Float) -> Unit)? = null
    var onAudioFxNormalizerToggled: ((Boolean) -> Unit)? = null
    var onAudioFxResetClicked: (() -> Unit)? = null
    var onControlMenuOpened: (() -> Unit)? = null
    var onWrappedClicked: (() -> Unit)? = null
    var onWrappedWindowSelected: ((StatsTimeWindow) -> Unit)? = null
    var onSmartAutoDownloadModeSelected: ((SmartAutoDownloadMode) -> Unit)? = null
    var onClearListeningHistoryClicked: (() -> Unit)? = null
    var onAmbientModeClicked: (() -> Unit)? = null
    var onAmbientCarModeToggled: ((Boolean) -> Unit)? = null
    var onAmbientMotionToggled: ((Boolean) -> Unit)? = null
    var onRequestAllFilesAccessClicked: (() -> Unit)? = null
    var onOpenPlaylistsClicked: (() -> Unit)? = null
    var onAddCurrentTrackToPlaylistClicked: (() -> Unit)? = null
    var onSelectPlaylist: ((String?) -> Unit)? = null
    var onCreatePlaylist: ((name: String, description: String) -> Unit)? = null
    var onRenamePlaylist: ((playlistId: String, newName: String, newDescription: String) -> Unit)? = null
    var onDeletePlaylist: ((playlistId: String) -> Unit)? = null
    var onPlayPlaylist: ((playlistId: String, startIndex: Int) -> Unit)? = null
    var onAddActiveTrackToPlaylist: ((playlistId: String) -> Unit)? = null
    var onMoveTrackUp: ((playlistId: String, entryId: Long) -> Unit)? = null
    var onMoveTrackDown: ((playlistId: String, entryId: Long) -> Unit)? = null
    var onRemoveTrackFromPlaylist: ((playlistId: String, entryId: Long) -> Unit)? = null
    var onHybridToggleShuffle: (() -> Unit)? = null
    var onHybridCycleRepeat: (() -> Unit)? = null
    var onHybridStopQueue: (() -> Unit)? = null
    var onExportJsonClicked: (() -> Unit)? = null
    var onImportJsonClicked: (() -> Unit)? = null
    var onExportM3uClicked: ((playlistId: String?) -> Unit)? = null
    var onImportM3uClicked: (() -> Unit)? = null

    val isOfflinePlayerVisible: Boolean
        get() = uiState.offlineVisible

    val isLyricsSheetVisible: Boolean
        get() = uiState.isLyricsSheetVisible

    val isAudioFxSheetVisible: Boolean
        get() = uiState.isAudioFxSheetVisible

    val isControlMenuSheetVisible: Boolean
        get() = uiState.isControlMenuSheetVisible

    val isPlaylistManagerSheetVisible: Boolean
        get() = uiState.isPlaylistManagerSheetVisible

    val isShieldStatsSheetVisible: Boolean
        get() = uiState.isShieldStatsSheetVisible

    val isWrappedSheetVisible: Boolean
        get() = uiState.isWrappedSheetVisible

    val isAmbientModeVisible: Boolean
        get() = uiState.isAmbientModeVisible

    val isAnyLyricsSurfaceVisible: Boolean
        get() = uiState.isAnyLyricsSurfaceVisible

    init {
        setupComposeContent()
        if (viewModel.currentState.isAmbientModeVisible) {
            applyAmbientHostVisibility(true)
        }
    }

    private fun updateState(block: PlayerUiStateStore.() -> Unit) {
        val wasAmbient = viewModel.currentState.isAmbientModeVisible
        val next = viewModel.updateState(block)
        if (wasAmbient != next.isAmbientModeVisible) {
            applyAmbientHostVisibility(next.isAmbientModeVisible)
        }
    }

    private fun <T> updateStateAndReturn(block: PlayerUiStateStore.() -> T): T {
        val wasAmbient = viewModel.currentState.isAmbientModeVisible
        val result = viewModel.updateStateAndReturn(block)
        val next = viewModel.currentState
        if (wasAmbient != next.isAmbientModeVisible) {
            applyAmbientHostVisibility(next.isAmbientModeVisible)
        }
        return result
    }

    private fun setupComposeContent() {
        composeControlDock.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
        composeControlDock.setContent {
            YtmTheme {
                val state by viewModel.uiState.collectAsState()
                val dockActions = remember {
                    ControlDockActions(
                        onSetDockExpanded = { expanded -> updateDockExpanded(expanded) },
                        onAdSkipPopupVisibilityChanged = { visible ->
                            updateState { setAdSkipPopupVisible(visible) }
                        },
                        onOpenShieldStats = { showShieldStatsSheet() },
                        onOfflineClose = { onOfflineCloseClicked?.invoke() },
                        onShuffle = { onShuffleClicked?.invoke() },
                        onRepeat = { onRepeatClicked?.invoke() },
                        onLyrics = { onLyricsClicked?.invoke() },
                        onSliderValueChange = { newVal ->
                            val started = updateStateAndReturn { beginOrUpdateSliderDrag(newVal) }
                            if (started) {
                                onSeekTrackingChanged?.invoke(true)
                            }
                        },
                        onSliderValueChangeFinished = {
                            val targetMs = updateStateAndReturn { finishSliderDrag() } ?: return@ControlDockActions
                            onSeekTrackingChanged?.invoke(false)
                            onSeekTo?.invoke(targetMs)
                        },
                        onStepOfflineSeek = { deltaMs ->
                            val targetMs = updateStateAndReturn { stepOfflineSeek(deltaMs) }
                            onSeekTo?.invoke(targetMs)
                        },
                        onPrevious = { onPreviousClicked?.invoke() },
                        onPlayPause = { onPlayPauseClicked?.invoke() },
                        onNext = { onNextClicked?.invoke() },
                        onDownload = { onDownloadClicked?.invoke() },
                        onOffline = { onOfflineClicked?.invoke() },
                        onOpenMenu = {
                            onControlMenuOpened?.invoke()
                            showControlMenuSheet()
                        }
                    )
                }
                YtmModernControlDock(state = state, actions = dockActions)
                val playlistCount = state.playlistSheetState.playlists.size
                val hybridQueue = state.playlistSheetState.hybridQueueState
                val playlistSummary = when {
                    hybridQueue.isActive -> "Antrean aktif: ${hybridQueue.playlistName}"
                    playlistCount > 0 -> "$playlistCount playlist campuran online & offline"
                    else -> "Kelola playlist campuran online & offline serta backup"
                }
                ControlMenuSheet(
                    visible = state.isControlMenuSheetVisible,
                    audioFxState = state.audioFxState,
                    wrappedSummary = state.wrappedSummary,
                    sleepTimerRemainingMs = state.sleepTimerRemainingMs,
                    audioQuality = state.audioQuality,
                    showAllFilesAccessOption = state.showAllFilesAccessOption,
                    playlistSummary = playlistSummary,
                    onDismiss = { hideControlMenuSheet() },
                    onOpenAmbientMode = { onAmbientModeClicked?.invoke() },
                    onOpenAudioFx = { onAudioFxClicked?.invoke() },
                    onOpenWrapped = { onWrappedClicked?.invoke() },
                    onOpenSleepTimer = { onSleepTimerClicked?.invoke() },
                    onAudioQualitySelected = { quality ->
                        setAudioQuality(quality)
                        onAudioQualityChanged?.invoke(quality)
                    },
                    onRequestAllFilesAccess = { onRequestAllFilesAccessClicked?.invoke() },
                    onOpenPlaylists = { onOpenPlaylistsClicked?.invoke() },
                    onAddCurrentTrackToPlaylist = if (state.playlistSheetState.activeTrack != null) {
                        { onAddCurrentTrackToPlaylistClicked?.invoke() }
                    } else {
                        null
                    }
                )
                PlaylistManagerSheet(
                    visible = state.isPlaylistManagerSheetVisible,
                    state = state.playlistSheetState,
                    onDismiss = { hidePlaylistManagerSheet() },
                    onSelectPlaylist = { id -> onSelectPlaylist?.invoke(id) },
                    onCreatePlaylist = { name, desc -> onCreatePlaylist?.invoke(name, desc) },
                    onRenamePlaylist = { id, newName, newDesc ->
                        onRenamePlaylist?.invoke(id, newName, newDesc)
                    },
                    onDeletePlaylist = { id -> onDeletePlaylist?.invoke(id) },
                    onPlayPlaylist = { id, startIdx -> onPlayPlaylist?.invoke(id, startIdx) },
                    onAddActiveTrackToPlaylist = { id -> onAddActiveTrackToPlaylist?.invoke(id) },
                    onMoveTrackUp = { id, entryId -> onMoveTrackUp?.invoke(id, entryId) },
                    onMoveTrackDown = { id, entryId -> onMoveTrackDown?.invoke(id, entryId) },
                    onRemoveTrack = { id, entryId -> onRemoveTrackFromPlaylist?.invoke(id, entryId) },
                    onHybridToggleShuffle = { onHybridToggleShuffle?.invoke() },
                    onHybridCycleRepeat = { onHybridCycleRepeat?.invoke() },
                    onHybridStopQueue = { onHybridStopQueue?.invoke() },
                    onExportJson = { onExportJsonClicked?.invoke() },
                    onImportJson = { onImportJsonClicked?.invoke() },
                    onExportM3u = { id -> onExportM3uClicked?.invoke(id) },
                    onImportM3u = { onImportM3uClicked?.invoke() }
                )
                YtmShieldStatsSheet(
                    visible = state.isShieldStatsSheetVisible,
                    totalAdsSkipped = state.adSkipTotalCount,
                    totalSecondsSaved = state.adSkipTotalSeconds,
                    formattedSavedTime = formatSavedTime(state.adSkipTotalSeconds),
                    dataSaverEnabled = state.dataSaverEnabled,
                    onDismiss = { hideShieldStatsSheet() },
                    onDataSaverToggled = { isChecked ->
                        setDataSaverEnabled(isChecked)
                        onDataSaverToggled?.invoke(isChecked)
                    }
                )
                KaraokeLyricsBottomSheet(
                    visible = state.isLyricsSheetVisible,
                    uiState = state.lyricsContent,
                    trackTitle = state.lyricsTrackTitle,
                    trackArtist = state.lyricsTrackArtist,
                    currentPositionMs = state.lyricsPositionMs,
                    durationMs = state.lyricsDurationMs,
                    isPlaying = state.lyricsIsPlaying,
                    onDismiss = { hideLyricsSheet() },
                    onRetry = { onLyricsRetryClicked?.invoke() },
                    onManualSearch = { queryTitle, queryArtist ->
                        onLyricsManualSearch?.invoke(queryTitle, queryArtist)
                    },
                    onSeekTo = { positionMs -> onLyricsSeekTo?.invoke(positionMs) },
                    onPrevious = { onPreviousClicked?.invoke() },
                    onPlayPause = { onPlayPauseClicked?.invoke() },
                    onNext = { onNextClicked?.invoke() }
                )
                AudioFxStudioSheet(
                    visible = state.isAudioFxSheetVisible,
                    state = state.audioFxState,
                    onDismiss = { hideAudioFxSheet() },
                    onSelectSpeedPreset = { preset -> onAudioFxSpeedPresetSelected?.invoke(preset) },
                    onBassBoostChanged = { strength -> onAudioFxBassBoostChanged?.invoke(strength) },
                    onSelectEqualizerPreset = { preset -> onAudioFxEqualizerPresetSelected?.invoke(preset) },
                    onEqualizerBandChanged = { index, gainDb ->
                        onAudioFxEqualizerBandChanged?.invoke(index, gainDb)
                    },
                    onVolumeNormalizerToggled = { enabled -> onAudioFxNormalizerToggled?.invoke(enabled) },
                    onResetAll = { onAudioFxResetClicked?.invoke() }
                )
                PersonalMusicWrappedSheet(
                    visible = state.isWrappedSheetVisible,
                    summary = state.wrappedSummary,
                    onDismiss = { hideWrappedSheet() },
                    onSelectWindow = { window -> onWrappedWindowSelected?.invoke(window) },
                    onSelectSmartAutoDownloadMode = { mode ->
                        onSmartAutoDownloadModeSelected?.invoke(mode)
                    },
                    onClearHistoryClicked = { onClearListeningHistoryClicked?.invoke() }
                )
            }
        }

        composeAmbientOverlay?.apply {
            setViewCompositionStrategy(
                ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
            )
            setContent {
                YtmTheme {
                    val state by viewModel.uiState.collectAsState()
                    OledAmbientModeOverlay(
                        visible = state.isAmbientModeVisible,
                        trackTitle = state.lyricsTrackTitle,
                        trackArtist = state.lyricsTrackArtist,
                        artworkSource = state.ambientArtworkSource,
                        isOfflineMode = state.ambientIsOfflineMode,
                        isPlaying = state.lyricsIsPlaying,
                        currentPositionMs = state.lyricsPositionMs,
                        durationMs = state.lyricsDurationMs,
                        lyricsUiState = state.lyricsContent,
                        isCarMode = state.ambientCarMode,
                        isMotionEnabled = state.ambientMotionEnabled,
                        onToggleCarMode = {
                            val next = updateStateAndReturn {
                                val toggled = !this.state.ambientCarMode
                                setAmbientCarMode(toggled)
                                toggled
                            }
                            onAmbientCarModeToggled?.invoke(next)
                        },
                        onToggleMotion = {
                            val next = updateStateAndReturn {
                                val toggled = !this.state.ambientMotionEnabled
                                setAmbientMotionEnabled(toggled)
                                toggled
                            }
                            onAmbientMotionToggled?.invoke(next)
                        },
                        onDismiss = { hideAmbientMode() },
                        onPrevious = { onPreviousClicked?.invoke() },
                        onPlayPause = { onPlayPauseClicked?.invoke() },
                        onNext = { onNextClicked?.invoke() },
                        onSeekTo = { positionMs -> onLyricsSeekTo?.invoke(positionMs) },
                        onRetryLyrics = { onLyricsRetryClicked?.invoke() }
                    )
                }
            }
        }
    }

    private fun formatSavedTime(totalSeconds: Int): String =
        ListeningStatsFormatter.formatCompactSeconds(totalSeconds)

    private fun updateDockExpanded(expanded: Boolean) {
        val stoppedDragging = updateStateAndReturn { setDockExpanded(expanded) }
        if (stoppedDragging) {
            onSeekTrackingChanged?.invoke(false)
        }
    }

    fun showOfflinePlayer(title: String, durationMs: Int) {
        updateState { showOfflinePlayer(title, durationMs) }
        onSeekTrackingChanged?.invoke(false)
    }

    fun hideOfflinePlayer() {
        updateState { hideOfflinePlayer() }
        onSeekTrackingChanged?.invoke(false)
    }

    fun updatePlayPauseButton(isPlaying: Boolean) {
        updateState { updateOfflinePlaying(isPlaying) }
    }

    fun updateProgress(currentMs: Int) {
        updateState { updateOfflineProgress(currentMs) }
    }

    fun updatePlaybackModes(isShuffle: Boolean, repeatMode: RepeatMode) {
        updateState { updatePlaybackModes(isShuffle, repeatMode) }
    }

    fun updateSleepTimerButton(remainingMs: Long) {
        updateState { updateSleepTimerRemaining(remainingMs) }
    }

    fun setInitialAdStats(totalSkipped: Int, totalSeconds: Int) {
        updateState { setInitialAdStats(totalSkipped, totalSeconds) }
    }

    fun showAdSkippedPopup(
        skippedCount: Int,
        skippedSeconds: Int,
        totalSkipped: Int,
        totalSeconds: Int
    ) {
        updateState {
            recordAdSkipped(
                skippedCount = skippedCount,
                skippedSeconds = skippedSeconds,
                totalSkipped = totalSkipped,
                totalSeconds = totalSeconds
            )
        }
    }

    fun setDataSaverEnabled(enabled: Boolean) {
        updateState { setDataSaverEnabled(enabled) }
    }

    fun setAudioQuality(quality: AudioQuality) {
        updateState { setAudioQuality(quality) }
    }

    fun setAmbientCarMode(enabled: Boolean) {
        updateState { setAmbientCarMode(enabled) }
    }

    fun setAmbientMotionEnabled(enabled: Boolean) {
        updateState { setAmbientMotionEnabled(enabled) }
    }

    fun setShowAllFilesAccessOption(show: Boolean) {
        updateState { setShowAllFilesAccessOption(show) }
    }

    fun showLyricsSheet() {
        updateState { showOverlay(PlayerOverlay.LYRICS) }
    }

    fun hideLyricsSheet() {
        updateState { hideOverlay(PlayerOverlay.LYRICS) }
    }

    fun showAudioFxSheet() {
        updateState { showOverlay(PlayerOverlay.AUDIO_FX) }
    }

    fun hideAudioFxSheet() {
        updateState { hideOverlay(PlayerOverlay.AUDIO_FX) }
    }

    fun updateAudioFxState(state: AudioFxState) {
        updateState { updateAudioFxState(state) }
    }

    fun showControlMenuSheet() {
        updateState { showOverlay(PlayerOverlay.CONTROL_MENU) }
    }

    fun hideControlMenuSheet() {
        updateState { hideOverlay(PlayerOverlay.CONTROL_MENU) }
    }

    fun showPlaylistManagerSheet() {
        updateState { showOverlay(PlayerOverlay.PLAYLIST_MANAGER) }
    }

    fun hidePlaylistManagerSheet() {
        updateState { hideOverlay(PlayerOverlay.PLAYLIST_MANAGER) }
    }

    fun updatePlaylists(playlists: List<PlaylistWithCount>) {
        updateState { updatePlaylists(playlists) }
    }

    fun selectPlaylist(playlistId: String?) {
        updateState { selectPlaylist(playlistId) }
    }

    fun updateSelectedPlaylistTracks(tracks: List<PlaylistTrackEntity>) {
        updateState { updateSelectedPlaylistTracks(tracks) }
    }

    fun updateHybridQueueState(queueState: HybridQueueState) {
        updateState { updateHybridQueueState(queueState) }
    }

    fun updateActiveTrackForPlaylist(activeTrack: ActiveTrackSummary?) {
        updateState { updateActiveTrackForPlaylist(activeTrack) }
    }

    fun setBackupBusy(busy: Boolean) {
        updateState { setBackupBusy(busy) }
    }

    fun showShieldStatsSheet() {
        updateState { showOverlay(PlayerOverlay.SHIELD_STATS) }
    }

    fun hideShieldStatsSheet() {
        updateState { hideOverlay(PlayerOverlay.SHIELD_STATS) }
    }

    fun showWrappedSheet() {
        updateState { showOverlay(PlayerOverlay.WRAPPED) }
    }

    fun hideWrappedSheet() {
        updateState { hideOverlay(PlayerOverlay.WRAPPED) }
    }

    fun showAmbientMode() {
        updateState { showOverlay(PlayerOverlay.AMBIENT_MODE) }
    }

    fun hideAmbientMode() {
        updateState { hideOverlay(PlayerOverlay.AMBIENT_MODE) }
    }

    fun dismissTopOverlay(): Boolean {
        return updateStateAndReturn { dismissTopOverlay() }
    }

    private fun applyAmbientHostVisibility(visible: Boolean) {
        composeAmbientOverlay?.visibility = if (visible) View.VISIBLE else View.GONE
        mainContentContainer?.importantForAccessibility = if (visible) {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
        mainContentContainer?.descendantFocusability = if (visible) {
            ViewGroup.FOCUS_BLOCK_DESCENDANTS
        } else {
            ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        if (rootView.context.isAndroidTvDevice()) {
            if (visible) {
                composeAmbientOverlay?.post {
                    if (uiState.isAmbientModeVisible) {
                        composeAmbientOverlay.requestFocus()
                    }
                }
            } else {
                val webView = rootView.findViewById<View>(R.id.webViewYoutubeMusic)
                composeControlDock.post {
                    if (!uiState.isAmbientModeVisible) {
                        if (!composeControlDock.requestFocus(View.FOCUS_DOWN)) {
                            webView?.requestFocus()
                        }
                    }
                }
            }
        }
    }

    fun updateWrappedSummary(summary: ListeningStatsSummary) {
        updateState { updateWrappedSummary(summary) }
    }

    fun setLyricsUiState(state: LyricsUiState) {
        updateState { setLyricsUiState(state) }
    }

    fun setOfflineHasLocalLyrics(hasLyrics: Boolean) {
        updateState { setOfflineHasLocalLyrics(hasLyrics) }
    }

    fun updateLyricsTrackMeta(
        title: String,
        artist: String,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        artworkSource: String = uiState.ambientArtworkSource,
        isOfflineMode: Boolean = uiState.ambientIsOfflineMode
    ) {
        updateState {
            updateLyricsTrackMeta(
                title = title,
                artist = artist,
                isPlaying = isPlaying,
                positionMs = positionMs,
                durationMs = durationMs,
                artworkSource = artworkSource,
                isOfflineMode = isOfflineMode
            )
        }
    }

    fun updateLyricsPlaybackProgress(positionMs: Long, durationMs: Long) {
        updateState { updateLyricsPlaybackProgress(positionMs, durationMs) }
    }
}
