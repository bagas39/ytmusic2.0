package com.bagas39.ytmusic2.player

import android.content.Context
import android.media.MediaPlayer
import android.os.PowerManager
import android.util.Log
import com.bagas39.ytmusic2.BuildConfig
import com.bagas39.ytmusic2.util.FileUtils
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OfflinePlayerManager(
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val appContext: Context? = null
) {

    var onTrackPrepared: ((file: File, index: Int, total: Int, durationMs: Int) -> Unit)? = null
    var onMediaPlayerPrepared: ((mediaPlayer: MediaPlayer) -> Unit)? = null
    var onBeforeMediaPlayerRelease: (() -> Unit)? = null
    var onPlaybackStateChanged: ((isPlaying: Boolean) -> Unit)? = null
    var onProgressTick: ((currentMs: Int, totalMs: Int) -> Unit)? = null
    var onTrackPositionReset: ((positionMs: Long) -> Unit)? = null
    var onPlayerStopped: (() -> Unit)? = null
    var onError: ((message: String) -> Unit)? = null
    var onModesChanged: ((isShuffle: Boolean, repeatMode: RepeatMode) -> Unit)? = null
    var onTrackCompletedOverride: ((File) -> Boolean)? = null
    var canStartPlayback: (() -> Boolean)? = null

    @Volatile private var mediaPlayer: MediaPlayer? = null
    private var isPrepared: Boolean = false
    private var pendingPauseBeforePrepared: Boolean = false
    private var originalPlaylist: List<File> = emptyList()
    private var playlist: List<File> = emptyList()
    @Volatile var currentIndex: Int = -1
        private set
    private var isUserTrackingSeekBar: Boolean = false

    var isShuffle: Boolean = false
        private set

    var repeatMode: RepeatMode = RepeatMode.OFF
        private set

    val playlistSize: Int
        get() = playlist.size

    private val scope = CoroutineScope(SupervisorJob() + mainDispatcher)
    private var seekJob: Job? = null
    private var playSongJob: Job? = null

    val isOfflineActive: Boolean
        get() = mediaPlayer != null && currentIndex >= 0

    val isPlaying: Boolean
        get() = isPrepared && try {
            mediaPlayer?.isPlaying == true
        } catch (_: Exception) {
            false
        }

    val currentSong: File?
        get() = playlist.getOrNull(currentIndex)

    val currentDurationMs: Long
        get() = if (!isPrepared) {
            0L
        } else {
            try {
                mediaPlayer?.duration?.toLong()?.coerceAtLeast(0L) ?: 0L
            } catch (_: Exception) {
                0L
            }
        }

    val currentPositionMs: Long
        get() = if (!isPrepared) {
            0L
        } else {
            try {
                mediaPlayer?.currentPosition?.toLong()?.coerceAtLeast(0L) ?: 0L
            } catch (_: Exception) {
                0L
            }
        }

    fun setPlaylist(files: List<File>) {
        val hadActiveTrack = mediaPlayer != null && currentSong != null
        if (!isShuffle || playlist.isEmpty()) {
            originalPlaylist = files
            syncPlaylistOrder(preserveCurrentSong = true)
            if (hadActiveTrack && currentIndex < 0) {
                stop()
            }
            return
        }

        val currentFile = currentSong
        originalPlaylist = files
        val incomingByPath = files.associateBy { it.absolutePath }
        val surviving = playlist.mapNotNull { incomingByPath[it.absolutePath] }
        val survivingPaths = surviving.mapTo(HashSet()) { it.absolutePath }
        val added = files.filter { it.absolutePath !in survivingPaths }
        playlist = surviving + added
        currentIndex = if (currentFile != null) {
            playlist.indexOfFirst { it.absolutePath == currentFile.absolutePath }
        } else {
            -1
        }
        if (hadActiveTrack && currentIndex < 0) {
            stop()
        }
    }

    fun toggleShuffle(): Boolean {
        isShuffle = !isShuffle
        syncPlaylistOrder(preserveCurrentSong = true)
        onModesChanged?.invoke(isShuffle, repeatMode)
        return isShuffle
    }

    fun cycleRepeatMode(): RepeatMode {
        repeatMode = when (repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        onModesChanged?.invoke(isShuffle, repeatMode)
        return repeatMode
    }

    fun restorePlaybackModes(shuffle: Boolean, repeat: RepeatMode) {
        val shuffleChanged = isShuffle != shuffle
        isShuffle = shuffle
        repeatMode = repeat
        if (shuffleChanged && originalPlaylist.isNotEmpty()) {
            syncPlaylistOrder(preserveCurrentSong = true)
        }
        onModesChanged?.invoke(isShuffle, repeatMode)
    }

    private fun syncPlaylistOrder(preserveCurrentSong: Boolean) {
        val currentFile = currentSong
        if (isShuffle) {
            val shuffled = originalPlaylist.shuffled()
            if (preserveCurrentSong && currentFile != null) {
                playlist = listOf(currentFile) + (shuffled.filterNot { it.absolutePath == currentFile.absolutePath })
                currentIndex = 0
            } else {
                playlist = shuffled
                currentIndex = if (currentFile != null) {
                    playlist.indexOfFirst { it.absolutePath == currentFile.absolutePath }
                } else -1
            }
        } else {
            playlist = originalPlaylist
            currentIndex = if (currentFile != null) {
                playlist.indexOfFirst { it.absolutePath == currentFile.absolutePath }
            } else -1
        }

        if (currentIndex >= playlist.size) {
            currentIndex = -1
        }
    }

    fun playSong(file: File) {
        playSongJob?.cancel()
        playSongJob = scope.launch {
            val files = withContext(ioDispatcher) { FileUtils.getOfflineAudioFiles() }
            val targetIndex = files.indexOfFirst { it.absolutePath == file.absolutePath }
            if (targetIndex >= 0) {
                playSongAtIndexInternal(targetIndex, files)
            } else {
                val updated = listOf(file) + files
                playSongAtIndexInternal(0, updated)
            }
        }
    }

    fun playSongAtIndex(index: Int, newPlaylist: List<File>? = null) {
        playSongJob?.cancel()
        playSongJob = null
        playSongAtIndexInternal(index, newPlaylist)
    }

    private fun playSongAtIndexInternal(index: Int, newPlaylist: List<File>? = null) {
        if (newPlaylist != null) {
            if (newPlaylist.isEmpty() || (!isShuffle && index !in newPlaylist.indices)) return
            originalPlaylist = newPlaylist
            if (isShuffle) {
                val targetFile = newPlaylist.getOrNull(index)
                val shuffled = newPlaylist.shuffled()
                if (targetFile != null) {
                    playlist = listOf(targetFile) + (shuffled.filterNot { it.absolutePath == targetFile.absolutePath })
                    currentIndex = 0
                } else {
                    playlist = shuffled
                    currentIndex = 0
                }
            } else {
                playlist = originalPlaylist
                currentIndex = index
            }
        } else {
            if (playlist.isEmpty() || index !in playlist.indices) return
            currentIndex = index
        }

        if (playlist.isEmpty() || currentIndex !in playlist.indices) return

        val file = playlist[currentIndex]

        stopSeekUpdater()
        isUserTrackingSeekBar = false
        isPrepared = false
        pendingPauseBeforePrepared = false
        val previousPlayer = mediaPlayer
        mediaPlayer = null
        releasePlayerInstance(previousPlayer)

        try {
            val mpInstance = MediaPlayer()
            appContext?.let { ctx ->
                try {
                    mpInstance.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK)
                } catch (_: Exception) {}
            }
            mediaPlayer = mpInstance
            mpInstance.apply {
                setDataSource(file.absolutePath)
                setOnPreparedListener { mp ->
                    if (mp !== mediaPlayer) return@setOnPreparedListener
                    isPrepared = true
                    val duration = mp.duration
                    onMediaPlayerPrepared?.invoke(mp)
                    val shouldStayPaused = pendingPauseBeforePrepared || (canStartPlayback?.invoke() == false)
                    if (shouldStayPaused) {
                        pendingPauseBeforePrepared = false
                        onTrackPrepared?.invoke(file, currentIndex, playlist.size, duration)
                        onPlaybackStateChanged?.invoke(false)
                    } else {
                        try {
                            mp.start()
                        } catch (_: Exception) {
                            onError?.invoke("Gagal memulai pemutaran audio offline")
                            stop()
                            return@setOnPreparedListener
                        }
                        startSeekUpdater()
                        onTrackPrepared?.invoke(file, currentIndex, playlist.size, duration)
                        onPlaybackStateChanged?.invoke(true)
                    }
                }
                setOnCompletionListener { mp ->
                    if (mp !== mediaPlayer) return@setOnCompletionListener
                    handleTrackCompletion()
                }
                setOnErrorListener { mp, what, extra ->
                    if (mp !== mediaPlayer) return@setOnErrorListener true
                    val msg = "Gagal memutar audio offline ($what, $extra)"
                    onError?.invoke(msg)
                    stop()
                    true
                }
                prepareAsync()
            }
        } catch (e: Exception) {
            val msg = "Gagal memutar file: ${e.message}"
            onError?.invoke(msg)
            stop()
        }
    }

    private fun handleTrackCompletion() {
        val completedFile = currentSong
        if (completedFile != null && onTrackCompletedOverride?.invoke(completedFile) == true) {
            return
        }
        if (playlist.isEmpty()) {
            stop()
            return
        }

        when (repeatMode) {
            RepeatMode.ONE -> {
                val mp = mediaPlayer
                if (isPrepared && mp != null) {
                    if (canStartPlayback?.invoke() == false) {
                        stopSeekUpdater()
                        onPlaybackStateChanged?.invoke(false)
                        return
                    }
                    try {
                        mp.seekTo(0)
                        onProgressTick?.invoke(0, mp.duration)
                        onTrackPositionReset?.invoke(0L)
                        mp.start()
                        startSeekUpdater()
                        onPlaybackStateChanged?.invoke(true)
                    } catch (_: Exception) {
                        playSongAtIndex(currentIndex)
                    }
                } else {
                    playSongAtIndex(currentIndex)
                }
            }
            RepeatMode.ALL -> {
                val nextIndex = (currentIndex + 1) % playlist.size
                playSongAtIndex(nextIndex)
            }
            RepeatMode.OFF -> {
                val nextIndex = currentIndex + 1
                if (nextIndex < playlist.size) {
                    playSongAtIndex(nextIndex)
                } else {
                    stop()
                }
            }
        }
    }

    fun togglePlayPause() {
        val mp = mediaPlayer ?: return
        if (!isPrepared) {
            pendingPauseBeforePrepared = !pendingPauseBeforePrepared
            return
        }
        try {
            if (mp.isPlaying) {
                mp.pause()
                stopSeekUpdater()
                onPlaybackStateChanged?.invoke(false)
            } else {
                mp.start()
                startSeekUpdater()
                onPlaybackStateChanged?.invoke(true)
            }
        } catch (e: Exception) {
            Log.e("OfflinePlayerManager", "togglePlayPause error", e)
        }
    }

    fun pause() {
        val mp = mediaPlayer ?: return
        if (!isPrepared) {
            pendingPauseBeforePrepared = true
            return
        }
        try {
            if (mp.isPlaying) {
                mp.pause()
                stopSeekUpdater()
                onPlaybackStateChanged?.invoke(false)
            }
        } catch (e: Exception) {
            Log.e("OfflinePlayerManager", "pause error", e)
        }
    }

    fun resume() {
        val mp = mediaPlayer ?: return
        if (!isPrepared) {
            pendingPauseBeforePrepared = false
            return
        }
        try {
            if (!mp.isPlaying) {
                mp.start()
                startSeekUpdater()
                onPlaybackStateChanged?.invoke(true)
            }
        } catch (e: Exception) {
            Log.e("OfflinePlayerManager", "resume error", e)
        }
    }

    fun playNext() {
        if (playlist.isEmpty()) return
        val nextIndex = if (repeatMode == RepeatMode.OFF && currentIndex + 1 >= playlist.size) {
            0
        } else {
            (currentIndex + 1) % playlist.size
        }
        playSongAtIndex(nextIndex)
    }

    fun playPrevious() {
        if (playlist.isEmpty()) return
        val mp = mediaPlayer
        val pos = if (isPrepared && mp != null) {
            try { mp.currentPosition } catch (_: Exception) { 0 }
        } else {
            0
        }
        // Jika sudah berjalan > 3 detik, ulang lagu dari awal seperti pemutar musik standar
        if (isPrepared && mp != null && pos > 3000) {
            try {
                mp.seekTo(0)
                onProgressTick?.invoke(0, mp.duration)
                onTrackPositionReset?.invoke(0L)
            } catch (_: Exception) {}
            return
        }
        val prevIndex = if (currentIndex - 1 < 0) playlist.size - 1 else currentIndex - 1
        playSongAtIndex(prevIndex)
    }

    fun seekTo(positionMs: Int) {
        val mp = mediaPlayer
        if (!isPrepared || mp == null) return
        try {
            mp.seekTo(positionMs.coerceAtLeast(0))
        } catch (_: Exception) {}
    }

    fun seekTo(positionMs: Long) {
        seekTo(positionMs.toInt())
    }

    fun setUserTrackingSeekBar(isTracking: Boolean) {
        isUserTrackingSeekBar = isTracking
    }

    fun stop() {
        playSongJob?.cancel()
        playSongJob = null
        stopSeekUpdater()
        isUserTrackingSeekBar = false
        isPrepared = false
        pendingPauseBeforePrepared = false
        val previousPlayer = mediaPlayer
        mediaPlayer = null
        releasePlayerInstance(previousPlayer)
        currentIndex = -1
        onPlayerStopped?.invoke()
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private fun releasePlayerInstance(mp: MediaPlayer?) {
        if (mp == null) return
        onBeforeMediaPlayerRelease?.invoke()
        try {
            mp.stop()
        } catch (_: Exception) {}
        try {
            mp.release()
        } catch (_: Exception) {}
    }

    private var lastProgressLogMs: Long = 0L

    private fun startSeekUpdater() {
        stopSeekUpdater()
        seekJob = scope.launch {
            while (isActive) {
                val mp = mediaPlayer
                if (mp == null || !isOfflineActive || !isPrepared) {
                    break
                }
                try {
                    if (mp.isPlaying && !isUserTrackingSeekBar) {
                        val pos = mp.currentPosition
                        val dur = mp.duration
                        if (BuildConfig.DEBUG) {
                            val now = System.currentTimeMillis()
                            if (now - lastProgressLogMs >= 1000L) {
                                lastProgressLogMs = now
                                Log.d("YTM-PROGRESS", "Offline position: $pos ms / $dur ms")
                            }
                        }
                        onProgressTick?.invoke(pos, dur)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {}
                delay(250L)
            }
        }
    }

    private fun stopSeekUpdater() {
        seekJob?.cancel()
        seekJob = null
    }
}
