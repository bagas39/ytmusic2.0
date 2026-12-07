package com.bagas39.ytmusic2.coordinator

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.CountDownTimer
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.bagas39.ytmusic2.KeepAliveWebView
import com.bagas39.ytmusic2.MusicBackgroundService
import com.bagas39.ytmusic2.R
import com.bagas39.ytmusic2.audiofx.AudioFxManager
import com.bagas39.ytmusic2.audiofx.AudioFxState
import com.bagas39.ytmusic2.audiofx.EqualizerPreset
import com.bagas39.ytmusic2.audiofx.SpeedPreset
import com.bagas39.ytmusic2.downloader.SongDownloader
import com.bagas39.ytmusic2.lyrics.LyricsRepository
import com.bagas39.ytmusic2.player.AudioQuality
import com.bagas39.ytmusic2.player.OfflinePlayerManager
import com.bagas39.ytmusic2.stats.AutoDownloadCandidate
import com.bagas39.ytmusic2.stats.ListeningStatsManager
import com.bagas39.ytmusic2.stats.ListeningStatsSummary
import com.bagas39.ytmusic2.stats.SmartAutoDownloadMode
import com.bagas39.ytmusic2.stats.StatsTimeWindow
import com.bagas39.ytmusic2.webview.StreamMediaOptimizer
import com.bagas39.ytmusic2.ui.dialog.AppDialogManager
import com.bagas39.ytmusic2.ui.view.LyricsUiState
import com.bagas39.ytmusic2.ui.view.PlayerViewController
import com.bagas39.ytmusic2.util.FileUtils
import com.bagas39.ytmusic2.util.FormatUtils
import com.bagas39.ytmusic2.util.PermissionHelper
import com.bagas39.ytmusic2.webview.YtmWebManager
import java.io.File
import java.lang.ref.WeakReference
import java.util.Locale

class AppCoordinator(private val activity: AppCompatActivity) {

    private lateinit var webManager: YtmWebManager
    private lateinit var adSkipObserver: com.bagas39.ytmusic2.webview.AdSkipObserver
    private lateinit var streamOptimizer: StreamMediaOptimizer
    private lateinit var audioFxManager: AudioFxManager
    private lateinit var listeningStats: ListeningStatsManager
    private lateinit var offlinePlayer: OfflinePlayerManager
    private lateinit var downloader: SongDownloader
    private lateinit var viewController: PlayerViewController
    private lateinit var dialogManager: AppDialogManager

    private var currentOnlineTitle: String = ""
    private var currentOnlineArtist: String = ""
    private var currentOnlineArtworkUrl: String = ""
    private var currentOnlineIsPlaying: Boolean = false
    private var currentOnlinePositionMs: Long = 0L
    private var currentOnlineDurationMs: Long = 0L
    private var sleepTimer: CountDownTimer? = null
    private var sleepTimerRemainingMs: Long = 0L
    private var lastLoadedLyricsKey: String = ""
    private var lastLoadedLyricsDurationSec: Long = 0L
    private var lastLoadedLyricsReady: Boolean = false
    private var lastLoadedLyricsIsManual: Boolean = false
    private var lyricsRequestSeq: Long = 0L
    private var selectedWrappedWindow: StatsTimeWindow = StatsTimeWindow.LAST_7_DAYS
    private var isSmartDownloadDialogShowing: Boolean = false
    private var pendingSmartDownloadCandidate: AutoDownloadCandidate? = null
    private val inFlightSmartDownloadCheckKeys = mutableSetOf<String>()
    @Volatile private var isActivityVisible: Boolean = false
    @Volatile private var isCoordinatorDestroyed: Boolean = false
    private var offlineSwitchGraceUntilMs: Long = 0L
    @Volatile private var offlineStartPending: Boolean = false
    private var suppressSleepTimerPauseNotification: Boolean = false
    private var pendingAllFilesAccessReturn: Boolean = false
    private var reopenOfflineDialogAfterAllFilesAccess: Boolean = false

    private val audioManager: AudioManager? by lazy {
        activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    private val powerManager: PowerManager? by lazy {
        activity.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    private var audioFocusRequest: Any? = null
    private var hasAudioFocus: Boolean = false
    private var resumeOnAudioFocusGain: Boolean = false
    private var isAudioFocusDucked: Boolean = false
    private var activeOfflineMediaPlayerRef: WeakReference<MediaPlayer>? = null

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        activity.runOnUiThread {
            if (isCoordinatorDestroyed || activity.isDestroyed) return@runOnUiThread
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    hasAudioFocus = false
                    resumeOnAudioFocusGain = false
                    setAudioDucked(false)
                    pauseOfflinePlayerForAudioFocus()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    hasAudioFocus = false
                    val isOfflineActive = ::offlinePlayer.isInitialized && offlinePlayer.isOfflineActive
                    val offlinePlaying = isOfflineActive && (offlinePlayer.isPlaying || offlineStartPending)
                    resumeOnAudioFocusGain = resumeOnAudioFocusGain || offlinePlaying
                    setAudioDucked(false)
                    pauseOfflinePlayerForAudioFocus()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    setAudioDucked(true)
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    hasAudioFocus = true
                    setAudioDucked(false)
                    if (resumeOnAudioFocusGain) {
                        resumeOnAudioFocusGain = false
                        if (::offlinePlayer.isInitialized && offlinePlayer.isOfflineActive) {
                            offlinePlayer.resume()
                        }
                    }
                }
            }
        }
    }

    private val serviceControlCallback: (String) -> Unit = { action ->
        activity.runOnUiThread {
            if (isCoordinatorDestroyed || activity.isDestroyed) return@runOnUiThread
            when (action) {
                MusicBackgroundService.ACTION_PREV -> handlePrevious()
                MusicBackgroundService.ACTION_PLAY -> handlePlay()
                MusicBackgroundService.ACTION_PLAY_PAUSE -> handlePlayPause()
                MusicBackgroundService.ACTION_PAUSE -> handlePause()
                MusicBackgroundService.ACTION_NEXT -> handleNext()
            }
        }
    }

    private val serviceSeekCallback: (Long) -> Unit = { positionMs ->
        activity.runOnUiThread {
            if (isCoordinatorDestroyed || activity.isDestroyed) return@runOnUiThread
            handleSeekTo(positionMs)
        }
    }

    var onPlaybackProgress: ((positionMs: Long, durationMs: Long) -> Unit)? = null

    val currentPositionMs: Long
        get() = if (::offlinePlayer.isInitialized && offlinePlayer.isOfflineActive) {
            offlinePlayer.currentPositionMs
        } else {
            currentOnlinePositionMs
        }

    val currentDurationMs: Long
        get() = if (::offlinePlayer.isInitialized && offlinePlayer.isOfflineActive) {
            offlinePlayer.currentDurationMs
        } else {
            currentOnlineDurationMs
        }

    fun seekTo(positionMs: Long) {
        handleSeekTo(positionMs)
    }

    fun onCreate() {
        if (PermissionHelper.hasNotificationPermission(activity)) {
            PermissionHelper.requestIgnoreBatteryOptimization(activity)
        } else {
            PermissionHelper.checkAndRequestNotificationPermission(activity)
        }

        viewController = PlayerViewController(activity)
        dialogManager = AppDialogManager(activity)

        listeningStats = ListeningStatsManager(activity).apply {
            onAutoDownloadSuggested = { candidate, mode ->
                activity.runOnUiThread {
                    if (isCoordinatorDestroyed || activity.isDestroyed) return@runOnUiThread
                    handleSmartAutoDownloadCandidate(candidate, mode)
                }
            }
        }
        val adStats = listeningStats.getAdStatsSnapshot()
        viewController.setInitialAdStats(adStats.totalAdsSkipped, adStats.totalAdSecondsSaved)
        refreshWrappedSummary()

        val initialPrefs = activity.getSharedPreferences("ytm_prefs", android.content.Context.MODE_PRIVATE)

        val savedDataSaver = initialPrefs.getBoolean("data_saver_enabled", false)
        viewController.setDataSaverEnabled(savedDataSaver)

        val savedQualityName = initialPrefs.getString("audio_quality", AudioQuality.AUTO.name)
        val savedQuality = AudioQuality.fromName(savedQualityName)
        viewController.setAudioQuality(savedQuality)
        viewController.setShowAllFilesAccessOption(shouldOfferAllFilesAccess())

        initModules(savedDataSaver, savedQuality)
        webManager.setDataSaverEnabled(savedDataSaver)

        kotlin.concurrent.thread(name = "ytm-cover-cleanup") {
            try {
                if (PermissionHelper.hasStoragePermission(activity)) {
                    FileUtils.moveStrayThumbnailsToCoversDir()
                }
            } catch (_: Exception) {}
        }

        setupViewControllerEvents()
        startBackgroundMusicService()
        webManager.loadHome()
    }

    private fun startBackgroundMusicService() {
        MusicBackgroundService.controlCallback = serviceControlCallback
        MusicBackgroundService.seekCallback = serviceSeekCallback

        val serviceIntent = Intent(activity, MusicBackgroundService::class.java)
        try {
            ContextCompat.startForegroundService(activity, serviceIntent)
        } catch (_: Exception) {}
    }

    private fun initModules(initialDataSaver: Boolean, initialQuality: AudioQuality) {
        downloader = SongDownloader(activity).apply {
            audioQuality = initialQuality
            init(onInitFailed = { error ->
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    Toast.makeText(activity, "Gagal init yt-dlp: $error", Toast.LENGTH_LONG).show()
                }
            })
        }

        val webView = activity.findViewById<KeepAliveWebView>(R.id.webViewYoutubeMusic)
        audioFxManager = AudioFxManager(activity, webView).apply {
            onStateChanged = { fxState ->
                activity.runOnUiThread {
                    if (isCoordinatorDestroyed || activity.isDestroyed) return@runOnUiThread
                    viewController.updateAudioFxState(fxState)
                    syncPlaybackNotificationSpeed(fxState.effectiveSpeed)
                }
            }
        }
        viewController.updateAudioFxState(audioFxManager.state)
        streamOptimizer = StreamMediaOptimizer(webView).apply {
            setDataSaverEnabled(initialDataSaver)
            setAudioQuality(initialQuality)
        }
        webView.onWindowFocusChange = { hasFocus ->
            streamOptimizer.setWindowFocused(hasFocus)
        }
        adSkipObserver = com.bagas39.ytmusic2.webview.AdSkipObserver(webView).apply {
            onAdsSkipped = { count, durationSeconds ->
                val snapshot = listeningStats.recordAdsSkipped(count, durationSeconds)
                activity.runOnUiThread {
                    if (isCoordinatorDestroyed || activity.isDestroyed) return@runOnUiThread
                    viewController.showAdSkippedPopup(
                        count,
                        durationSeconds,
                        snapshot.totalAdsSkipped,
                        snapshot.totalAdSecondsSaved
                    )
                    if (viewController.isWrappedSheetVisible) {
                        refreshWrappedSummary()
                    }
                }
            }
        }

        webManager = YtmWebManager(webView).apply {
            isCallAudioActiveProvider = { isCallOrOfflineBlocking() }
            isExternalAudioBlockingProvider = { isExternalAudioBlocking() }
            onOpenOfflineRequested = {
                activity.runOnUiThread {
                    if (isCoordinatorDestroyed || activity.isDestroyed) return@runOnUiThread
                    showOfflineFiles()
                }
            }
            onPageLifecycleInject = {
                adSkipObserver.injectObserverScript()
                streamOptimizer.injectOptimizerScript()
                audioFxManager.injectWebAudioFx()
            }
            onTitleDetected = { title ->
                activity.runOnUiThread {
                    if (isCoordinatorDestroyed || activity.isDestroyed) return@runOnUiThread
                    currentOnlineTitle = title
                    if (!offlinePlayer.isOfflineActive) {
                        syncLyricsMetaToView()
                    }
                }
            }
            onSongStateChanged = { metadata ->
                activity.runOnUiThread {
                    if (isCoordinatorDestroyed || activity.isDestroyed) return@runOnUiThread
                    val trackChanged = currentOnlineTitle != metadata.title || currentOnlineArtist != metadata.artist
                    currentOnlineTitle = metadata.title
                    currentOnlineArtist = metadata.artist
                    currentOnlineArtworkUrl = metadata.artworkUrl
                    currentOnlineIsPlaying = metadata.isPlaying
                    currentOnlinePositionMs = metadata.positionMs
                    currentOnlineDurationMs = metadata.durationMs

                    if (!offlinePlayer.isOfflineActive) {
                        if (metadata.isPlaying) {
                            suppressSleepTimerPauseNotification = false
                            if (hasAudioFocus) {
                                abandonAudioFocus()
                            }
                        } else if (trackChanged && metadata.title.isNotBlank()) {
                            suppressSleepTimerPauseNotification = false
                        }
                        listeningStats.onOnlineTrackStateChanged(
                            title = metadata.title,
                            artist = metadata.artist,
                            isPlaying = metadata.isPlaying,
                            positionMs = metadata.positionMs,
                            durationMs = metadata.durationMs,
                            videoId = webManager.getCurrentVideoId()
                        )
                        syncLyricsMetaToView()
                        if (trackChanged) {
                            lastLoadedLyricsIsManual = false
                        }
                        val shouldRefreshLyrics = (viewController.isLyricsSheetVisible || viewController.isAmbientModeVisible) &&
                            (trackChanged || (metadata.durationMs > 0L && lastLoadedLyricsDurationSec == 0L && !lastLoadedLyricsIsManual))
                        if (shouldRefreshLyrics) {
                            loadLyricsForCurrentTrack(forceRefresh = false)
                        } else if (trackChanged) {
                            ++lyricsRequestSeq
                        }
                        onPlaybackProgress?.invoke(metadata.positionMs, metadata.durationMs)
                        if (!suppressSleepTimerPauseNotification) {
                            updatePlaybackNotification(
                                title = metadata.title,
                                artist = metadata.artist,
                                isPlaying = metadata.isPlaying,
                                durationMs = metadata.durationMs,
                                positionMs = metadata.positionMs,
                                artworkSource = metadata.artworkUrl,
                                forceUpdate = true
                            )
                        }
                    } else if (metadata.isPlaying && SystemClock.elapsedRealtime() >= offlineSwitchGraceUntilMs) {
                        suppressSleepTimerPauseNotification = false
                        offlinePlayer.stop()
                        abandonAudioFocus()
                        listeningStats.onOnlineTrackStateChanged(
                            title = metadata.title,
                            artist = metadata.artist,
                            isPlaying = metadata.isPlaying,
                            positionMs = metadata.positionMs,
                            durationMs = metadata.durationMs,
                            videoId = webManager.getCurrentVideoId()
                        )
                        syncLyricsMetaToView()
                        onPlaybackProgress?.invoke(metadata.positionMs, metadata.durationMs)
                        if (viewController.isLyricsSheetVisible || viewController.isAmbientModeVisible) {
                            loadLyricsForCurrentTrack(forceRefresh = false)
                        }
                        updatePlaybackNotification(
                            title = metadata.title,
                            artist = metadata.artist,
                            isPlaying = metadata.isPlaying,
                            durationMs = metadata.durationMs,
                            positionMs = metadata.positionMs,
                            artworkSource = metadata.artworkUrl,
                            forceUpdate = true
                        )
                    }
                }
            }
            onPlaybackProgressChanged = { posMs, durMs ->
                activity.runOnUiThread {
                    if (isCoordinatorDestroyed || activity.isDestroyed) return@runOnUiThread
                    currentOnlinePositionMs = posMs
                    currentOnlineDurationMs = durMs
                    if (!offlinePlayer.isOfflineActive) {
                        listeningStats.onOnlinePlaybackProgress(posMs, durMs)
                        viewController.updateLyricsPlaybackProgress(posMs, durMs)
                        onPlaybackProgress?.invoke(posMs, durMs)
                        if (durMs > 0L && (viewController.isLyricsSheetVisible || viewController.isAmbientModeVisible) &&
                            currentOnlineTitle.isNotBlank() && lastLoadedLyricsDurationSec == 0L && !lastLoadedLyricsIsManual
                        ) {
                            loadLyricsForCurrentTrack(forceRefresh = false)
                        }
                    }
                }
            }
        }

        offlinePlayer = OfflinePlayerManager().apply {
            canStartPlayback = { hasAudioFocus || requestAudioFocus() }
            onMediaPlayerPrepared = { mp ->
                activeOfflineMediaPlayerRef = WeakReference(mp)
                if (isAudioFocusDucked) {
                    try {
                        mp.setVolume(0.25f, 0.25f)
                    } catch (_: Exception) {}
                }
                audioFxManager.attachToMediaPlayer(mp)
            }
            onBeforeMediaPlayerRelease = {
                activeOfflineMediaPlayerRef = null
                audioFxManager.detachOfflineEffects()
            }
            onTrackPrepared = { file, index, total, durationMs ->
                offlineStartPending = false
                val actuallyPlaying = offlinePlayer.isPlaying && (hasAudioFocus || requestAudioFocus())
                if (offlinePlayer.isPlaying && !actuallyPlaying) {
                    offlinePlayer.pause()
                    syncOfflinePausedNotification()
                }
                if (actuallyPlaying) {
                    suppressSleepTimerPauseNotification = false
                    listeningStats.onOfflineTrackPrepared(file.nameWithoutExtension, durationMs.toLong())
                } else {
                    listeningStats.updateOfflineTrackTitle(file.nameWithoutExtension)
                }
                viewController.showOfflinePlayer(file.nameWithoutExtension, durationMs)
                viewController.updatePlayPauseButton(actuallyPlaying)
                viewController.setOfflineHasLocalLyrics(LyricsRepository.hasLocalLyrics(file))
                syncLyricsMetaToView()
                if (viewController.isLyricsSheetVisible || viewController.isAmbientModeVisible) {
                    loadLyricsForCurrentTrack(forceRefresh = false)
                }
                if (!suppressSleepTimerPauseNotification) {
                    updatePlaybackNotification(
                        title = file.nameWithoutExtension,
                        artist = "Offline (${index + 1}/$total)",
                        isPlaying = actuallyPlaying,
                        durationMs = durationMs.toLong(),
                        positionMs = 0L,
                        artworkSource = file.absolutePath
                    )
                }
            }
            onPlaybackStateChanged = stateChanged@{ isPlaying ->
                if (isPlaying) {
                    offlineStartPending = false
                    if (!hasAudioFocus && !requestAudioFocus()) {
                        offlinePlayer.pause()
                        syncOfflinePausedNotification()
                        return@stateChanged
                    }
                    suppressSleepTimerPauseNotification = false
                    audioFxManager.syncOfflinePlaybackParams()
                }
                listeningStats.onOfflinePlaybackStateChanged(
                    isPlaying = isPlaying,
                    positionMs = offlinePlayer.currentPositionMs,
                    durationMs = offlinePlayer.currentDurationMs
                )
                viewController.updatePlayPauseButton(isPlaying)
                syncLyricsMetaToView()
                val song = offlinePlayer.currentSong
                if (song != null && !suppressSleepTimerPauseNotification) {
                    val artistText = if (offlinePlayer.playlistSize > 0 && offlinePlayer.currentIndex >= 0) {
                        "Offline (${offlinePlayer.currentIndex + 1}/${offlinePlayer.playlistSize})"
                    } else {
                        "Lagu Offline"
                    }
                    updatePlaybackNotification(
                        title = song.nameWithoutExtension,
                        artist = artistText,
                        isPlaying = isPlaying,
                        durationMs = offlinePlayer.currentDurationMs,
                        positionMs = offlinePlayer.currentPositionMs,
                        artworkSource = song.absolutePath
                    )
                }
            }
            onProgressTick = { currentMs, totalMs ->
                viewController.updateProgress(currentMs)
                if (offlinePlayer.isOfflineActive) {
                    listeningStats.onOfflinePlaybackProgress(currentMs.toLong(), totalMs.toLong())
                    viewController.updateLyricsPlaybackProgress(currentMs.toLong(), totalMs.toLong())
                    onPlaybackProgress?.invoke(currentMs.toLong(), totalMs.toLong())
                }
            }
            onTrackPositionReset = { pos ->
                viewController.updateProgress(pos.toInt())
                viewController.updateLyricsPlaybackProgress(pos, offlinePlayer.currentDurationMs)
                onPlaybackProgress?.invoke(pos, offlinePlayer.currentDurationMs)
                val song = offlinePlayer.currentSong
                if (song != null && !suppressSleepTimerPauseNotification) {
                    val artistText = if (offlinePlayer.playlistSize > 0 && offlinePlayer.currentIndex >= 0) {
                        "Offline (${offlinePlayer.currentIndex + 1}/${offlinePlayer.playlistSize})"
                    } else {
                        "Lagu Offline"
                    }
                    updatePlaybackNotification(
                        title = song.nameWithoutExtension,
                        artist = artistText,
                        isPlaying = offlinePlayer.isPlaying,
                        durationMs = offlinePlayer.currentDurationMs,
                        positionMs = pos,
                        artworkSource = song.absolutePath,
                        forceUpdate = true
                    )
                }
            }
            onPlayerStopped = {
                offlineStartPending = false
                activeOfflineMediaPlayerRef = null
                suppressSleepTimerPauseNotification = false
                abandonAudioFocus()
                if (::listeningStats.isInitialized) {
                    listeningStats.onOfflinePlayerStopped()
                }
                if (::audioFxManager.isInitialized) {
                    audioFxManager.detachOfflineEffects()
                }
                if (!isCoordinatorDestroyed) {
                    viewController.hideOfflinePlayer()
                    viewController.setOfflineHasLocalLyrics(false)
                    syncLyricsMetaToView()
                    if (viewController.isLyricsSheetVisible || viewController.isAmbientModeVisible) {
                        lastLoadedLyricsKey = ""
                        lastLoadedLyricsDurationSec = 0L
                        lastLoadedLyricsReady = false
                        lastLoadedLyricsIsManual = false
                        loadLyricsForCurrentTrack(forceRefresh = false)
                    }
                    val title = currentOnlineTitle.ifBlank { "YouTube Music" }
                    val artist = if (currentOnlineTitle.isNotBlank()) "Siap memutar" else "Tidak ada lagu yang diputar"
                    updatePlaybackNotification(
                        title = title,
                        artist = artist,
                        isPlaying = false,
                        durationMs = 0L,
                        positionMs = 0L,
                        artworkSource = ""
                    )
                    if (::webManager.isInitialized) {
                        webManager.captureCurrentSong()
                    }
                }
            }
            onError = { msg ->
                offlineStartPending = false
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                }
            }
            onModesChanged = { isShuffle, repeatMode ->
                viewController.updatePlaybackModes(isShuffle, repeatMode)
            }
        }
    }

    private fun setupViewControllerEvents() {
        viewController.onPreviousClicked = { handlePrevious() }
        viewController.onPlayPauseClicked = { handlePlayPause() }
        viewController.onNextClicked = { handleNext() }
        viewController.onDownloadClicked = { startDownloadProcess() }
        viewController.onLyricsClicked = { openLyricsSheet() }
        viewController.onLyricsRetryClicked = { loadLyricsForCurrentTrack(forceRefresh = true) }
        viewController.onLyricsManualSearch = { queryTitle, queryArtist ->
            loadLyricsCustomQuery(queryTitle, queryArtist)
        }
        viewController.onLyricsSeekTo = { positionMs -> handleSeekTo(positionMs) }
        viewController.onAudioFxClicked = {
            viewController.updateAudioFxState(audioFxManager.state)
            viewController.showAudioFxSheet()
        }
        viewController.onAudioFxSpeedPresetSelected = { preset ->
            audioFxManager.applySpeedPreset(preset)
            Toast.makeText(activity, "Mode Audio: ${preset.displayName}", Toast.LENGTH_SHORT).show()
        }
        viewController.onAudioFxBassBoostChanged = { strength ->
            audioFxManager.setBassBoostStrength(strength)
        }
        viewController.onAudioFxEqualizerPresetSelected = { preset ->
            audioFxManager.applyEqualizerPreset(preset)
        }
        viewController.onAudioFxEqualizerBandChanged = { index, gainDb ->
            audioFxManager.setEqualizerBandGain(index, gainDb)
        }
        viewController.onAudioFxNormalizerToggled = { enabled ->
            audioFxManager.setVolumeNormalizerEnabled(enabled)
        }
        viewController.onAudioFxResetClicked = {
            audioFxManager.resetAll()
            Toast.makeText(activity, "Audio FX direset ke Normal", Toast.LENGTH_SHORT).show()
        }
        viewController.onControlMenuOpened = {
            refreshWrappedSummary(StatsTimeWindow.LAST_7_DAYS)
        }
        viewController.onWrappedClicked = {
            refreshWrappedSummary()
            viewController.showWrappedSheet()
        }
        viewController.onAmbientModeClicked = { openAmbientMode() }
        viewController.onWrappedWindowSelected = { window ->
            refreshWrappedSummary(window)
        }
        viewController.onSmartAutoDownloadModeSelected = { mode ->
            listeningStats.setSmartAutoDownloadMode(mode)
            refreshWrappedSummary()
            Toast.makeText(activity, "Smart Auto-Download: ${mode.displayName}", Toast.LENGTH_SHORT).show()
        }
        viewController.onClearListeningHistoryClicked = {
            dialogManager.showClearListeningHistoryDialog {
                clearListeningHistory(includeAdStats = false)
                refreshWrappedSummary()
                Toast.makeText(activity, "Riwayat putaran berhasil direset", Toast.LENGTH_SHORT).show()
            }
        }
        viewController.onOfflineClicked = { showOfflineFiles() }
        viewController.onRequestAllFilesAccessClicked = {
            launchAllFilesAccessSettings(reopenOfflineOnReturn = false)
        }
        viewController.onSleepTimerClicked = { showSleepTimerOptions() }
        viewController.onOfflineCloseClicked = { offlinePlayer.stop() }
        viewController.onDataSaverToggled = { isEnabled ->
            val prefs = activity.getSharedPreferences("ytm_prefs", android.content.Context.MODE_PRIVATE)
            prefs.edit().putBoolean("data_saver_enabled", isEnabled).apply()
            streamOptimizer.setDataSaverEnabled(isEnabled)
            webManager.setDataSaverEnabled(isEnabled)
            Toast.makeText(
                activity,
                if (isEnabled) "Mode Audio Saja Aktif (Video 144p)" else "Mode Audio Saja Dinonaktifkan",
                Toast.LENGTH_SHORT
            ).show()
        }
        viewController.onAudioQualityChanged = { quality ->
            val changed = quality != streamOptimizer.audioQuality
            val shouldReloadOnline = changed && !offlinePlayer.isOfflineActive
            val prefs = activity.getSharedPreferences("ytm_prefs", android.content.Context.MODE_PRIVATE)
            prefs.edit().putString("audio_quality", quality.name).apply()
            streamOptimizer.setAudioQuality(quality, applyImmediately = shouldReloadOnline)
            downloader.audioQuality = quality
            Toast.makeText(
                activity,
                "Kualitas Audio: ${quality.displayName} (${quality.bitrateLabel})",
                Toast.LENGTH_SHORT
            ).show()
        }
        viewController.onShuffleClicked = {
            val enabled = offlinePlayer.toggleShuffle()
            val text = if (enabled) "Shuffle: Aktif" else "Shuffle: Nonaktif"
            Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
        }
        viewController.onRepeatClicked = {
            val mode = offlinePlayer.cycleRepeatMode()
            val text = when (mode) {
                com.bagas39.ytmusic2.player.RepeatMode.OFF -> "Repeat: Nonaktif"
                com.bagas39.ytmusic2.player.RepeatMode.ALL -> "Repeat: Semua Lagu"
                com.bagas39.ytmusic2.player.RepeatMode.ONE -> "Repeat: Satu Lagu"
            }
            Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
        }
        viewController.onSeekTrackingChanged = { isTracking ->
            offlinePlayer.setUserTrackingSeekBar(isTracking)
        }
        viewController.onSeekTo = { progressMs ->
            offlinePlayer.seekTo(progressMs)
            val song = offlinePlayer.currentSong
            if (song != null) {
                val artistText = if (offlinePlayer.playlistSize > 0 && offlinePlayer.currentIndex >= 0) {
                    "Offline (${offlinePlayer.currentIndex + 1}/${offlinePlayer.playlistSize})"
                } else {
                    "Lagu Offline"
                }
                updatePlaybackNotification(
                    title = song.nameWithoutExtension,
                    artist = artistText,
                    isPlaying = offlinePlayer.isPlaying,
                    durationMs = offlinePlayer.currentDurationMs,
                    positionMs = progressMs.toLong(),
                    artworkSource = song.absolutePath,
                    forceUpdate = true
                )
            }
        }
    }

    fun handlePrevious() {
        if (offlinePlayer.isOfflineActive) {
            offlinePlayer.playPrevious()
        } else {
            webManager.clickPrevious()
        }
    }

    fun handlePlay() {
        if (offlinePlayer.isOfflineActive) {
            if (!requestAudioFocus()) {
                syncOfflinePausedNotification()
                return
            }
            offlinePlayer.resume()
        } else {
            if (hasAudioFocus) abandonAudioFocus()
            webManager.resumePlayback()
        }
    }

    fun handlePlayPause() {
        if (offlinePlayer.isOfflineActive) {
            if (!offlinePlayer.isPlaying && !requestAudioFocus()) {
                syncOfflinePausedNotification()
                return
            }
            offlinePlayer.togglePlayPause()
        } else {
            if (hasAudioFocus) abandonAudioFocus()
            webManager.clickPlayPause()
        }
    }

    fun handlePause() {
        resumeOnAudioFocusGain = false
        if (offlinePlayer.isOfflineActive) {
            offlinePlayer.pause()
        } else {
            webManager.pausePlayback()
        }
    }

    fun handleNext() {
        if (offlinePlayer.isOfflineActive) {
            offlinePlayer.playNext()
        } else {
            webManager.clickNext()
        }
    }

    fun handleSeekTo(positionMs: Long) {
        val safePos = positionMs.coerceAtLeast(0L)
        if (offlinePlayer.isOfflineActive) {
            offlinePlayer.seekTo(safePos)
            viewController.updateProgress(safePos.toInt())
            viewController.updateLyricsPlaybackProgress(safePos, offlinePlayer.currentDurationMs)
            onPlaybackProgress?.invoke(safePos, offlinePlayer.currentDurationMs)
            val song = offlinePlayer.currentSong
            if (song != null) {
                val artistText = if (offlinePlayer.playlistSize > 0 && offlinePlayer.currentIndex >= 0) {
                    "Offline (${offlinePlayer.currentIndex + 1}/${offlinePlayer.playlistSize})"
                } else {
                    "Lagu Offline"
                }
                updatePlaybackNotification(
                    title = song.nameWithoutExtension,
                    artist = artistText,
                    isPlaying = offlinePlayer.isPlaying,
                    durationMs = offlinePlayer.currentDurationMs,
                    positionMs = safePos,
                    artworkSource = song.absolutePath,
                    forceUpdate = true
                )
            }
        } else {
            webManager.seekTo(safePos)
            currentOnlinePositionMs = safePos
            viewController.updateLyricsPlaybackProgress(safePos, currentOnlineDurationMs)
            onPlaybackProgress?.invoke(safePos, currentOnlineDurationMs)
            if (currentOnlineTitle.isNotBlank()) {
                updatePlaybackNotification(
                    title = currentOnlineTitle,
                    artist = currentOnlineArtist,
                    isPlaying = currentOnlineIsPlaying,
                    durationMs = currentOnlineDurationMs,
                    positionMs = safePos,
                    artworkSource = currentOnlineArtworkUrl,
                    forceUpdate = true
                )
            }
        }
    }

    private fun syncLyricsMetaToView() {
        val offlineSong = if (offlinePlayer.isOfflineActive) offlinePlayer.currentSong else null
        if (offlineSong != null) {
            val (cleanTitle, cleanArtist) = LyricsRepository.sanitizeTitleAndArtist(
                offlineSong.nameWithoutExtension,
                ""
            )
            viewController.updateLyricsTrackMeta(
                title = cleanTitle.ifBlank { offlineSong.nameWithoutExtension },
                artist = cleanArtist,
                isPlaying = offlinePlayer.isPlaying,
                positionMs = offlinePlayer.currentPositionMs,
                durationMs = offlinePlayer.currentDurationMs,
                artworkSource = offlineSong.absolutePath,
                isOfflineMode = true
            )
        } else {
            viewController.updateLyricsTrackMeta(
                title = currentOnlineTitle,
                artist = currentOnlineArtist,
                isPlaying = currentOnlineIsPlaying,
                positionMs = currentOnlinePositionMs,
                durationMs = currentOnlineDurationMs,
                artworkSource = currentOnlineArtworkUrl,
                isOfflineMode = false
            )
        }
    }

    private fun openLyricsSheet() {
        syncLyricsMetaToView()
        viewController.showLyricsSheet()
        loadLyricsForCurrentTrack(forceRefresh = false)
    }

    private fun openAmbientMode() {
        syncLyricsMetaToView()
        viewController.showAmbientMode()
        loadLyricsForCurrentTrack(forceRefresh = false)
    }

    private fun loadLyricsForCurrentTrack(forceRefresh: Boolean) {
        val offlineSong = if (offlinePlayer.isOfflineActive) offlinePlayer.currentSong else null
        val isOffline = offlineSong != null
        val rawTitle = if (isOffline) offlineSong!!.nameWithoutExtension else currentOnlineTitle
        val rawArtist = if (isOffline) "" else currentOnlineArtist
        val durationMs = if (isOffline) offlinePlayer.currentDurationMs else currentOnlineDurationMs
        val durationSec = if (durationMs > 0L) durationMs / 1000L else 0L

        if (rawTitle.isBlank()) {
            lastLoadedLyricsKey = ""
            lastLoadedLyricsDurationSec = 0L
            lastLoadedLyricsReady = false
            lastLoadedLyricsIsManual = false
            viewController.setLyricsUiState(LyricsUiState.Idle)
            return
        }

        val trackKey = "$isOffline|${offlineSong?.absolutePath.orEmpty()}|$rawTitle|$rawArtist"
        val isSameTrack = trackKey == lastLoadedLyricsKey
        val needsDurationUpgrade = !isOffline && isSameTrack && !lastLoadedLyricsIsManual &&
            lastLoadedLyricsDurationSec == 0L && durationSec > 0L
        if (!forceRefresh && isSameTrack && !needsDurationUpgrade) {
            return
        }

        if (forceRefresh || !isSameTrack) {
            lastLoadedLyricsIsManual = false
        }
        val hadReadyLyrics = !forceRefresh && isSameTrack && lastLoadedLyricsReady
        val (cleanTitle, cleanArtist) = LyricsRepository.sanitizeTitleAndArtist(rawTitle, rawArtist)
        val displayTitle = cleanTitle.ifBlank { rawTitle }
        val displayArtist = cleanArtist.ifBlank { rawArtist }
        val requestId = ++lyricsRequestSeq
        lastLoadedLyricsKey = trackKey
        lastLoadedLyricsDurationSec = durationSec
        if (!hadReadyLyrics) {
            lastLoadedLyricsReady = false
            viewController.setLyricsUiState(LyricsUiState.Loading(displayTitle, displayArtist))
        }

        LyricsRepository.getLyricsAsync(
            title = rawTitle,
            artist = rawArtist,
            durationMs = durationMs,
            offlineFile = offlineSong,
            ignoreLocalCache = forceRefresh || needsDurationUpgrade
        ) { result ->
            if (requestId != lyricsRequestSeq || isCoordinatorDestroyed || activity.isDestroyed) return@getLyricsAsync
            if (result != null && result.lines.isNotEmpty()) {
                lastLoadedLyricsKey = trackKey
                lastLoadedLyricsDurationSec = durationSec
                lastLoadedLyricsReady = true
                val isSaved = offlineSong != null && LyricsRepository.hasLocalLyrics(offlineSong)
                if (offlineSong != null) {
                    viewController.setOfflineHasLocalLyrics(isSaved)
                }
                viewController.setLyricsUiState(
                    LyricsUiState.Ready(
                        result = result,
                        isOfflineMode = isOffline,
                        isSavedLocally = isSaved
                    )
                )
            } else if (!needsDurationUpgrade || !hadReadyLyrics) {
                // Keep track key/duration cached on miss so progress ticks do not loop HTTP lookups.
                lastLoadedLyricsKey = trackKey
                lastLoadedLyricsDurationSec = durationSec
                lastLoadedLyricsReady = false
                viewController.setLyricsUiState(
                    LyricsUiState.NotFound(
                        title = displayTitle,
                        artist = displayArtist,
                        reason = "Lirik tidak ditemukan di penyimpanan lokal maupun penyedia daring."
                    )
                )
            }
        }
    }

    private fun loadLyricsCustomQuery(queryTitle: String, queryArtist: String) {
        val trimmedTitle = queryTitle.trim()
        val trimmedArtist = queryArtist.trim()
        if (trimmedTitle.isBlank()) return

        val offlineSong = if (offlinePlayer.isOfflineActive) offlinePlayer.currentSong else null
        val isOffline = offlineSong != null
        val capturedTrackTitle = if (isOffline) offlineSong!!.nameWithoutExtension else currentOnlineTitle
        val capturedTrackArtist = if (isOffline) "" else currentOnlineArtist
        val capturedTrackKey = "$isOffline|${offlineSong?.absolutePath.orEmpty()}|$capturedTrackTitle|$capturedTrackArtist"
        val durationMs = currentDurationMs
        val requestId = ++lyricsRequestSeq

        lastLoadedLyricsKey = capturedTrackKey
        lastLoadedLyricsDurationSec = if (durationMs > 0L) durationMs / 1000L else 0L
        lastLoadedLyricsReady = false
        lastLoadedLyricsIsManual = true
        viewController.setLyricsUiState(LyricsUiState.Loading(trimmedTitle, trimmedArtist))

        LyricsRepository.getLyricsAsync(
            title = trimmedTitle,
            artist = trimmedArtist,
            durationMs = durationMs,
            offlineFile = offlineSong,
            ignoreLocalCache = true
        ) { result ->
            if (requestId != lyricsRequestSeq || isCoordinatorDestroyed || activity.isDestroyed) return@getLyricsAsync
            val liveOfflineSong = if (offlinePlayer.isOfflineActive) offlinePlayer.currentSong else null
            val liveIsOffline = liveOfflineSong != null
            val liveTrackTitle = if (liveIsOffline) liveOfflineSong!!.nameWithoutExtension else currentOnlineTitle
            val liveTrackArtist = if (liveIsOffline) "" else currentOnlineArtist
            val liveTrackKey = "$liveIsOffline|${liveOfflineSong?.absolutePath.orEmpty()}|$liveTrackTitle|$liveTrackArtist"
            if (liveTrackKey != capturedTrackKey) return@getLyricsAsync

            val resolvedDurationMs = if (currentDurationMs > 0L) currentDurationMs else durationMs
            val resolvedDurationSec = if (resolvedDurationMs > 0L) resolvedDurationMs / 1000L else 0L
            if (result != null && result.lines.isNotEmpty()) {
                lastLoadedLyricsKey = capturedTrackKey
                lastLoadedLyricsDurationSec = resolvedDurationSec
                lastLoadedLyricsReady = true
                lastLoadedLyricsIsManual = true
                val isSaved = offlineSong != null && LyricsRepository.hasLocalLyrics(offlineSong)
                if (offlineSong != null) {
                    viewController.setOfflineHasLocalLyrics(isSaved)
                }
                viewController.setLyricsUiState(
                    LyricsUiState.Ready(
                        result = result,
                        isOfflineMode = isOffline,
                        isSavedLocally = isSaved
                    )
                )
            } else {
                lastLoadedLyricsKey = capturedTrackKey
                lastLoadedLyricsDurationSec = resolvedDurationSec
                lastLoadedLyricsReady = false
                lastLoadedLyricsIsManual = true
                viewController.setLyricsUiState(
                    LyricsUiState.NotFound(
                        title = trimmedTitle,
                        artist = trimmedArtist,
                        reason = "Tidak ada kecocokan lirik untuk kata kunci tersebut."
                    )
                )
            }
        }
    }

    fun startDownloadProcess(forceDownload: Boolean = false) {
        if (!PermissionHelper.hasStoragePermission(activity)) {
            PermissionHelper.requestStoragePermission(activity)
            return
        }

        val videoId = webManager.getCurrentVideoId()
        if (videoId == null) {
            Toast.makeText(activity, "Putar lagu dulu, lalu tekan Unduh", Toast.LENGTH_SHORT).show()
            return
        }

        startCapturedDownload(
            videoId = videoId,
            title = currentOnlineTitle,
            artist = currentOnlineArtist,
            forceDownload = forceDownload
        )
    }

    private fun startCapturedDownload(
        videoId: String,
        title: String,
        artist: String,
        forceDownload: Boolean
    ) {
        if (!PermissionHelper.hasStoragePermission(activity)) {
            PermissionHelper.requestStoragePermission(activity)
            return
        }

        downloader.downloadSong(
            videoId = videoId,
            title = title,
            artist = artist,
            forceDownload = forceDownload,
            onStart = { displayTitle ->
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    Toast.makeText(activity, "Mulai mengunduh: $displayTitle", Toast.LENGTH_SHORT).show()
                }
            },
            onQueued = { displayTitle, queuePosition ->
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    Toast.makeText(activity, "Ditambahkan ke antrean (#$queuePosition): $displayTitle", Toast.LENGTH_SHORT).show()
                }
            },
            onDuplicateFound = { existingFile ->
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    dialogManager.showDuplicateConfirmDialog(
                        existingFile = existingFile,
                        onRedownload = {
                            startCapturedDownload(
                                videoId = videoId,
                                title = title,
                                artist = artist,
                                forceDownload = true
                            )
                        },
                        onPlayOffline = {
                            startOfflinePlayback {
                                offlinePlayer.playSong(existingFile)
                            }
                        }
                    )
                }
            },
            onSuccess = { displayTitle ->
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    Toast.makeText(activity, "Selesai unduh: $displayTitle", Toast.LENGTH_LONG).show()
                }
                if (::offlinePlayer.isInitialized && !isCoordinatorDestroyed) {
                    offlinePlayer.setPlaylist(FileUtils.getOfflineAudioFiles())
                }
            },
            onPartialSuccess = { _, savedFileName, warning ->
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    Toast.makeText(
                        activity,
                        "Lagu & lirik tersimpan ($savedFileName), namun konversi MP3 gagal: $warning",
                        Toast.LENGTH_LONG
                    ).show()
                }
                if (::offlinePlayer.isInitialized && !isCoordinatorDestroyed) {
                    offlinePlayer.setPlaylist(FileUtils.getOfflineAudioFiles())
                }
            },
            onError = { _, error ->
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    showDownloadError(error)
                }
            }
        )
    }

    private fun showDownloadError(error: String) {
        if (isPermissionDeniedError(error) && shouldOfferAllFilesAccess()) {
            dialogManager.showAllFilesAccessPromptDialog(
                reason = "File lama dengan nama yang sama di folder Download/YTMusic2 dimiliki instalasi sebelumnya. Aktifkan Akses Semua File untuk menimpanya.",
                onOpenSettings = { launchAllFilesAccessSettings(reopenOfflineOnReturn = false) }
            )
        } else {
            Toast.makeText(activity, error, Toast.LENGTH_LONG).show()
        }
    }

    fun showOfflineFiles() {
        val files = FileUtils.getOfflineAudioFiles()
        offlinePlayer.setPlaylist(files)

        dialogManager.showOfflineFilesDialog(
            files = files,
            storagePath = FileUtils.getDownloadDir().absolutePath,
            hasLyricsPredicate = { file -> LyricsRepository.hasLocalLyrics(file) },
            onSelectFileIndex = { which ->
                showFileActions(which, files)
            },
            onBatchDeleteClicked = {
                dialogManager.showBatchDeleteDialog(
                    files = files,
                    hasLyricsPredicate = { file -> LyricsRepository.hasLocalLyrics(file) },
                    onConfirmBatchDelete = { selectedFiles ->
                        performBatchDelete(selectedFiles)
                    }
                )
            },
            onOpenFolder = {
                FileUtils.openDownloadFolder(activity)
            },
            onRequestAllFilesAccess = if (shouldOfferAllFilesAccess()) {
                { launchAllFilesAccessSettings(reopenOfflineOnReturn = true) }
            } else {
                null
            }
        )
    }

    private fun showFileActions(index: Int, files: List<File>) {
        if (index !in files.indices) return
        val file = files[index]
        val hasLyrics = LyricsRepository.hasLocalLyrics(file)

        dialogManager.showFileActionDialog(
            file = file,
            hasLyrics = hasLyrics,
            onPlay = {
                startOfflinePlayback {
                    offlinePlayer.playSongAtIndex(index, files)
                }
                Toast.makeText(activity, "Memutar: ${file.name}", Toast.LENGTH_SHORT).show()
            },
            onOpenWith = {
                FileUtils.openFileWithExternalApp(activity, file)
            },
            onShare = {
                FileUtils.shareFile(activity, file)
            },
            onDownloadLyrics = {
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    Toast.makeText(activity, "Mencari lirik untuk ${file.nameWithoutExtension}...", Toast.LENGTH_SHORT).show()
                }
                LyricsRepository.getLyricsAsync(
                    title = file.nameWithoutExtension,
                    offlineFile = file,
                    ignoreLocalCache = true
                ) { result ->
                    if (activity.isFinishing || activity.isDestroyed || isCoordinatorDestroyed) {
                        return@getLyricsAsync
                    }
                    if (result != null && result.rawLrc.isNotBlank()) {
                        kotlin.concurrent.thread(name = "ytm-lrc-save") {
                            val lrcFile = FileUtils.getCompanionLrcFile(file)
                            if (!lrcFile.exists()) {
                                val fileDurationMs = LyricsRepository.extractAudioDurationMs(file)
                                val stampedContent = LyricsRepository.formatLrcWithDurationTag(result.rawLrc, fileDurationMs)
                                LyricsRepository.saveLrcToFile(stampedContent, lrcFile)
                            }
                            activity.runOnUiThread {
                                if (activity.isFinishing || activity.isDestroyed || isCoordinatorDestroyed) {
                                    return@runOnUiThread
                                }
                                if (::offlinePlayer.isInitialized && offlinePlayer.currentSong?.absolutePath == file.absolutePath) {
                                    viewController.setOfflineHasLocalLyrics(true)
                                    lastLoadedLyricsKey = ""
                                    lastLoadedLyricsDurationSec = 0L
                                    lastLoadedLyricsIsManual = false
                                    if (viewController.isLyricsSheetVisible || viewController.isAmbientModeVisible) {
                                        loadLyricsForCurrentTrack(forceRefresh = false)
                                    }
                                }
                                val statusMsg = if (result.isSynced) {
                                    "Lirik karaoke (.lrc) tersimpan di YTMusic2/Lyrics"
                                } else {
                                    "Lirik teks tersimpan di YTMusic2/Lyrics"
                                }
                                Toast.makeText(activity, statusMsg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    } else {
                        Toast.makeText(activity, "Lirik tidak ditemukan di LRCLIB", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onDeleteLyricsOnly = {
                if (LyricsRepository.deleteLocalLyrics(file)) {
                    if (offlinePlayer.currentSong?.absolutePath == file.absolutePath) {
                        viewController.setOfflineHasLocalLyrics(false)
                        lastLoadedLyricsKey = ""
                        lastLoadedLyricsDurationSec = 0L
                        lastLoadedLyricsIsManual = false
                        val (cleanTitle, cleanArtist) = LyricsRepository.sanitizeTitleAndArtist(
                            file.nameWithoutExtension,
                            ""
                        )
                        viewController.setLyricsUiState(
                            LyricsUiState.NotFound(
                                title = cleanTitle.ifBlank { file.nameWithoutExtension },
                                artist = cleanArtist,
                                reason = "File lirik lokal telah dihapus. Ketuk Coba Lagi untuk mencari ulang."
                            )
                        )
                    }
                    Toast.makeText(activity, "File lirik (.lrc) dihapus", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(activity, "File lirik tidak ditemukan", Toast.LENGTH_SHORT).show()
                }
            },
            onDelete = {
                confirmDelete(file)
            }
        )
    }

    private fun confirmDelete(file: File) {
        dialogManager.showDeleteConfirmDialog(file) {
            if (offlinePlayer.currentSong?.absolutePath == file.absolutePath) {
                offlinePlayer.stop()
            }
            if (FileUtils.deleteSongAndCompanions(file)) {
                LyricsRepository.deleteLocalLyrics(file)
                Toast.makeText(activity, "Lagu & file pendamping dihapus", Toast.LENGTH_SHORT).show()
                showOfflineFiles()
            } else if (shouldOfferAllFilesAccess()) {
                dialogManager.showAllFilesAccessPromptDialog(
                    reason = "File '${file.name}' tidak dapat dihapus karena berasal dari instalasi sebelumnya atau aplikasi lain. Aktifkan Akses Semua File untuk mengelolanya.",
                    onOpenSettings = { launchAllFilesAccessSettings(reopenOfflineOnReturn = true) }
                )
            } else {
                Toast.makeText(activity, "Gagal menghapus file", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun performBatchDelete(selectedFiles: List<File>) {
        if (selectedFiles.isEmpty()) return

        val activePath = offlinePlayer.currentSong?.absolutePath
        if (activePath != null && selectedFiles.any { it.absolutePath == activePath }) {
            offlinePlayer.stop()
        }

        var deletedCount = 0
        for (file in selectedFiles) {
            if (FileUtils.deleteSongAndCompanions(file)) {
                LyricsRepository.deleteLocalLyrics(file)
                deletedCount++
            }
        }

        val remainingFiles = FileUtils.getOfflineAudioFiles()
        offlinePlayer.setPlaylist(remainingFiles)

        if (deletedCount > 0) {
            Toast.makeText(
                activity,
                "Berhasil menghapus $deletedCount lagu beserta atributnya",
                Toast.LENGTH_SHORT
            ).show()
        } else if (shouldOfferAllFilesAccess()) {
            dialogManager.showAllFilesAccessPromptDialog(
                reason = "Sebagian file lama tidak dapat dihapus tanpa izin Akses Semua File pada Android 11+. Aktifkan izin di Pengaturan lalu coba lagi.",
                onOpenSettings = { launchAllFilesAccessSettings(reopenOfflineOnReturn = true) }
            )
        } else {
            Toast.makeText(activity, "Gagal menghapus file terpilih", Toast.LENGTH_SHORT).show()
        }

        if (remainingFiles.isNotEmpty()) {
            showOfflineFiles()
        }
    }

    private var lastNotifTitle: String? = null
    private var lastNotifArtist: String? = null
    private var lastNotifPlaying: Boolean? = null
    private var lastNotifDurationMs: Long? = null
    private var lastNotifPositionMs: Long = 0L
    private var lastNotifArtwork: String? = null
    private var lastNotifSpeed: Float? = null

    private fun updatePlaybackNotification(
        title: String,
        artist: String,
        isPlaying: Boolean,
        durationMs: Long = 0L,
        positionMs: Long = 0L,
        artworkSource: String = "",
        forceUpdate: Boolean = false
    ) {
        if (isCoordinatorDestroyed) return
        val speed = if (::audioFxManager.isInitialized) audioFxManager.state.effectiveSpeed else 1.0f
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

        val serviceIntent = Intent(activity, MusicBackgroundService::class.java).apply {
            action = MusicBackgroundService.ACTION_UPDATE_SONG
            putExtra(MusicBackgroundService.EXTRA_TITLE, title)
            putExtra(MusicBackgroundService.EXTRA_ARTIST, artist)
            putExtra(MusicBackgroundService.EXTRA_IS_PLAYING, isPlaying)
            putExtra(MusicBackgroundService.EXTRA_DURATION_MS, durationMs)
            putExtra(MusicBackgroundService.EXTRA_POSITION_MS, positionMs)
            putExtra(MusicBackgroundService.EXTRA_ARTWORK_SOURCE, artworkSource)
            putExtra(MusicBackgroundService.EXTRA_PLAYBACK_SPEED, speed)
        }
        try {
            ContextCompat.startForegroundService(activity, serviceIntent)
        } catch (_: Exception) {}
    }

    private fun syncOfflinePausedNotification() {
        val song = if (::offlinePlayer.isInitialized) offlinePlayer.currentSong else null
        if (song == null || suppressSleepTimerPauseNotification) return
        val artistText = if (offlinePlayer.playlistSize > 0 && offlinePlayer.currentIndex >= 0) {
            "Offline (${offlinePlayer.currentIndex + 1}/${offlinePlayer.playlistSize})"
        } else {
            "Lagu Offline"
        }
        updatePlaybackNotification(
            title = song.nameWithoutExtension,
            artist = artistText,
            isPlaying = false,
            durationMs = offlinePlayer.currentDurationMs,
            positionMs = offlinePlayer.currentPositionMs,
            artworkSource = song.absolutePath,
            forceUpdate = true
        )
    }

    private fun isCallAudioActive(): Boolean {
        return try {
            val mode = audioManager?.mode ?: AudioManager.MODE_NORMAL
            mode == AudioManager.MODE_RINGTONE ||
                mode == AudioManager.MODE_IN_CALL ||
                mode == AudioManager.MODE_IN_COMMUNICATION ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && mode == AudioManager.MODE_CALL_SCREENING)
        } catch (_: Exception) {
            false
        }
    }

    private fun isCallOrOfflineBlocking(): Boolean {
        if (isCoordinatorDestroyed) return true
        if ((::offlinePlayer.isInitialized && offlinePlayer.isOfflineActive) || offlineStartPending) {
            return true
        }
        return isCallAudioActive()
    }

    private fun isExternalAudioBlocking(): Boolean {
        if (isCallOrOfflineBlocking()) return true
        val am = audioManager ?: return false
        return try {
            val activeConfigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                am.activePlaybackConfigurations
            } else {
                emptyList()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nonMediaBlocking = activeConfigs.any { cfg ->
                    when (cfg.audioAttributes.usage) {
                        AudioAttributes.USAGE_GAME,
                        AudioAttributes.USAGE_VOICE_COMMUNICATION,
                        AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING,
                        AudioAttributes.USAGE_NOTIFICATION_RINGTONE,
                        AudioAttributes.USAGE_ALARM,
                        AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE,
                        AudioAttributes.USAGE_ASSISTANT -> true
                        else -> false
                    }
                }
                if (nonMediaBlocking) return true
            }
            // Only probe global media activity when backgrounded with screen on; when foregrounded
            // or screen-off, global USAGE_MEDIA / isMusicActive reflects our own WebView mixer.
            val isScreenInteractive = try {
                powerManager?.isInteractive ?: true
            } catch (_: Exception) {
                true
            }
            if (isActivityVisible || !isScreenInteractive) {
                return false
            }
            if (am.isMusicActive) return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activeConfigs.any { cfg ->
                    cfg.audioAttributes.usage == AudioAttributes.USAGE_MEDIA
                }
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun syncPlaybackNotificationSpeed(speed: Float) {
        val title = lastNotifTitle ?: return
        if (lastNotifPlaying != true || lastNotifSpeed == speed || suppressSleepTimerPauseNotification) return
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

    private fun showSleepTimerOptions() {
        val isActive = sleepTimer != null && sleepTimerRemainingMs > 0L
        val remainingText = if (isActive) {
            FormatUtils.formatDuration(sleepTimerRemainingMs.toInt())
        } else {
            null
        }
        dialogManager.showSleepTimerDialog(
            isActive = isActive,
            remainingText = remainingText,
            onSelectMinutes = { minutes ->
                startSleepTimer(minutes)
            },
            onCancelTimer = {
                cancelSleepTimer()
                Toast.makeText(activity, "Sleep Timer dimatikan", Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun startSleepTimer(minutes: Int) {
        sleepTimer?.cancel()
        val durationMs = minutes * 60 * 1000L
        sleepTimerRemainingMs = durationMs
        if (isActivityVisible && ::viewController.isInitialized) {
            viewController.updateSleepTimerButton(durationMs)
        }

        sleepTimer = object : CountDownTimer(durationMs, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                sleepTimerRemainingMs = millisUntilFinished
                if (isActivityVisible && ::viewController.isInitialized) {
                    viewController.updateSleepTimerButton(millisUntilFinished)
                }
            }

            override fun onFinish() {
                sleepTimer = null
                sleepTimerRemainingMs = 0L
                if (isActivityVisible && ::viewController.isInitialized) {
                    viewController.updateSleepTimerButton(0L)
                }
                val isOffline = ::offlinePlayer.isInitialized && offlinePlayer.isOfflineActive
                val song = if (isOffline) offlinePlayer.currentSong else null
                val title = when {
                    song != null -> song.nameWithoutExtension
                    !lastNotifTitle.isNullOrBlank() -> lastNotifTitle!!
                    else -> currentOnlineTitle.ifBlank { "YouTube Music" }
                }
                val durationMsSnapshot = when {
                    isOffline -> offlinePlayer.currentDurationMs
                    currentOnlineDurationMs > 0L -> currentOnlineDurationMs
                    else -> lastNotifDurationMs ?: 0L
                }
                val positionMsSnapshot = when {
                    isOffline -> offlinePlayer.currentPositionMs
                    currentOnlinePositionMs > 0L -> currentOnlinePositionMs
                    else -> lastNotifPositionMs
                }
                val artworkSnapshot = when {
                    song != null -> song.absolutePath
                    !lastNotifArtwork.isNullOrBlank() -> lastNotifArtwork!!
                    else -> currentOnlineArtworkUrl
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
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    Toast.makeText(activity, "Sleep Timer selesai, musik dihentikan", Toast.LENGTH_LONG).show()
                }
            }
        }.start()

        Toast.makeText(activity, "Sleep Timer diatur: $minutes menit", Toast.LENGTH_SHORT).show()
    }

    private fun cancelSleepTimer() {
        sleepTimer?.cancel()
        sleepTimer = null
        sleepTimerRemainingMs = 0L
        if (isActivityVisible && ::viewController.isInitialized) {
            viewController.updateSleepTimerButton(0L)
        }
    }

    fun getAudioFxState(): AudioFxState = audioFxManager.state

    fun applySpeedPreset(preset: SpeedPreset) {
        audioFxManager.applySpeedPreset(preset)
    }

    fun setCustomSpeedAndPitch(speed: Float, pitch: Float) {
        audioFxManager.setCustomSpeedAndPitch(speed, pitch)
    }

    fun setBassBoostStrength(strength: Int) {
        audioFxManager.setBassBoostStrength(strength)
    }

    fun applyEqualizerPreset(preset: EqualizerPreset) {
        audioFxManager.applyEqualizerPreset(preset)
    }

    fun setEqualizerBandGain(bandIndex: Int, gainDb: Float) {
        audioFxManager.setEqualizerBandGain(bandIndex, gainDb)
    }

    fun setVolumeNormalizerEnabled(enabled: Boolean) {
        audioFxManager.setVolumeNormalizerEnabled(enabled)
    }

    fun resetAudioFx() {
        audioFxManager.resetAll()
    }

    fun getListeningStatsSummary(
        window: StatsTimeWindow = StatsTimeWindow.LAST_7_DAYS,
        topLimit: Int = 5
    ): ListeningStatsSummary {
        return listeningStats.getSummary(window = window, topLimit = topLimit)
    }

    fun getSmartAutoDownloadMode(): SmartAutoDownloadMode {
        return listeningStats.getSmartAutoDownloadMode()
    }

    fun setSmartAutoDownloadMode(mode: SmartAutoDownloadMode) {
        listeningStats.setSmartAutoDownloadMode(mode)
    }

    fun clearListeningHistory(includeAdStats: Boolean = false) {
        listeningStats.clearListeningHistory(includeAdStats = includeAdStats)
        if (includeAdStats) {
            viewController.setInitialAdStats(0, 0)
        }
    }

    private fun refreshWrappedSummary(window: StatsTimeWindow = selectedWrappedWindow) {
        selectedWrappedWindow = window
        if (::listeningStats.isInitialized && ::viewController.isInitialized) {
            viewController.updateWrappedSummary(listeningStats.getSummary(window = window, topLimit = 5))
        }
    }

    private fun handleSmartAutoDownloadCandidate(
        candidate: AutoDownloadCandidate,
        mode: SmartAutoDownloadMode
    ) {
        if (activity.isFinishing || activity.isDestroyed || mode == SmartAutoDownloadMode.OFF) {
            return
        }
        if (!inFlightSmartDownloadCheckKeys.add(candidate.trackKey)) {
            return
        }

        kotlin.concurrent.thread(name = "ytm-smart-dl-check") {
            val alreadyDownloaded = try {
                downloader.findDuplicateFile(candidate.title) != null ||
                    (candidate.artist.isNotBlank() &&
                        downloader.findDuplicateFile("${candidate.artist} - ${candidate.title}") != null)
            } catch (_: Exception) {
                false
            }

            activity.runOnUiThread {
                inFlightSmartDownloadCheckKeys.remove(candidate.trackKey)
                if (alreadyDownloaded || activity.isFinishing || activity.isDestroyed) {
                    return@runOnUiThread
                }

                if (mode == SmartAutoDownloadMode.AUTO && PermissionHelper.hasStoragePermission(activity)) {
                    listeningStats.markAutoDownloadPromptShown(candidate.trackKey)
                    startSmartAutoDownload(candidate, isAutomatic = true)
                } else {
                    if (isSmartDownloadDialogShowing) return@runOnUiThread
                    isSmartDownloadDialogShowing = true
                    listeningStats.markAutoDownloadPromptShown(candidate.trackKey)
                    dialogManager.showSmartAutoDownloadDialog(
                        title = candidate.title,
                        artist = candidate.artist,
                        playCount = candidate.playCount,
                        onDownloadNow = { startSmartAutoDownload(candidate, isAutomatic = false) },
                        onLater = {},
                        onNeverForTrack = {
                            listeningStats.dismissAutoDownloadForTrack(candidate.trackKey)
                            Toast.makeText(
                                activity,
                                "Pengingat unduhan dimatikan untuk lagu ini",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        onDismissed = { isSmartDownloadDialogShowing = false }
                    )
                }
            }
        }
    }

    private fun startSmartAutoDownload(
        candidate: AutoDownloadCandidate,
        isAutomatic: Boolean,
        forceDownload: Boolean = false
    ) {
        if (!PermissionHelper.hasStoragePermission(activity)) {
            pendingSmartDownloadCandidate = candidate
            PermissionHelper.requestStoragePermission(activity)
            return
        }

        val capturedVideoId = candidate.videoId
        val capturedTitle = candidate.title
        val capturedArtist = candidate.artist

        downloader.downloadSong(
            videoId = capturedVideoId,
            title = capturedTitle,
            artist = capturedArtist,
            forceDownload = forceDownload,
            onStart = { displayTitle ->
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    val prefix = if (isAutomatic) "Smart Auto-Download: mulai mengunduh" else "Mulai mengunduh"
                    Toast.makeText(activity, "$prefix $displayTitle", Toast.LENGTH_SHORT).show()
                }
            },
            onQueued = { displayTitle, queuePosition ->
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    Toast.makeText(activity, "Ditambahkan ke antrean (#$queuePosition): $displayTitle", Toast.LENGTH_SHORT).show()
                }
            },
            onDuplicateFound = { existingFile ->
                if (!isAutomatic && !activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    dialogManager.showDuplicateConfirmDialog(
                        existingFile = existingFile,
                        onRedownload = {
                            startSmartAutoDownload(
                                candidate = candidate,
                                isAutomatic = false,
                                forceDownload = true
                            )
                        },
                        onPlayOffline = {
                            startOfflinePlayback {
                                offlinePlayer.playSong(existingFile)
                            }
                        }
                    )
                }
            },
            onSuccess = { displayTitle ->
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    Toast.makeText(activity, "Selesai unduh: $displayTitle", Toast.LENGTH_LONG).show()
                }
                if (::offlinePlayer.isInitialized && !isCoordinatorDestroyed) {
                    offlinePlayer.setPlaylist(FileUtils.getOfflineAudioFiles())
                }
            },
            onPartialSuccess = { _, savedFileName, warning ->
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    Toast.makeText(
                        activity,
                        "Lagu & lirik tersimpan ($savedFileName), namun konversi MP3 gagal: $warning",
                        Toast.LENGTH_LONG
                    ).show()
                }
                if (::offlinePlayer.isInitialized && !isCoordinatorDestroyed) {
                    offlinePlayer.setPlaylist(FileUtils.getOfflineAudioFiles())
                }
            },
            onError = { _, error ->
                if (!isAutomatic && !activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    showDownloadError(error)
                }
            }
        )
    }

    private fun startOfflinePlayback(playAction: () -> Unit) {
        // Hold off stale WebView isPlaying ticks until the DOM video element finishes pausing.
        offlineSwitchGraceUntilMs = SystemClock.elapsedRealtime() + 2500L
        offlineStartPending = true
        suppressSleepTimerPauseNotification = false
        resumeOnAudioFocusGain = false
        if (::webManager.isInitialized) {
            webManager.pausePlayback()
        }
        if (!requestAudioFocus()) {
            offlineStartPending = false
            return
        }
        playAction()
    }

    private fun requestAudioFocus(): Boolean {
        if (hasAudioFocus) return true
        val am = audioManager ?: run {
            hasAudioFocus = true
            return true
        }
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val req = (audioFocusRequest as? AudioFocusRequest) ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build()
                .also { audioFocusRequest = it }
            am.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(
                audioFocusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
        hasAudioFocus = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        if (hasAudioFocus) {
            setAudioDucked(false)
        }
        return hasAudioFocus
    }

    private fun abandonAudioFocus() {
        val am = audioManager
        if (am != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                (audioFocusRequest as? AudioFocusRequest)?.let { req ->
                    try {
                        am.abandonAudioFocusRequest(req)
                    } catch (_: Exception) {}
                }
            } else {
                @Suppress("DEPRECATION")
                try {
                    am.abandonAudioFocus(audioFocusChangeListener)
                } catch (_: Exception) {}
            }
        }
        hasAudioFocus = false
        resumeOnAudioFocusGain = false
        setAudioDucked(false)
    }

    private fun pauseOfflinePlayerForAudioFocus() {
        if (::offlinePlayer.isInitialized && offlinePlayer.isOfflineActive) {
            offlinePlayer.pause()
        }
    }

    private fun setAudioDucked(ducked: Boolean) {
        if (!ducked && !isAudioFocusDucked) return
        isAudioFocusDucked = ducked
        val targetVol = if (ducked) 0.25f else 1.0f
        activeOfflineMediaPlayerRef?.get()?.let { mp ->
            try {
                mp.setVolume(targetVol, targetVol)
            } catch (_: Exception) {}
        }
    }

    fun onResume() {
        isActivityVisible = true
        if (::viewController.isInitialized) {
            viewController.updateSleepTimerButton(sleepTimerRemainingMs)
            viewController.setShowAllFilesAccessOption(shouldOfferAllFilesAccess())
        }
        if (::streamOptimizer.isInitialized) {
            streamOptimizer.setWindowFocused(activity.hasWindowFocus())
        }
        if (pendingAllFilesAccessReturn) {
            pendingAllFilesAccessReturn = false
            val shouldReopenOffline = reopenOfflineDialogAfterAllFilesAccess
            reopenOfflineDialogAfterAllFilesAccess = false
            if (PermissionHelper.hasAllFilesAccess()) {
                if (::offlinePlayer.isInitialized && !isCoordinatorDestroyed) {
                    offlinePlayer.setPlaylist(FileUtils.getOfflineAudioFiles())
                }
                kotlin.concurrent.thread(name = "ytm-cover-cleanup-post-perm") {
                    try {
                        FileUtils.moveStrayThumbnailsToCoversDir()
                    } catch (_: Exception) {}
                }
                Toast.makeText(activity, "Akses semua file aktif — daftar lagu offline diperbarui.", Toast.LENGTH_SHORT).show()
                if (shouldReopenOffline) {
                    showOfflineFiles()
                }
            }
        }
    }

    private fun shouldOfferAllFilesAccess(): Boolean =
        !PermissionHelper.hasAllFilesAccess() && PermissionHelper.canRequestAllFilesAccess(activity)

    private fun launchAllFilesAccessSettings(reopenOfflineOnReturn: Boolean) {
        val opened = PermissionHelper.requestAllFilesAccess(activity)
        if (opened) {
            pendingAllFilesAccessReturn = true
            reopenOfflineDialogAfterAllFilesAccess = reopenOfflineOnReturn
        } else {
            Toast.makeText(activity, "Pengaturan Akses Semua File tidak tersedia di perangkat ini", Toast.LENGTH_SHORT).show()
        }
    }

    private fun isPermissionDeniedError(error: String): Boolean {
        val lower = error.lowercase(Locale.US)
        return lower.contains("permission denied") ||
            lower.contains("eacces") ||
            lower.contains("operation not permitted")
    }

    fun onWindowFocusChanged(hasFocus: Boolean) {
        if (::streamOptimizer.isInitialized) {
            streamOptimizer.setWindowFocused(hasFocus)
        }
    }

    fun onPause() {
        isActivityVisible = false
        if (::listeningStats.isInitialized) {
            listeningStats.flushAndPersist()
        }
        if (::streamOptimizer.isInitialized) {
            streamOptimizer.setWindowFocused(false)
        }
        if (::webManager.isInitialized) {
            webManager.injectBypassScript()
        }
        if (::adSkipObserver.isInitialized) {
            adSkipObserver.injectObserverScript()
        }
        if (::streamOptimizer.isInitialized) {
            streamOptimizer.injectOptimizerScript()
        }
        if (::audioFxManager.isInitialized) {
            audioFxManager.injectWebAudioFx()
        }
    }

    fun onStop() {
        isActivityVisible = false
        if (::listeningStats.isInitialized) {
            listeningStats.flushAndPersist()
        }
        if (::streamOptimizer.isInitialized) {
            streamOptimizer.setWindowFocused(false)
        }
        if (::webManager.isInitialized) {
            webManager.injectBypassScript()
        }
        if (::adSkipObserver.isInitialized) {
            adSkipObserver.injectObserverScript()
        }
        if (::streamOptimizer.isInitialized) {
            streamOptimizer.injectOptimizerScript()
        }
        if (::audioFxManager.isInitialized) {
            audioFxManager.injectWebAudioFx()
        }
    }

    fun onDestroy() {
        isCoordinatorDestroyed = true
        isActivityVisible = false
        if (::listeningStats.isInitialized) {
            listeningStats.shutdown(flushSync = true)
        }
        cancelSleepTimer()
        if (MusicBackgroundService.controlCallback === serviceControlCallback) {
            MusicBackgroundService.controlCallback = null
        }
        if (MusicBackgroundService.seekCallback === serviceSeekCallback) {
            MusicBackgroundService.seekCallback = null
        }
        abandonAudioFocus()
        activeOfflineMediaPlayerRef = null
        if (::audioFxManager.isInitialized) {
            audioFxManager.release()
        }
        if (::offlinePlayer.isInitialized) {
            offlinePlayer.canStartPlayback = null
            offlinePlayer.release()
        }
        if (::adSkipObserver.isInitialized) {
            adSkipObserver.onAdsSkipped = null
        }
        if (::webManager.isInitialized) {
            webManager.isCallAudioActiveProvider = null
            webManager.isExternalAudioBlockingProvider = null
            webManager.onOpenOfflineRequested = null
            webManager.onPageLifecycleInject = null
            webManager.onTitleDetected = null
            webManager.onSongStateChanged = null
            webManager.onPlaybackProgressChanged = null
        }
        try {
            activity.stopService(Intent(activity, MusicBackgroundService::class.java))
        } catch (_: Exception) {}
        try {
            activity.findViewById<KeepAliveWebView>(R.id.webViewYoutubeMusic)?.let { webView ->
                webView.onWindowFocusChange = null
                webView.destroySafely()
            }
        } catch (_: Exception) {}
        lastNotifTitle = null
        lastNotifArtist = null
        lastNotifPlaying = null
        lastNotifDurationMs = null
        lastNotifPositionMs = 0L
        lastNotifArtwork = null
        lastNotifSpeed = null
    }

    fun handleBackPressed(): Boolean {
        if (viewController.isAmbientModeVisible) {
            viewController.hideAmbientMode()
            return true
        }
        if (viewController.isAudioFxSheetVisible) {
            viewController.hideAudioFxSheet()
            return true
        }
        if (viewController.isShieldStatsSheetVisible) {
            viewController.hideShieldStatsSheet()
            return true
        }
        if (viewController.isWrappedSheetVisible) {
            viewController.hideWrappedSheet()
            return true
        }
        if (viewController.isControlMenuSheetVisible) {
            viewController.hideControlMenuSheet()
            return true
        }
        if (viewController.isLyricsSheetVisible) {
            viewController.hideLyricsSheet()
            return true
        }
        if (offlinePlayer.isOfflineActive || viewController.isOfflinePlayerVisible) {
            offlinePlayer.stop()
            viewController.hideOfflinePlayer()
            return true
        }
        if (webManager.canGoBack()) {
            webManager.goBack()
            return true
        }
        return false
    }

    fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        if (requestCode == PermissionHelper.NOTIFICATION_PERMISSION_REQUEST) {
            if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                PermissionHelper.requestIgnoreBatteryOptimization(activity)
            }
            return
        }
        if (requestCode == PermissionHelper.STORAGE_PERMISSION_REQUEST) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                val pending = pendingSmartDownloadCandidate
                pendingSmartDownloadCandidate = null
                if (pending != null) {
                    startSmartAutoDownload(pending, isAutomatic = false)
                } else {
                    startDownloadProcess()
                }
            } else {
                pendingSmartDownloadCandidate = null
                Toast.makeText(activity, "Izin penyimpanan ditolak", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
