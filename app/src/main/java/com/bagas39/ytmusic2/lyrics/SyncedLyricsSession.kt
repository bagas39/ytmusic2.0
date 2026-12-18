package com.bagas39.ytmusic2.lyrics

import com.bagas39.ytmusic2.ui.view.LyricsUiState
import java.io.File
import kotlinx.coroutines.Job

data class LyricsTrackContext(
    val title: String,
    val artist: String = "",
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val artworkSource: String = "",
    val offlineFile: File? = null
) {
    val isOffline: Boolean
        get() = offlineFile != null

    val trackKey: String
        get() = "$isOffline|${offlineFile?.absolutePath.orEmpty()}|$title|$artist"
}

data class LyricsTrackMetaPayload(
    val title: String,
    val artist: String,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val artworkSource: String,
    val isOfflineMode: Boolean
)

interface LyricsDataPort {
    fun sanitizeTitleAndArtist(rawTitle: String, rawArtist: String): Pair<String, String>
    fun hasLocalLyrics(offlineFile: File): Boolean
    fun fetchLyricsAsync(
        title: String,
        artist: String,
        durationMs: Long,
        offlineFile: File?,
        ignoreLocalCache: Boolean,
        onResult: (LyricsResult?) -> Unit
    ): Job?
}

interface LyricsSurfacePort {
    fun currentTrack(): LyricsTrackContext
    fun isAnyLyricsSurfaceVisible(): Boolean
    fun isActive(): Boolean
    fun updateTrackMeta(meta: LyricsTrackMetaPayload)
    fun updatePlaybackProgress(positionMs: Long, durationMs: Long)
    fun setUiState(state: LyricsUiState)
    fun setOfflineHasLocalLyrics(hasLyrics: Boolean)
}

/**
 * Coordinates synced lyrics state, request ordering, duration upgrades, and offline fallback
 * independently of Android UI controllers.
 */
class SyncedLyricsSession(
    private val data: LyricsDataPort,
    private val surface: LyricsSurfacePort
) {
    private var lastLoadedTrackKey: String = ""
    private var lastLoadedDurationSec: Long = 0L
    private var lastLoadedReady: Boolean = false
    private var lastLoadedIsManual: Boolean = false
    private var requestSeq: Long = 0L
    private var activeFetchJob: Job? = null
    private var destroyed: Boolean = false

    fun syncTrackMeta() {
        val track = surface.currentTrack()
        val offlineFile = track.offlineFile
        if (offlineFile != null) {
            val (cleanTitle, cleanArtist) = data.sanitizeTitleAndArtist(track.title, "")
            surface.updateTrackMeta(
                LyricsTrackMetaPayload(
                    title = cleanTitle.ifBlank { track.title },
                    artist = cleanArtist,
                    isPlaying = track.isPlaying,
                    positionMs = track.positionMs,
                    durationMs = track.durationMs,
                    artworkSource = track.artworkSource.ifBlank { offlineFile.absolutePath },
                    isOfflineMode = true
                )
            )
        } else {
            surface.updateTrackMeta(
                LyricsTrackMetaPayload(
                    title = track.title,
                    artist = track.artist,
                    isPlaying = track.isPlaying,
                    positionMs = track.positionMs,
                    durationMs = track.durationMs,
                    artworkSource = track.artworkSource,
                    isOfflineMode = false
                )
            )
        }
    }

    fun onSurfaceOpened() {
        syncTrackMeta()
        loadCurrentTrack(
            forceRefresh = false,
            recoverFromManualFailure = true,
            fallbackToLocalOnMiss = false
        )
    }

    fun retryCurrentTrack() {
        if (destroyed || !surface.isActive()) return
        if (lastLoadedIsManual && !lastLoadedReady) {
            loadCurrentTrack(
                forceRefresh = false,
                recoverFromManualFailure = true,
                fallbackToLocalOnMiss = false
            )
        } else {
            loadCurrentTrack(
                forceRefresh = true,
                recoverFromManualFailure = false,
                fallbackToLocalOnMiss = true
            )
        }
    }

    fun searchCustomQuery(queryTitle: String, queryArtist: String) {
        val trimmedTitle = queryTitle.trim()
        val trimmedArtist = queryArtist.trim()
        if (trimmedTitle.isBlank() || destroyed || !surface.isActive()) return

        val capturedTrack = surface.currentTrack()
        val capturedTrackKey = capturedTrack.trackKey
        val durationMs = capturedTrack.durationMs
        val requestId = ++requestSeq

        lastLoadedTrackKey = capturedTrackKey
        lastLoadedDurationSec = toDurationSec(durationMs)
        lastLoadedReady = false
        lastLoadedIsManual = true
        surface.setUiState(LyricsUiState.Loading(trimmedTitle, trimmedArtist))

        activeFetchJob?.cancel()
        activeFetchJob = data.fetchLyricsAsync(
            title = trimmedTitle,
            artist = trimmedArtist,
            durationMs = durationMs,
            offlineFile = capturedTrack.offlineFile,
            ignoreLocalCache = true
        ) { result ->
            if (destroyed || !surface.isActive() || requestId != requestSeq) return@fetchLyricsAsync
            val liveTrack = surface.currentTrack()
            if (liveTrack.trackKey != capturedTrackKey) return@fetchLyricsAsync

            val resolvedDurationMs = if (liveTrack.durationMs > 0L) liveTrack.durationMs else durationMs
            val resolvedDurationSec = toDurationSec(resolvedDurationMs)
            if (result != null && result.lines.isNotEmpty()) {
                lastLoadedTrackKey = capturedTrackKey
                lastLoadedDurationSec = resolvedDurationSec
                lastLoadedReady = true
                lastLoadedIsManual = true
                val isSaved = capturedTrack.offlineFile != null && data.hasLocalLyrics(capturedTrack.offlineFile)
                if (capturedTrack.offlineFile != null) {
                    surface.setOfflineHasLocalLyrics(isSaved)
                }
                surface.setUiState(
                    LyricsUiState.Ready(
                        result = result,
                        isOfflineMode = capturedTrack.isOffline,
                        isSavedLocally = isSaved
                    )
                )
            } else {
                lastLoadedTrackKey = capturedTrackKey
                lastLoadedDurationSec = resolvedDurationSec
                lastLoadedReady = false
                lastLoadedIsManual = true
                val hasLocalFallback = capturedTrack.offlineFile != null && data.hasLocalLyrics(capturedTrack.offlineFile)
                surface.setUiState(
                    LyricsUiState.NotFound(
                        title = trimmedTitle,
                        artist = trimmedArtist,
                        reason = if (hasLocalFallback) {
                            MANUAL_SEARCH_OFFLINE_FALLBACK_REASON
                        } else {
                            MANUAL_SEARCH_NOT_FOUND_REASON
                        }
                    )
                )
            }
        }
    }

    fun onOnlineTitleDetected() {
        syncTrackMeta()
    }

    fun onOnlineTrackStateChanged(
        trackChanged: Boolean,
        switchedFromOffline: Boolean,
        durationMs: Long
    ) {
        syncTrackMeta()
        if (trackChanged || switchedFromOffline) {
            lastLoadedIsManual = false
        }
        if (surface.isAnyLyricsSurfaceVisible()) {
            if (switchedFromOffline ||
                trackChanged ||
                (durationMs > 0L && lastLoadedDurationSec == 0L && !lastLoadedIsManual)
            ) {
                loadCurrentTrack(
                    forceRefresh = false,
                    recoverFromManualFailure = false,
                    fallbackToLocalOnMiss = false
                )
            }
        } else if (trackChanged || switchedFromOffline) {
            activeFetchJob?.cancel()
            activeFetchJob = null
            ++requestSeq
        }
    }

    fun onOnlineProgressChanged(positionMs: Long, durationMs: Long) {
        surface.updatePlaybackProgress(positionMs, durationMs)
        if (durationMs > 0L &&
            surface.isAnyLyricsSurfaceVisible() &&
            lastLoadedDurationSec == 0L &&
            !lastLoadedIsManual
        ) {
            val track = surface.currentTrack()
            if (!track.isOffline && track.title.isNotBlank()) {
                loadCurrentTrack(
                    forceRefresh = false,
                    recoverFromManualFailure = false,
                    fallbackToLocalOnMiss = false
                )
            }
        }
    }

    fun onOfflineTrackPrepared(file: File) {
        surface.setOfflineHasLocalLyrics(data.hasLocalLyrics(file))
        syncTrackMeta()
        lastLoadedIsManual = false
        if (surface.isAnyLyricsSurfaceVisible()) {
            loadCurrentTrack(
                forceRefresh = false,
                recoverFromManualFailure = false,
                fallbackToLocalOnMiss = false
            )
        } else {
            activeFetchJob?.cancel()
            activeFetchJob = null
            ++requestSeq
        }
    }

    fun onOfflinePlaybackStateChanged() {
        syncTrackMeta()
    }

    fun onOfflineProgressChanged(positionMs: Long, durationMs: Long) {
        surface.updatePlaybackProgress(positionMs, durationMs)
    }

    fun onPlaybackProgressUpdated(positionMs: Long, durationMs: Long) {
        surface.updatePlaybackProgress(positionMs, durationMs)
    }

    fun onOfflinePlayerStopped() {
        surface.setOfflineHasLocalLyrics(false)
        syncTrackMeta()
        resetCacheAndInvalidatePending()
        if (surface.isAnyLyricsSurfaceVisible()) {
            loadCurrentTrack(
                forceRefresh = false,
                recoverFromManualFailure = false,
                fallbackToLocalOnMiss = false
            )
        }
    }

    fun onLocalLyricsSavedForOfflineFile(file: File) {
        val track = surface.currentTrack()
        if (track.offlineFile?.absolutePath == file.absolutePath) {
            surface.setOfflineHasLocalLyrics(data.hasLocalLyrics(file))
            resetCacheAndInvalidatePending()
            if (surface.isAnyLyricsSurfaceVisible()) {
                loadCurrentTrack(
                    forceRefresh = false,
                    recoverFromManualFailure = false,
                    fallbackToLocalOnMiss = false
                )
            }
        }
    }

    fun onLocalLyricsDeletedForOfflineFile(file: File) {
        val track = surface.currentTrack()
        if (track.offlineFile?.absolutePath == file.absolutePath) {
            surface.setOfflineHasLocalLyrics(false)
            resetCacheAndInvalidatePending()
            val (cleanTitle, cleanArtist) = data.sanitizeTitleAndArtist(
                file.nameWithoutExtension,
                ""
            )
            surface.setUiState(
                LyricsUiState.NotFound(
                    title = cleanTitle.ifBlank { file.nameWithoutExtension },
                    artist = cleanArtist,
                    reason = LOCAL_LYRICS_DELETED_REASON
                )
            )
        }
    }

    fun destroy() {
        destroyed = true
        activeFetchJob?.cancel()
        activeFetchJob = null
        ++requestSeq
    }

    private fun loadCurrentTrack(
        forceRefresh: Boolean,
        recoverFromManualFailure: Boolean,
        fallbackToLocalOnMiss: Boolean
    ) {
        if (destroyed || !surface.isActive()) return
        val track = surface.currentTrack()
        val offlineFile = track.offlineFile
        val isOffline = track.isOffline
        val rawTitle = track.title
        val rawArtist = if (isOffline) "" else track.artist
        val durationMs = track.durationMs
        val durationSec = toDurationSec(durationMs)

        if (rawTitle.isBlank()) {
            resetCacheAndInvalidatePending()
            surface.setUiState(LyricsUiState.Idle)
            return
        }

        val trackKey = track.trackKey
        val isSameTrack = trackKey == lastLoadedTrackKey
        val needsDurationUpgrade = !isOffline &&
            isSameTrack &&
            !lastLoadedIsManual &&
            lastLoadedDurationSec == 0L &&
            durationSec > 0L
        val shouldRecoverManualMiss = recoverFromManualFailure &&
            isSameTrack &&
            lastLoadedIsManual &&
            !lastLoadedReady
        if (!forceRefresh && isSameTrack && !needsDurationUpgrade && !shouldRecoverManualMiss) {
            return
        }

        if (forceRefresh || !isSameTrack || shouldRecoverManualMiss) {
            lastLoadedIsManual = false
        }
        val hadReadyLyrics = !forceRefresh && isSameTrack && lastLoadedReady
        val (cleanTitle, cleanArtist) = data.sanitizeTitleAndArtist(rawTitle, rawArtist)
        val displayTitle = cleanTitle.ifBlank { rawTitle }
        val displayArtist = cleanArtist.ifBlank { rawArtist }
        val requestId = ++requestSeq
        lastLoadedTrackKey = trackKey
        lastLoadedDurationSec = durationSec
        if (!hadReadyLyrics) {
            lastLoadedReady = false
            surface.setUiState(LyricsUiState.Loading(displayTitle, displayArtist))
        }

        val ignoreLocalCache = forceRefresh || needsDurationUpgrade
        activeFetchJob?.cancel()
        activeFetchJob = data.fetchLyricsAsync(
            title = rawTitle,
            artist = rawArtist,
            durationMs = durationMs,
            offlineFile = offlineFile,
            ignoreLocalCache = ignoreLocalCache
        ) { result ->
            if (destroyed || !surface.isActive() || requestId != requestSeq) return@fetchLyricsAsync
            if (surface.currentTrack().trackKey != trackKey) return@fetchLyricsAsync

            if (result != null && result.lines.isNotEmpty()) {
                lastLoadedTrackKey = trackKey
                lastLoadedDurationSec = durationSec
                lastLoadedReady = true
                val isSaved = offlineFile != null && data.hasLocalLyrics(offlineFile)
                if (offlineFile != null) {
                    surface.setOfflineHasLocalLyrics(isSaved)
                }
                surface.setUiState(
                    LyricsUiState.Ready(
                        result = result,
                        isOfflineMode = isOffline,
                        isSavedLocally = isSaved
                    )
                )
            } else if (fallbackToLocalOnMiss &&
                ignoreLocalCache &&
                offlineFile != null &&
                data.hasLocalLyrics(offlineFile)
            ) {
                val fallbackRequestId = ++requestSeq
                activeFetchJob = data.fetchLyricsAsync(
                    title = rawTitle,
                    artist = rawArtist,
                    durationMs = durationMs,
                    offlineFile = offlineFile,
                    ignoreLocalCache = false
                ) { localResult ->
                    if (destroyed || !surface.isActive() || fallbackRequestId != requestSeq) {
                        return@fetchLyricsAsync
                    }
                    if (surface.currentTrack().trackKey != trackKey) return@fetchLyricsAsync

                    if (localResult != null && localResult.lines.isNotEmpty()) {
                        lastLoadedTrackKey = trackKey
                        lastLoadedDurationSec = durationSec
                        lastLoadedReady = true
                        val isSaved = data.hasLocalLyrics(offlineFile)
                        surface.setOfflineHasLocalLyrics(isSaved)
                        surface.setUiState(
                            LyricsUiState.Ready(
                                result = localResult,
                                isOfflineMode = true,
                                isSavedLocally = isSaved
                            )
                        )
                    } else {
                        lastLoadedTrackKey = trackKey
                        lastLoadedDurationSec = durationSec
                        lastLoadedReady = false
                        surface.setUiState(
                            LyricsUiState.NotFound(
                                title = displayTitle,
                                artist = displayArtist,
                                reason = DEFAULT_NOT_FOUND_REASON
                            )
                        )
                    }
                }
            } else if (!needsDurationUpgrade || !hadReadyLyrics) {
                // Keep track key/duration cached on miss so progress ticks do not loop HTTP lookups.
                lastLoadedTrackKey = trackKey
                lastLoadedDurationSec = durationSec
                lastLoadedReady = false
                surface.setUiState(
                    LyricsUiState.NotFound(
                        title = displayTitle,
                        artist = displayArtist,
                        reason = DEFAULT_NOT_FOUND_REASON
                    )
                )
            }
        }
    }

    private fun resetCacheAndInvalidatePending() {
        activeFetchJob?.cancel()
        activeFetchJob = null
        ++requestSeq
        lastLoadedTrackKey = ""
        lastLoadedDurationSec = 0L
        lastLoadedReady = false
        lastLoadedIsManual = false
    }

    private fun toDurationSec(durationMs: Long): Long {
        return if (durationMs > 0L) durationMs / 1000L else 0L
    }

    companion object {
        const val DEFAULT_NOT_FOUND_REASON =
            "Lirik tidak ditemukan di penyimpanan lokal maupun penyedia daring."
        const val MANUAL_SEARCH_OFFLINE_FALLBACK_REASON =
            "Pencarian daring gagal atau tidak cocok. Ketuk Coba Lagi untuk kembali ke lirik lokal."
        const val MANUAL_SEARCH_NOT_FOUND_REASON =
            "Tidak ada kecocokan lirik untuk kata kunci tersebut."
        const val LOCAL_LYRICS_DELETED_REASON =
            "File lirik lokal telah dihapus. Ketuk Coba Lagi untuk mencari ulang."
    }
}
