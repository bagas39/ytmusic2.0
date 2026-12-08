package com.bagas39.ytmusic2.ui.view

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bagas39.ytmusic2.ambient.AmbientArtworkLoader
import com.bagas39.ytmusic2.ambient.AmbientArtworkState
import com.bagas39.ytmusic2.ambient.AmbientBurnInCalculator
import com.bagas39.ytmusic2.ambient.AmbientLyricDisplay
import com.bagas39.ytmusic2.ambient.AmbientLyricResolver
import com.bagas39.ytmusic2.ui.theme.YtmPalette
import com.bagas39.ytmusic2.util.FormatUtils
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

private object AmbientPalette {
    val PureBlack = Color(0xFF000000)
    val CardSurface = Color(0xFF121212)
    val ControlSurface = Color(0xFF181818)
    val VinylBody = Color(0xFF111111)
    val VinylGroove = Color(0xFF282828)
    val VinylRim = Color(0xFF3E3E3E)
    val ControlBorder = Color(0xFF707070)
    val TrackInactive = Color(0xFF333333)
    val ActiveBorder = Color(0xFFFF4D6D)
    val ActiveTintBg = YtmPalette.ActiveTintBg
    val CrimsonPrimary = YtmPalette.CrimsonPrimary
    val AccentLyric = YtmPalette.AccentText
    val TextPrimary = YtmPalette.TextPrimary
    val TextSecondary = YtmPalette.TextSecondary
    val TextMuted = Color(0xFFA0A0A0)
    val FocusRing = YtmPalette.FocusRing
}

private const val PREF_AMBIENT_CAR_MODE = "ambient_car_mode"
private const val PREF_AMBIENT_MOTION_ENABLED = "ambient_motion_enabled"

@Composable
fun OledAmbientModeOverlay(
    visible: Boolean,
    trackTitle: String,
    trackArtist: String,
    artworkSource: String,
    isOfflineMode: Boolean,
    isPlaying: Boolean,
    currentPositionMs: Long,
    durationMs: Long,
    lyricsUiState: LyricsUiState,
    onDismiss: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onRetryLyrics: () -> Unit,
    clockProvider: () -> Pair<String, String> = ::formatClockAndDate
) {
    if (!visible) return

    val context = LocalContext.current
    val isTvMode = remember(context) { context.isAndroidTvDevice() }
    val prefs = remember(context) {
        context.getSharedPreferences("ytm_prefs", Context.MODE_PRIVATE)
    }
    var isCarMode by remember {
        mutableStateOf(prefs.getBoolean(PREF_AMBIENT_CAR_MODE, false))
    }
    var isMotionEnabled by remember {
        mutableStateOf(prefs.getBoolean(PREF_AMBIENT_MOTION_ENABLED, true))
    }
    val systemReducedMotion = remember(context) {
        try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1.0f
            ) == 0f
        } catch (_: Exception) {
            false
        }
    }
    val effectiveMotionEnabled = isMotionEnabled && !systemReducedMotion

    val playButtonFocusRequester = remember { FocusRequester() }
    LaunchedEffect(visible, isTvMode) {
        if (visible && isTvMode) {
            delay(120L)
            try {
                playButtonFocusRequester.requestFocus()
            } catch (_: Exception) {}
        }
    }

    var burnInStep by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(AmbientBurnInCalculator.SHIFT_INTERVAL_MS)
            burnInStep += 1
        }
    }
    val burnInOffset = AmbientBurnInCalculator.offsetForStep(burnInStep)
    val shiftAnimX by animateDpAsState(
        targetValue = burnInOffset.xDp.dp,
        animationSpec = if (systemReducedMotion) snap() else tween(durationMillis = 1200),
        label = "ambientBurnInX"
    )
    val shiftAnimY by animateDpAsState(
        targetValue = burnInOffset.yDp.dp,
        animationSpec = if (systemReducedMotion) snap() else tween(durationMillis = 1200),
        label = "ambientBurnInY"
    )

    // Keep spinning vinyl angle continuous without resetting to zero when paused.
    // Store in a raw state holder so per-frame updates only invalidate draw/graphicsLayer phases.
    val vinylRotationState = remember { mutableFloatStateOf(0f) }
    val rotationDegProvider: () -> Float = remember(vinylRotationState) {
        { vinylRotationState.floatValue }
    }
    LaunchedEffect(isPlaying, effectiveMotionEnabled) {
        if (!isPlaying || !effectiveMotionEnabled) return@LaunchedEffect
        var lastFrameMs = withFrameMillis { it }
        while (true) {
            val frameMs = withFrameMillis { it }
            val deltaSec = ((frameMs - lastFrameMs).coerceIn(0L, 100L)) / 1000f
            lastFrameMs = frameMs
            vinylRotationState.floatValue = (vinylRotationState.floatValue + deltaSec * 15f) % 360f
        }
    }

    var activeArtworkSource by remember { mutableStateOf(artworkSource) }
    activeArtworkSource = artworkSource
    var artworkState by remember { mutableStateOf<AmbientArtworkState>(AmbientArtworkState.Empty) }
    LaunchedEffect(artworkSource) {
        val requestedSource = artworkSource
        AmbientArtworkLoader.load(requestedSource) { state ->
            if (requestedSource == activeArtworkSource) {
                artworkState = state
            }
        }
    }

    val clockPair by produceState(initialValue = clockProvider()) {
        while (true) {
            value = clockProvider()
            delay(1000L)
        }
    }

    val resolvedLyrics = remember(
        trackTitle,
        lyricsUiState,
        currentPositionMs,
        durationMs
    ) {
        AmbientLyricResolver.resolve(
            trackTitle = trackTitle,
            lyricsResult = (lyricsUiState as? LyricsUiState.Ready)?.result,
            isLoading = lyricsUiState is LyricsUiState.Loading,
            isNotFound = lyricsUiState is LyricsUiState.NotFound,
            currentPositionMs = currentPositionMs,
            durationMs = durationMs
        )
    }

    val hostView = LocalView.current
    val hostWindow = remember(context) { context.findActivity()?.window }
    val lifecycleOwner = LocalLifecycleOwner.current
    val trackKey = "$trackTitle|$trackArtist"

    BackHandler(enabled = true, onBack = onDismiss)

    DisposableEffect(hostWindow, hostView, lifecycleOwner) {
        val window = hostWindow
        val prevDecorBackground = window?.decorView?.background
        @Suppress("DEPRECATION")
        val prevStatusBarColor = window?.statusBarColor ?: 0xFF0A0A0A.toInt()
        @Suppress("DEPRECATION")
        val prevNavigationBarColor = window?.navigationBarColor ?: 0xFF0A0A0A.toInt()
        val prevCutoutMode = if (window != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode
        } else {
            0
        }
        val insetsController = window?.let { WindowCompat.getInsetsController(it, hostView) }
        val prevSystemBarsBehavior = insetsController?.systemBarsBehavior
            ?: WindowInsetsControllerCompat.BEHAVIOR_DEFAULT

        fun applyImmersiveMode() {
            if (window == null) return
            window.decorView.background = android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK)
            @Suppress("DEPRECATION")
            window.statusBarColor = android.graphics.Color.BLACK
            @Suppress("DEPRECATION")
            window.navigationBarColor = android.graphics.Color.BLACK
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode =
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            insetsController?.apply {
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }

        applyImmersiveMode()
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                applyImmersiveMode()
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            if (window != null) {
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                window.decorView.background = prevDecorBackground
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode = prevCutoutMode
                    }
                }
                @Suppress("DEPRECATION")
                window.statusBarColor = prevStatusBarColor
                @Suppress("DEPRECATION")
                window.navigationBarColor = prevNavigationBarColor
                insetsController?.apply {
                    systemBarsBehavior = prevSystemBarsBehavior
                    show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }
    }

    val toggleCarMode: () -> Unit = {
        val next = !isCarMode
        isCarMode = next
        prefs.edit().putBoolean(PREF_AMBIENT_CAR_MODE, next).apply()
    }
    val toggleMotion: () -> Unit = {
        val next = !isMotionEnabled
        isMotionEnabled = next
        prefs.edit().putBoolean(PREF_AMBIENT_MOTION_ENABLED, next).apply()
    }

    Surface(
            modifier = Modifier
                .fillMaxSize()
                .onPreviewKeyEvent { keyEvent ->
                    if (keyEvent.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (keyEvent.key) {
                        Key.Escape, Key.Back -> {
                            onDismiss()
                            true
                        }
                        Key.MediaPlayPause -> {
                            onPlayPause()
                            true
                        }
                        Key.MediaPlay -> {
                            if (!isPlaying) onPlayPause()
                            true
                        }
                        Key.MediaPause, Key.MediaStop -> {
                            if (isPlaying) onPlayPause()
                            true
                        }
                        Key.MediaNext -> {
                            onNext()
                            true
                        }
                        Key.MediaPrevious -> {
                            onPrevious()
                            true
                        }
                        else -> false
                    }
                },
            color = AmbientPalette.PureBlack,
            contentColor = AmbientPalette.TextPrimary
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AmbientPalette.PureBlack)
                    .displayCutoutPadding()
                    .offset { IntOffset(shiftAnimX.roundToPx(), shiftAnimY.roundToPx()) }
            ) {
                val availableWidth = maxWidth
                val availableHeight = maxHeight
                val isShortHeight = availableHeight < 400.dp
                val isLandscapeLayout = availableWidth >= 600.dp || availableWidth > availableHeight
                val isNarrowPortrait = !isLandscapeLayout && availableWidth < 410.dp
                val isCompactPortrait = !isLandscapeLayout &&
                    (availableHeight < 560.dp || (isCarMode && availableHeight < 640.dp))

                val contentModifier = Modifier
                    .fillMaxSize()
                    .padding(
                        horizontal = if (isShortHeight) 16.dp else 20.dp,
                        vertical = if (isShortHeight) 10.dp else 18.dp
                    )

                if (isLandscapeLayout) {
                    val discSize = minOf(
                        availableHeight * (if (isShortHeight) 0.52f else 0.56f),
                        availableWidth * 0.28f
                    ).coerceIn(if (isShortHeight) 84.dp else 104.dp, 210.dp)
                    Row(
                        modifier = contentModifier,
                        horizontalArrangement = Arrangement.spacedBy(if (isShortHeight) 16.dp else 20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(0.42f)
                                .fillMaxHeight()
                                .then(if (isShortHeight) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = if (isShortHeight) {
                                Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
                            } else {
                                Arrangement.SpaceBetween
                            }
                        ) {
                            AmbientClockBlock(
                                timeText = clockPair.first,
                                dateText = clockPair.second,
                                isOfflineMode = isOfflineMode,
                                hasTrack = trackTitle.isNotBlank(),
                                isCarMode = isCarMode && !isShortHeight,
                                alignment = Alignment.CenterHorizontally
                            )

                            VinylDiscCenterpiece(
                                discSize = discSize,
                                artworkState = artworkState,
                                rotationDegProvider = rotationDegProvider,
                                isPlaying = isPlaying,
                                isMotionActive = effectiveMotionEnabled,
                                showEqualizerBars = !isCarMode && availableHeight >= 340.dp
                            )

                            if (!isShortHeight) {
                                Spacer(modifier = Modifier.height(4.dp))
                            }
                        }

                        Column(
                            modifier = Modifier
                                .weight(0.58f)
                                .fillMaxHeight()
                                .then(if (isShortHeight) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                            verticalArrangement = if (isShortHeight) {
                                Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
                            } else {
                                Arrangement.SpaceBetween
                            }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AmbientUtilityControls(
                                    isCarMode = isCarMode,
                                    isMotionEnabled = effectiveMotionEnabled,
                                    systemReducedMotion = systemReducedMotion,
                                    compactLabels = isShortHeight,
                                    onToggleCarMode = toggleCarMode,
                                    onToggleMotion = toggleMotion,
                                    onDismiss = onDismiss
                                )
                            }

                            AmbientTrackHeader(
                                trackTitle = trackTitle,
                                trackArtist = trackArtist,
                                isCarMode = isCarMode,
                                centerAligned = false,
                                isCompactHeight = isShortHeight
                            )

                            AmbientLyricSpotlight(
                                lyricDisplay = resolvedLyrics,
                                isCarMode = isCarMode,
                                isCompactHeight = isShortHeight,
                                onRetryLyrics = onRetryLyrics
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(if (isShortHeight) 6.dp else 10.dp)) {
                                AmbientProgressSection(
                                    trackKey = trackKey,
                                    currentPositionMs = currentPositionMs,
                                    durationMs = durationMs,
                                    onSeekTo = onSeekTo
                                )
                                AmbientTransportControls(
                                    isPlaying = isPlaying,
                                    isCarMode = isCarMode,
                                    isCompactHeight = isShortHeight,
                                    playFocusRequester = playButtonFocusRequester,
                                    onPrevious = onPrevious,
                                    onPlayPause = onPlayPause,
                                    onNext = onNext
                                )
                            }
                        }
                    }
                } else {
                    val discSize = minOf(
                        maxWidth * 0.50f,
                        maxHeight * (
                            if (isShortHeight) {
                                if (isCarMode) 0.20f else 0.25f
                            } else {
                                if (isCarMode) 0.21f else 0.26f
                            }
                        )
                    ).coerceIn(if (isShortHeight) 76.dp else 112.dp, 224.dp)

                    Column(
                        modifier = contentModifier.then(
                            if (isCompactPortrait) Modifier.verticalScroll(rememberScrollState()) else Modifier
                        ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = if (isCompactPortrait) {
                            Arrangement.spacedBy(if (isShortHeight) 8.dp else 10.dp)
                        } else {
                            Arrangement.SpaceBetween
                        }
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AmbientClockBlock(
                                    timeText = clockPair.first,
                                    dateText = clockPair.second,
                                    isOfflineMode = isOfflineMode,
                                    hasTrack = trackTitle.isNotBlank(),
                                    isCarMode = isCarMode && !isShortHeight,
                                    alignment = Alignment.Start
                                )

                                if (isNarrowPortrait) {
                                    AmbientCloseButton(onDismiss = onDismiss)
                                } else {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AmbientUtilityControls(
                                            isCarMode = isCarMode,
                                            isMotionEnabled = effectiveMotionEnabled,
                                            systemReducedMotion = systemReducedMotion,
                                            compactLabels = true,
                                            onToggleCarMode = toggleCarMode,
                                            onToggleMotion = toggleMotion,
                                            onDismiss = onDismiss
                                        )
                                    }
                                }
                            }

                            if (isNarrowPortrait) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    AmbientCarModeChip(
                                        isCarMode = isCarMode,
                                        compactLabel = false,
                                        onClick = toggleCarMode,
                                        modifier = Modifier.weight(1f)
                                    )
                                    AmbientMotionChip(
                                        isMotionEnabled = effectiveMotionEnabled,
                                        systemReducedMotion = systemReducedMotion,
                                        compactLabel = false,
                                        onClick = toggleMotion,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        VinylDiscCenterpiece(
                            discSize = discSize,
                            artworkState = artworkState,
                            rotationDegProvider = rotationDegProvider,
                            isPlaying = isPlaying,
                            isMotionActive = effectiveMotionEnabled,
                            showEqualizerBars = !isCarMode && !isShortHeight
                        )

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(if (isShortHeight) 8.dp else 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            AmbientTrackHeader(
                                trackTitle = trackTitle,
                                trackArtist = trackArtist,
                                isCarMode = isCarMode,
                                centerAligned = true,
                                isCompactHeight = isShortHeight
                            )

                            AmbientLyricSpotlight(
                                lyricDisplay = resolvedLyrics,
                                isCarMode = isCarMode,
                                isCompactHeight = isShortHeight,
                                onRetryLyrics = onRetryLyrics
                            )

                            AmbientProgressSection(
                                trackKey = trackKey,
                                currentPositionMs = currentPositionMs,
                                durationMs = durationMs,
                                onSeekTo = onSeekTo
                            )

                            AmbientTransportControls(
                                isPlaying = isPlaying,
                                isCarMode = isCarMode,
                                isCompactHeight = isShortHeight,
                                playFocusRequester = playButtonFocusRequester,
                                onPrevious = onPrevious,
                                onPlayPause = onPlayPause,
                                onNext = onNext
                            )
                        }
                    }
                }
            }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun AmbientClockBlock(
    timeText: String,
    dateText: String,
    isOfflineMode: Boolean,
    hasTrack: Boolean,
    isCarMode: Boolean,
    alignment: Alignment.Horizontal
) {
    val sourceSuffix = if (hasTrack) {
        if (isOfflineMode) " · Offline" else " · Online"
    } else {
        ""
    }
    Column(horizontalAlignment = alignment) {
        Text(
            text = timeText,
            color = AmbientPalette.TextPrimary,
            fontSize = if (isCarMode) 40.sp else 32.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.semantics { contentDescription = "Jam $timeText" }
        )
        Text(
            text = "$dateText$sourceSuffix",
            color = AmbientPalette.TextSecondary,
            fontSize = if (isCarMode) 13.5.sp else 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AmbientUtilityControls(
    isCarMode: Boolean,
    isMotionEnabled: Boolean,
    systemReducedMotion: Boolean,
    compactLabels: Boolean,
    onToggleCarMode: () -> Unit,
    onToggleMotion: () -> Unit,
    onDismiss: () -> Unit
) {
    AmbientCarModeChip(
        isCarMode = isCarMode,
        compactLabel = compactLabels,
        onClick = onToggleCarMode
    )
    AmbientMotionChip(
        isMotionEnabled = isMotionEnabled,
        systemReducedMotion = systemReducedMotion,
        compactLabel = compactLabels,
        onClick = onToggleMotion
    )
    AmbientCloseButton(onDismiss = onDismiss)
}

@Composable
private fun AmbientCarModeChip(
    isCarMode: Boolean,
    compactLabel: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isTvMode = rememberIsAndroidTv()
    var isFocused by remember { mutableStateOf(false) }
    val borderColor = when {
        isFocused -> AmbientPalette.FocusRing
        isCarMode -> AmbientPalette.ActiveBorder
        else -> AmbientPalette.ControlBorder
    }
    val label = when {
        compactLabel && isCarMode -> "Mobil: Aktif"
        compactLabel -> "Mobil"
        isCarMode -> "Mode Mobil: Aktif"
        else -> "Mode Mobil"
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (isCarMode) AmbientPalette.ActiveTintBg else AmbientPalette.CardSurface,
        border = BorderStroke(if (isFocused) 2.dp else 1.dp, borderColor),
        modifier = modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .onFocusChanged { isFocused = isTvMode && it.hasFocus }
            .semantics(mergeDescendants = true) {
                selected = isCarMode
                contentDescription = if (isCarMode) "Mode Mobil aktif, ketuk untuk standar" else "Aktifkan Mode Mobil"
            }
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = AmbientPalette.TextPrimary,
                fontSize = 12.sp,
                fontWeight = if (isCarMode) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun AmbientMotionChip(
    isMotionEnabled: Boolean,
    systemReducedMotion: Boolean,
    compactLabel: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isTvMode = rememberIsAndroidTv()
    var isFocused by remember { mutableStateOf(false) }
    val borderColor = when {
        isFocused -> AmbientPalette.FocusRing
        isMotionEnabled -> AmbientPalette.ControlBorder
        else -> AmbientPalette.ActiveBorder
    }
    val label = when {
        systemReducedMotion -> "Gerak: Mati"
        compactLabel && isMotionEnabled -> "Gerak"
        compactLabel -> "Dijeda"
        isMotionEnabled -> "Gerak: Aktif"
        else -> "Gerak: Dijeda"
    }
    Surface(
        onClick = onClick,
        enabled = !systemReducedMotion,
        shape = RoundedCornerShape(10.dp),
        color = if (isMotionEnabled) AmbientPalette.CardSurface else AmbientPalette.ActiveTintBg,
        border = BorderStroke(if (isFocused) 2.dp else 1.dp, borderColor),
        modifier = modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .onFocusChanged { isFocused = isTvMode && it.hasFocus }
            .semantics(mergeDescendants = true) {
                selected = isMotionEnabled
                contentDescription = if (systemReducedMotion) {
                    "Animasi dimatikan mengikuti setelan sistem"
                } else if (isMotionEnabled) {
                    "Animasi piringan aktif, ketuk untuk menjeda"
                } else {
                    "Animasi piringan dijeda, ketuk untuk mengaktifkan"
                }
            }
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (systemReducedMotion) AmbientPalette.TextMuted else AmbientPalette.TextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun AmbientCloseButton(onDismiss: () -> Unit) {
    val isTvMode = rememberIsAndroidTv()
    var isFocused by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = onDismiss,
        modifier = Modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .onFocusChanged { isFocused = isTvMode && it.hasFocus }
            .semantics { contentDescription = "Keluar dari Mode Ambient" },
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(
            width = if (isFocused) 2.dp else 1.dp,
            color = if (isFocused) AmbientPalette.FocusRing else AmbientPalette.ControlBorder
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = AmbientPalette.CardSurface,
            contentColor = AmbientPalette.TextPrimary
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text("Tutup", fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun VinylDiscCenterpiece(
    discSize: Dp,
    artworkState: AmbientArtworkState,
    rotationDegProvider: () -> Float,
    isPlaying: Boolean,
    isMotionActive: Boolean,
    showEqualizerBars: Boolean
) {
    val vinylGlowAlpha by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 450),
        label = "vinylGlow"
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(discSize)
                .semantics {
                    contentDescription = if (artworkState is AmbientArtworkState.Ready) {
                        "Sampul piringan album"
                    } else {
                        "Piringan musik ambient"
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = size.minDimension / 2f
                if (vinylGlowAlpha > 0.01f) {
                    val haloSpreadPx = 14.dp.toPx()
                    val haloRadius = radius + haloSpreadPx
                    val rimStop = (radius / haloRadius).coerceIn(0.60f, 0.94f)
                    val midStop = (rimStop + (1f - rimStop) * 0.45f).coerceAtMost(0.98f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0f to Color.Transparent,
                                (rimStop * 0.92f) to AmbientPalette.CrimsonPrimary.copy(alpha = 0.22f * vinylGlowAlpha),
                                rimStop to AmbientPalette.CrimsonPrimary.copy(alpha = 0.26f * vinylGlowAlpha),
                                midStop to AmbientPalette.CrimsonPrimary.copy(alpha = 0.10f * vinylGlowAlpha),
                                1f to Color.Transparent
                            ),
                            center = center,
                            radius = haloRadius
                        ),
                        radius = haloRadius,
                        center = center
                    )
                }
                drawCircle(color = AmbientPalette.VinylBody, radius = radius)
                drawCircle(
                    color = AmbientPalette.VinylRim,
                    radius = radius - 1.dp.toPx(),
                    style = Stroke(width = 1.5.dp.toPx())
                )
                listOf(0.92f, 0.85f, 0.78f, 0.71f).forEach { factor ->
                    drawCircle(
                        color = AmbientPalette.VinylGroove,
                        radius = radius * factor,
                        style = Stroke(width = 1.dp.toPx())
                    )
                }
                // Rotate groove glint arcs so motion stays legible even when no cover art is loaded.
                rotate(degrees = rotationDegProvider(), pivot = center) {
                    val arcInset = radius * 0.14f
                    val arcSize = Size(size.width - arcInset * 2f, size.height - arcInset * 2f)
                    if (vinylGlowAlpha > 0.01f) {
                        val arcGlowColor = AmbientPalette.CrimsonPrimary.copy(alpha = 0.16f * vinylGlowAlpha)
                        val arcGlowStroke = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
                        drawArc(
                            color = arcGlowColor,
                            startAngle = -35f,
                            sweepAngle = 55f,
                            useCenter = false,
                            topLeft = Offset(arcInset, arcInset),
                            size = arcSize,
                            style = arcGlowStroke
                        )
                        drawArc(
                            color = arcGlowColor,
                            startAngle = 145f,
                            sweepAngle = 55f,
                            useCenter = false,
                            topLeft = Offset(arcInset, arcInset),
                            size = arcSize,
                            style = arcGlowStroke
                        )
                    }
                    val arcColor = lerp(
                        AmbientPalette.ControlBorder.copy(alpha = 0.45f),
                        AmbientPalette.ActiveBorder.copy(alpha = 0.55f),
                        vinylGlowAlpha
                    )
                    drawArc(
                        color = arcColor,
                        startAngle = -35f,
                        sweepAngle = 55f,
                        useCenter = false,
                        topLeft = Offset(arcInset, arcInset),
                        size = arcSize,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = arcColor,
                        startAngle = 145f,
                        sweepAngle = 55f,
                        useCenter = false,
                        topLeft = Offset(arcInset, arcInset),
                        size = arcSize,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }

            val coverSize = discSize * 0.62f
            when (artworkState) {
                is AmbientArtworkState.Ready -> {
                    val imageBitmap = remember(artworkState.bitmap) {
                        artworkState.bitmap.asImageBitmap()
                    }
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(coverSize)
                            .clip(CircleShape)
                            .graphicsLayer { rotationZ = rotationDegProvider() }
                    )
                }
                is AmbientArtworkState.Loading -> {
                    Surface(
                        modifier = Modifier
                            .size(coverSize)
                            .graphicsLayer { rotationZ = rotationDegProvider() },
                        shape = CircleShape,
                        color = AmbientPalette.ActiveTintBg,
                        border = BorderStroke(1.dp, AmbientPalette.ActiveBorder)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "Memuat...",
                                color = AmbientPalette.TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
                is AmbientArtworkState.Empty,
                is AmbientArtworkState.Fallback -> {
                    Surface(
                        modifier = Modifier
                            .size(coverSize)
                            .graphicsLayer { rotationZ = rotationDegProvider() },
                        shape = CircleShape,
                        color = AmbientPalette.ActiveTintBg,
                        border = BorderStroke(1.dp, AmbientPalette.ActiveBorder)
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            drawCircle(
                                color = AmbientPalette.ControlBorder.copy(alpha = 0.55f),
                                radius = size.minDimension * 0.34f,
                                style = Stroke(width = 1.dp.toPx())
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .size(16.dp)
                    .drawBehind {
                        if (vinylGlowAlpha > 0.01f) {
                            val r = 14.dp.toPx()
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        AmbientPalette.ActiveBorder.copy(alpha = 0.28f * vinylGlowAlpha),
                                        Color.Transparent
                                    ),
                                    center = center,
                                    radius = r
                                ),
                                radius = r,
                                center = center
                            )
                        }
                    }
                    .clip(CircleShape)
                    .background(AmbientPalette.ActiveBorder),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(AmbientPalette.PureBlack)
                )
            }
        }

        if (showEqualizerBars) {
            AmbientCadenceBars(
                rotationDegProvider = rotationDegProvider,
                animate = isPlaying && isMotionActive
            )
        }
    }
}

@Composable
private fun AmbientCadenceBars(
    rotationDegProvider: () -> Float,
    animate: Boolean
) {
    val staticHeights = remember { listOf(6f, 11f, 16f, 11f, 6f) }
    val barColor = if (animate) AmbientPalette.ActiveBorder else AmbientPalette.ControlBorder
    val glowAlpha by animateFloatAsState(
        targetValue = if (animate) 1f else 0f,
        animationSpec = tween(durationMillis = 350),
        label = "ambientBarsGlow"
    )
    Canvas(
        modifier = Modifier
            .width(40.dp)
            .height(18.dp)
    ) {
        if (glowAlpha > 0.01f) {
            val auraRadius = size.width * 0.75f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        AmbientPalette.CrimsonPrimary.copy(alpha = 0.20f * glowAlpha),
                        Color.Transparent
                    ),
                    center = center,
                    radius = auraRadius
                ),
                radius = auraRadius,
                center = center
            )
        }
        val deg = if (animate) rotationDegProvider() else 0f
        val barWidthPx = 4.dp.toPx()
        val gapPx = 5.dp.toPx()
        val cornerPx = 2.dp.toPx()
        val cornerRadius = CornerRadius(cornerPx, cornerPx)
        val glowInflatePx = 2.dp.toPx()
        val glowCornerRadius = CornerRadius(cornerPx + glowInflatePx, cornerPx + glowInflatePx)
        for (index in 0 until 5) {
            val hDp = if (animate) {
                val wave = abs(sin((deg * 0.14) + index * 1.05))
                6f + (12f * wave.toFloat())
            } else {
                staticHeights[index]
            }
            val barHeightPx = hDp.dp.toPx().coerceAtMost(size.height)
            val x = index * (barWidthPx + gapPx)
            val y = (size.height - barHeightPx) / 2f
            if (glowAlpha > 0.01f) {
                drawRoundRect(
                    color = AmbientPalette.CrimsonPrimary.copy(alpha = 0.22f * glowAlpha),
                    topLeft = Offset(x - glowInflatePx, y - glowInflatePx),
                    size = Size(barWidthPx + glowInflatePx * 2f, barHeightPx + glowInflatePx * 2f),
                    cornerRadius = glowCornerRadius
                )
            }
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, y),
                size = Size(barWidthPx, barHeightPx),
                cornerRadius = cornerRadius
            )
        }
    }
}

@Composable
private fun AmbientTrackHeader(
    trackTitle: String,
    trackArtist: String,
    isCarMode: Boolean,
    centerAligned: Boolean,
    isCompactHeight: Boolean = false
) {
    val hasTrack = trackTitle.isNotBlank()
    val displayTitle = if (hasTrack) trackTitle else "Belum Ada Lagu Diputar"
    val displaySubtitle = when {
        !hasTrack -> "Putar lagu dari beranda atau koleksi offline"
        trackArtist.isNotBlank() -> trackArtist
        else -> "YouTube Music"
    }
    val textAlign = if (centerAligned) TextAlign.Center else TextAlign.Start

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (centerAligned) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 2.dp else 4.dp)
    ) {
        Text(
            text = displayTitle,
            color = AmbientPalette.TextPrimary,
            fontSize = when {
                isCompactHeight -> if (isCarMode) 18.sp else 16.sp
                isCarMode -> 22.sp
                else -> 19.sp
            },
            fontWeight = FontWeight.Bold,
            maxLines = if (isCompactHeight) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = textAlign,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { heading() }
        )
        Text(
            text = displaySubtitle,
            color = AmbientPalette.TextSecondary,
            fontSize = when {
                isCompactHeight -> 13.sp
                isCarMode -> 15.sp
                else -> 13.5.sp
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = textAlign,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun AmbientLyricSpotlight(
    lyricDisplay: AmbientLyricDisplay,
    isCarMode: Boolean,
    isCompactHeight: Boolean = false,
    onRetryLyrics: () -> Unit
) {
    val isTvMode = rememberIsAndroidTv()
    val isActiveLine = lyricDisplay is AmbientLyricDisplay.ActiveLine
    val borderColor = if (isActiveLine) AmbientPalette.ActiveBorder else AmbientPalette.ControlBorder

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = AmbientPalette.CardSurface,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = 16.dp,
                    vertical = if (isCompactHeight) 8.dp else 12.dp
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (isCompactHeight) 6.dp else 8.dp)
        ) {
            when (lyricDisplay) {
                is AmbientLyricDisplay.NoTrack -> {
                    Text(
                        text = "Lirik aktif akan tampil di sini saat musik diputar",
                        color = AmbientPalette.TextMuted,
                        fontSize = if (isCarMode && !isCompactHeight) 15.sp else 13.5.sp,
                        textAlign = TextAlign.Center,
                        maxLines = if (isCompactHeight) 1 else 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                is AmbientLyricDisplay.Loading -> {
                    Text(
                        text = "Memuat lirik sinkron...",
                        color = AmbientPalette.TextSecondary,
                        fontSize = if (isCarMode && !isCompactHeight) 16.sp else 14.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 1
                    )
                }
                is AmbientLyricDisplay.SyncedIntro -> {
                    val introText = if (lyricDisplay.upcomingLine.isNotBlank()) {
                        "Intro musik · Selanjutnya: ${lyricDisplay.upcomingLine}"
                    } else {
                        "Intro musik"
                    }
                    Text(
                        text = introText,
                        color = AmbientPalette.TextSecondary,
                        fontSize = if (isCarMode && !isCompactHeight) 16.sp else 14.sp,
                        textAlign = TextAlign.Center,
                        maxLines = if (isCompactHeight) 1 else 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                is AmbientLyricDisplay.ActiveLine -> {
                    Text(
                        text = lyricDisplay.text,
                        color = if (lyricDisplay.isSynced) {
                            AmbientPalette.AccentLyric
                        } else {
                            AmbientPalette.TextPrimary
                        },
                        fontSize = when {
                            isCompactHeight -> if (isCarMode) 16.sp else 14.5.sp
                            isCarMode -> 19.sp
                            else -> 16.sp
                        },
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        maxLines = if (isCompactHeight) 1 else 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                is AmbientLyricDisplay.Unavailable -> {
                    Text(
                        text = "Lirik belum tersedia untuk lagu ini",
                        color = AmbientPalette.TextMuted,
                        fontSize = if (isCarMode && !isCompactHeight) 15.sp else 13.5.sp,
                        textAlign = TextAlign.Center,
                        maxLines = if (isCompactHeight) 1 else 2
                    )
                    if (lyricDisplay.canRetry) {
                        var isRetryFocused by remember { mutableStateOf(false) }
                        OutlinedButton(
                            onClick = onRetryLyrics,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                .onFocusChanged { isRetryFocused = isTvMode && it.hasFocus },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                width = if (isRetryFocused) 2.dp else 1.dp,
                                color = if (isRetryFocused) AmbientPalette.FocusRing else AmbientPalette.ControlBorder
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = AmbientPalette.ControlSurface,
                                contentColor = AmbientPalette.TextPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("Muat Ulang", fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AmbientProgressSection(
    trackKey: String,
    currentPositionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit
) {
    val safePositionMs = currentPositionMs.coerceAtLeast(0L)
    if (durationMs <= 0L) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(AmbientPalette.TrackInactive)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = FormatUtils.formatDuration(safePositionMs),
                    color = AmbientPalette.TextMuted,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "--:--",
                    color = AmbientPalette.TextMuted,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
        return
    }

    val safeDurationMs = durationMs.coerceAtLeast(0L)
    val clampedPosition = safePositionMs.coerceAtMost(safeDurationMs)
    var isDragging by remember(trackKey, safeDurationMs) { mutableStateOf(false) }
    var dragPositionMs by remember(trackKey, safeDurationMs) { mutableFloatStateOf(clampedPosition.toFloat()) }
    val sliderValue = if (isDragging) {
        dragPositionMs.coerceIn(0f, safeDurationMs.toFloat())
    } else {
        clampedPosition.toFloat()
    }
    val displayPositionMs = sliderValue.toLong().coerceIn(0L, safeDurationMs)

    val isTvMode = rememberIsAndroidTv()
    var isSeekFocused by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isTvMode && isSeekFocused) {
                        Modifier.border(1.5.dp, AmbientPalette.FocusRing, RoundedCornerShape(10.dp))
                    } else {
                        Modifier
                    }
                )
        ) {
            Slider(
                value = sliderValue.coerceIn(0f, safeDurationMs.toFloat()),
                onValueChange = { nextValue ->
                    isDragging = true
                    dragPositionMs = nextValue.coerceIn(0f, safeDurationMs.toFloat())
                },
                onValueChangeFinished = {
                    if (!isDragging) return@Slider
                    val targetMs = dragPositionMs.toLong().coerceIn(0L, safeDurationMs)
                    isDragging = false
                    onSeekTo(targetMs)
                },
                valueRange = 0f..safeDurationMs.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = AmbientPalette.TextPrimary,
                    activeTrackColor = AmbientPalette.ActiveBorder,
                    inactiveTrackColor = AmbientPalette.TrackInactive
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { isSeekFocused = isTvMode && it.hasFocus }
                    .onPreviewKeyEvent { keyEvent ->
                        if (keyEvent.type != KeyEventType.KeyDown) {
                            return@onPreviewKeyEvent false
                        }
                        when (keyEvent.key) {
                            Key.DirectionLeft -> {
                                onSeekTo((displayPositionMs - 5_000L).coerceIn(0L, safeDurationMs))
                                true
                            }
                            Key.DirectionRight -> {
                                onSeekTo((displayPositionMs + 5_000L).coerceIn(0L, safeDurationMs))
                                true
                            }
                            else -> false
                        }
                    }
                    .semantics { contentDescription = "Penggeser posisi lagu" }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = FormatUtils.formatDuration(displayPositionMs),
                color = AmbientPalette.TextMuted,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = FormatUtils.formatDuration(safeDurationMs),
                color = AmbientPalette.TextMuted,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun AmbientTransportControls(
    isPlaying: Boolean,
    isCarMode: Boolean,
    isCompactHeight: Boolean = false,
    playFocusRequester: FocusRequester,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit
) {
    val sideMinHeight = when {
        isCompactHeight -> if (isCarMode) 52.dp else 46.dp
        isCarMode -> 72.dp
        else -> 60.dp
    }
    val centerMinHeight = when {
        isCompactHeight -> if (isCarMode) 56.dp else 50.dp
        isCarMode -> 82.dp
        else -> 68.dp
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AmbientSecondaryTransportButton(
            label = "Sebelumnya",
            isPrevious = true,
            minHeight = sideMinHeight,
            isCarMode = isCarMode,
            onClick = onPrevious,
            modifier = Modifier.weight(1f)
        )

        AmbientPrimaryPlayButton(
            isPlaying = isPlaying,
            minHeight = centerMinHeight,
            isCarMode = isCarMode,
            focusRequester = playFocusRequester,
            onClick = onPlayPause,
            modifier = Modifier.weight(1.25f)
        )

        AmbientSecondaryTransportButton(
            label = "Berikutnya",
            isPrevious = false,
            minHeight = sideMinHeight,
            isCarMode = isCarMode,
            onClick = onNext,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun AmbientSecondaryTransportButton(
    label: String,
    isPrevious: Boolean,
    minHeight: Dp,
    isCarMode: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isTvMode = rememberIsAndroidTv()
    var isFocused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = AmbientPalette.CardSurface,
        border = BorderStroke(
            width = if (isFocused) 2.dp else 1.dp,
            color = if (isFocused) AmbientPalette.FocusRing else AmbientPalette.ControlBorder
        ),
        modifier = modifier
            .heightIn(min = minHeight)
            .onFocusChanged { isFocused = isTvMode && it.hasFocus }
            .semantics(mergeDescendants = true) {
                contentDescription = if (isPrevious) "Lagu sebelumnya" else "Lagu berikutnya"
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            MediaSkipVector(
                isPrevious = isPrevious,
                tint = AmbientPalette.TextPrimary,
                size = if (isCarMode) 22.dp else 19.dp
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = label,
                color = AmbientPalette.TextPrimary,
                fontSize = if (isCarMode) 13.sp else 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AmbientPrimaryPlayButton(
    isPlaying: Boolean,
    minHeight: Dp,
    isCarMode: Boolean,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isTvMode = rememberIsAndroidTv()
    var isFocused by remember { mutableStateOf(false) }
    val actionLabel = if (isPlaying) "Jeda" else "Putar"
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = AmbientPalette.CrimsonPrimary,
        border = if (isFocused) {
            BorderStroke(2.dp, AmbientPalette.FocusRing)
        } else {
            null
        },
        modifier = modifier
            .heightIn(min = minHeight)
            .focusRequester(focusRequester)
            .onFocusChanged { isFocused = isTvMode && it.hasFocus }
            .semantics(mergeDescendants = true) {
                contentDescription = if (isPlaying) "Jeda pemutaran" else "Putar lagu"
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MediaPlayPauseVector(
                isPlaying = isPlaying,
                tint = Color.White,
                size = if (isCarMode) 24.dp else 21.dp
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = actionLabel,
                color = Color.White,
                fontSize = if (isCarMode) 17.sp else 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun MediaSkipVector(
    isPrevious: Boolean,
    tint: Color,
    size: Dp
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val barWidth = w * 0.14f
        if (isPrevious) {
            drawRect(color = tint, topLeft = Offset(w * 0.12f, h * 0.18f), size = Size(barWidth, h * 0.64f))
            val tri = Path().apply {
                moveTo(w * 0.30f, h * 0.50f)
                lineTo(w * 0.86f, h * 0.18f)
                lineTo(w * 0.86f, h * 0.82f)
                close()
            }
            drawPath(path = tri, color = tint)
        } else {
            val tri = Path().apply {
                moveTo(w * 0.14f, h * 0.18f)
                lineTo(w * 0.70f, h * 0.50f)
                lineTo(w * 0.14f, h * 0.82f)
                close()
            }
            drawPath(path = tri, color = tint)
            drawRect(color = tint, topLeft = Offset(w * 0.74f, h * 0.18f), size = Size(barWidth, h * 0.64f))
        }
    }
}

@Composable
internal fun MediaPlayPauseVector(
    isPlaying: Boolean,
    tint: Color,
    size: Dp
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        if (isPlaying) {
            val barWidth = w * 0.22f
            drawRect(color = tint, topLeft = Offset(w * 0.20f, h * 0.16f), size = Size(barWidth, h * 0.68f))
            drawRect(color = tint, topLeft = Offset(w * 0.58f, h * 0.16f), size = Size(barWidth, h * 0.68f))
        } else {
            val tri = Path().apply {
                moveTo(w * 0.22f, h * 0.16f)
                lineTo(w * 0.84f, h * 0.50f)
                lineTo(w * 0.22f, h * 0.84f)
                close()
            }
            drawPath(path = tri, color = tint)
        }
    }
}

private fun formatClockAndDate(): Pair<String, String> {
    val now = Date()
    val idLocale = Locale.forLanguageTag("id-ID")
    val timeText = SimpleDateFormat("HH:mm", Locale.US).format(now)
    val dateText = SimpleDateFormat("EEE, d MMM", idLocale).format(now)
    return timeText to dateText
}
