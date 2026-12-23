package com.bagas39.ytmusic2.ui.view

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bagas39.ytmusic2.data.local.db.PlaylistTrackEntity
import com.bagas39.ytmusic2.data.local.db.PlaylistWithCount
import com.bagas39.ytmusic2.player.RepeatMode
import com.bagas39.ytmusic2.playlist.HybridQueueState
import com.bagas39.ytmusic2.ui.components.YtmSheetScaffold
import com.bagas39.ytmusic2.ui.components.rememberTvFocusState
import com.bagas39.ytmusic2.ui.components.trackTvFocus
import com.bagas39.ytmusic2.ui.components.tvFocusBorder
import com.bagas39.ytmusic2.ui.theme.YtmPalette
import com.bagas39.ytmusic2.ui.theme.rememberIsAndroidTv
import com.bagas39.ytmusic2.util.FormatUtils

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaylistManagerSheet(
    visible: Boolean,
    state: PlaylistSheetUiState,
    onDismiss: () -> Unit,
    onSelectPlaylist: (String?) -> Unit,
    onCreatePlaylist: (name: String, description: String) -> Unit,
    onRenamePlaylist: (playlistId: String, newName: String, newDescription: String) -> Unit,
    onDeletePlaylist: (playlistId: String) -> Unit,
    onPlayPlaylist: (playlistId: String, startIndex: Int) -> Unit,
    onAddActiveTrackToPlaylist: (playlistId: String) -> Unit,
    onMoveTrackUp: (playlistId: String, entryId: Long) -> Unit,
    onMoveTrackDown: (playlistId: String, entryId: Long) -> Unit,
    onRemoveTrack: (playlistId: String, entryId: Long) -> Unit,
    onHybridToggleShuffle: () -> Unit,
    onHybridCycleRepeat: () -> Unit,
    onHybridStopQueue: () -> Unit,
    onExportJson: () -> Unit,
    onImportJson: () -> Unit,
    onExportM3u: (playlistId: String?) -> Unit,
    onImportM3u: () -> Unit
) {
    val closeFocusRequester = remember { FocusRequester() }
    val isTvMode = rememberIsAndroidTv()

    var showCreateForm by remember(visible) { mutableStateOf(false) }
    var newName by remember(visible) { mutableStateOf("") }
    var newDescription by remember(visible) { mutableStateOf("") }
    var editingPlaylistId by remember(visible, state.selectedPlaylistId) { mutableStateOf<String?>(null) }
    var editName by remember(visible, state.selectedPlaylistId) { mutableStateOf("") }
    var editDescription by remember(visible, state.selectedPlaylistId) { mutableStateOf("") }
    var confirmDeleteId by remember(visible, state.selectedPlaylistId) { mutableStateOf<String?>(null) }

    val selectedPlaylist = state.selectedPlaylist

    YtmSheetScaffold(
        visible = visible,
        onDismiss = onDismiss,
        initialFocusRequester = closeFocusRequester,
        maxHeightFraction = 0.88f,
        applyImePadding = true
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectedPlaylist != null) {
                SecondarySheetButton(
                    text = "Kembali",
                    contentDesc = "Kembali ke daftar playlist",
                    isTvMode = isTvMode,
                    onClick = { onSelectPlaylist(null) }
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = selectedPlaylist?.name ?: "Playlist Campuran",
                    color = YtmPalette.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() }
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (selectedPlaylist != null) {
                        "${state.selectedPlaylistTracks.size} lagu online & offline"
                    } else {
                        "Gabungkan lagu online & offline dalam satu antrean"
                    },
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
                    .semantics { contentDescription = "Tutup pengelola playlist" },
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

        HorizontalDivider(thickness = 1.dp, color = YtmPalette.SubtleDivider)

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.hybridQueueState.isActive) {
                item(key = "active_hybrid_queue") {
                    ActiveHybridQueueBar(
                        queueState = state.hybridQueueState,
                        isTvMode = isTvMode,
                        onToggleShuffle = onHybridToggleShuffle,
                        onCycleRepeat = onHybridCycleRepeat,
                        onStopQueue = onHybridStopQueue
                    )
                }
            }

            if (selectedPlaylist == null) {
                state.activeTrack?.let { active ->
                    item(key = "active_track_banner") {
                        ActiveTrackBannerCard(activeTrack = active)
                    }
                }

                item(key = "create_playlist_section") {
                    if (showCreateForm) {
                        PlaylistEditorCard(
                            heading = "Buat Playlist Baru",
                            name = newName,
                            description = newDescription,
                            confirmLabel = "Buat",
                            isTvMode = isTvMode,
                            onNameChange = { newName = it },
                            onDescriptionChange = { newDescription = it },
                            onCancel = {
                                showCreateForm = false
                                newName = ""
                                newDescription = ""
                            },
                            onConfirm = {
                                val trimmed = newName.trim()
                                if (trimmed.isNotEmpty()) {
                                    onCreatePlaylist(trimmed, newDescription.trim())
                                    showCreateForm = false
                                    newName = ""
                                    newDescription = ""
                                }
                            }
                        )
                    } else {
                        PrimarySheetButton(
                            text = "+ Buat Playlist Baru",
                            contentDesc = "Buat playlist baru",
                            enabled = true,
                            isTvMode = isTvMode,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { showCreateForm = true }
                        )
                    }
                }

                if (state.playlists.isEmpty()) {
                    item(key = "empty_playlists") {
                        EmptyPlaylistStateCard(
                            title = "Belum ada playlist campuran",
                            subtitle = "Buat playlist baru untuk menggabungkan lagu online YouTube Music dan file offline."
                        )
                    }
                } else {
                    items(
                        items = state.playlists,
                        key = { it.playlistId }
                    ) { playlist ->
                        val isEditing = editingPlaylistId == playlist.playlistId
                        val isConfirmingDelete = confirmDeleteId == playlist.playlistId
                        val isQueueActive = state.hybridQueueState.isActive &&
                            state.hybridQueueState.playlistId == playlist.playlistId

                        if (isEditing) {
                            PlaylistEditorCard(
                                heading = "Ubah Nama Playlist",
                                name = editName,
                                description = editDescription,
                                confirmLabel = "Simpan",
                                isTvMode = isTvMode,
                                onNameChange = { editName = it },
                                onDescriptionChange = { editDescription = it },
                                onCancel = { editingPlaylistId = null },
                                onConfirm = {
                                    val trimmed = editName.trim()
                                    if (trimmed.isNotEmpty()) {
                                        onRenamePlaylist(
                                            playlist.playlistId,
                                            trimmed,
                                            editDescription.trim()
                                        )
                                        editingPlaylistId = null
                                    }
                                }
                            )
                        } else {
                            PlaylistSummaryCard(
                                playlist = playlist,
                                isQueueActive = isQueueActive,
                                hasActiveTrack = state.activeTrack != null,
                                isConfirmingDelete = isConfirmingDelete,
                                isBackupBusy = state.isBackupBusy,
                                isTvMode = isTvMode,
                                onOpenDetail = { onSelectPlaylist(playlist.playlistId) },
                                onPlay = { onPlayPlaylist(playlist.playlistId, 0) },
                                onAddActiveTrack = { onAddActiveTrackToPlaylist(playlist.playlistId) },
                                onStartRename = {
                                    editingPlaylistId = playlist.playlistId
                                    editName = playlist.name
                                    editDescription = playlist.description
                                    confirmDeleteId = null
                                },
                                onExportM3u = { onExportM3u(playlist.playlistId) },
                                onRequestDelete = {
                                    confirmDeleteId = playlist.playlistId
                                    editingPlaylistId = null
                                },
                                onConfirmDelete = {
                                    confirmDeleteId = null
                                    onDeletePlaylist(playlist.playlistId)
                                },
                                onCancelDelete = { confirmDeleteId = null }
                            )
                        }
                    }
                }

                item(key = "backup_restore_card") {
                    BackupRestoreCard(
                        isBusy = state.isBackupBusy,
                        isTvMode = isTvMode,
                        onExportJson = onExportJson,
                        onImportJson = onImportJson,
                        onExportM3u = { onExportM3u(null) },
                        onImportM3u = onImportM3u
                    )
                }
            } else {
                item(key = "selected_playlist_actions") {
                    val isEditing = editingPlaylistId == selectedPlaylist.playlistId
                    val isConfirmingDelete = confirmDeleteId == selectedPlaylist.playlistId
                    if (isEditing) {
                        PlaylistEditorCard(
                            heading = "Ubah Nama Playlist",
                            name = editName,
                            description = editDescription,
                            confirmLabel = "Simpan",
                            isTvMode = isTvMode,
                            onNameChange = { editName = it },
                            onDescriptionChange = { editDescription = it },
                            onCancel = { editingPlaylistId = null },
                            onConfirm = {
                                val trimmed = editName.trim()
                                if (trimmed.isNotEmpty()) {
                                    onRenamePlaylist(
                                        selectedPlaylist.playlistId,
                                        trimmed,
                                        editDescription.trim()
                                    )
                                    editingPlaylistId = null
                                }
                            }
                        )
                    } else {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = YtmPalette.HeaderSurface,
                            border = BorderStroke(1.dp, YtmPalette.DockBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (selectedPlaylist.description.isNotBlank()) {
                                    Text(
                                        text = selectedPlaylist.description,
                                        color = YtmPalette.TextMuted,
                                        fontSize = 12.sp
                                    )
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    PrimarySheetButton(
                                        text = "Putar Semua",
                                        contentDesc = "Putar semua lagu di ${selectedPlaylist.name}",
                                        enabled = state.selectedPlaylistTracks.isNotEmpty(),
                                        isTvMode = isTvMode,
                                        onClick = { onPlayPlaylist(selectedPlaylist.playlistId, 0) }
                                    )
                                    if (state.activeTrack != null) {
                                        SecondarySheetButton(
                                            text = "+ Lagu Aktif",
                                            contentDesc = "Tambah lagu aktif ke ${selectedPlaylist.name}",
                                            isTvMode = isTvMode,
                                            onClick = { onAddActiveTrackToPlaylist(selectedPlaylist.playlistId) }
                                        )
                                    }
                                    SecondarySheetButton(
                                        text = "Ubah Nama",
                                        contentDesc = "Ubah nama playlist ${selectedPlaylist.name}",
                                        isTvMode = isTvMode,
                                        onClick = {
                                            editingPlaylistId = selectedPlaylist.playlistId
                                            editName = selectedPlaylist.name
                                            editDescription = selectedPlaylist.description
                                            confirmDeleteId = null
                                        }
                                    )
                                    SecondarySheetButton(
                                        text = "Ekspor M3U",
                                        contentDesc = "Ekspor ${selectedPlaylist.name} ke M3U",
                                        enabled = !state.isBackupBusy,
                                        isTvMode = isTvMode,
                                        onClick = { onExportM3u(selectedPlaylist.playlistId) }
                                    )
                                    if (isConfirmingDelete) {
                                        DangerConfirmRow(
                                            playlistName = selectedPlaylist.name,
                                            isTvMode = isTvMode,
                                            onConfirm = {
                                                confirmDeleteId = null
                                                onDeletePlaylist(selectedPlaylist.playlistId)
                                            },
                                            onCancel = { confirmDeleteId = null }
                                        )
                                    } else {
                                        SecondarySheetButton(
                                            text = "Hapus",
                                            contentDesc = "Hapus playlist ${selectedPlaylist.name}",
                                            isTvMode = isTvMode,
                                            onClick = {
                                                confirmDeleteId = selectedPlaylist.playlistId
                                                editingPlaylistId = null
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (state.selectedPlaylistTracks.isEmpty()) {
                    item(key = "empty_tracks") {
                        EmptyPlaylistStateCard(
                            title = "Playlist masih kosong",
                            subtitle = if (state.activeTrack != null) {
                                "Tekan + Lagu Aktif untuk menambahkan lagu yang sedang diputar."
                            } else {
                                "Putar lagu online atau offline lalu tambahkan ke playlist ini."
                            }
                        )
                    }
                } else {
                    itemsIndexed(
                        items = state.selectedPlaylistTracks,
                        key = { _, item -> item.entryId }
                    ) { index, track ->
                        val isCurrentlyPlaying = state.hybridQueueState.isActive &&
                            state.hybridQueueState.playlistId == selectedPlaylist.playlistId &&
                            state.hybridQueueState.currentTrack?.entryId == track.entryId
                        PlaylistTrackRow(
                            track = track,
                            index = index,
                            totalCount = state.selectedPlaylistTracks.size,
                            isPlayingInQueue = isCurrentlyPlaying,
                            isTvMode = isTvMode,
                            onPlayFromHere = { onPlayPlaylist(selectedPlaylist.playlistId, index) },
                            onMoveUp = { onMoveTrackUp(selectedPlaylist.playlistId, track.entryId) },
                            onMoveDown = { onMoveTrackDown(selectedPlaylist.playlistId, track.entryId) },
                            onRemove = { onRemoveTrack(selectedPlaylist.playlistId, track.entryId) }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveHybridQueueBar(
    queueState: HybridQueueState,
    isTvMode: Boolean,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onStopQueue: () -> Unit
) {
    val currentTitle = queueState.currentTrack?.title ?: "Antrean aktif"
    val positionLabel = if (queueState.currentIndex >= 0 && queueState.items.isNotEmpty()) {
        "${queueState.currentIndex + 1}/${queueState.items.size}"
    } else {
        "${queueState.items.size} lagu"
    }
    val repeatLabel = when (queueState.repeatMode) {
        RepeatMode.OFF -> "Repeat: Off"
        RepeatMode.ALL -> "Repeat: Semua"
        RepeatMode.ONE -> "Repeat: Satu"
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = YtmPalette.ActiveTintBg,
        border = BorderStroke(1.dp, YtmPalette.ActiveBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "Antrean Aktif: ${queueState.playlistName}",
                        color = YtmPalette.AccentText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = currentTitle,
                        color = YtmPalette.TextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = positionLabel,
                    color = YtmPalette.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ToggleChipButton(
                    label = if (queueState.isShuffle) "Shuffle: Aktif" else "Shuffle: Off",
                    isSelected = queueState.isShuffle,
                    contentDesc = "Ubah mode acak antrean campuran",
                    isTvMode = isTvMode,
                    onClick = onToggleShuffle
                )
                ToggleChipButton(
                    label = repeatLabel,
                    isSelected = queueState.repeatMode != RepeatMode.OFF,
                    contentDesc = "Ubah mode ulang antrean campuran",
                    isTvMode = isTvMode,
                    onClick = onCycleRepeat
                )
                SecondarySheetButton(
                    text = "Hentikan Antrean",
                    contentDesc = "Hentikan antrean playlist campuran",
                    isTvMode = isTvMode,
                    onClick = onStopQueue
                )
            }
        }
    }
}

@Composable
private fun ActiveTrackBannerCard(activeTrack: ActiveTrackSummary) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = YtmPalette.SurfaceElevated,
        border = BorderStroke(1.dp, YtmPalette.DockBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SourceBadge(isOnline = !activeTrack.isOffline)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Lagu aktif siap ditambahkan",
                    color = YtmPalette.TextMuted,
                    fontSize = 11.sp
                )
                Text(
                    text = if (activeTrack.artist.isNotBlank()) {
                        "${activeTrack.title} · ${activeTrack.artist}"
                    } else {
                        activeTrack.title
                    },
                    color = YtmPalette.TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaylistSummaryCard(
    playlist: PlaylistWithCount,
    isQueueActive: Boolean,
    hasActiveTrack: Boolean,
    isConfirmingDelete: Boolean,
    isBackupBusy: Boolean,
    isTvMode: Boolean,
    onOpenDetail: () -> Unit,
    onPlay: () -> Unit,
    onAddActiveTrack: () -> Unit,
    onStartRename: () -> Unit,
    onExportM3u: () -> Unit,
    onRequestDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onCancelDelete: () -> Unit
) {
    var isCardFocused by rememberTvFocusState()
    val borderColor = when {
        isCardFocused -> YtmPalette.FocusRing
        isQueueActive -> YtmPalette.ActiveBorder
        else -> YtmPalette.DockBorder
    }

    Surface(
        onClick = onOpenDetail,
        shape = RoundedCornerShape(14.dp),
        color = if (isQueueActive) YtmPalette.ActiveTintBg else YtmPalette.HeaderSurface,
        border = BorderStroke(if (isCardFocused) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .trackTvFocus(isTvMode) { isCardFocused = it }
            .semantics(mergeDescendants = false) {
                contentDescription = "Playlist ${playlist.name}, ${playlist.trackCount} lagu"
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = playlist.name,
                        color = YtmPalette.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = if (playlist.description.isNotBlank()) {
                        "${playlist.trackCount} lagu · ${playlist.description}"
                    } else {
                        "${playlist.trackCount} lagu"
                    }
                    Text(
                        text = subtitle,
                        color = if (isQueueActive) YtmPalette.AccentText else YtmPalette.TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "Detail >",
                    color = YtmPalette.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            if (isConfirmingDelete) {
                DangerConfirmRow(
                    playlistName = playlist.name,
                    isTvMode = isTvMode,
                    onConfirm = onConfirmDelete,
                    onCancel = onCancelDelete
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PrimarySheetButton(
                        text = "Putar",
                        contentDesc = "Putar playlist ${playlist.name}",
                        enabled = playlist.trackCount > 0,
                        isTvMode = isTvMode,
                        onClick = onPlay
                    )
                    if (hasActiveTrack) {
                        SecondarySheetButton(
                            text = "+ Lagu",
                            contentDesc = "Tambah lagu aktif ke ${playlist.name}",
                            isTvMode = isTvMode,
                            onClick = onAddActiveTrack
                        )
                    }
                    SecondarySheetButton(
                        text = "Ubah Nama",
                        contentDesc = "Ubah nama playlist ${playlist.name}",
                        isTvMode = isTvMode,
                        onClick = onStartRename
                    )
                    SecondarySheetButton(
                        text = "Ekspor M3U",
                        contentDesc = "Ekspor ${playlist.name} ke M3U",
                        enabled = !isBackupBusy,
                        isTvMode = isTvMode,
                        onClick = onExportM3u
                    )
                    SecondarySheetButton(
                        text = "Hapus",
                        contentDesc = "Hapus playlist ${playlist.name}",
                        isTvMode = isTvMode,
                        onClick = onRequestDelete
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaylistTrackRow(
    track: PlaylistTrackEntity,
    index: Int,
    totalCount: Int,
    isPlayingInQueue: Boolean,
    isTvMode: Boolean,
    onPlayFromHere: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit
) {
    var isFocused by rememberTvFocusState()
    val borderColor = when {
        isFocused -> YtmPalette.FocusRing
        isPlayingInQueue -> YtmPalette.ActiveBorder
        else -> YtmPalette.DockBorder
    }

    Surface(
        onClick = onPlayFromHere,
        shape = RoundedCornerShape(12.dp),
        color = if (isPlayingInQueue) YtmPalette.ActiveTintBg else YtmPalette.HeaderSurface,
        border = BorderStroke(if (isFocused) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .trackTvFocus(isTvMode) { isFocused = it }
            .semantics(mergeDescendants = false) {
                contentDescription = "${track.title}, ${if (track.sourceType == PlaylistTrackEntity.SOURCE_ONLINE) "Online" else "Offline"}"
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SourceBadge(isOnline = track.sourceType == PlaylistTrackEntity.SOURCE_ONLINE)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        color = if (isPlayingInQueue) YtmPalette.AccentText else YtmPalette.TextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = buildList {
                        if (track.artist.isNotBlank()) add(track.artist)
                        if (track.durationMs > 0L) add(FormatUtils.formatDuration(track.durationMs))
                    }.joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            color = YtmPalette.TextMuted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SecondarySheetButton(
                    text = "Naik",
                    contentDesc = "Geser naik ${track.title}",
                    enabled = index > 0,
                    isTvMode = isTvMode,
                    onClick = onMoveUp
                )
                SecondarySheetButton(
                    text = "Turun",
                    contentDesc = "Geser turun ${track.title}",
                    enabled = index < totalCount - 1,
                    isTvMode = isTvMode,
                    onClick = onMoveDown
                )
                SecondarySheetButton(
                    text = "Hapus",
                    contentDesc = "Hapus lagu ${track.title} dari playlist",
                    isTvMode = isTvMode,
                    onClick = onRemove
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackupRestoreCard(
    isBusy: Boolean,
    isTvMode: Boolean,
    onExportJson: () -> Unit,
    onImportJson: () -> Unit,
    onExportM3u: () -> Unit,
    onImportM3u: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = YtmPalette.HeaderSurface,
        border = BorderStroke(1.dp, YtmPalette.DockBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column {
                Text(
                    text = "Backup & Restore Portabel",
                    color = YtmPalette.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (isBusy) {
                        "Memproses backup..."
                    } else {
                        "JSON menyimpan playlist + statistik. M3U menyimpan playlist. Restore selalu mode gabung aman."
                    },
                    color = if (isBusy) YtmPalette.AccentText else YtmPalette.TextMuted,
                    fontSize = 12.sp
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SecondarySheetButton(
                    text = "Ekspor JSON",
                    contentDesc = "Ekspor backup JSON",
                    enabled = !isBusy,
                    isTvMode = isTvMode,
                    onClick = onExportJson
                )
                SecondarySheetButton(
                    text = "Impor JSON",
                    contentDesc = "Impor backup JSON",
                    enabled = !isBusy,
                    isTvMode = isTvMode,
                    onClick = onImportJson
                )
                SecondarySheetButton(
                    text = "Ekspor M3U",
                    contentDesc = "Ekspor semua playlist ke M3U",
                    enabled = !isBusy,
                    isTvMode = isTvMode,
                    onClick = onExportM3u
                )
                SecondarySheetButton(
                    text = "Impor M3U",
                    contentDesc = "Impor playlist dari M3U",
                    enabled = !isBusy,
                    isTvMode = isTvMode,
                    onClick = onImportM3u
                )
            }
        }
    }
}

@Composable
private fun PlaylistEditorCard(
    heading: String,
    name: String,
    description: String,
    confirmLabel: String,
    isTvMode: Boolean,
    onNameChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = YtmPalette.ActiveBorder,
        unfocusedBorderColor = YtmPalette.ControlBorder,
        focusedTextColor = YtmPalette.TextPrimary,
        unfocusedTextColor = YtmPalette.TextPrimary,
        focusedLabelColor = YtmPalette.AccentText,
        unfocusedLabelColor = YtmPalette.TextMuted,
        cursorColor = YtmPalette.ActiveBorder
    )
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = YtmPalette.DialogSurface,
        border = BorderStroke(1.dp, YtmPalette.DockBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = heading,
                color = YtmPalette.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            OutlinedTextField(
                value = name,
                onValueChange = onNameChange,
                label = { Text("Nama playlist") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = description,
                onValueChange = onDescriptionChange,
                label = { Text("Deskripsi (opsional)") },
                singleLine = true,
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SecondarySheetButton(
                    text = "Batal",
                    contentDesc = "Batal simpan playlist",
                    isTvMode = isTvMode,
                    modifier = Modifier.weight(1f),
                    onClick = onCancel
                )
                PrimarySheetButton(
                    text = confirmLabel,
                    contentDesc = "$confirmLabel playlist",
                    enabled = name.isNotBlank(),
                    isTvMode = isTvMode,
                    modifier = Modifier.weight(1f),
                    onClick = onConfirm
                )
            }
        }
    }
}

@Composable
private fun DangerConfirmRow(
    playlistName: String,
    isTvMode: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Hapus playlist?",
            color = YtmPalette.AccentText,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        SecondarySheetButton(
            text = "Batal",
            contentDesc = "Batal hapus $playlistName",
            isTvMode = isTvMode,
            onClick = onCancel
        )
        PrimarySheetButton(
            text = "Ya, Hapus",
            contentDesc = "Konfirmasi hapus $playlistName",
            enabled = true,
            isTvMode = isTvMode,
            onClick = onConfirm
        )
    }
}

@Composable
private fun EmptyPlaylistStateCard(title: String, subtitle: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = YtmPalette.HeaderSurface,
        border = BorderStroke(1.dp, YtmPalette.DockBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                color = YtmPalette.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                color = YtmPalette.TextMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }
    }
}

@Composable
private fun SourceBadge(isOnline: Boolean) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (isOnline) YtmPalette.ActiveTintBg else YtmPalette.ControlSurface,
        border = BorderStroke(
            width = 1.dp,
            color = if (isOnline) YtmPalette.ActiveBorder else YtmPalette.ControlBorder
        )
    ) {
        Text(
            text = if (isOnline) "ONLINE" else "OFFLINE",
            color = if (isOnline) YtmPalette.AccentText else YtmPalette.TextSecondary,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun PrimarySheetButton(
    text: String,
    contentDesc: String,
    enabled: Boolean,
    isTvMode: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var isFocused by rememberTvFocusState()
    val shape = RoundedCornerShape(10.dp)
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = YtmPalette.CrimsonPrimary,
            contentColor = YtmPalette.TextPrimary,
            disabledContainerColor = YtmPalette.ControlSurface,
            disabledContentColor = YtmPalette.TextMuted
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        modifier = modifier
            .heightIn(min = 40.dp)
            .trackTvFocus(isTvMode) { isFocused = it }
            .tvFocusBorder(isFocused = isFocused, shape = shape)
            .semantics { contentDescription = contentDesc }
    ) {
        Text(text = text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun SecondarySheetButton(
    text: String,
    contentDesc: String,
    isTvMode: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    var isFocused by rememberTvFocusState()
    val shape = RoundedCornerShape(10.dp)
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        border = BorderStroke(
            width = if (isFocused) 1.5.dp else 1.dp,
            color = if (isFocused) YtmPalette.FocusRing else YtmPalette.ControlBorder
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = YtmPalette.ControlSurface,
            contentColor = YtmPalette.TextPrimary,
            disabledContainerColor = YtmPalette.ControlSurface,
            disabledContentColor = YtmPalette.TextMuted
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        modifier = modifier
            .heightIn(min = 38.dp)
            .trackTvFocus(isTvMode) { isFocused = it }
            .semantics { contentDescription = contentDesc }
    ) {
        Text(text = text, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun ToggleChipButton(
    label: String,
    isSelected: Boolean,
    contentDesc: String,
    isTvMode: Boolean,
    onClick: () -> Unit
) {
    var isFocused by rememberTvFocusState()
    val shape = RoundedCornerShape(10.dp)
    val borderColor = when {
        isFocused -> YtmPalette.FocusRing
        isSelected -> YtmPalette.ActiveBorder
        else -> YtmPalette.ControlBorder
    }
    Surface(
        onClick = onClick,
        shape = shape,
        color = if (isSelected) YtmPalette.ActiveTintBg else YtmPalette.ControlSurface,
        border = BorderStroke(if (isFocused) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier
            .heightIn(min = 38.dp)
            .trackTvFocus(isTvMode) { isFocused = it }
            .semantics(mergeDescendants = true) {
                selected = isSelected
                contentDescription = contentDesc
            }
    ) {
        Text(
            text = label,
            color = if (isSelected) YtmPalette.AccentText else YtmPalette.TextPrimary,
            fontSize = 12.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
        )
    }
}
