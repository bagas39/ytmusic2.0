package com.bagas39.ytmusic2.ui.view

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.bagas39.ytmusic2.R
import com.bagas39.ytmusic2.audiofx.AudioFxState
import com.bagas39.ytmusic2.audiofx.EqualizerPreset
import com.bagas39.ytmusic2.audiofx.SpeedPreset
import com.bagas39.ytmusic2.player.AudioQuality
import com.bagas39.ytmusic2.player.RepeatMode
import com.bagas39.ytmusic2.stats.ListeningStatsFormatter
import com.bagas39.ytmusic2.stats.ListeningStatsSummary
import com.bagas39.ytmusic2.stats.SmartAutoDownloadMode
import com.bagas39.ytmusic2.stats.StatsTimeWindow
import com.bagas39.ytmusic2.ui.theme.YtmTheme

internal fun Context.isAndroidTvDevice(): Boolean {
    val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    val isTvUiMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    @Suppress("DEPRECATION")
    val hasTvFeature = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
    val noTouchscreen = !packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    return isTvUiMode || hasTvFeature || noTouchscreen
}

@Composable
internal fun rememberIsAndroidTv(): Boolean {
    val context = LocalContext.current
    return remember(context) { context.isAndroidTvDevice() }
}

class PlayerViewController(private val rootView: View) {

    constructor(activity: Activity) : this(activity.findViewById<View>(android.R.id.content))

    private val composeControlDock: ComposeView = rootView.findViewById(R.id.composeControlDock)
    private val mainContentContainer: ViewGroup? = rootView.findViewById(R.id.mainContentContainer)
    private val composeAmbientOverlay: ComposeView? = rootView.findViewById(R.id.composeAmbientOverlay)

    private val stateStore = PlayerUiStateStore()
    internal var uiState by mutableStateOf(stateStore.state)
        private set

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
    var onRequestAllFilesAccessClicked: (() -> Unit)? = null

    val isOfflinePlayerVisible: Boolean
        get() = uiState.offlineVisible

    val isLyricsSheetVisible: Boolean
        get() = uiState.isLyricsSheetVisible

    val isAudioFxSheetVisible: Boolean
        get() = uiState.isAudioFxSheetVisible

    val isControlMenuSheetVisible: Boolean
        get() = uiState.isControlMenuSheetVisible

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
    }

    private inline fun updateState(block: PlayerUiStateStore.() -> Unit) {
        val wasAmbient = uiState.isAmbientModeVisible
        stateStore.block()
        val next = stateStore.state
        uiState = next
        if (wasAmbient != next.isAmbientModeVisible) {
            applyAmbientHostVisibility(next.isAmbientModeVisible)
        }
    }

    private inline fun <T> updateStateAndReturn(block: PlayerUiStateStore.() -> T): T {
        val wasAmbient = uiState.isAmbientModeVisible
        val result = stateStore.block()
        val next = stateStore.state
        uiState = next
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
                val state = uiState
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
                ControlMenuSheet(
                    visible = state.isControlMenuSheetVisible,
                    audioFxState = state.audioFxState,
                    wrappedSummary = state.wrappedSummary,
                    sleepTimerRemainingMs = state.sleepTimerRemainingMs,
                    audioQuality = state.audioQuality,
                    showAllFilesAccessOption = state.showAllFilesAccessOption,
                    onDismiss = { hideControlMenuSheet() },
                    onOpenAmbientMode = { onAmbientModeClicked?.invoke() },
                    onOpenAudioFx = { onAudioFxClicked?.invoke() },
                    onOpenWrapped = { onWrappedClicked?.invoke() },
                    onOpenSleepTimer = { onSleepTimerClicked?.invoke() },
                    onAudioQualitySelected = { quality ->
                        setAudioQuality(quality)
                        onAudioQualityChanged?.invoke(quality)
                    },
                    onRequestAllFilesAccess = { onRequestAllFilesAccessClicked?.invoke() }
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
                    val state = uiState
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
