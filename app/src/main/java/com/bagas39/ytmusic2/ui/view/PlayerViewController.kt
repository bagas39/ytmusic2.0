package com.bagas39.ytmusic2.ui.view

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.bagas39.ytmusic2.ui.theme.YtmPalette
import com.bagas39.ytmusic2.ui.theme.YtmTheme
import com.bagas39.ytmusic2.util.FormatUtils
import kotlinx.coroutines.delay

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

    private var offlineVisibleState by mutableStateOf(false)
    private var offlineTitleState by mutableStateOf("Memutar File Offline")
    private var offlineCurrentMsState by mutableIntStateOf(0)
    private var offlineTotalMsState by mutableIntStateOf(1000)
    private var sliderDragValueState by mutableFloatStateOf(0f)
    private var isDraggingSliderState by mutableStateOf(false)
    private var playPauseLabelState by mutableStateOf("Putar / Jeda")
    private var sleepTimerRemainingMsState by mutableLongStateOf(0L)
    private var isShuffleState by mutableStateOf(false)
    private var repeatModeState by mutableStateOf(RepeatMode.OFF)

    private var adSkipPopupVisibleState by mutableStateOf(false)
    private var lastSkippedCountState by mutableIntStateOf(1)
    private var lastSkippedSecondsState by mutableIntStateOf(15)
    private var adSkipTotalCountState by mutableIntStateOf(0)
    private var adSkipTotalSecondsState by mutableIntStateOf(0)
    private var adSkipTriggerIdState by mutableIntStateOf(0)
    private var controlMenuSheetVisibleState by mutableStateOf(false)
    private var showAllFilesAccessOptionState by mutableStateOf(false)
    private var shieldStatsSheetVisibleState by mutableStateOf(false)
    private var dataSaverEnabledState by mutableStateOf(false)
    private var audioQualityState by mutableStateOf(AudioQuality.AUTO)

    private var lyricsSheetVisibleState by mutableStateOf(false)
    private var lyricsContentState by mutableStateOf<LyricsUiState>(LyricsUiState.Idle)
    private var lyricsTrackTitleState by mutableStateOf("")
    private var lyricsTrackArtistState by mutableStateOf("")
    private var lyricsPositionMsState by mutableLongStateOf(0L)
    private var lyricsDurationMsState by mutableLongStateOf(0L)
    private var lyricsIsPlayingState by mutableStateOf(false)
    private var offlineHasLocalLyricsState by mutableStateOf(false)
    private var audioFxSheetVisibleState by mutableStateOf(false)
    private var audioFxState by mutableStateOf(AudioFxState())
    private var wrappedSheetVisibleState by mutableStateOf(false)
    private var wrappedSummaryState by mutableStateOf(emptyWrappedSummary())
    private var ambientModeVisibleState by mutableStateOf(false)
    private var ambientArtworkSourceState by mutableStateOf("")
    private var ambientIsOfflineModeState by mutableStateOf(false)
    private var isDockExpanded by mutableStateOf(true)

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
        get() = offlineVisibleState

    val isLyricsSheetVisible: Boolean
        get() = lyricsSheetVisibleState

    val isAudioFxSheetVisible: Boolean
        get() = audioFxSheetVisibleState

    val isControlMenuSheetVisible: Boolean
        get() = controlMenuSheetVisibleState

    val isShieldStatsSheetVisible: Boolean
        get() = shieldStatsSheetVisibleState

    val isWrappedSheetVisible: Boolean
        get() = wrappedSheetVisibleState

    val isAmbientModeVisible: Boolean
        get() = ambientModeVisibleState

    init {
        setupComposeContent()
    }

    private fun setupComposeContent() {
        composeControlDock.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
        composeControlDock.setContent {
            YtmTheme {
                YtmModernControlDock()
                ControlMenuSheet(
                    visible = controlMenuSheetVisibleState,
                    audioFxState = audioFxState,
                    wrappedSummary = wrappedSummaryState,
                    sleepTimerRemainingMs = sleepTimerRemainingMsState,
                    audioQuality = audioQualityState,
                    showAllFilesAccessOption = showAllFilesAccessOptionState,
                    onDismiss = { controlMenuSheetVisibleState = false },
                    onOpenAmbientMode = { onAmbientModeClicked?.invoke() },
                    onOpenAudioFx = { onAudioFxClicked?.invoke() },
                    onOpenWrapped = { onWrappedClicked?.invoke() },
                    onOpenSleepTimer = { onSleepTimerClicked?.invoke() },
                    onAudioQualitySelected = { quality ->
                        audioQualityState = quality
                        onAudioQualityChanged?.invoke(quality)
                    },
                    onRequestAllFilesAccess = { onRequestAllFilesAccessClicked?.invoke() }
                )
                YtmShieldStatsSheet(
                    visible = shieldStatsSheetVisibleState,
                    totalAdsSkipped = adSkipTotalCountState,
                    totalSecondsSaved = adSkipTotalSecondsState,
                    formattedSavedTime = formatSavedTime(adSkipTotalSecondsState),
                    dataSaverEnabled = dataSaverEnabledState,
                    onDismiss = { shieldStatsSheetVisibleState = false },
                    onDataSaverToggled = { isChecked ->
                        dataSaverEnabledState = isChecked
                        onDataSaverToggled?.invoke(isChecked)
                    }
                )
                KaraokeLyricsBottomSheet(
                    visible = lyricsSheetVisibleState,
                    uiState = lyricsContentState,
                    trackTitle = lyricsTrackTitleState,
                    trackArtist = lyricsTrackArtistState,
                    currentPositionMs = lyricsPositionMsState,
                    durationMs = lyricsDurationMsState,
                    isPlaying = lyricsIsPlayingState,
                    onDismiss = { lyricsSheetVisibleState = false },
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
                    visible = audioFxSheetVisibleState,
                    state = audioFxState,
                    onDismiss = { audioFxSheetVisibleState = false },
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
                    visible = wrappedSheetVisibleState,
                    summary = wrappedSummaryState,
                    onDismiss = { wrappedSheetVisibleState = false },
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
                    OledAmbientModeOverlay(
                        visible = ambientModeVisibleState,
                        trackTitle = lyricsTrackTitleState,
                        trackArtist = lyricsTrackArtistState,
                        artworkSource = ambientArtworkSourceState,
                        isOfflineMode = ambientIsOfflineModeState,
                        isPlaying = lyricsIsPlayingState,
                        currentPositionMs = lyricsPositionMsState,
                        durationMs = lyricsDurationMsState,
                        lyricsUiState = lyricsContentState,
                        onDismiss = { setAmbientModeVisible(false) },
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

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    internal fun YtmModernControlDock() {
        val isTvMode = rememberIsAndroidTv()

        LaunchedEffect(adSkipTriggerIdState) {
            if (adSkipTriggerIdState > 0) {
                adSkipPopupVisibleState = true
                delay(3000L)
                adSkipPopupVisibleState = false
            }
        }

        var isHandleFocused by remember { mutableStateOf(false) }
        val hasActiveMenuSettings = audioFxState.isAnyEffectActive ||
            sleepTimerRemainingMsState > 0L
        val hasAnyActiveSetting = hasActiveMenuSettings || dataSaverEnabledState

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = YtmPalette.ObsidianBg
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(
                    thickness = 0.75.dp,
                    color = YtmPalette.SubtleDivider
                )

                Surface(
                    color = Color.Transparent,
                    border = if (isHandleFocused) BorderStroke(1.5.dp, YtmPalette.FocusRing) else null,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .pointerInput(Unit) {
                            detectVerticalDragGestures { _, dragAmount ->
                                if (dragAmount > 12) {
                                    updateDockExpanded(false)
                                } else if (dragAmount < -12) {
                                    updateDockExpanded(true)
                                }
                            }
                        }
                        .onFocusChanged { isHandleFocused = isTvMode && it.hasFocus }
                        .then(
                            if (isTvMode && isDockExpanded) {
                                Modifier.focusProperties { canFocus = false }
                            } else {
                                Modifier
                                    .clickable { updateDockExpanded(!isDockExpanded) }
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = if (isDockExpanded) {
                                            "Sembunyikan panel kontrol"
                                        } else {
                                            "Buka panel kontrol"
                                        }
                                    }
                            }
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = if (isDockExpanded) 6.dp else 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        if (isDockExpanded) {
                            DockChevronIcon(
                                pointingUp = false,
                                color = YtmPalette.TextMuted,
                                modifier = Modifier.size(width = 15.dp, height = 6.5.dp)
                            )
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                DockChevronIcon(
                                    pointingUp = true,
                                    color = YtmPalette.TextSecondary,
                                    modifier = Modifier.size(width = 14.dp, height = 6.dp)
                                )
                                Text(
                                    text = "Kontrol",
                                    color = YtmPalette.TextSecondary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                if (hasAnyActiveSetting) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(YtmPalette.CrimsonPrimary)
                                    )
                                }
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = isDockExpanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectVerticalDragGestures { _, dragAmount ->
                                    if (dragAmount > 20) {
                                        updateDockExpanded(false)
                                    }
                                }
                            }
                    ) {
                        AnimatedVisibility(
                            visible = adSkipPopupVisibleState,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            val skipLabel = if (lastSkippedCountState > 1) {
                                "$lastSkippedCountState iklan bertumpuk dilewati (${lastSkippedSecondsState}d)"
                            } else {
                                "1 iklan dilewati (${lastSkippedSecondsState}d)"
                            }
                            var isSkipBannerFocused by remember { mutableStateOf(false) }

                            Surface(
                                onClick = { shieldStatsSheetVisibleState = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 2.dp)
                                    .heightIn(min = 44.dp)
                                    .onFocusChanged { isSkipBannerFocused = isTvMode && it.hasFocus }
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = "$skipLabel, ketuk untuk statistik iklan"
                                    },
                                shape = RoundedCornerShape(12.dp),
                                color = YtmPalette.SurfaceElevated,
                                border = BorderStroke(
                                    width = if (isSkipBannerFocused) 1.5.dp else 1.dp,
                                    color = if (isSkipBannerFocused) YtmPalette.FocusRing else YtmPalette.ControlBorder
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(YtmPalette.ActiveBorder)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = skipLabel,
                                            color = YtmPalette.TextPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Total: $adSkipTotalCountState · ${formatSavedTime(adSkipTotalSecondsState)}",
                                        color = YtmPalette.TextMuted,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = offlineVisibleState,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 2.dp),
                                shape = RoundedCornerShape(16.dp),
                                color = YtmPalette.SurfaceElevated,
                                border = BorderStroke(1.dp, YtmPalette.ControlBorder)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Pemutar Offline",
                                                color = YtmPalette.AccentText,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = offlineTitleState,
                                                color = YtmPalette.TextPrimary,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.basicMarquee(iterations = 2)
                                            )
                                        }

                                        OfflineModeChip(
                                            label = "Tutup",
                                            isActive = false,
                                            contentDescription = "Tutup pemutar offline",
                                            onClick = { onOfflineCloseClicked?.invoke() }
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OfflineModeChip(
                                            label = if (isShuffleState) "Acak: Aktif" else "Acak",
                                            isActive = isShuffleState,
                                            contentDescription = if (isShuffleState) {
                                                "Mode acak aktif, ketuk untuk mematikan"
                                            } else {
                                                "Aktifkan mode acak"
                                            },
                                            modifier = Modifier.weight(1f),
                                            onClick = { onShuffleClicked?.invoke() }
                                        )

                                        val isRepeatActive = repeatModeState != RepeatMode.OFF
                                        val repeatLabel = when (repeatModeState) {
                                            RepeatMode.OFF -> "Ulang"
                                            RepeatMode.ALL -> "Ulang Semua"
                                            RepeatMode.ONE -> "Ulang 1"
                                        }
                                        OfflineModeChip(
                                            label = repeatLabel,
                                            isActive = isRepeatActive,
                                            contentDescription = "Mode ulang: $repeatLabel",
                                            modifier = Modifier.weight(1f),
                                            onClick = { onRepeatClicked?.invoke() }
                                        )

                                        val offlineLyricsHighlight = lyricsSheetVisibleState || offlineHasLocalLyricsState
                                        OfflineModeChip(
                                            label = "Lirik",
                                            isActive = offlineLyricsHighlight,
                                            contentDescription = "Buka lirik lagu offline",
                                            modifier = Modifier.weight(1f),
                                            onClick = { onLyricsClicked?.invoke() }
                                        )
                                    }

                                    val safeMax = offlineTotalMsState.coerceAtLeast(1000).toFloat()
                                    val displayMs = if (isDraggingSliderState) {
                                        sliderDragValueState.toInt()
                                    } else {
                                        offlineCurrentMsState
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = FormatUtils.formatDuration(displayMs),
                                            color = YtmPalette.TextMuted,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace
                                        )

                                        var isSeekFocused by remember { mutableStateOf(false) }
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(horizontal = 8.dp)
                                                .height(32.dp)
                                                .then(
                                                    if (isTvMode && isSeekFocused) {
                                                        Modifier.border(1.5.dp, YtmPalette.FocusRing, RoundedCornerShape(10.dp))
                                                    } else {
                                                        Modifier
                                                    }
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Slider(
                                                value = displayMs.toFloat().coerceIn(0f, safeMax),
                                                onValueChange = { newVal ->
                                                    if (!isDraggingSliderState) {
                                                        isDraggingSliderState = true
                                                        onSeekTrackingChanged?.invoke(true)
                                                    }
                                                    sliderDragValueState = newVal
                                                },
                                                onValueChangeFinished = {
                                                    if (!isDraggingSliderState) return@Slider
                                                    val targetMs = sliderDragValueState.toInt()
                                                    offlineCurrentMsState = targetMs
                                                    isDraggingSliderState = false
                                                    onSeekTrackingChanged?.invoke(false)
                                                    onSeekTo?.invoke(targetMs)
                                                },
                                                valueRange = 0f..safeMax,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(32.dp)
                                                    .onFocusChanged { isSeekFocused = isTvMode && it.hasFocus }
                                                    .onPreviewKeyEvent { keyEvent ->
                                                        if (keyEvent.type != KeyEventType.KeyDown) {
                                                            return@onPreviewKeyEvent false
                                                        }
                                                        val maxMs = offlineTotalMsState.coerceAtLeast(0)
                                                        when (keyEvent.key) {
                                                            Key.DirectionLeft -> {
                                                                val targetMs = (offlineCurrentMsState - 5_000).coerceIn(0, maxMs)
                                                                offlineCurrentMsState = targetMs
                                                                onSeekTo?.invoke(targetMs)
                                                                true
                                                            }
                                                            Key.DirectionRight -> {
                                                                val targetMs = (offlineCurrentMsState + 5_000).coerceIn(0, maxMs)
                                                                offlineCurrentMsState = targetMs
                                                                onSeekTo?.invoke(targetMs)
                                                                true
                                                            }
                                                            else -> false
                                                        }
                                                    },
                                                colors = SliderDefaults.colors(
                                                    thumbColor = YtmPalette.AccentTextOnDark,
                                                    activeTrackColor = YtmPalette.CrimsonPrimary,
                                                    inactiveTrackColor = YtmPalette.ControlSurface
                                                )
                                            )
                                        }

                                        Text(
                                            text = FormatUtils.formatDuration(offlineTotalMsState),
                                            color = YtmPalette.TextMuted,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (offlineVisibleState || isTvMode) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    DockMediaButton(
                                        isPrevious = true,
                                        contentDescription = "Lagu sebelumnya",
                                        modifier = Modifier.weight(1f).height(44.dp),
                                        onClick = { onPreviousClicked?.invoke() }
                                    )

                                    var playFocused by remember { mutableStateOf(false) }
                                    val isTransportPlaying = if (offlineVisibleState) {
                                        playPauseLabelState == "Jeda"
                                    } else {
                                        lyricsIsPlayingState
                                    }
                                    Button(
                                        onClick = { onPlayPauseClicked?.invoke() },
                                        modifier = Modifier
                                            .weight(1.35f)
                                            .height(46.dp)
                                            .onFocusChanged { playFocused = isTvMode && it.hasFocus }
                                            .semantics {
                                                contentDescription = if (isTransportPlaying) {
                                                    "Jeda pemutaran"
                                                } else {
                                                    "Putar lagu"
                                                }
                                            },
                                        shape = RoundedCornerShape(14.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = YtmPalette.CrimsonPrimary,
                                            contentColor = Color.White
                                        ),
                                        border = if (playFocused) {
                                            BorderStroke(2.dp, YtmPalette.FocusRing)
                                        } else {
                                            null
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp)
                                    ) {
                                        MediaPlayPauseVector(
                                            isPlaying = isTransportPlaying,
                                            tint = Color.White,
                                            size = 20.dp
                                        )
                                    }

                                    DockMediaButton(
                                        isPrevious = false,
                                        contentDescription = "Lagu berikutnya",
                                        modifier = Modifier.weight(1f).height(44.dp),
                                        onClick = { onNextClicked?.invoke() }
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                DockQuickButton(
                                    label = "Unduh",
                                    icon = DockIconType.DOWNLOAD,
                                    isActive = false,
                                    contentDescription = "Unduh lagu yang sedang diputar",
                                    modifier = Modifier.weight(1f),
                                    onClick = { onDownloadClicked?.invoke() }
                                )

                                DockQuickButton(
                                    label = "Lirik",
                                    icon = DockIconType.LYRICS,
                                    isActive = false,
                                    contentDescription = "Buka panel lirik",
                                    modifier = Modifier.weight(1f),
                                    onClick = { onLyricsClicked?.invoke() }
                                )

                                DockQuickButton(
                                    label = "Offline",
                                    icon = DockIconType.OFFLINE,
                                    isActive = offlineVisibleState,
                                    contentDescription = "Buka daftar lagu offline",
                                    modifier = Modifier.weight(1f),
                                    onClick = { onOfflineClicked?.invoke() }
                                )

                                DockQuickButton(
                                    label = "Menu",
                                    icon = DockIconType.MENU,
                                    isActive = false,
                                    hasIndicatorDot = hasActiveMenuSettings,
                                    contentDescription = "Buka menu pengaturan, Audio FX, Music Wrapped, kualitas audio, dan sleep timer",
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        onControlMenuOpened?.invoke()
                                        controlMenuSheetVisibleState = true
                                    }
                                )
                            }

                            if (!adSkipPopupVisibleState) {
                                val statsPrefix = if (adSkipTotalCountState > 0) {
                                    val saverTag = if (dataSaverEnabledState) " · Audio Saja aktif" else ""
                                    "$adSkipTotalCountState iklan dilewati · ${formatSavedTime(adSkipTotalSecondsState)} dihemat$saverTag"
                                } else {
                                    if (dataSaverEnabledState) {
                                        "YTM Shield · Audio Saja aktif"
                                    } else {
                                        "YTM Shield aktif"
                                    }
                                }
                                var isStatusFocused by remember { mutableStateOf(false) }

                                Surface(
                                    onClick = { shieldStatsSheetVisibleState = true },
                                    color = Color.Transparent,
                                    shape = RoundedCornerShape(8.dp),
                                    border = if (isStatusFocused) {
                                        BorderStroke(1.5.dp, YtmPalette.FocusRing)
                                    } else {
                                        null
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 28.dp)
                                        .onFocusChanged { isStatusFocused = isTvMode && it.hasFocus }
                                        .semantics(mergeDescendants = true) {
                                            contentDescription = "$statsPrefix, ketuk untuk membuka YTM Shield dan Mode Audio Saja"
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = statsPrefix,
                                            color = if (dataSaverEnabledState) {
                                                YtmPalette.AccentText
                                            } else {
                                                YtmPalette.TextMuted
                                            },
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun OfflineModeChip(
        label: String,
        isActive: Boolean,
        contentDescription: String,
        modifier: Modifier = Modifier,
        onClick: () -> Unit
    ) {
        val isTvMode = rememberIsAndroidTv()
        var isFocused by remember { mutableStateOf(false) }
        val bgColor = if (isActive) YtmPalette.ActiveTintBg else YtmPalette.ControlSurface
        val borderColor = when {
            isFocused -> YtmPalette.FocusRing
            isActive -> YtmPalette.ActiveBorder
            else -> YtmPalette.ControlBorder
        }
        val textColor = if (isActive) YtmPalette.AccentText else YtmPalette.TextPrimary

        OutlinedButton(
            onClick = onClick,
            modifier = modifier
                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                .onFocusChanged { isFocused = isTvMode && it.hasFocus }
                .semantics(mergeDescendants = true) {
                    selected = isActive
                    this.contentDescription = contentDescription
                },
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = bgColor,
                contentColor = textColor
            ),
            border = BorderStroke(width = if (isFocused) 1.5.dp else 1.dp, color = borderColor),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    @Composable
    private fun DockMediaButton(
        isPrevious: Boolean,
        contentDescription: String,
        modifier: Modifier = Modifier,
        onClick: () -> Unit
    ) {
        val isTvMode = rememberIsAndroidTv()
        var isFocused by remember { mutableStateOf(false) }
        OutlinedButton(
            onClick = onClick,
            modifier = modifier
                .onFocusChanged { isFocused = isTvMode && it.hasFocus }
                .semantics(mergeDescendants = true) {
                    this.contentDescription = contentDescription
                },
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = YtmPalette.ControlSurface,
                contentColor = YtmPalette.TextPrimary
            ),
            border = BorderStroke(
                width = if (isFocused) 1.5.dp else 1.dp,
                color = if (isFocused) YtmPalette.FocusRing else YtmPalette.ControlBorder
            ),
            contentPadding = PaddingValues(horizontal = 8.dp)
        ) {
            MediaSkipVector(
                isPrevious = isPrevious,
                tint = YtmPalette.TextPrimary,
                size = 18.dp
            )
        }
    }

    private enum class DockIconType {
        DOWNLOAD,
        LYRICS,
        OFFLINE,
        MENU
    }

    @Composable
    private fun DockChevronIcon(
        pointingUp: Boolean,
        color: Color,
        modifier: Modifier = Modifier.size(width = 14.dp, height = 8.dp)
    ) {
        Canvas(modifier = modifier) {
            val stroke = 1.6.dp.toPx()
            val padX = size.width * 0.12f
            val midX = size.width * 0.5f
            val topY = if (pointingUp) size.height * 0.8f else size.height * 0.2f
            val tipY = if (pointingUp) size.height * 0.2f else size.height * 0.8f
            drawLine(
                color = color,
                start = Offset(padX, topY),
                end = Offset(midX, tipY),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
            drawLine(
                color = color,
                start = Offset(midX, tipY),
                end = Offset(size.width - padX, topY),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }

    @Composable
    private fun DockVectorIcon(type: DockIconType, tint: Color) {
        Canvas(modifier = Modifier.size(14.dp)) {
            val stroke = 1.8.dp.toPx()
            val w = size.width
            val h = size.height
            when (type) {
                DockIconType.DOWNLOAD -> {
                    val midX = w * 0.5f
                    drawLine(tint, Offset(midX, h * 0.14f), Offset(midX, h * 0.66f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.26f, h * 0.44f), Offset(midX, h * 0.68f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.74f, h * 0.44f), Offset(midX, h * 0.68f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.18f, h * 0.86f), Offset(w * 0.82f, h * 0.86f), strokeWidth = stroke, cap = StrokeCap.Round)
                }
                DockIconType.LYRICS -> {
                    drawLine(tint, Offset(w * 0.14f, h * 0.24f), Offset(w * 0.86f, h * 0.24f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.14f, h * 0.50f), Offset(w * 0.66f, h * 0.50f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.14f, h * 0.76f), Offset(w * 0.76f, h * 0.76f), strokeWidth = stroke, cap = StrokeCap.Round)
                }
                DockIconType.OFFLINE -> {
                    drawCircle(
                        color = tint,
                        radius = w * 0.38f,
                        style = Stroke(width = stroke)
                    )
                    drawCircle(
                        color = tint,
                        radius = w * 0.12f
                    )
                }
                DockIconType.MENU -> {
                    drawLine(tint, Offset(w * 0.16f, h * 0.25f), Offset(w * 0.84f, h * 0.25f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.16f, h * 0.50f), Offset(w * 0.84f, h * 0.50f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.16f, h * 0.75f), Offset(w * 0.84f, h * 0.75f), strokeWidth = stroke, cap = StrokeCap.Round)
                }
            }
        }
    }

    @Composable
    private fun DockQuickButton(
        label: String,
        icon: DockIconType,
        isActive: Boolean,
        modifier: Modifier = Modifier,
        hasIndicatorDot: Boolean = false,
        contentDescription: String? = null,
        onClick: () -> Unit
    ) {
        val isTvMode = rememberIsAndroidTv()
        var isFocused by remember { mutableStateOf(false) }
        val bgColor = if (isActive) YtmPalette.ActiveTintBg else YtmPalette.ControlSurface
        val borderColor = when {
            isFocused -> YtmPalette.FocusRing
            isActive -> YtmPalette.ActiveBorder
            else -> YtmPalette.DockBorder
        }
        val textColor = YtmPalette.TextPrimary
        val iconColor = if (isActive) YtmPalette.ActiveBorder else YtmPalette.TextPrimary.copy(alpha = 0.85f)

        OutlinedButton(
            onClick = onClick,
            modifier = modifier
                .height(42.dp)
                .onFocusChanged { isFocused = isTvMode && it.hasFocus }
                .then(
                    if (contentDescription != null) {
                        Modifier.semantics(mergeDescendants = true) {
                            selected = isActive
                            this.contentDescription = contentDescription
                        }
                    } else {
                        Modifier.semantics { selected = isActive }
                    }
                ),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = bgColor,
                contentColor = textColor
            ),
            border = BorderStroke(width = if (isFocused) 1.5.dp else 1.dp, color = borderColor),
            contentPadding = PaddingValues(horizontal = 6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                DockVectorIcon(type = icon, tint = iconColor)
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (hasIndicatorDot && !isActive) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(YtmPalette.CrimsonPrimary)
                    )
                }
            }
        }
    }

    private fun updateDockExpanded(expanded: Boolean) {
        isDockExpanded = expanded
        if (!expanded && isDraggingSliderState) {
            isDraggingSliderState = false
            onSeekTrackingChanged?.invoke(false)
        }
    }

    fun showOfflinePlayer(title: String, durationMs: Int) {
        offlineTitleState = title
        val safeDuration = if (durationMs > 0) durationMs else 1000
        offlineTotalMsState = safeDuration
        offlineCurrentMsState = 0
        sliderDragValueState = 0f
        isDraggingSliderState = false
        onSeekTrackingChanged?.invoke(false)
        updateDockExpanded(true)
        playPauseLabelState = "Jeda"
        offlineVisibleState = true
    }

    fun hideOfflinePlayer() {
        offlineVisibleState = false
        isDraggingSliderState = false
        onSeekTrackingChanged?.invoke(false)
        playPauseLabelState = "Putar / Jeda"
    }

    fun updatePlayPauseButton(isPlaying: Boolean) {
        playPauseLabelState = if (isPlaying) "Jeda" else "Putar"
    }

    fun updateProgress(currentMs: Int) {
        offlineCurrentMsState = currentMs
        if (!isDraggingSliderState) {
            sliderDragValueState = currentMs.toFloat()
        }
    }

    fun updatePlaybackModes(isShuffle: Boolean, repeatMode: RepeatMode) {
        isShuffleState = isShuffle
        repeatModeState = repeatMode
    }

    fun updateSleepTimerButton(remainingMs: Long) {
        sleepTimerRemainingMsState = remainingMs
    }

    fun setInitialAdStats(totalSkipped: Int, totalSeconds: Int) {
        adSkipTotalCountState = totalSkipped
        adSkipTotalSecondsState = totalSeconds
    }

    fun showAdSkippedPopup(
        skippedCount: Int,
        skippedSeconds: Int,
        totalSkipped: Int,
        totalSeconds: Int
    ) {
        lastSkippedCountState = skippedCount
        lastSkippedSecondsState = skippedSeconds
        adSkipTotalCountState = totalSkipped
        adSkipTotalSecondsState = totalSeconds
        adSkipTriggerIdState += 1
    }

    fun setDataSaverEnabled(enabled: Boolean) {
        dataSaverEnabledState = enabled
    }

    fun setAudioQuality(quality: AudioQuality) {
        audioQualityState = quality
    }

    fun setShowAllFilesAccessOption(show: Boolean) {
        showAllFilesAccessOptionState = show
    }

    fun showLyricsSheet() {
        lyricsSheetVisibleState = true
    }

    fun hideLyricsSheet() {
        lyricsSheetVisibleState = false
    }

    fun showAudioFxSheet() {
        audioFxSheetVisibleState = true
    }

    fun hideAudioFxSheet() {
        audioFxSheetVisibleState = false
    }

    fun updateAudioFxState(state: AudioFxState) {
        audioFxState = state
    }

    fun showControlMenuSheet() {
        controlMenuSheetVisibleState = true
    }

    fun hideControlMenuSheet() {
        controlMenuSheetVisibleState = false
    }

    fun hideShieldStatsSheet() {
        shieldStatsSheetVisibleState = false
    }

    fun showWrappedSheet() {
        wrappedSheetVisibleState = true
    }

    fun hideWrappedSheet() {
        wrappedSheetVisibleState = false
    }

    fun showAmbientMode() {
        setAmbientModeVisible(true)
    }

    fun hideAmbientMode() {
        setAmbientModeVisible(false)
    }

    private fun setAmbientModeVisible(visible: Boolean) {
        if (visible) {
            hideLyricsSheet()
            hideAudioFxSheet()
            hideControlMenuSheet()
            hideShieldStatsSheet()
            hideWrappedSheet()
        }
        ambientModeVisibleState = visible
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
                    if (ambientModeVisibleState) {
                        composeAmbientOverlay.requestFocus()
                    }
                }
            } else {
                val webView = rootView.findViewById<View>(R.id.webViewYoutubeMusic)
                composeControlDock.post {
                    if (!ambientModeVisibleState) {
                        if (!composeControlDock.requestFocus(View.FOCUS_DOWN)) {
                            webView?.requestFocus()
                        }
                    }
                }
            }
        }
    }

    fun updateWrappedSummary(summary: ListeningStatsSummary) {
        wrappedSummaryState = summary
    }

    private fun emptyWrappedSummary(): ListeningStatsSummary {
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

    fun setLyricsUiState(state: LyricsUiState) {
        lyricsContentState = state
    }

    fun setOfflineHasLocalLyrics(hasLyrics: Boolean) {
        offlineHasLocalLyricsState = hasLyrics
    }

    fun updateLyricsTrackMeta(
        title: String,
        artist: String,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        artworkSource: String = ambientArtworkSourceState,
        isOfflineMode: Boolean = ambientIsOfflineModeState
    ) {
        lyricsTrackTitleState = title
        lyricsTrackArtistState = artist
        lyricsIsPlayingState = isPlaying
        lyricsPositionMsState = positionMs.coerceAtLeast(0L)
        lyricsDurationMsState = durationMs.coerceAtLeast(0L)
        ambientArtworkSourceState = artworkSource
        ambientIsOfflineModeState = isOfflineMode
    }

    fun updateLyricsPlaybackProgress(positionMs: Long, durationMs: Long) {
        lyricsPositionMsState = positionMs.coerceAtLeast(0L)
        if (durationMs > 0L) {
            lyricsDurationMsState = durationMs
        }
    }
}
