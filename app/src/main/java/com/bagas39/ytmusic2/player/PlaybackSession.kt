package com.bagas39.ytmusic2.player

/**
 * Identifies which playback engine currently owns active media presentation.
 */
enum class PlaybackSource {
    ONLINE,
    OFFLINE
}

/**
 * Platform-independent representation of Android audio focus transitions.
 */
enum class AudioFocusChange {
    LOSS,
    LOSS_TRANSIENT,
    LOSS_TRANSIENT_CAN_DUCK,
    GAIN
}

/**
 * Immutable notification state emitted by [PlaybackSession] to the foreground service adapter.
 */
data class PlaybackNotificationPayload(
    val title: String,
    val artist: String,
    val isPlaying: Boolean,
    val durationMs: Long,
    val positionMs: Long,
    val artworkSource: String,
    val playbackSpeed: Float
)

/**
 * Snapshot of active online metadata reported by `KeepAliveWebView`.
 */
data class OnlineTrackSnapshot(
    val title: String = "",
    val artist: String = "",
    val artworkUrl: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
)

/**
 * Snapshot of active native offline track metadata reported by `OfflinePlayerManager`.
 */
data class OfflineTrackSnapshot(
    val title: String,
    val filePath: String,
    val playlistIndex: Int,
    val playlistSize: Int,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long
)

/**
 * Outcome returned when online song state changes so callers can keep Wrapped and Lyrics synced.
 */
data class OnlineStateOutcome(
    val activeOnline: Boolean,
    val switchedFromOffline: Boolean,
    val trackChanged: Boolean
)

/**
 * Result of processing an offline playback state change after Audio Focus validation.
 */
data class OfflineStateChangeResult(
    val accepted: Boolean,
    val isPlaying: Boolean
)

/**
 * Clamped seek result identifying which playback engine handled the seek.
 */
data class SeekResult(
    val isOffline: Boolean,
    val positionMs: Long,
    val durationMs: Long
)

/**
 * Unified snapshot of active playback across online and offline sources.
 */
data class PlaybackSessionState(
    val activeSource: PlaybackSource,
    val title: String,
    val artist: String,
    val artworkSource: String,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val isDucked: Boolean,
    val isSleepTimerPauseSuppressed: Boolean
)

/**
 * Seam for controlling and querying online `KeepAliveWebView` playback.
 */
interface OnlinePlaybackPort {
    fun playPrevious()
    fun playNext()
    fun resume()
    fun togglePlayPause()
    fun pause()
    fun seekTo(positionMs: Long)
    fun captureCurrentSong()
}

/**
 * Seam for controlling and querying native offline playback.
 */
interface OfflinePlaybackPort {
    val isOfflineActive: Boolean
    val isPlaying: Boolean
    val currentPositionMs: Long
    val currentDurationMs: Long
    val currentTrack: OfflineTrackSnapshot?
    fun playPrevious()
    fun playNext()
    fun resume()
    fun togglePlayPause()
    fun pause()
    fun stop()
    fun seekTo(positionMs: Long)
    fun setDucked(ducked: Boolean)
}

/**
 * Seam wrapping Android audio focus, external audio inspection, clock, speed, and notification delivery.
 */
interface PlaybackPlatformPort {
    fun elapsedRealtimeMs(): Long
    fun requestAudioFocus(): Boolean
    fun abandonAudioFocus()
    fun isCallAudioActive(): Boolean
    fun isNonMediaAudioActive(): Boolean
    fun isGlobalMediaAudioActive(): Boolean
    fun isScreenInteractive(): Boolean
    fun currentPlaybackSpeed(): Float
    fun emitNotification(payload: PlaybackNotificationPayload)
}

/**
 * Arbitrates active playback between online **KeepAliveWebView** streams and offline tracks,
 * enforces **Audio Focus Yield**, routes transport controls, and coordinates notifications.
 */
class PlaybackSession(
    private val onlinePort: OnlinePlaybackPort,
    private val offlinePort: OfflinePlaybackPort,
    private val platform: PlaybackPlatformPort
) {

    var currentOnlineTrack: OnlineTrackSnapshot = OnlineTrackSnapshot()
        private set

    var hasAudioFocus: Boolean = false
        private set

    var isAudioDucked: Boolean = false
        private set

    @Volatile
    private var isActivityVisible: Boolean = false

    @Volatile
    private var isDestroyed: Boolean = false

    @Volatile
    private var offlineStartPending: Boolean = false

    private var offlineSwitchGraceUntilMs: Long = 0L
    private var resumeOnAudioFocusGain: Boolean = false
    private var suppressSleepTimerPauseNotification: Boolean = false

    private var lastNotifTitle: String? = null
    private var lastNotifArtist: String? = null
    private var lastNotifPlaying: Boolean? = null
    private var lastNotifDurationMs: Long? = null
    private var lastNotifPositionMs: Long = 0L
    private var lastNotifArtwork: String? = null
    private var lastNotifSpeed: Float? = null

    val currentPositionMs: Long
        get() = if (offlinePort.isOfflineActive) {
            offlinePort.currentPositionMs
        } else {
            currentOnlineTrack.positionMs
        }

    val currentDurationMs: Long
        get() = if (offlinePort.isOfflineActive) {
            offlinePort.currentDurationMs
        } else {
            currentOnlineTrack.durationMs
        }

    fun setActivityVisible(visible: Boolean) {
        isActivityVisible = visible
    }

    fun destroy() {
        isDestroyed = true
        isActivityVisible = false
        abandonAudioFocus()
        lastNotifTitle = null
        lastNotifArtist = null
        lastNotifPlaying = null
        lastNotifDurationMs = null
        lastNotifPositionMs = 0L
        lastNotifArtwork = null
        lastNotifSpeed = null
    }

    fun activePlaybackState(): PlaybackSessionState {
        val offlineTrack = if (offlinePort.isOfflineActive) offlinePort.currentTrack else null
        return if (offlineTrack != null) {
            PlaybackSessionState(
                activeSource = PlaybackSource.OFFLINE,
                title = offlineTrack.title,
                artist = formatOfflineArtist(offlineTrack.playlistIndex, offlineTrack.playlistSize),
                artworkSource = offlineTrack.filePath,
                isPlaying = offlinePort.isPlaying,
                positionMs = offlinePort.currentPositionMs,
                durationMs = offlinePort.currentDurationMs,
                isDucked = isAudioDucked,
                isSleepTimerPauseSuppressed = suppressSleepTimerPauseNotification
            )
        } else {
            PlaybackSessionState(
                activeSource = PlaybackSource.ONLINE,
                title = currentOnlineTrack.title,
                artist = currentOnlineTrack.artist,
                artworkSource = currentOnlineTrack.artworkUrl,
                isPlaying = currentOnlineTrack.isPlaying,
                positionMs = currentOnlineTrack.positionMs,
                durationMs = currentOnlineTrack.durationMs,
                isDucked = isAudioDucked,
                isSleepTimerPauseSuppressed = suppressSleepTimerPauseNotification
            )
        }
    }

    fun canStartOfflinePlayback(): Boolean {
        return hasAudioFocus || requestAudioFocus()
    }

    fun requestAudioFocus(): Boolean {
        if (hasAudioFocus) return true
        hasAudioFocus = platform.requestAudioFocus()
        if (hasAudioFocus) {
            setAudioDucked(false)
        }
        return hasAudioFocus
    }

    fun abandonAudioFocus() {
        platform.abandonAudioFocus()
        hasAudioFocus = false
        resumeOnAudioFocusGain = false
        setAudioDucked(false)
    }

    fun onAudioFocusChanged(change: AudioFocusChange) {
        if (isDestroyed) return
        when (change) {
            AudioFocusChange.LOSS -> {
                hasAudioFocus = false
                resumeOnAudioFocusGain = false
                setAudioDucked(false)
                pauseOfflinePlayerForAudioFocus()
            }
            AudioFocusChange.LOSS_TRANSIENT -> {
                hasAudioFocus = false
                val offlinePlaying = offlinePort.isOfflineActive &&
                    (offlinePort.isPlaying || offlineStartPending)
                resumeOnAudioFocusGain = resumeOnAudioFocusGain || offlinePlaying
                setAudioDucked(false)
                pauseOfflinePlayerForAudioFocus()
            }
            AudioFocusChange.LOSS_TRANSIENT_CAN_DUCK -> {
                setAudioDucked(true)
            }
            AudioFocusChange.GAIN -> {
                hasAudioFocus = true
                setAudioDucked(false)
                if (resumeOnAudioFocusGain) {
                    resumeOnAudioFocusGain = false
                    if (offlinePort.isOfflineActive) {
                        offlinePort.resume()
                    }
                }
            }
        }
    }

    fun isCallOrOfflineBlocking(): Boolean {
        if (isDestroyed) return true
        if (offlinePort.isOfflineActive || offlineStartPending) {
            return true
        }
        return platform.isCallAudioActive()
    }

    fun isExternalAudioBlocking(): Boolean {
        if (isCallOrOfflineBlocking()) return true
        if (platform.isNonMediaAudioActive()) return true
        // When foregrounded or screen-off, global USAGE_MEDIA / isMusicActive reflects our own WebView mixer.
        if (isActivityVisible || !platform.isScreenInteractive()) {
            return false
        }
        return platform.isGlobalMediaAudioActive()
    }

    fun startOfflinePlayback(playAction: () -> Unit): Boolean {
        // Hold off stale WebView isPlaying ticks until the DOM video element finishes pausing.
        offlineSwitchGraceUntilMs = platform.elapsedRealtimeMs() + OFFLINE_SWITCH_GRACE_MS
        offlineStartPending = true
        suppressSleepTimerPauseNotification = false
        resumeOnAudioFocusGain = false
        onlinePort.pause()
        if (!requestAudioFocus()) {
            offlineStartPending = false
            return false
        }
        playAction()
        return true
    }

    fun onOnlineTitleDetected(title: String): Boolean {
        currentOnlineTrack = currentOnlineTrack.copy(title = title)
        return !offlinePort.isOfflineActive
    }

    fun onOnlineStateChanged(snapshot: OnlineTrackSnapshot): OnlineStateOutcome {
        val trackChanged = currentOnlineTrack.title != snapshot.title ||
            currentOnlineTrack.artist != snapshot.artist
        currentOnlineTrack = snapshot

        if (!offlinePort.isOfflineActive) {
            if (snapshot.isPlaying) {
                suppressSleepTimerPauseNotification = false
                if (hasAudioFocus) {
                    abandonAudioFocus()
                }
            } else if (trackChanged && snapshot.title.isNotBlank()) {
                suppressSleepTimerPauseNotification = false
            }

            if (!suppressSleepTimerPauseNotification) {
                updatePlaybackNotification(
                    title = snapshot.title,
                    artist = snapshot.artist,
                    isPlaying = snapshot.isPlaying,
                    durationMs = snapshot.durationMs,
                    positionMs = snapshot.positionMs,
                    artworkSource = snapshot.artworkUrl,
                    forceUpdate = true
                )
            }
            return OnlineStateOutcome(
                activeOnline = true,
                switchedFromOffline = false,
                trackChanged = trackChanged
            )
        }

        if (snapshot.isPlaying && platform.elapsedRealtimeMs() >= offlineSwitchGraceUntilMs) {
            suppressSleepTimerPauseNotification = false
            offlinePort.stop()
            abandonAudioFocus()
            updatePlaybackNotification(
                title = snapshot.title,
                artist = snapshot.artist,
                isPlaying = snapshot.isPlaying,
                durationMs = snapshot.durationMs,
                positionMs = snapshot.positionMs,
                artworkSource = snapshot.artworkUrl,
                forceUpdate = true
            )
            return OnlineStateOutcome(
                activeOnline = true,
                switchedFromOffline = true,
                trackChanged = trackChanged
            )
        }

        return OnlineStateOutcome(
            activeOnline = false,
            switchedFromOffline = false,
            trackChanged = trackChanged
        )
    }

    fun onOnlineProgressChanged(positionMs: Long, durationMs: Long): Boolean {
        currentOnlineTrack = currentOnlineTrack.copy(
            positionMs = positionMs,
            durationMs = durationMs
        )
        return !offlinePort.isOfflineActive
    }

    fun onOfflineTrackPrepared(track: OfflineTrackSnapshot): Boolean {
        offlineStartPending = false
        val actuallyPlaying = offlinePort.isPlaying && (hasAudioFocus || requestAudioFocus())
        if (offlinePort.isPlaying && !actuallyPlaying) {
            offlinePort.pause()
            syncOfflinePausedNotification(track)
        }
        if (actuallyPlaying) {
            suppressSleepTimerPauseNotification = false
        }
        if (!suppressSleepTimerPauseNotification) {
            updatePlaybackNotification(
                title = track.title,
                artist = formatOfflineArtist(track.playlistIndex, track.playlistSize),
                isPlaying = actuallyPlaying,
                durationMs = track.durationMs,
                positionMs = 0L,
                artworkSource = track.filePath
            )
        }
        return actuallyPlaying
    }

    fun onOfflinePlaybackStateChanged(
        isPlaying: Boolean,
        track: OfflineTrackSnapshot?
    ): OfflineStateChangeResult {
        if (isPlaying) {
            offlineStartPending = false
            if (!hasAudioFocus && !requestAudioFocus()) {
                offlinePort.pause()
                syncOfflinePausedNotification(track)
                return OfflineStateChangeResult(accepted = false, isPlaying = false)
            }
            suppressSleepTimerPauseNotification = false
        }
        if (track != null && !suppressSleepTimerPauseNotification) {
            updatePlaybackNotification(
                title = track.title,
                artist = formatOfflineArtist(track.playlistIndex, track.playlistSize),
                isPlaying = isPlaying,
                durationMs = track.durationMs,
                positionMs = track.positionMs,
                artworkSource = track.filePath
            )
        }
        return OfflineStateChangeResult(accepted = true, isPlaying = isPlaying)
    }

    fun onOfflineTrackPositionReset(positionMs: Long, track: OfflineTrackSnapshot?) {
        if (track != null && !suppressSleepTimerPauseNotification) {
            updatePlaybackNotification(
                title = track.title,
                artist = formatOfflineArtist(track.playlistIndex, track.playlistSize),
                isPlaying = offlinePort.isPlaying,
                durationMs = track.durationMs,
                positionMs = positionMs,
                artworkSource = track.filePath,
                forceUpdate = true
            )
        }
    }

    fun onOfflinePlayerStopped() {
        offlineStartPending = false
        suppressSleepTimerPauseNotification = false
        abandonAudioFocus()
        if (!isDestroyed) {
            val title = currentOnlineTrack.title.ifBlank { "YouTube Music" }
            val artist = if (currentOnlineTrack.title.isNotBlank()) {
                "Siap memutar"
            } else {
                "Tidak ada lagu yang diputar"
            }
            updatePlaybackNotification(
                title = title,
                artist = artist,
                isPlaying = false,
                durationMs = 0L,
                positionMs = 0L,
                artworkSource = ""
            )
            onlinePort.captureCurrentSong()
        }
    }

    fun onOfflineError() {
        offlineStartPending = false
    }

    fun handlePrevious() {
        if (offlinePort.isOfflineActive) {
            offlinePort.playPrevious()
        } else {
            onlinePort.playPrevious()
        }
    }

    fun handlePlay() {
        if (offlinePort.isOfflineActive) {
            if (!requestAudioFocus()) {
                syncOfflinePausedNotification(offlinePort.currentTrack)
                return
            }
            offlinePort.resume()
        } else {
            if (hasAudioFocus) abandonAudioFocus()
            onlinePort.resume()
        }
    }

    fun handlePlayPause() {
        if (offlinePort.isOfflineActive) {
            if (!offlinePort.isPlaying && !requestAudioFocus()) {
                syncOfflinePausedNotification(offlinePort.currentTrack)
                return
            }
            offlinePort.togglePlayPause()
        } else {
            if (hasAudioFocus) abandonAudioFocus()
            onlinePort.togglePlayPause()
        }
    }

    fun handlePause() {
        resumeOnAudioFocusGain = false
        if (offlinePort.isOfflineActive) {
            offlinePort.pause()
        } else {
            onlinePort.pause()
        }
    }

    fun handleNext() {
        if (offlinePort.isOfflineActive) {
            offlinePort.playNext()
        } else {
            onlinePort.playNext()
        }
    }

    fun handleSeekTo(positionMs: Long): SeekResult {
        val safePos = positionMs.coerceAtLeast(0L)
        if (offlinePort.isOfflineActive) {
            offlinePort.seekTo(safePos)
            val durationMs = offlinePort.currentDurationMs
            val track = offlinePort.currentTrack
            if (track != null) {
                updatePlaybackNotification(
                    title = track.title,
                    artist = formatOfflineArtist(track.playlistIndex, track.playlistSize),
                    isPlaying = offlinePort.isPlaying,
                    durationMs = durationMs,
                    positionMs = safePos,
                    artworkSource = track.filePath,
                    forceUpdate = true
                )
            }
            return SeekResult(isOffline = true, positionMs = safePos, durationMs = durationMs)
        }

        onlinePort.seekTo(safePos)
        currentOnlineTrack = currentOnlineTrack.copy(positionMs = safePos)
        val durationMs = currentOnlineTrack.durationMs
        if (currentOnlineTrack.title.isNotBlank()) {
            updatePlaybackNotification(
                title = currentOnlineTrack.title,
                artist = currentOnlineTrack.artist,
                isPlaying = currentOnlineTrack.isPlaying,
                durationMs = durationMs,
                positionMs = safePos,
                artworkSource = currentOnlineTrack.artworkUrl,
                forceUpdate = true
            )
        }
        return SeekResult(isOffline = false, positionMs = safePos, durationMs = durationMs)
    }

    fun handleOfflineDockSeekTo(positionMs: Int) {
        offlinePort.seekTo(positionMs.toLong())
        val track = offlinePort.currentTrack ?: return
        updatePlaybackNotification(
            title = track.title,
            artist = formatOfflineArtist(track.playlistIndex, track.playlistSize),
            isPlaying = offlinePort.isPlaying,
            durationMs = offlinePort.currentDurationMs,
            positionMs = positionMs.toLong(),
            artworkSource = track.filePath,
            forceUpdate = true
        )
    }

    fun onPlaybackSpeedChanged(speed: Float) {
        val title = lastNotifTitle ?: return
        if (lastNotifPlaying != true || lastNotifSpeed == speed || suppressSleepTimerPauseNotification) {
            return
        }
        updatePlaybackNotification(
            title = title,
            artist = lastNotifArtist.orEmpty(),
            isPlaying = true,
            durationMs = lastNotifDurationMs ?: 0L,
            positionMs = currentPositionMs.coerceAtLeast(0L),
            artworkSource = lastNotifArtwork.orEmpty(),
            forceUpdate = true
        )
    }

    fun onSleepTimerExpired() {
        val isOffline = offlinePort.isOfflineActive
        val track = if (isOffline) offlinePort.currentTrack else null
        val title = when {
            track != null -> track.title
            !lastNotifTitle.isNullOrBlank() -> lastNotifTitle!!
            else -> currentOnlineTrack.title.ifBlank { "YouTube Music" }
        }
        val durationMsSnapshot = when {
            isOffline -> offlinePort.currentDurationMs
            currentOnlineTrack.durationMs > 0L -> currentOnlineTrack.durationMs
            else -> lastNotifDurationMs ?: 0L
        }
        val positionMsSnapshot = when {
            isOffline -> offlinePort.currentPositionMs
            currentOnlineTrack.positionMs > 0L -> currentOnlineTrack.positionMs
            else -> lastNotifPositionMs
        }
        val artworkSnapshot = when {
            track != null -> track.filePath
            !lastNotifArtwork.isNullOrBlank() -> lastNotifArtwork!!
            else -> currentOnlineTrack.artworkUrl
        }
        suppressSleepTimerPauseNotification = true
        handlePause()
        updatePlaybackNotification(
            title = title,
            artist = "Timer tidur selesai",
            isPlaying = false,
            durationMs = durationMsSnapshot,
            positionMs = positionMsSnapshot,
            artworkSource = artworkSnapshot,
            forceUpdate = true
        )
    }

    private fun pauseOfflinePlayerForAudioFocus() {
        if (offlinePort.isOfflineActive) {
            offlinePort.pause()
        }
    }

    private fun setAudioDucked(ducked: Boolean) {
        if (!ducked && !isAudioDucked) return
        isAudioDucked = ducked
        offlinePort.setDucked(ducked)
    }

    private fun syncOfflinePausedNotification(track: OfflineTrackSnapshot?) {
        if (track == null || suppressSleepTimerPauseNotification) return
        updatePlaybackNotification(
            title = track.title,
            artist = formatOfflineArtist(track.playlistIndex, track.playlistSize),
            isPlaying = false,
            durationMs = track.durationMs,
            positionMs = track.positionMs,
            artworkSource = track.filePath,
            forceUpdate = true
        )
    }

    private fun updatePlaybackNotification(
        title: String,
        artist: String,
        isPlaying: Boolean,
        durationMs: Long = 0L,
        positionMs: Long = 0L,
        artworkSource: String = "",
        forceUpdate: Boolean = false
    ) {
        if (isDestroyed) return
        val speed = platform.currentPlaybackSpeed()
        if (!forceUpdate &&
            title == lastNotifTitle &&
            artist == lastNotifArtist &&
            isPlaying == lastNotifPlaying &&
            durationMs == lastNotifDurationMs &&
            artworkSource == lastNotifArtwork &&
            speed == lastNotifSpeed
        ) {
            return
        }
        lastNotifTitle = title
        lastNotifArtist = artist
        lastNotifPlaying = isPlaying
        lastNotifDurationMs = durationMs
        lastNotifPositionMs = positionMs
        lastNotifArtwork = artworkSource
        lastNotifSpeed = speed

        platform.emitNotification(
            PlaybackNotificationPayload(
                title = title,
                artist = artist,
                isPlaying = isPlaying,
                durationMs = durationMs,
                positionMs = positionMs,
                artworkSource = artworkSource,
                playbackSpeed = speed
            )
        )
    }

    companion object {
        const val OFFLINE_SWITCH_GRACE_MS = 2500L

        internal fun formatOfflineArtist(index: Int, total: Int): String {
            return if (total > 0 && index >= 0) {
                "Offline (${index + 1}/$total)"
            } else {
                "Lagu Offline"
            }
        }
    }
}
