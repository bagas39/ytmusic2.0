package com.bagas39.ytmusic2.ui.view

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bagas39.ytmusic2.stats.ArtistStatEntry
import com.bagas39.ytmusic2.stats.ListeningStatsFormatter
import com.bagas39.ytmusic2.stats.ListeningStatsSummary
import com.bagas39.ytmusic2.stats.SmartAutoDownloadMode
import com.bagas39.ytmusic2.stats.StatsTimeWindow
import com.bagas39.ytmusic2.stats.TrackStatEntry
import com.bagas39.ytmusic2.ui.components.YtmSheetScaffold
import com.bagas39.ytmusic2.ui.components.rememberTvFocusState
import com.bagas39.ytmusic2.ui.components.trackTvFocus
import com.bagas39.ytmusic2.ui.theme.YtmPalette
import com.bagas39.ytmusic2.ui.theme.rememberIsAndroidTv

@Composable
fun PersonalMusicWrappedSheet(
    visible: Boolean,
    summary: ListeningStatsSummary,
    onDismiss: () -> Unit,
    onSelectWindow: (StatsTimeWindow) -> Unit,
    onSelectSmartAutoDownloadMode: (SmartAutoDownloadMode) -> Unit,
    onClearHistoryClicked: () -> Unit
) {
    val closeFocusRequester = remember { FocusRequester() }
    val isTvMode = rememberIsAndroidTv()

    YtmSheetScaffold(
        visible = visible,
        onDismiss = onDismiss,
        initialFocusRequester = closeFocusRequester,
        maxHeightFraction = 0.88f
    ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Music Wrapped",
                            color = YtmPalette.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.semantics { heading() }
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Ringkasan dengar lokal di perangkat ini",
                            color = YtmPalette.TextMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    var isCloseFocused by rememberTvFocusState()
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                            .focusRequester(closeFocusRequester)
                            .trackTvFocus(isTvMode) { isCloseFocused = it }
                            .semantics { contentDescription = "Tutup panel Music Wrapped" },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            width = if (isCloseFocused) 1.5.dp else 1.dp,
                            color = if (isCloseFocused) YtmPalette.FocusRing else YtmPalette.ControlBorder
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = YtmPalette.ControlSurface,
                            contentColor = YtmPalette.TextPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text("Tutup", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }

                HorizontalDivider(
                    thickness = 1.dp,
                    color = YtmPalette.SubtleDivider
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    WrappedWindowSwitcher(
                        selectedWindow = summary.window,
                        onSelectWindow = onSelectWindow
                    )

                    WrappedHeroSummaryCard(summary = summary)

                    if (summary.topTracks.isEmpty()) {
                        WrappedEmptyStateCard(
                            summary = summary,
                            onSelectWindow = onSelectWindow
                        )
                    } else {
                        TopTracksSection(tracks = summary.topTracks)
                        TopArtistsSection(artists = summary.topArtists)
                    }

                    SmartAutoDownloadCard(
                        selectedMode = summary.smartAutoDownloadMode,
                        threshold = summary.smartAutoDownloadThreshold,
                        onSelectMode = onSelectSmartAutoDownloadMode
                    )

                    if (summary.allTimeTotalPlays > 0 || summary.allTimeTotalListenMs > 0L) {
                        var isResetFocused by rememberTvFocusState()
                        OutlinedButton(
                            onClick = onClearHistoryClicked,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 44.dp)
                                .trackTvFocus(isTvMode) { isResetFocused = it }
                                .semantics {
                                    contentDescription = "Reset riwayat putaran lokal"
                                },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                width = if (isResetFocused) 1.5.dp else 1.dp,
                                color = if (isResetFocused) YtmPalette.FocusRing else YtmPalette.ControlBorder
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = YtmPalette.ControlSurface,
                                contentColor = YtmPalette.TextSecondary
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "Reset Riwayat Putaran",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
    }
}

@Composable
private fun WrappedWindowSwitcher(
    selectedWindow: StatsTimeWindow,
    onSelectWindow: (StatsTimeWindow) -> Unit
) {
    val isTvMode = rememberIsAndroidTv()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StatsTimeWindow.entries.forEach { window ->
            val isSelected = selectedWindow == window
            var isFocused by rememberTvFocusState()
            val borderColor = when {
                isFocused -> YtmPalette.FocusRing
                isSelected -> YtmPalette.ActiveBorder
                else -> YtmPalette.DockBorder
            }
            Surface(
                onClick = { onSelectWindow(window) },
                shape = RoundedCornerShape(10.dp),
                color = if (isSelected) YtmPalette.ActiveTintBg else YtmPalette.ControlSurface,
                border = BorderStroke(if (isFocused) 1.5.dp else 1.dp, borderColor),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .trackTvFocus(isTvMode) { isFocused = it }
                    .semantics(mergeDescendants = true) {
                        selected = isSelected
                        contentDescription = "Tampilkan statistik ${window.displayName}"
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = window.displayName,
                        color = if (isSelected) Color.White else YtmPalette.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun WrappedHeroSummaryCard(summary: ListeningStatsSummary) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = YtmPalette.HeaderSurface,
        border = BorderStroke(1.dp, YtmPalette.DockBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Total waktu dengar · ${summary.window.displayName}",
                    color = YtmPalette.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = ListeningStatsFormatter.formatListenDuration(summary.totalListenMs),
                    color = YtmPalette.TextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }

            HorizontalDivider(
                thickness = 0.75.dp,
                color = YtmPalette.SubtleDivider
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                WrappedMetricColumn(
                    label = "Putaran",
                    value = "${summary.totalPlays}x",
                    caption = "${summary.uniqueTracksCount} lagu",
                    modifier = Modifier.weight(1f)
                )

                Box(
                    modifier = Modifier
                        .padding(horizontal = 10.dp)
                        .width(1.dp)
                        .height(32.dp)
                        .background(YtmPalette.SubtleDivider)
                )

                WrappedMetricColumn(
                    label = "Artis",
                    value = summary.uniqueArtistsCount.toString(),
                    caption = "tercatat",
                    modifier = Modifier.weight(1f)
                )

                Box(
                    modifier = Modifier
                        .padding(horizontal = 10.dp)
                        .width(1.dp)
                        .height(32.dp)
                        .background(YtmPalette.SubtleDivider)
                )

                WrappedMetricColumn(
                    label = "Iklan diblokir",
                    value = summary.adsSkipped.toString(),
                    caption = "${ListeningStatsFormatter.formatCompactSeconds(summary.adSecondsSaved)} hemat",
                    modifier = Modifier.weight(1f)
                )
            }

            if (
                summary.window == StatsTimeWindow.LAST_7_DAYS && (
                    summary.allTimeTotalPlays > summary.totalPlays ||
                        summary.allTimeAdsSkipped > summary.adsSkipped ||
                        summary.allTimeTotalListenMs > summary.totalListenMs
                    )
            ) {
                Text(
                    text = "Sepanjang waktu: ${ListeningStatsFormatter.formatListenDuration(summary.allTimeTotalListenMs)} · ${summary.allTimeTotalPlays} putaran · ${summary.allTimeAdsSkipped} iklan",
                    color = YtmPalette.TextMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

@Composable
private fun WrappedMetricColumn(
    label: String,
    value: String,
    caption: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            color = YtmPalette.TextMuted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            color = YtmPalette.TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = caption,
            color = YtmPalette.TextMuted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun WrappedEmptyStateCard(
    summary: ListeningStatsSummary,
    onSelectWindow: (StatsTimeWindow) -> Unit
) {
    val isTvMode = rememberIsAndroidTv()
    val hasOlderHistory = summary.window == StatsTimeWindow.LAST_7_DAYS && summary.allTimeTotalPlays > 0
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = YtmPalette.HeaderSurface,
        border = BorderStroke(1.dp, YtmPalette.DockBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (hasOlderHistory) {
                    "Belum ada putaran di 7 hari terakhir"
                } else {
                    "Belum ada riwayat putaran"
                },
                color = YtmPalette.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (hasOlderHistory) {
                    "Riwayat sebelumnya masih tersimpan di tab Semua Waktu. Putar lagu minimal 15 detik untuk mulai mencatat minggu ini."
                } else {
                    "Putar lagu online atau offline minimal 15 detik. Top 5 lagu, artis favorit, dan total waktu dengar akan tercatat otomatis di perangkat ini."
                },
                color = YtmPalette.TextMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
            if (hasOlderHistory) {
                var isFocused by rememberTvFocusState()
                OutlinedButton(
                    onClick = { onSelectWindow(StatsTimeWindow.ALL_TIME) },
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .heightIn(min = 44.dp)
                        .trackTvFocus(isTvMode) { isFocused = it }
                        .semantics { contentDescription = "Pindah ke tab Semua Waktu" },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        width = if (isFocused) 1.5.dp else 1.dp,
                        color = if (isFocused) YtmPalette.FocusRing else YtmPalette.ControlBorder
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = YtmPalette.ControlSurface,
                        contentColor = YtmPalette.TextPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Lihat Semua Waktu",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun TopTracksSection(tracks: List<TrackStatEntry>) {
    val maxPlayCount = tracks.maxOfOrNull { it.playCount }?.coerceAtLeast(1) ?: 1

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Top 5 Lagu",
                color = YtmPalette.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = "${tracks.size} teratas",
                color = YtmPalette.TextMuted,
                fontSize = 11.5.sp
            )
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = YtmPalette.HeaderSurface,
            border = BorderStroke(1.dp, YtmPalette.DockBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                tracks.forEachIndexed { index, track ->
                    if (index > 0) {
                        HorizontalDivider(
                            thickness = 0.75.dp,
                            color = YtmPalette.SubtleDivider,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                    }
                    TopTrackRow(
                        rank = index + 1,
                        track = track,
                        barFraction = (track.playCount.toFloat() / maxPlayCount.toFloat()).coerceIn(0.08f, 1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun TopTrackRow(
    rank: Int,
    track: TrackStatEntry,
    barFraction: Float
) {
    val durationText = ListeningStatsFormatter.formatListenDuration(track.totalListenMs)
    val subtitleText = if (track.artist.isNotBlank()) {
        "${track.artist} · $durationText"
    } else {
        durationText
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "#$rank",
            color = if (rank == 1) YtmPalette.AccentText else YtmPalette.TextMuted,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.widthIn(min = 24.dp)
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = track.title,
                color = YtmPalette.TextPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitleText,
                color = if (track.artist.isNotBlank()) YtmPalette.TextSecondary else YtmPalette.TextMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(YtmPalette.SubtleDivider)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(barFraction)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (rank == 1) YtmPalette.CrimsonPrimary else YtmPalette.ControlBorder)
                )
            }
        }

        Text(
            text = "${track.playCount}x",
            color = YtmPalette.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun TopArtistsSection(artists: List<ArtistStatEntry>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Top 5 Artis",
            color = YtmPalette.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() }
        )

        if (artists.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = YtmPalette.HeaderSurface,
                border = BorderStroke(1.dp, YtmPalette.DockBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Nama artis belum terdeteksi dari lagu yang diputar.",
                    color = YtmPalette.TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                )
            }
            return
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = YtmPalette.HeaderSurface,
            border = BorderStroke(1.dp, YtmPalette.DockBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                artists.forEachIndexed { index, artist ->
                    if (index > 0) {
                        HorizontalDivider(
                            thickness = 0.75.dp,
                            color = YtmPalette.SubtleDivider,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "#${index + 1}",
                            color = if (index == 0) YtmPalette.AccentText else YtmPalette.TextMuted,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.widthIn(min = 24.dp)
                        )

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = artist.artist,
                                color = YtmPalette.TextPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${artist.uniqueTrackCount} lagu · ${ListeningStatsFormatter.formatListenDuration(artist.totalListenMs)}",
                                color = YtmPalette.TextMuted,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Text(
                            text = "${artist.playCount}x",
                            color = YtmPalette.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmartAutoDownloadCard(
    selectedMode: SmartAutoDownloadMode,
    threshold: Int,
    onSelectMode: (SmartAutoDownloadMode) -> Unit
) {
    val isTvMode = rememberIsAndroidTv()
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = YtmPalette.HeaderSurface,
        border = BorderStroke(1.dp, YtmPalette.DockBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Smart Auto-Download",
                    color = YtmPalette.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = "Berlaku untuk lagu online yang sudah diputar lebih dari ${threshold - 1} kali.",
                    color = YtmPalette.TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SmartAutoDownloadMode.entries.forEach { mode ->
                    val isSelected = selectedMode == mode
                    var isChipFocused by rememberTvFocusState()
                    val chipBorder = when {
                        isChipFocused -> YtmPalette.FocusRing
                        isSelected -> YtmPalette.ActiveBorder
                        else -> YtmPalette.DockBorder
                    }
                    val chipLabel = when (mode) {
                        SmartAutoDownloadMode.SUGGEST -> "Tawarkan"
                        SmartAutoDownloadMode.AUTO -> "Otomatis"
                        SmartAutoDownloadMode.OFF -> "Nonaktif"
                    }
                    Surface(
                        onClick = { onSelectMode(mode) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) YtmPalette.ActiveTintBg else YtmPalette.ControlSurface,
                        border = BorderStroke(if (isChipFocused) 1.5.dp else 1.dp, chipBorder),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .trackTvFocus(isTvMode) { isChipFocused = it }
                            .semantics(mergeDescendants = true) {
                                selected = isSelected
                                contentDescription = "Mode Smart Auto-Download: ${mode.displayName}"
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = chipLabel,
                                color = if (isSelected) Color.White else YtmPalette.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            val modeDescription = when (selectedMode) {
                SmartAutoDownloadMode.SUGGEST -> "Menampilkan dialog tawaran unduh saat lagu diputar lebih dari ${threshold - 1} kali."
                SmartAutoDownloadMode.AUTO -> "Mengunduh lagu favorit otomatis di latar belakang jika izin penyimpanan aktif."
                SmartAutoDownloadMode.OFF -> "Pengingat dan unduhan otomatis dimatikan."
            }
            Text(
                text = modeDescription,
                color = YtmPalette.TextSecondary,
                fontSize = 11.5.sp,
                lineHeight = 16.sp
            )
        }
    }
}
