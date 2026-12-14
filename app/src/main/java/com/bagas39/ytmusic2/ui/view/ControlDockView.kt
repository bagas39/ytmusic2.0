package com.bagas39.ytmusic2.ui.view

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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bagas39.ytmusic2.player.RepeatMode
import com.bagas39.ytmusic2.stats.ListeningStatsFormatter
import com.bagas39.ytmusic2.ui.theme.YtmPalette
import com.bagas39.ytmusic2.util.FormatUtils
import kotlinx.coroutines.delay

data class ControlDockActions(
    val onSetDockExpanded: (Boolean) -> Unit = {},
    val onAdSkipPopupVisibilityChanged: (Boolean) -> Unit = {},
    val onOpenShieldStats: () -> Unit = {},
    val onOfflineClose: () -> Unit = {},
    val onShuffle: () -> Unit = {},
    val onRepeat: () -> Unit = {},
    val onLyrics: () -> Unit = {},
    val onSliderValueChange: (Float) -> Unit = {},
    val onSliderValueChangeFinished: () -> Unit = {},
    val onStepOfflineSeek: (Int) -> Unit = {},
    val onPrevious: () -> Unit = {},
    val onPlayPause: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onDownload: () -> Unit = {},
    val onOffline: () -> Unit = {},
    val onOpenMenu: () -> Unit = {}
)

private fun formatSavedTime(totalSeconds: Int): String =
    ListeningStatsFormatter.formatCompactSeconds(totalSeconds)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun YtmModernControlDock(
    state: PlayerUiState,
    actions: ControlDockActions = ControlDockActions()
) {
    val isTvMode = rememberIsAndroidTv()

    LaunchedEffect(state.adSkipTriggerId) {
        if (state.adSkipTriggerId > 0) {
            actions.onAdSkipPopupVisibilityChanged(true)
            delay(3000L)
            actions.onAdSkipPopupVisibilityChanged(false)
        }
    }

    var isHandleFocused by remember { mutableStateOf(false) }
    val hasActiveMenuSettings = state.hasActiveMenuSettings
    val hasAnyActiveSetting = state.hasAnyActiveSetting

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
                                actions.onSetDockExpanded(false)
                            } else if (dragAmount < -12) {
                                actions.onSetDockExpanded(true)
                            }
                        }
                    }
                    .onFocusChanged { isHandleFocused = isTvMode && it.hasFocus }
                    .then(
                        if (isTvMode && state.isDockExpanded) {
                            Modifier.focusProperties { canFocus = false }
                        } else {
                            Modifier
                                .clickable { actions.onSetDockExpanded(!state.isDockExpanded) }
                                .semantics(mergeDescendants = true) {
                                    contentDescription = if (state.isDockExpanded) {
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
                        .padding(horizontal = 16.dp, vertical = if (state.isDockExpanded) 6.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (state.isDockExpanded) {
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
                visible = state.isDockExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectVerticalDragGestures { _, dragAmount ->
                                if (dragAmount > 20) {
                                    actions.onSetDockExpanded(false)
                                }
                            }
                        }
                ) {
                    AnimatedVisibility(
                        visible = state.adSkipPopupVisible,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        val skipLabel = if (state.lastSkippedCount > 1) {
                            "${state.lastSkippedCount} iklan bertumpuk dilewati (${state.lastSkippedSeconds}d)"
                        } else {
                            "1 iklan dilewati (${state.lastSkippedSeconds}d)"
                        }
                        var isSkipBannerFocused by remember { mutableStateOf(false) }

                        Surface(
                            onClick = actions.onOpenShieldStats,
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
                                    text = "Total: ${state.adSkipTotalCount} · ${formatSavedTime(state.adSkipTotalSeconds)}",
                                    color = YtmPalette.TextMuted,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = state.offlineVisible,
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
                                            text = state.offlineTitle,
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
                                        onClick = actions.onOfflineClose
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OfflineModeChip(
                                        label = if (state.isShuffle) "Acak: Aktif" else "Acak",
                                        isActive = state.isShuffle,
                                        contentDescription = if (state.isShuffle) {
                                            "Mode acak aktif, ketuk untuk mematikan"
                                        } else {
                                            "Aktifkan mode acak"
                                        },
                                        modifier = Modifier.weight(1f),
                                        onClick = actions.onShuffle
                                    )

                                    val isRepeatActive = state.repeatMode != RepeatMode.OFF
                                    val repeatLabel = when (state.repeatMode) {
                                        RepeatMode.OFF -> "Ulang"
                                        RepeatMode.ALL -> "Ulang Semua"
                                        RepeatMode.ONE -> "Ulang 1"
                                    }
                                    OfflineModeChip(
                                        label = repeatLabel,
                                        isActive = isRepeatActive,
                                        contentDescription = "Mode ulang: $repeatLabel",
                                        modifier = Modifier.weight(1f),
                                        onClick = actions.onRepeat
                                    )

                                    val offlineLyricsHighlight = state.isLyricsSheetVisible || state.offlineHasLocalLyrics
                                    OfflineModeChip(
                                        label = "Lirik",
                                        isActive = offlineLyricsHighlight,
                                        contentDescription = "Buka lirik lagu offline",
                                        modifier = Modifier.weight(1f),
                                        onClick = actions.onLyrics
                                    )
                                }

                                val safeMax = state.offlineTotalMs.coerceAtLeast(1000).toFloat()
                                val displayMs = state.displayOfflinePositionMs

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
                                            onValueChange = actions.onSliderValueChange,
                                            onValueChangeFinished = actions.onSliderValueChangeFinished,
                                            valueRange = 0f..safeMax,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(32.dp)
                                                .onFocusChanged { isSeekFocused = isTvMode && it.hasFocus }
                                                .onPreviewKeyEvent { keyEvent ->
                                                    if (keyEvent.type != KeyEventType.KeyDown) {
                                                        return@onPreviewKeyEvent false
                                                    }
                                                    when (keyEvent.key) {
                                                        Key.DirectionLeft -> {
                                                            actions.onStepOfflineSeek(-5_000)
                                                            true
                                                        }
                                                        Key.DirectionRight -> {
                                                            actions.onStepOfflineSeek(5_000)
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
                                        text = FormatUtils.formatDuration(state.offlineTotalMs),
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
                        if (state.offlineVisible || isTvMode) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                DockMediaButton(
                                    isPrevious = true,
                                    contentDescription = "Lagu sebelumnya",
                                    modifier = Modifier.weight(1f).height(44.dp),
                                    onClick = actions.onPrevious
                                )

                                var playFocused by remember { mutableStateOf(false) }
                                val isTransportPlaying = state.isTransportPlaying
                                Button(
                                    onClick = actions.onPlayPause,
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
                                    onClick = actions.onNext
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
                                onClick = actions.onDownload
                            )

                            DockQuickButton(
                                label = "Lirik",
                                icon = DockIconType.LYRICS,
                                isActive = false,
                                contentDescription = "Buka panel lirik",
                                modifier = Modifier.weight(1f),
                                onClick = actions.onLyrics
                            )

                            DockQuickButton(
                                label = "Offline",
                                icon = DockIconType.OFFLINE,
                                isActive = state.offlineVisible,
                                contentDescription = "Buka daftar lagu offline",
                                modifier = Modifier.weight(1f),
                                onClick = actions.onOffline
                            )

                            DockQuickButton(
                                label = "Menu",
                                icon = DockIconType.MENU,
                                isActive = false,
                                hasIndicatorDot = hasActiveMenuSettings,
                                contentDescription = "Buka menu pengaturan, Audio FX, Music Wrapped, kualitas audio, dan sleep timer",
                                modifier = Modifier.weight(1f),
                                onClick = actions.onOpenMenu
                            )
                        }

                        if (!state.adSkipPopupVisible) {
                            val statsPrefix = if (state.adSkipTotalCount > 0) {
                                val saverTag = if (state.dataSaverEnabled) " · Audio Saja aktif" else ""
                                "${state.adSkipTotalCount} iklan dilewati · ${formatSavedTime(state.adSkipTotalSeconds)} dihemat$saverTag"
                            } else {
                                if (state.dataSaverEnabled) {
                                    "YTM Shield · Audio Saja aktif"
                                } else {
                                    "YTM Shield aktif"
                                }
                            }
                            var isStatusFocused by remember { mutableStateOf(false) }

                            Surface(
                                onClick = actions.onOpenShieldStats,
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
                                        color = if (state.dataSaverEnabled) {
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
