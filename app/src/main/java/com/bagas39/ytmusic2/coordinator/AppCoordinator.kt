package com.bagas39.ytmusic2.coordinator

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.bagas39.ytmusic2.KeepAliveWebView
import com.bagas39.ytmusic2.MusicBackgroundService
import com.bagas39.ytmusic2.R
import com.bagas39.ytmusic2.audiofx.AudioFxManager
import com.bagas39.ytmusic2.data.local.ListeningStatsRoomRepository
import com.bagas39.ytmusic2.data.local.OfflineTrackMetadataResolver
import com.bagas39.ytmusic2.data.local.db.YtmDatabase
import com.bagas39.ytmusic2.data.preferences.AppPreferencesRepository
import com.bagas39.ytmusic2.data.preferences.AppPreferencesStoreProvider
import com.bagas39.ytmusic2.data.preferences.AppSettings
import com.bagas39.ytmusic2.downloader.CapturedOnlineSong
import com.bagas39.ytmusic2.downloader.DownloadExecutionPort
import com.bagas39.ytmusic2.downloader.OfflineLibraryHostPort
import com.bagas39.ytmusic2.downloader.OfflineLibraryStoragePort
import com.bagas39.ytmusic2.downloader.OfflineLibraryWorkflow
import com.bagas39.ytmusic2.downloader.SongDownloader
import com.bagas39.ytmusic2.lyrics.LyricsDataPort
import com.bagas39.ytmusic2.lyrics.LyricsRepository
import com.bagas39.ytmusic2.lyrics.LyricsSurfacePort
import com.bagas39.ytmusic2.lyrics.LyricsTrackContext
import com.bagas39.ytmusic2.lyrics.LyricsTrackMetaPayload
import com.bagas39.ytmusic2.lyrics.SyncedLyricsSession
import com.bagas39.ytmusic2.network.YtmNetworkClient
import com.bagas39.ytmusic2.overlay.FloatingOverlayController
import com.bagas39.ytmusic2.player.AudioFocusChange
import com.bagas39.ytmusic2.player.AudioQuality
import com.bagas39.ytmusic2.player.OfflinePlaybackPort
import com.bagas39.ytmusic2.player.OfflinePlayerManager
import com.bagas39.ytmusic2.player.OfflineTrackSnapshot
import com.bagas39.ytmusic2.player.OnlinePlaybackPort
import com.bagas39.ytmusic2.player.OnlineTrackSnapshot
import com.bagas39.ytmusic2.player.PlaybackNotificationPayload
import com.bagas39.ytmusic2.player.PlaybackPlatformPort
import com.bagas39.ytmusic2.player.PlaybackSession
import com.bagas39.ytmusic2.playlist.BackupRestoreManager
import com.bagas39.ytmusic2.playlist.BackupResult
import com.bagas39.ytmusic2.playlist.HybridQueueController
import com.bagas39.ytmusic2.playlist.HybridQueueEvent
import com.bagas39.ytmusic2.playlist.PlaylistRepository
import com.bagas39.ytmusic2.playlist.PlaylistSourceType
import com.bagas39.ytmusic2.playlist.PlaylistTrackInput
import com.bagas39.ytmusic2.playlist.PlaylistWriteResult
import com.bagas39.ytmusic2.playlist.RestoreResult
import com.bagas39.ytmusic2.stats.ListeningStatsManager
import com.bagas39.ytmusic2.stats.StatsTimeWindow
import com.bagas39.ytmusic2.webview.StreamMediaOptimizer
import com.bagas39.ytmusic2.ui.dialog.AppDialogManager
import com.bagas39.ytmusic2.ui.theme.isAndroidTvDevice
import com.bagas39.ytmusic2.ui.view.ActiveTrackSummary
import com.bagas39.ytmusic2.ui.view.PlayerUiViewModel
import com.bagas39.ytmusic2.ui.view.PlayerViewController
import com.bagas39.ytmusic2.util.FileUtils
import com.bagas39.ytmusic2.util.FormatUtils
import com.bagas39.ytmusic2.util.PermissionHelper
import com.bagas39.ytmusic2.webview.YtmWebManager
import java.io.File
import java.lang.ref.WeakReference
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    private lateinit var playbackSession: PlaybackSession
    private lateinit var syncedLyricsSession: SyncedLyricsSession
    private lateinit var offlineLibraryWorkflow: OfflineLibraryWorkflow
    private lateinit var appPreferences: AppPreferencesRepository
    private lateinit var statsRepository: ListeningStatsRoomRepository
    private lateinit var playlistRepository: PlaylistRepository
    private lateinit var backupRestoreManager: BackupRestoreManager
    private lateinit var offlineTrackMetadataResolver: OfflineTrackMetadataResolver
    private lateinit var floatingOverlayController: FloatingOverlayController
    private val hybridQueueController = HybridQueueController()
    private val selectedPlaylistIdFlow = MutableStateFlow<String?>(null)
    private var pendingExportPlaylistId: String? = null
    private var exportJsonLauncher: ActivityResultLauncher<String>? = null
    private var importJsonLauncher: ActivityResultLauncher<Array<String>>? = null
    private var exportM3uLauncher: ActivityResultLauncher<String>? = null
    private var importM3uLauncher: ActivityResultLauncher<Array<String>>? = null

    private val coordinatorScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sleepTimerJob: Job? = null
    private var offlineMetadataJob: Job? = null
    private var sleepTimerRemainingMs: Long = 0L
    private var selectedWrappedWindow: StatsTimeWindow = StatsTimeWindow.LAST_7_DAYS
    @Volatile private var isActivityVisible: Boolean = false
    @Volatile private var isCoordinatorDestroyed: Boolean = false
    private var backgroundScriptsInjected: Boolean = false
    private var dataSaverTouchedByUser: Boolean = false
    private var audioQualityTouchedByUser: Boolean = false
    private var ambientCarTouchedByUser: Boolean = false
    private var ambientMotionTouchedByUser: Boolean = false
    private var audioFxTouchedByUser: Boolean = false
    private var shuffleTouchedByUser: Boolean = false
    private var repeatTouchedByUser: Boolean = false
    private var floatingOverlayEnabledTouchedByUser: Boolean = false
    private var floatingLyricsLockedTouchedByUser: Boolean = false
    private var floatingLyricsScaleTouchedByUser: Boolean = false
    private var floatingLyricsAlphaTouchedByUser: Boolean = false

    private val audioManager: AudioManager? by lazy {
        activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    private val powerManager: PowerManager? by lazy {
        activity.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    private var audioFocusRequest: Any? = null
    private var activeOfflineMediaPlayerRef: WeakReference<MediaPlayer>? = null

    private fun launchOnMainIfActive(block: () -> Unit) {
        coordinatorScope.launch {
            if (isCoordinatorDestroyed || activity.isDestroyed) return@launch
            block()
        }
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        launchOnMainIfActive {
            if (!::playbackSession.isInitialized) return@launchOnMainIfActive
            val mapped = when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS -> AudioFocusChange.LOSS
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> AudioFocusChange.LOSS_TRANSIENT
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> AudioFocusChange.LOSS_TRANSIENT_CAN_DUCK
                AudioManager.AUDIOFOCUS_GAIN -> AudioFocusChange.GAIN
                else -> return@launchOnMainIfActive
            }
            playbackSession.onAudioFocusChanged(mapped)
        }
    }

    private val serviceControlCallback: (String) -> Unit = { action ->
        launchOnMainIfActive {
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
        launchOnMainIfActive {
            handleSeekTo(positionMs)
        }
    }

    private val serviceOverlayLifecycleListener: (Boolean) -> Unit = { running ->
        if (!running) {
            if (::floatingOverlayController.isInitialized) {
                floatingOverlayController.setServiceRunning(false)
            }
        } else {
            launchOnMainIfActive {
                if (::floatingOverlayController.isInitialized) {
                    floatingOverlayController.setServiceRunning(true)
                }
            }
        }
    }

    private val serviceOverlayConfigListener: () -> Unit = {
        launchOnMainIfActive {
            if (::floatingOverlayController.isInitialized) {
                floatingOverlayController.onScreenBoundsChanged()
            }
        }
    }

    val currentPositionMs: Long
        get() = if (::playbackSession.isInitialized) playbackSession.currentPositionMs else 0L

    val currentDurationMs: Long
        get() = if (::playbackSession.isInitialized) playbackSession.currentDurationMs else 0L

    fun seekTo(positionMs: Long) {
        handleSeekTo(positionMs)
    }

    fun setFloatingOverlayEnabled(enabled: Boolean) {
        if (activity.isAndroidTvDevice()) return
        floatingOverlayEnabledTouchedByUser = true
        if (::floatingOverlayController.isInitialized) {
            floatingOverlayController.setEnabled(enabled)
        }
        if (::appPreferences.isInitialized) {
            appPreferences.saveFloatingOverlayEnabledAsync(enabled)
        }
    }

    fun setFloatingLyricsLocked(locked: Boolean) {
        if (activity.isAndroidTvDevice()) return
        floatingLyricsLockedTouchedByUser = true
        if (::floatingOverlayController.isInitialized) {
            floatingOverlayController.setLocked(locked)
        }
        if (::appPreferences.isInitialized) {
            appPreferences.saveFloatingLyricsLockedAsync(locked)
        }
    }

    fun setFloatingLyricsScale(scale: Float) {
        if (activity.isAndroidTvDevice()) return
        val clamped = AppSettings.clampFloatingLyricsScale(scale)
        floatingLyricsScaleTouchedByUser = true
        if (::floatingOverlayController.isInitialized) {
            floatingOverlayController.setScale(clamped)
        }
        if (::appPreferences.isInitialized) {
            appPreferences.saveFloatingLyricsScaleAsync(clamped)
        }
    }

    fun setFloatingLyricsAlpha(alpha: Float) {
        if (activity.isAndroidTvDevice()) return
        val clamped = AppSettings.clampFloatingLyricsAlpha(alpha)
        floatingLyricsAlphaTouchedByUser = true
        if (::floatingOverlayController.isInitialized) {
            floatingOverlayController.setAlpha(clamped)
        }
        if (::appPreferences.isInitialized) {
            appPreferences.saveFloatingLyricsAlphaAsync(clamped)
        }
    }

    fun requestFloatingOverlayPermission(): Boolean {
        return PermissionHelper.requestOverlayPermission(activity)
    }

    fun onCreate() {
        if (PermissionHelper.hasNotificationPermission(activity)) {
            PermissionHelper.requestIgnoreBatteryOptimization(activity)
        } else {
            PermissionHelper.checkAndRequestNotificationPermission(activity)
        }

        val playerUiViewModel = ViewModelProvider(activity)[PlayerUiViewModel::class.java]
        viewController = PlayerViewController(activity, playerUiViewModel)
        dialogManager = AppDialogManager(activity)

        appPreferences = AppPreferencesStoreProvider.get(activity)
        YtmNetworkClient.init(activity)
        val database = YtmDatabase.getInstance(activity)
        statsRepository = ListeningStatsRoomRepository(database)
        playlistRepository = PlaylistRepository(database)
        backupRestoreManager = BackupRestoreManager(database, statsRepository)
        offlineTrackMetadataResolver = OfflineTrackMetadataResolver(statsRepository)
        floatingOverlayController = FloatingOverlayController(activity.applicationContext)
        registerBackupLaunchers()

        listeningStats = ListeningStatsManager(activity, statsRepository).apply {
            onAutoDownloadSuggested = { candidate, mode ->
                launchOnMainIfActive {
                    if (::offlineLibraryWorkflow.isInitialized) {
                        offlineLibraryWorkflow.handleSmartAutoDownloadCandidate(candidate, mode)
                    }
                }
            }
        }

        val defaultSettings = AppSettings()
        viewController.setDataSaverEnabled(defaultSettings.dataSaverEnabled)
        viewController.setAudioQuality(defaultSettings.audioQuality)
        viewController.setAmbientCarMode(defaultSettings.ambientCarMode)
        viewController.setAmbientMotionEnabled(defaultSettings.ambientMotionEnabled)

        initModules(defaultSettings.dataSaverEnabled, defaultSettings.audioQuality)
        offlineLibraryWorkflow.refreshAllFilesAccessOption()
        webManager.setDataSaverEnabled(defaultSettings.dataSaverEnabled)

        coordinatorScope.launch {
            val loadedSettings = try {
                coroutineScope {
                    val statsJob = async(Dispatchers.IO) {
                        listeningStats.awaitInitialized()
                    }
                    val prefsJob = async(Dispatchers.IO) {
                        appPreferences.readCurrentSettings()
                    }
                    statsJob.await()
                    prefsJob.await()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                defaultSettings
            }
            if (isCoordinatorDestroyed || activity.isDestroyed) return@launch

            val adStats = listeningStats.getAdStatsSnapshot()
            viewController.setInitialAdStats(adStats.totalAdsSkipped, adStats.totalAdSecondsSaved)
            refreshWrappedSummary()

            if (!dataSaverTouchedByUser) {
                viewController.setDataSaverEnabled(loadedSettings.dataSaverEnabled)
                streamOptimizer.setDataSaverEnabled(loadedSettings.dataSaverEnabled)
                webManager.setDataSaverEnabled(loadedSettings.dataSaverEnabled)
            }
            if (!audioQualityTouchedByUser) {
                viewController.setAudioQuality(loadedSettings.audioQuality)
                streamOptimizer.setAudioQuality(loadedSettings.audioQuality, applyImmediately = false)
                downloader.audioQuality = loadedSettings.audioQuality
            }
            if (!ambientCarTouchedByUser) {
                viewController.setAmbientCarMode(loadedSettings.ambientCarMode)
            }
            if (!ambientMotionTouchedByUser) {
                viewController.setAmbientMotionEnabled(loadedSettings.ambientMotionEnabled)
            }
            if (!audioFxTouchedByUser) {
                audioFxManager.restorePersistedState(loadedSettings.audioFxState)
            }
            if (!shuffleTouchedByUser || !repeatTouchedByUser) {
                offlinePlayer.restorePlaybackModes(
                    shuffle = if (shuffleTouchedByUser) offlinePlayer.isShuffle else loadedSettings.isShuffle,
                    repeat = if (repeatTouchedByUser) offlinePlayer.repeatMode else loadedSettings.repeatMode
                )
            }
            if (!floatingOverlayEnabledTouchedByUser) {
                floatingOverlayController.setEnabled(loadedSettings.floatingOverlayEnabled)
            }
            if (!floatingLyricsLockedTouchedByUser) {
                floatingOverlayController.setLocked(loadedSettings.floatingLyricsLocked)
            }
            if (!floatingLyricsScaleTouchedByUser) {
                floatingOverlayController.setScale(loadedSettings.floatingLyricsScale)
            }
            if (!floatingLyricsAlphaTouchedByUser) {
                floatingOverlayController.setAlpha(loadedSettings.floatingLyricsAlpha)
            }
        }

        coordinatorScope.launch(Dispatchers.IO) {
            try {
                if (PermissionHelper.hasStoragePermission(activity)) {
                    FileUtils.moveStrayThumbnailsToCoversDir()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {}
        }

        setupViewControllerEvents()
        observePlaylistAndHybridQueue()
        startBackgroundMusicService()
        webManager.loadHome()
    }

    private fun startBackgroundMusicService() {
        MusicBackgroundService.controlCallback = serviceControlCallback
        MusicBackgroundService.seekCallback = serviceSeekCallback
        MusicBackgroundService.overlayLifecycleListener = serviceOverlayLifecycleListener
        MusicBackgroundService.overlayConfigurationChangedListener = serviceOverlayConfigListener
        if (::floatingOverlayController.isInitialized) {
            floatingOverlayController.setServiceRunning(MusicBackgroundService.isRunning)
        }

        val serviceIntent = Intent(activity, MusicBackgroundService::class.java)
        try {
            if (MusicBackgroundService.isRunning) {
                activity.startService(serviceIntent)
            } else {
                ContextCompat.startForegroundService(activity, serviceIntent)
            }
        } catch (_: Exception) {
            try {
                ContextCompat.startForegroundService(activity, serviceIntent)
            } catch (_: Exception) {}
        }
    }

    private fun initModules(initialDataSaver: Boolean, initialQuality: AudioQuality) {
        playbackSession = PlaybackSession(
            onlinePort = object : OnlinePlaybackPort {
                override fun playPrevious() {
                    if (::webManager.isInitialized) webManager.clickPrevious()
                }
                override fun playNext() {
                    if (::webManager.isInitialized) webManager.clickNext()
                }
                override fun resume() {
                    if (::webManager.isInitialized) webManager.resumePlayback()
                }
                override fun togglePlayPause() {
                    if (::webManager.isInitialized) webManager.clickPlayPause()
                }
                override fun pause() {
                    if (::webManager.isInitialized) webManager.pausePlayback()
                }
                override fun seekTo(positionMs: Long) {
                    if (::webManager.isInitialized) webManager.seekTo(positionMs)
                }
                override fun captureCurrentSong() {
                    if (::webManager.isInitialized) webManager.captureCurrentSong()
                }
            },
            offlinePort = object : OfflinePlaybackPort {
                override val isOfflineActive: Boolean
                    get() = ::offlinePlayer.isInitialized && offlinePlayer.isOfflineActive
                override val isPlaying: Boolean
                    get() = ::offlinePlayer.isInitialized && offlinePlayer.isPlaying
                override val currentPositionMs: Long
                    get() = if (::offlinePlayer.isInitialized) offlinePlayer.currentPositionMs else 0L
                override val currentDurationMs: Long
                    get() = if (::offlinePlayer.isInitialized) offlinePlayer.currentDurationMs else 0L
                override val currentTrack: OfflineTrackSnapshot?
                    get() = if (::offlinePlayer.isInitialized) offlinePlayer.toTrackSnapshot() else null
                override fun playPrevious() {
                    if (::offlinePlayer.isInitialized) offlinePlayer.playPrevious()
                }
                override fun playNext() {
                    if (::offlinePlayer.isInitialized) offlinePlayer.playNext()
                }
                override fun resume() {
                    if (::offlinePlayer.isInitialized) offlinePlayer.resume()
                }
                override fun togglePlayPause() {
                    if (::offlinePlayer.isInitialized) offlinePlayer.togglePlayPause()
                }
                override fun pause() {
                    if (::offlinePlayer.isInitialized) offlinePlayer.pause()
                }
                override fun stop() {
                    if (::offlinePlayer.isInitialized) offlinePlayer.stop()
                }
                override fun seekTo(positionMs: Long) {
                    if (::offlinePlayer.isInitialized) offlinePlayer.seekTo(positionMs)
                }
                override fun setDucked(ducked: Boolean) {
                    setOfflinePlayerDucked(ducked)
                }
            },
            platform = object : PlaybackPlatformPort {
                override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()
                override fun requestAudioFocus(): Boolean = requestAudioFocusOnPlatform()
                override fun abandonAudioFocus() = abandonAudioFocusOnPlatform()
                override fun isCallAudioActive(): Boolean = isCallAudioActive()
                override fun isNonMediaAudioActive(): Boolean = isNonMediaAudioActive()
                override fun isGlobalMediaAudioActive(): Boolean = isGlobalMediaAudioActive()
                override fun isScreenInteractive(): Boolean {
                    return try {
                        powerManager?.isInteractive ?: true
                    } catch (_: Exception) {
                        true
                    }
                }
                override fun currentPlaybackSpeed(): Float =
                    if (::audioFxManager.isInitialized) audioFxManager.state.effectiveSpeed else 1.0f
                override fun emitNotification(payload: PlaybackNotificationPayload) {
                    emitPlaybackNotification(payload)
                }
            }
        )

        syncedLyricsSession = SyncedLyricsSession(
            data = object : LyricsDataPort {
                override fun sanitizeTitleAndArtist(rawTitle: String, rawArtist: String): Pair<String, String> =
                    LyricsRepository.sanitizeTitleAndArtist(rawTitle, rawArtist)

                override fun hasLocalLyrics(offlineFile: File): Boolean =
                    LyricsRepository.hasLocalLyrics(offlineFile)

                override fun fetchLyricsAsync(
                    title: String,
                    artist: String,
                    durationMs: Long,
                    offlineFile: File?,
                    ignoreLocalCache: Boolean,
                    onResult: (com.bagas39.ytmusic2.lyrics.LyricsResult?) -> Unit
                ): Job {
                    return LyricsRepository.getLyricsAsync(
                        title = title,
                        artist = artist,
                        durationMs = durationMs,
                        offlineFile = offlineFile,
                        ignoreLocalCache = ignoreLocalCache,
                        onResult = onResult
                    )
                }
            },
            surface = object : LyricsSurfacePort {
                override fun currentTrack(): LyricsTrackContext {
                    val offlineSong = if (::offlinePlayer.isInitialized && offlinePlayer.isOfflineActive) {
                        offlinePlayer.currentSong
                    } else {
                        null
                    }
                    return if (offlineSong != null) {
                        val cachedMeta = offlineTrackMetadataResolver.getCachedOrFilenameFallback(offlineSong)
                        LyricsTrackContext(
                            title = cachedMeta.title.ifBlank { offlineSong.nameWithoutExtension },
                            artist = cachedMeta.artist,
                            durationMs = offlinePlayer.currentDurationMs,
                            isPlaying = offlinePlayer.isPlaying,
                            positionMs = offlinePlayer.currentPositionMs,
                            artworkSource = offlineSong.absolutePath,
                            offlineFile = offlineSong
                        )
                    } else {
                        val online = playbackSession.currentOnlineTrack
                        LyricsTrackContext(
                            title = online.title,
                            artist = online.artist,
                            durationMs = online.durationMs,
                            isPlaying = online.isPlaying,
                            positionMs = online.positionMs,
                            artworkSource = online.artworkUrl,
                            offlineFile = null
                        )
                    }
                }

                override fun isAnyLyricsSurfaceVisible(): Boolean =
                    ::viewController.isInitialized && viewController.isAnyLyricsSurfaceVisible

                override fun isActive(): Boolean = !isCoordinatorDestroyed && !activity.isDestroyed

                override fun updateTrackMeta(meta: LyricsTrackMetaPayload) {
                    if (::viewController.isInitialized) {
                        viewController.updateLyricsTrackMeta(
                            title = meta.title,
                            artist = meta.artist,
                            isPlaying = meta.isPlaying,
                            positionMs = meta.positionMs,
                            durationMs = meta.durationMs,
                            artworkSource = meta.artworkSource,
                            isOfflineMode = meta.isOfflineMode
                        )
                    }
                }

                override fun updatePlaybackProgress(positionMs: Long, durationMs: Long) {
                    if (::viewController.isInitialized) {
                        viewController.updateLyricsPlaybackProgress(positionMs, durationMs)
                    }
                }

                override fun setUiState(state: com.bagas39.ytmusic2.ui.view.LyricsUiState) {
                    if (::viewController.isInitialized) {
                        viewController.setLyricsUiState(state)
                    }
                }

                override fun setOfflineHasLocalLyrics(hasLyrics: Boolean) {
                    if (::viewController.isInitialized) {
                        viewController.setOfflineHasLocalLyrics(hasLyrics)
                    }
                }
            }
        )

        downloader = SongDownloader(activity).apply {
            audioQuality = initialQuality
            onAudioDownloaded = { videoId, title, artist, file ->
                offlineTrackMetadataResolver.registerDownloadedTrack(
                    videoId = videoId,
                    rawTitle = title,
                    rawArtist = artist,
                    file = file
                )
            }
            init(onInitFailed = { error ->
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    Toast.makeText(activity, "Gagal init yt-dlp: $error", Toast.LENGTH_LONG).show()
                }
            })
        }

        val webView = activity.findViewById<KeepAliveWebView>(R.id.webViewYoutubeMusic)
        audioFxManager = AudioFxManager(
            webView = webView,
            onPersistState = { fxState ->
                audioFxTouchedByUser = true
                appPreferences.saveAudioFxStateAsync(fxState)
            }
        ).apply {
            onStateChanged = { fxState ->
                launchOnMainIfActive {
                    viewController.updateAudioFxState(fxState)
                    playbackSession.onPlaybackSpeedChanged(fxState.effectiveSpeed)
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
                launchOnMainIfActive {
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
            isCallAudioActiveProvider = { playbackSession.isCallOrOfflineBlocking() }
            isExternalAudioBlockingProvider = { playbackSession.isExternalAudioBlocking() }
            onOpenOfflineRequested = {
                launchOnMainIfActive {
                    showOfflineFiles()
                }
            }
            onPageLifecycleInject = {
                adSkipObserver.injectObserverScript()
                streamOptimizer.injectOptimizerScript()
                audioFxManager.injectWebAudioFx()
            }
            onTitleDetected = { title ->
                launchOnMainIfActive {
                    if (playbackSession.onOnlineTitleDetected(title)) {
                        syncedLyricsSession.onOnlineTitleDetected()
                    }
                }
            }
            onOnlineTrackEnded = { videoId ->
                launchOnMainIfActive {
                    hybridQueueController.onOnlineTrackEnded(videoId)
                }
            }
            onSongStateChanged = { metadata ->
                launchOnMainIfActive {
                    val outcome = playbackSession.onOnlineStateChanged(
                        OnlineTrackSnapshot(
                            title = metadata.title,
                            artist = metadata.artist,
                            artworkUrl = metadata.artworkUrl,
                            isPlaying = metadata.isPlaying,
                            positionMs = metadata.positionMs,
                            durationMs = metadata.durationMs
                        )
                    )
                    if (!outcome.activeOnline) return@launchOnMainIfActive

                    listeningStats.onOnlineTrackStateChanged(
                        title = metadata.title,
                        artist = metadata.artist,
                        isPlaying = metadata.isPlaying,
                        positionMs = metadata.positionMs,
                        durationMs = metadata.durationMs,
                        videoId = webManager.getCurrentVideoId()
                    )
                    syncedLyricsSession.onOnlineTrackStateChanged(
                        trackChanged = outcome.trackChanged,
                        switchedFromOffline = outcome.switchedFromOffline,
                        durationMs = metadata.durationMs
                    )
                    if (outcome.trackChanged &&
                        (viewController.isPlaylistManagerSheetVisible || viewController.isControlMenuSheetVisible)
                    ) {
                        refreshActiveTrackForPlaylist()
                    }
                }
            }
            onPlaybackProgressChanged = { posMs, durMs ->
                launchOnMainIfActive {
                    if (playbackSession.onOnlineProgressChanged(posMs, durMs)) {
                        listeningStats.onOnlinePlaybackProgress(posMs, durMs)
                        syncedLyricsSession.onOnlineProgressChanged(posMs, durMs)
                    }
                }
            }
        }

        offlinePlayer = OfflinePlayerManager(
            appContext = activity.applicationContext
        ).apply {
            canStartPlayback = { playbackSession.canStartOfflinePlayback() }
            onTrackCompletedOverride = { completedFile ->
                if (hybridQueueController.state.value.isActive) {
                    hybridQueueController.onOfflineTrackEnded(completedFile.absolutePath)
                    true
                } else {
                    false
                }
            }
            onMediaPlayerPrepared = { mp ->
                activeOfflineMediaPlayerRef = WeakReference(mp)
                if (playbackSession.isAudioDucked) {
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
                val quickMeta = offlineTrackMetadataResolver.getCachedOrFilenameFallback(file)
                val resolvedTitle = quickMeta.title.ifBlank { file.nameWithoutExtension }
                val track = OfflineTrackSnapshot(
                    title = resolvedTitle,
                    filePath = file.absolutePath,
                    playlistIndex = index,
                    playlistSize = total,
                    isPlaying = offlinePlayer.isPlaying,
                    positionMs = 0L,
                    durationMs = durationMs.toLong()
                )
                val actuallyPlaying = playbackSession.onOfflineTrackPrepared(track)
                if (actuallyPlaying) {
                    listeningStats.onOfflineTrackPrepared(
                        rawTitle = resolvedTitle,
                        rawArtist = quickMeta.artist,
                        durationMs = durationMs.toLong(),
                        videoId = quickMeta.videoId
                    )
                } else {
                    listeningStats.updateOfflineTrackMetadata(
                        rawTitle = resolvedTitle,
                        rawArtist = quickMeta.artist,
                        videoId = quickMeta.videoId
                    )
                }
                viewController.showOfflinePlayer(file.nameWithoutExtension, durationMs)
                viewController.updatePlayPauseButton(actuallyPlaying)
                syncedLyricsSession.onOfflineTrackPrepared(file)
                if (viewController.isPlaylistManagerSheetVisible || viewController.isControlMenuSheetVisible) {
                    refreshActiveTrackForPlaylist()
                }

                offlineMetadataJob?.cancel()
                val targetPath = file.absolutePath
                offlineMetadataJob = coordinatorScope.launch(Dispatchers.IO) {
                    val resolved = offlineTrackMetadataResolver.resolveForFile(file, durationMs.toLong())
                    withContext(Dispatchers.Main.immediate) {
                        if (isCoordinatorDestroyed || activity.isDestroyed) return@withContext
                        if (offlinePlayer.currentSong?.absolutePath != targetPath) return@withContext
                        if (resolved.title != quickMeta.title ||
                            resolved.artist != quickMeta.artist ||
                            resolved.videoId != quickMeta.videoId
                        ) {
                            listeningStats.updateOfflineTrackMetadata(
                                rawTitle = resolved.title,
                                rawArtist = resolved.artist,
                                videoId = resolved.videoId,
                                isPlaying = offlinePlayer.isPlaying,
                                positionMs = offlinePlayer.currentPositionMs,
                                durationMs = offlinePlayer.currentDurationMs
                            )
                            syncedLyricsSession.onOfflinePlaybackStateChanged()
                            if (quickMeta.artist.isBlank() && resolved.artist.isNotBlank()) {
                                syncedLyricsSession.onOfflineTrackPrepared(file)
                            }
                            if (viewController.isPlaylistManagerSheetVisible ||
                                viewController.isControlMenuSheetVisible
                            ) {
                                refreshActiveTrackForPlaylist()
                            }
                        }
                    }
                }
            }
            onPlaybackStateChanged = stateChanged@{ isPlaying ->
                val result = playbackSession.onOfflinePlaybackStateChanged(
                    isPlaying = isPlaying,
                    track = offlinePlayer.toTrackSnapshot()
                )
                if (!result.accepted) return@stateChanged
                if (isPlaying) {
                    audioFxManager.syncOfflinePlaybackParams()
                }
                listeningStats.onOfflinePlaybackStateChanged(
                    isPlaying = isPlaying,
                    positionMs = offlinePlayer.currentPositionMs,
                    durationMs = offlinePlayer.currentDurationMs
                )
                viewController.updatePlayPauseButton(isPlaying)
                syncedLyricsSession.onOfflinePlaybackStateChanged()
            }
            onProgressTick = { currentMs, totalMs ->
                viewController.updateProgress(currentMs)
                if (offlinePlayer.isOfflineActive) {
                    listeningStats.onOfflinePlaybackProgress(currentMs.toLong(), totalMs.toLong())
                    syncedLyricsSession.onOfflineProgressChanged(currentMs.toLong(), totalMs.toLong())
                }
            }
            onTrackPositionReset = { pos ->
                viewController.updateProgress(pos.toInt())
                syncedLyricsSession.onOfflineProgressChanged(pos, offlinePlayer.currentDurationMs)
                playbackSession.onOfflineTrackPositionReset(pos, offlinePlayer.toTrackSnapshot())
            }
            onPlayerStopped = {
                activeOfflineMediaPlayerRef = null
                playbackSession.onOfflinePlayerStopped()
                if (::listeningStats.isInitialized) {
                    listeningStats.onOfflinePlayerStopped()
                }
                if (::audioFxManager.isInitialized) {
                    audioFxManager.detachOfflineEffects()
                }
                if (!isCoordinatorDestroyed) {
                    viewController.hideOfflinePlayer()
                    syncedLyricsSession.onOfflinePlayerStopped()
                }
            }
            onError = { msg ->
                playbackSession.onOfflineError()
                if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                }
            }
            onModesChanged = { isShuffle, repeatMode ->
                viewController.updatePlaybackModes(isShuffle, repeatMode)
            }
        }

        offlineLibraryWorkflow = OfflineLibraryWorkflow(
            downloader = object : DownloadExecutionPort {
                override fun captureCurrentOnlineSong(): CapturedOnlineSong? {
                    val videoId = webManager.getCurrentVideoId() ?: return null
                    val online = playbackSession.currentOnlineTrack
                    return CapturedOnlineSong(
                        videoId = videoId,
                        title = online.title,
                        artist = online.artist
                    )
                }

                override fun checkDuplicateAsync(
                    title: String,
                    artist: String,
                    onResult: (alreadyDownloaded: Boolean) -> Unit
                ) {
                    coordinatorScope.launch(Dispatchers.IO) {
                        val alreadyDownloaded = try {
                            downloader.findDuplicateFile(title, artist) != null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            false
                        }
                        withContext(Dispatchers.Main.immediate) {
                            if (!isCoordinatorDestroyed && !activity.isDestroyed) {
                                onResult(alreadyDownloaded)
                            }
                        }
                    }
                }

                override fun downloadSong(
                    videoId: String,
                    title: String,
                    artist: String,
                    forceDownload: Boolean,
                    onStart: (displayTitle: String) -> Unit,
                    onQueued: (displayTitle: String, queuePosition: Int) -> Unit,
                    onDuplicateFound: (existingFile: File) -> Unit,
                    onSuccess: (displayTitle: String) -> Unit,
                    onPartialSuccess: (displayTitle: String, savedFileName: String, warning: String) -> Unit,
                    onError: (displayTitle: String, error: String) -> Unit
                ) {
                    downloader.downloadSong(
                        videoId = videoId,
                        title = title,
                        artist = artist,
                        forceDownload = forceDownload,
                        onStart = onStart,
                        onDuplicateFound = onDuplicateFound,
                        onSuccess = onSuccess,
                        onPartialSuccess = onPartialSuccess,
                        onError = onError,
                        onQueued = onQueued
                    )
                }
            },
            storage = object : OfflineLibraryStoragePort {
                override fun getOfflineAudioFiles(): List<File> = FileUtils.getOfflineAudioFiles()

                override fun getDownloadDirPath(): String = FileUtils.getDownloadDir().absolutePath

                override fun hasLocalLyrics(file: File): Boolean = LyricsRepository.hasLocalLyrics(file)

                override fun fetchAndSaveLyricsForFile(
                    file: File,
                    onResult: (com.bagas39.ytmusic2.lyrics.LyricsResult?) -> Unit
                ): Job {
                    return LyricsRepository.getLyricsAsync(
                        title = file.nameWithoutExtension,
                        offlineFile = file,
                        ignoreLocalCache = true,
                        onResult = onResult
                    )
                }

                override fun deleteSongAndCompanions(file: File): Boolean {
                    val deleted = FileUtils.deleteSongAndCompanions(file)
                    if (deleted) {
                        offlineTrackMetadataResolver.onLocalFileDeletedAsync(file)
                    }
                    return deleted
                }

                override fun deleteLocalLyrics(file: File): Boolean = LyricsRepository.deleteLocalLyrics(file)

                override fun cleanupStrayThumbnailsAsync() {
                    coordinatorScope.launch(Dispatchers.IO) {
                        try {
                            FileUtils.moveStrayThumbnailsToCoversDir()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {}
                    }
                }

                override fun openDownloadFolder() = FileUtils.openDownloadFolder(activity)

                override fun openFileWithExternalApp(file: File) = FileUtils.openFileWithExternalApp(activity, file)

                override fun shareFile(file: File) = FileUtils.shareFile(activity, file)

                override fun hasStoragePermission(): Boolean = PermissionHelper.hasStoragePermission(activity)

                override fun requestStoragePermission() = PermissionHelper.requestStoragePermission(activity)

                override fun hasAllFilesAccess(): Boolean = PermissionHelper.hasAllFilesAccess()

                override fun canRequestAllFilesAccess(): Boolean = PermissionHelper.canRequestAllFilesAccess(activity)

                override fun requestAllFilesAccess(): Boolean = PermissionHelper.requestAllFilesAccess(activity)
            },
            host = object : OfflineLibraryHostPort {
                override fun isUiActive(): Boolean =
                    !activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed

                override fun isCoordinatorDestroyed(): Boolean = isCoordinatorDestroyed

                override fun activeOfflineFilePath(): String? = offlinePlayer.currentSong?.absolutePath

                override fun stopOfflinePlayback() = offlinePlayer.stop()

                override fun updateOfflinePlaylist(files: List<File>) {
                    if (::offlinePlayer.isInitialized && !isCoordinatorDestroyed) {
                        offlinePlayer.setPlaylist(files)
                    }
                }

                override fun playOfflineFile(file: File) {
                    stopHybridQueue()
                    startOfflinePlayback {
                        offlinePlayer.playSong(file)
                    }
                }

                override fun playOfflineAtIndex(index: Int, files: List<File>) {
                    stopHybridQueue()
                    startOfflinePlayback {
                        offlinePlayer.playSongAtIndex(index, files)
                    }
                }

                override fun onLocalLyricsSaved(file: File) =
                    syncedLyricsSession.onLocalLyricsSavedForOfflineFile(file)

                override fun onLocalLyricsDeleted(file: File) =
                    syncedLyricsSession.onLocalLyricsDeletedForOfflineFile(file)

                override fun markAutoDownloadPromptShown(trackKey: String) =
                    listeningStats.markAutoDownloadPromptShown(trackKey)

                override fun dismissAutoDownloadForTrack(trackKey: String) =
                    listeningStats.dismissAutoDownloadForTrack(trackKey)

                override fun setShowAllFilesAccessOption(show: Boolean) =
                    viewController.setShowAllFilesAccessOption(show)

                override fun showToast(message: String, longDuration: Boolean) {
                    val duration = if (longDuration) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                    Toast.makeText(activity, message, duration).show()
                }

                override fun showDuplicateConfirmDialog(
                    existingFile: File,
                    onRedownload: () -> Unit,
                    onPlayOffline: () -> Unit
                ) = dialogManager.showDuplicateConfirmDialog(
                    existingFile = existingFile,
                    onRedownload = onRedownload,
                    onPlayOffline = onPlayOffline
                )

                override fun showAllFilesAccessPromptDialog(
                    reason: String,
                    onOpenSettings: () -> Unit
                ) = dialogManager.showAllFilesAccessPromptDialog(
                    reason = reason,
                    onOpenSettings = onOpenSettings
                )

                override fun showOfflineFilesDialog(
                    files: List<File>,
                    storagePath: String,
                    hasLyricsPredicate: (File) -> Boolean,
                    onSelectFileIndex: (Int) -> Unit,
                    onBatchDeleteClicked: () -> Unit,
                    onOpenFolder: () -> Unit,
                    onRequestAllFilesAccess: (() -> Unit)?
                ) = dialogManager.showOfflineFilesDialog(
                    files = files,
                    storagePath = storagePath,
                    hasLyricsPredicate = hasLyricsPredicate,
                    onSelectFileIndex = onSelectFileIndex,
                    onBatchDeleteClicked = onBatchDeleteClicked,
                    onOpenFolder = onOpenFolder,
                    onRequestAllFilesAccess = onRequestAllFilesAccess
                )

                override fun showBatchDeleteDialog(
                    files: List<File>,
                    hasLyricsPredicate: (File) -> Boolean,
                    onConfirmBatchDelete: (List<File>) -> Unit
                ) = dialogManager.showBatchDeleteDialog(
                    files = files,
                    hasLyricsPredicate = hasLyricsPredicate,
                    onConfirmBatchDelete = onConfirmBatchDelete
                )

                override fun showFileActionDialog(
                    file: File,
                    hasLyrics: Boolean,
                    onPlay: () -> Unit,
                    onOpenWith: () -> Unit,
                    onShare: () -> Unit,
                    onDownloadLyrics: () -> Unit,
                    onDeleteLyricsOnly: () -> Unit,
                    onDelete: () -> Unit
                ) = dialogManager.showFileActionDialog(
                    file = file,
                    hasLyrics = hasLyrics,
                    onPlay = onPlay,
                    onOpenWith = onOpenWith,
                    onShare = onShare,
                    onDownloadLyrics = onDownloadLyrics,
                    onDeleteLyricsOnly = onDeleteLyricsOnly,
                    onDelete = onDelete
                )

                override fun showDeleteConfirmDialog(file: File, onConfirmDelete: () -> Unit) =
                    dialogManager.showDeleteConfirmDialog(file, onConfirmDelete)

                override fun showSmartAutoDownloadDialog(
                    title: String,
                    artist: String,
                    playCount: Int,
                    onDownloadNow: () -> Unit,
                    onLater: () -> Unit,
                    onNeverForTrack: () -> Unit,
                    onDismissed: () -> Unit
                ) = dialogManager.showSmartAutoDownloadDialog(
                    title = title,
                    artist = artist,
                    playCount = playCount,
                    onDownloadNow = onDownloadNow,
                    onLater = onLater,
                    onNeverForTrack = onNeverForTrack,
                    onDismissed = onDismissed
                )
            },
            scope = coordinatorScope,
            ioDispatcher = Dispatchers.IO,
            mainDispatcher = Dispatchers.Main.immediate
        )
    }

    private fun setupViewControllerEvents() {
        viewController.onPreviousClicked = { handlePrevious() }
        viewController.onPlayPauseClicked = { handlePlayPause() }
        viewController.onNextClicked = { handleNext() }
        viewController.onDownloadClicked = { startDownloadProcess() }
        viewController.onLyricsClicked = { openLyricsSheet() }
        viewController.onLyricsRetryClicked = { syncedLyricsSession.retryCurrentTrack() }
        viewController.onLyricsManualSearch = { queryTitle, queryArtist ->
            syncedLyricsSession.searchCustomQuery(queryTitle, queryArtist)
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
            refreshActiveTrackForPlaylist()
        }
        viewController.onOpenPlaylistsClicked = {
            refreshActiveTrackForPlaylist()
            viewController.showPlaylistManagerSheet()
        }
        viewController.onAddCurrentTrackToPlaylistClicked = {
            refreshActiveTrackForPlaylist()
            selectedPlaylistIdFlow.value = null
            viewController.selectPlaylist(null)
            viewController.showPlaylistManagerSheet()
        }
        viewController.onSelectPlaylist = { playlistId ->
            selectedPlaylistIdFlow.value = playlistId
            viewController.selectPlaylist(playlistId)
        }
        viewController.onCreatePlaylist = { name, description ->
            coordinatorScope.launch {
                val result = playlistRepository.createPlaylist(name = name, description = description)
                if (isCoordinatorDestroyed || activity.isDestroyed) return@launch
                when (result) {
                    is PlaylistWriteResult.Success ->
                        showShortToast("Playlist \"${result.value.name}\" dibuat")
                    is PlaylistWriteResult.DuplicateName ->
                        showShortToast("Nama playlist sudah digunakan")
                    is PlaylistWriteResult.ValidationError ->
                        showShortToast(result.message)
                    is PlaylistWriteResult.NotFound ->
                        showShortToast("Playlist tidak ditemukan")
                }
            }
        }
        viewController.onRenamePlaylist = { playlistId, newName, newDescription ->
            coordinatorScope.launch {
                val result = playlistRepository.renamePlaylist(
                    playlistId = playlistId,
                    newName = newName,
                    newDescription = newDescription
                )
                if (isCoordinatorDestroyed || activity.isDestroyed) return@launch
                when (result) {
                    is PlaylistWriteResult.Success ->
                        showShortToast("Playlist diperbarui menjadi \"${result.value.name}\"")
                    is PlaylistWriteResult.DuplicateName ->
                        showShortToast("Nama playlist sudah digunakan")
                    is PlaylistWriteResult.ValidationError ->
                        showShortToast(result.message)
                    is PlaylistWriteResult.NotFound ->
                        showShortToast("Playlist tidak ditemukan")
                }
            }
        }
        viewController.onDeletePlaylist = { playlistId ->
            coordinatorScope.launch {
                val deleted = playlistRepository.deletePlaylist(playlistId)
                if (isCoordinatorDestroyed || activity.isDestroyed) return@launch
                if (deleted) {
                    if (selectedPlaylistIdFlow.value == playlistId) {
                        selectedPlaylistIdFlow.value = null
                    }
                    if (hybridQueueController.state.value.playlistId == playlistId) {
                        stopHybridQueue()
                    }
                    showShortToast("Playlist dihapus")
                } else {
                    showShortToast("Playlist tidak ditemukan")
                }
            }
        }
        viewController.onPlayPlaylist = { playlistId, startIndex ->
            coordinatorScope.launch {
                val playlist = playlistRepository.getPlaylist(playlistId)
                val tracks = playlistRepository.getPlaylistTracks(playlistId)
                if (isCoordinatorDestroyed || activity.isDestroyed) return@launch
                if (playlist == null || tracks.isEmpty()) {
                    showShortToast("Playlist kosong atau tidak ditemukan")
                    return@launch
                }
                hybridQueueController.startQueue(
                    playlistId = playlistId,
                    playlistName = playlist.name,
                    items = tracks,
                    startIndex = startIndex
                )
            }
        }
        viewController.onAddActiveTrackToPlaylist = { playlistId ->
            addActiveTrackToPlaylist(playlistId)
        }
        viewController.onMoveTrackUp = { playlistId, entryId ->
            moveTrackInPlaylist(playlistId, entryId, delta = -1)
        }
        viewController.onMoveTrackDown = { playlistId, entryId ->
            moveTrackInPlaylist(playlistId, entryId, delta = 1)
        }
        viewController.onRemoveTrackFromPlaylist = { playlistId, entryId ->
            coordinatorScope.launch {
                val removed = playlistRepository.removeTrackEntry(playlistId, entryId)
                if (isCoordinatorDestroyed || activity.isDestroyed) return@launch
                if (removed) {
                    showShortToast("Lagu dihapus dari playlist")
                }
            }
        }
        viewController.onHybridToggleShuffle = {
            val enabled = hybridQueueController.toggleShuffle()
            showShortToast(if (enabled) "Shuffle antrean: Aktif" else "Shuffle antrean: Nonaktif")
        }
        viewController.onHybridCycleRepeat = {
            val mode = hybridQueueController.cycleRepeatMode()
            val label = when (mode) {
                com.bagas39.ytmusic2.player.RepeatMode.OFF -> "Nonaktif"
                com.bagas39.ytmusic2.player.RepeatMode.ALL -> "Semua Lagu"
                com.bagas39.ytmusic2.player.RepeatMode.ONE -> "Satu Lagu"
            }
            showShortToast("Repeat antrean: $label")
        }
        viewController.onHybridStopQueue = {
            stopHybridQueue()
            showShortToast("Antrean playlist dihentikan")
        }
        viewController.onExportJsonClicked = {
            exportJsonLauncher?.launch("ytmusic2-backup.json")
        }
        viewController.onImportJsonClicked = {
            importJsonLauncher?.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
        viewController.onExportM3uClicked = { playlistId ->
            pendingExportPlaylistId = playlistId
            val fileName = if (playlistId != null) {
                "ytmusic2-playlist.m3u"
            } else {
                "ytmusic2-playlists.m3u"
            }
            exportM3uLauncher?.launch(fileName)
        }
        viewController.onImportM3uClicked = {
            importM3uLauncher?.launch(
                arrayOf("audio/x-mpegurl", "audio/mpegurl", "application/octet-stream", "text/plain", "*/*")
            )
        }
        viewController.onWrappedClicked = {
            refreshWrappedSummary()
            viewController.showWrappedSheet()
        }
        viewController.onAmbientModeClicked = { openAmbientMode() }
        viewController.onAmbientCarModeToggled = { enabled ->
            ambientCarTouchedByUser = true
            appPreferences.saveAmbientCarModeAsync(enabled)
        }
        viewController.onAmbientMotionToggled = { enabled ->
            ambientMotionTouchedByUser = true
            appPreferences.saveAmbientMotionEnabledAsync(enabled)
        }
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
            offlineLibraryWorkflow.launchAllFilesAccessSettings(reopenOfflineOnReturn = false)
        }
        viewController.onSleepTimerClicked = { showSleepTimerOptions() }
        viewController.onOfflineCloseClicked = {
            stopHybridQueue()
            offlinePlayer.stop()
        }
        viewController.onDataSaverToggled = { isEnabled ->
            dataSaverTouchedByUser = true
            appPreferences.saveDataSaverEnabledAsync(isEnabled)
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
            audioQualityTouchedByUser = true
            appPreferences.saveAudioQualityAsync(quality)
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
            shuffleTouchedByUser = true
            appPreferences.saveShuffleEnabledAsync(enabled)
            val text = if (enabled) "Shuffle: Aktif" else "Shuffle: Nonaktif"
            Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
        }
        viewController.onRepeatClicked = {
            val mode = offlinePlayer.cycleRepeatMode()
            repeatTouchedByUser = true
            appPreferences.saveRepeatModeAsync(mode)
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
            playbackSession.handleOfflineDockSeekTo(progressMs)
        }
    }

    fun handlePrevious() {
        if (hybridQueueController.state.value.isActive) {
            hybridQueueController.previous()
        } else {
            playbackSession.handlePrevious()
        }
    }

    fun handlePlay() = playbackSession.handlePlay()

    fun handlePlayPause() = playbackSession.handlePlayPause()

    fun handlePause() = playbackSession.handlePause()

    fun handleNext() {
        if (hybridQueueController.state.value.isActive) {
            hybridQueueController.next()
        } else {
            playbackSession.handleNext()
        }
    }

    private fun stopHybridQueue() {
        hybridQueueController.stop()
        if (::webManager.isInitialized) {
            webManager.setHybridQueueActive(false)
        }
    }

    private fun showShortToast(message: String) {
        if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun registerBackupLaunchers() {
        exportJsonLauncher = activity.registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/json")
        ) { uri: Uri? ->
            if (uri != null) handleExportJson(uri)
        }
        importJsonLauncher = activity.registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri: Uri? ->
            if (uri != null) handleImportJson(uri)
        }
        exportM3uLauncher = activity.registerForActivityResult(
            ActivityResultContracts.CreateDocument("audio/x-mpegurl")
        ) { uri: Uri? ->
            val targetId = pendingExportPlaylistId
            pendingExportPlaylistId = null
            if (uri != null) handleExportM3u(uri, targetId)
        }
        importM3uLauncher = activity.registerForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri: Uri? ->
            if (uri != null) handleImportM3u(uri)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observePlaylistAndHybridQueue() {
        coordinatorScope.launch {
            playlistRepository.observePlaylistsWithCount().collect { playlists ->
                if (isCoordinatorDestroyed || activity.isDestroyed) return@collect
                val selectedId = selectedPlaylistIdFlow.value
                if (selectedId != null && playlists.none { it.playlistId == selectedId }) {
                    selectedPlaylistIdFlow.value = null
                }
                viewController.updatePlaylists(playlists)
            }
        }
        coordinatorScope.launch {
            selectedPlaylistIdFlow
                .flatMapLatest { playlistId ->
                    if (playlistId == null) {
                        flowOf(emptyList())
                    } else {
                        playlistRepository.observePlaylistTracks(playlistId)
                    }
                }
                .collect { tracks ->
                    if (isCoordinatorDestroyed || activity.isDestroyed) return@collect
                    viewController.updateSelectedPlaylistTracks(tracks)
                }
        }
        coordinatorScope.launch {
            hybridQueueController.state
                .map { if (it.isActive) it.playlistId else null }
                .distinctUntilChanged()
                .flatMapLatest { activePlaylistId ->
                    if (activePlaylistId == null) {
                        flowOf(null)
                    } else {
                        playlistRepository.observePlaylistTracks(activePlaylistId)
                            .map { activePlaylistId to it }
                    }
                }
                .collect { pair ->
                    if (pair != null) {
                        hybridQueueController.syncQueueItems(pair.first, pair.second)
                    }
                }
        }
        coordinatorScope.launch {
            hybridQueueController.state.collect { queueState ->
                if (isCoordinatorDestroyed || activity.isDestroyed) return@collect
                viewController.updateHybridQueueState(queueState)
                if (::webManager.isInitialized) {
                    webManager.setHybridQueueActive(queueState.isActive)
                }
            }
        }
        coordinatorScope.launch {
            hybridQueueController.events.collect { event ->
                if (isCoordinatorDestroyed || activity.isDestroyed) return@collect
                when (event) {
                    is HybridQueueEvent.PlayOnlineTrack -> {
                        if (::offlinePlayer.isInitialized && offlinePlayer.isOfflineActive) {
                            offlinePlayer.stop()
                        }
                        if (::webManager.isInitialized) {
                            webManager.setHybridQueueActive(true)
                            webManager.setHybridSuppressOnline(false)
                            webManager.loadTrackByVideoId(event.videoId)
                        }
                    }
                    is HybridQueueEvent.PlayOfflineTrack -> {
                        if (::webManager.isInitialized) {
                            webManager.setHybridQueueActive(true)
                            webManager.setHybridSuppressOnline(true)
                            webManager.pausePlayback()
                        }
                        startOfflinePlayback {
                            offlinePlayer.playSongAtIndex(0, listOf(File(event.filePath)))
                        }
                    }
                    is HybridQueueEvent.TrackSkippedMissingFile -> {
                        showShortToast("Melewati lagu: ${event.track.title}")
                    }
                    is HybridQueueEvent.QueueFinished -> {
                        if (::webManager.isInitialized) {
                            webManager.setHybridQueueActive(false)
                        }
                        showShortToast("Antrean playlist selesai")
                    }
                    is HybridQueueEvent.QueueStoppedAllMissing -> {
                        if (::webManager.isInitialized) {
                            webManager.setHybridQueueActive(false)
                        }
                        showShortToast("Antrean dihentikan: semua file tidak tersedia")
                    }
                }
            }
        }
    }

    private fun refreshActiveTrackForPlaylist() {
        val summary = if (::offlinePlayer.isInitialized && offlinePlayer.isOfflineActive) {
            val file = offlinePlayer.currentSong
            if (file != null) {
                val quickMeta = offlineTrackMetadataResolver.getCachedOrFilenameFallback(file)
                ActiveTrackSummary(
                    title = quickMeta.title.ifBlank { file.nameWithoutExtension },
                    artist = quickMeta.artist,
                    isOffline = true,
                    videoId = quickMeta.videoId,
                    localFilePath = file.absolutePath,
                    durationMs = offlinePlayer.currentDurationMs
                )
            } else {
                null
            }
        } else if (::playbackSession.isInitialized && ::webManager.isInitialized) {
            val online = playbackSession.currentOnlineTrack
            val videoId = webManager.getCurrentVideoId()?.trim().orEmpty()
            if (online.title.isNotBlank() && HybridQueueController.VIDEO_ID_REGEX.matches(videoId)) {
                ActiveTrackSummary(
                    title = online.title,
                    artist = online.artist,
                    isOffline = false,
                    videoId = videoId,
                    durationMs = online.durationMs,
                    artworkSource = online.artworkUrl
                )
            } else {
                null
            }
        } else {
            null
        }
        viewController.updateActiveTrackForPlaylist(summary)
    }

    private fun addActiveTrackToPlaylist(playlistId: String) {
        coordinatorScope.launch {
            val input = if (::offlinePlayer.isInitialized && offlinePlayer.isOfflineActive) {
                val file = offlinePlayer.currentSong
                if (file == null) {
                    showShortToast("Tidak ada lagu aktif untuk ditambahkan")
                    return@launch
                }
                val resolved = offlineTrackMetadataResolver.resolveForFile(
                    file = file,
                    fallbackDurationMs = offlinePlayer.currentDurationMs
                )
                PlaylistTrackInput(
                    sourceType = PlaylistSourceType.OFFLINE,
                    title = resolved.title.ifBlank { file.nameWithoutExtension },
                    artist = resolved.artist,
                    videoId = resolved.videoId,
                    localFilePath = file.absolutePath,
                    durationMs = resolved.durationMs,
                    trackId = resolved.trackId,
                    canonicalKey = resolved.canonicalKey
                )
            } else {
                val online = playbackSession.currentOnlineTrack
                val videoId = webManager.getCurrentVideoId()?.trim().orEmpty()
                if (online.title.isBlank() || !HybridQueueController.VIDEO_ID_REGEX.matches(videoId)) {
                    showShortToast("Putar lagu online atau offline terlebih dahulu")
                    return@launch
                }
                PlaylistTrackInput(
                    sourceType = PlaylistSourceType.ONLINE,
                    title = online.title,
                    artist = online.artist,
                    videoId = videoId,
                    durationMs = online.durationMs,
                    artworkSource = online.artworkUrl
                )
            }
            val result = playlistRepository.addTrackToPlaylist(playlistId, input)
            if (isCoordinatorDestroyed || activity.isDestroyed) return@launch
            when (result) {
                is PlaylistWriteResult.Success ->
                    showShortToast("\"${result.value.title}\" ditambahkan ke playlist")
                is PlaylistWriteResult.ValidationError ->
                    showShortToast(result.message)
                is PlaylistWriteResult.DuplicateName ->
                    showShortToast("Gagal menambahkan lagu")
                is PlaylistWriteResult.NotFound ->
                    showShortToast("Playlist tidak ditemukan")
            }
        }
    }

    private fun moveTrackInPlaylist(playlistId: String, entryId: Long, delta: Int) {
        coordinatorScope.launch {
            val tracks = playlistRepository.getPlaylistTracks(playlistId)
            val fromIndex = tracks.indexOfFirst { it.entryId == entryId }
            val toIndex = fromIndex + delta
            if (fromIndex < 0 || toIndex !in tracks.indices) return@launch
            val mutable = tracks.map { it.entryId }.toMutableList()
            val moved = mutable.removeAt(fromIndex)
            mutable.add(toIndex, moved)
            playlistRepository.reorderTracks(playlistId, mutable)
        }
    }

    private fun handleExportJson(uri: Uri) {
        coordinatorScope.launch {
            viewController.setBackupBusy(true)
            try {
                listeningStats.flushAndPersistSync()
                val result = backupRestoreManager.exportJsonToUri(
                    contentResolver = activity.contentResolver,
                    uri = uri,
                    includeStats = true
                )
                if (isCoordinatorDestroyed || activity.isDestroyed) return@launch
                when (result) {
                    is BackupResult.Success -> showShortToast(
                        "Backup JSON tersimpan (${result.value.playlistCount} playlist, ${result.value.trackCount} lagu)"
                    )
                    is BackupResult.Error -> showShortToast(result.message)
                }
            } finally {
                if (!isCoordinatorDestroyed) viewController.setBackupBusy(false)
            }
        }
    }

    private fun handleImportJson(uri: Uri) {
        coordinatorScope.launch {
            viewController.setBackupBusy(true)
            try {
                listeningStats.flushAndPersistSync()
                val result = backupRestoreManager.importJsonFromUri(
                    contentResolver = activity.contentResolver,
                    uri = uri
                )
                if (isCoordinatorDestroyed || activity.isDestroyed) return@launch
                when (result) {
                    is RestoreResult.Success -> {
                        listeningStats.reloadFromRepository()
                        refreshWrappedSummary()
                        val s = result.summary
                        showShortToast(
                            "Restore JSON: +${s.playlistsCreated} playlist, +${s.tracksAdded} lagu, +${s.playEventsAdded} riwayat"
                        )
                    }
                    is RestoreResult.Error -> showShortToast(result.message)
                }
            } finally {
                if (!isCoordinatorDestroyed) viewController.setBackupBusy(false)
            }
        }
    }

    private fun handleExportM3u(uri: Uri, playlistId: String?) {
        coordinatorScope.launch {
            viewController.setBackupBusy(true)
            try {
                val result = backupRestoreManager.exportM3uToUri(
                    contentResolver = activity.contentResolver,
                    uri = uri,
                    playlistId = playlistId
                )
                if (isCoordinatorDestroyed || activity.isDestroyed) return@launch
                when (result) {
                    is BackupResult.Success -> showShortToast(
                        "Export M3U tersimpan (${result.value.playlistCount} playlist, ${result.value.trackCount} lagu)"
                    )
                    is BackupResult.Error -> showShortToast(result.message)
                }
            } finally {
                if (!isCoordinatorDestroyed) viewController.setBackupBusy(false)
            }
        }
    }

    private fun handleImportM3u(uri: Uri) {
        coordinatorScope.launch {
            viewController.setBackupBusy(true)
            try {
                val result = backupRestoreManager.importM3uFromUri(
                    contentResolver = activity.contentResolver,
                    uri = uri
                )
                if (isCoordinatorDestroyed || activity.isDestroyed) return@launch
                when (result) {
                    is RestoreResult.Success -> {
                        val s = result.summary
                        showShortToast(
                            "Restore M3U: +${s.playlistsCreated} playlist, +${s.tracksAdded} lagu"
                        )
                    }
                    is RestoreResult.Error -> showShortToast(result.message)
                }
            } finally {
                if (!isCoordinatorDestroyed) viewController.setBackupBusy(false)
            }
        }
    }

    fun handleSeekTo(positionMs: Long) {
        val result = playbackSession.handleSeekTo(positionMs)
        if (result.isOffline) {
            viewController.updateProgress(result.positionMs.toInt())
        }
        syncedLyricsSession.onPlaybackProgressUpdated(result.positionMs, result.durationMs)
    }

    private fun openLyricsSheet() {
        syncedLyricsSession.syncTrackMeta()
        viewController.showLyricsSheet()
        syncedLyricsSession.onSurfaceOpened()
    }

    private fun openAmbientMode() {
        syncedLyricsSession.syncTrackMeta()
        viewController.showAmbientMode()
        syncedLyricsSession.onSurfaceOpened()
    }

    fun startDownloadProcess(forceDownload: Boolean = false) =
        offlineLibraryWorkflow.startDownloadProcess(forceDownload)

    fun showOfflineFiles() = offlineLibraryWorkflow.showOfflineFiles()

    private fun emitPlaybackNotification(payload: PlaybackNotificationPayload) {
        if (isCoordinatorDestroyed) return
        val serviceIntent = Intent(activity, MusicBackgroundService::class.java).apply {
            action = MusicBackgroundService.ACTION_UPDATE_SONG
            putExtra(MusicBackgroundService.EXTRA_TITLE, payload.title)
            putExtra(MusicBackgroundService.EXTRA_ARTIST, payload.artist)
            putExtra(MusicBackgroundService.EXTRA_IS_PLAYING, payload.isPlaying)
            putExtra(MusicBackgroundService.EXTRA_DURATION_MS, payload.durationMs)
            putExtra(MusicBackgroundService.EXTRA_POSITION_MS, payload.positionMs)
            putExtra(MusicBackgroundService.EXTRA_ARTWORK_SOURCE, payload.artworkSource)
            putExtra(MusicBackgroundService.EXTRA_PLAYBACK_SPEED, payload.playbackSpeed)
        }
        try {
            if (MusicBackgroundService.isRunning) {
                activity.startService(serviceIntent)
            } else {
                ContextCompat.startForegroundService(activity, serviceIntent)
            }
        } catch (_: Exception) {
            try {
                ContextCompat.startForegroundService(activity, serviceIntent)
            } catch (_: Exception) {}
        }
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

    private fun isNonMediaAudioActive(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val am = audioManager ?: return false
        return try {
            am.activePlaybackConfigurations.any { cfg ->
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
        } catch (_: Exception) {
            false
        }
    }

    private fun isGlobalMediaAudioActive(): Boolean {
        val am = audioManager ?: return false
        return try {
            if (am.isMusicActive) return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                am.activePlaybackConfigurations.any { cfg ->
                    cfg.audioAttributes.usage == AudioAttributes.USAGE_MEDIA
                }
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun showSleepTimerOptions() {
        val isActive = sleepTimerJob?.isActive == true && sleepTimerRemainingMs > 0L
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
        sleepTimerJob?.cancel()
        val durationMs = minutes * 60 * 1000L
        val endRealtimeMs = SystemClock.elapsedRealtime() + durationMs
        sleepTimerRemainingMs = durationMs
        if (isActivityVisible && ::viewController.isInitialized) {
            viewController.updateSleepTimerButton(durationMs)
        }

        sleepTimerJob = coordinatorScope.launch {
            while (isActive) {
                val remaining = (endRealtimeMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                sleepTimerRemainingMs = remaining
                if (isActivityVisible && ::viewController.isInitialized) {
                    viewController.updateSleepTimerButton(remaining)
                }
                if (remaining <= 0L) {
                    break
                }
                delay(minOf(1000L, remaining))
            }

            sleepTimerJob = null
            sleepTimerRemainingMs = 0L
            if (isActivityVisible && ::viewController.isInitialized) {
                viewController.updateSleepTimerButton(0L)
            }
            if (::playbackSession.isInitialized) {
                playbackSession.onSleepTimerExpired()
            }
            if (!activity.isFinishing && !activity.isDestroyed && !isCoordinatorDestroyed) {
                Toast.makeText(activity, "Sleep Timer selesai, musik dihentikan", Toast.LENGTH_LONG).show()
            }
        }

        Toast.makeText(activity, "Sleep Timer diatur: $minutes menit", Toast.LENGTH_SHORT).show()
    }

    private fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimerRemainingMs = 0L
        if (isActivityVisible && ::viewController.isInitialized) {
            viewController.updateSleepTimerButton(0L)
        }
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

    private fun OfflinePlayerManager.toTrackSnapshot(): OfflineTrackSnapshot? {
        val song = currentSong ?: return null
        return OfflineTrackSnapshot(
            title = song.nameWithoutExtension,
            filePath = song.absolutePath,
            playlistIndex = currentIndex,
            playlistSize = playlistSize,
            isPlaying = isPlaying,
            positionMs = currentPositionMs,
            durationMs = currentDurationMs
        )
    }

    private fun startOfflinePlayback(playAction: () -> Unit) {
        playbackSession.startOfflinePlayback(playAction)
    }

    private fun requestAudioFocusOnPlatform(): Boolean {
        val am = audioManager ?: return true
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
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocusOnPlatform() {
        val am = audioManager ?: return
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

    private fun setOfflinePlayerDucked(ducked: Boolean) {
        val targetVol = if (ducked) 0.25f else 1.0f
        activeOfflineMediaPlayerRef?.get()?.let { mp ->
            try {
                mp.setVolume(targetVol, targetVol)
            } catch (_: Exception) {}
        }
    }

    fun onResume() {
        isActivityVisible = true
        backgroundScriptsInjected = false
        if (::playbackSession.isInitialized) {
            playbackSession.setActivityVisible(true)
        }
        if (::viewController.isInitialized) {
            viewController.updateSleepTimerButton(sleepTimerRemainingMs)
        }
        if (::streamOptimizer.isInitialized) {
            streamOptimizer.setWindowFocused(activity.hasWindowFocus())
        }
        if (::offlineLibraryWorkflow.isInitialized) {
            offlineLibraryWorkflow.onActivityResumed()
        }
        if (::floatingOverlayController.isInitialized) {
            floatingOverlayController.setAppInForeground(true)
        }
    }

    fun onWindowFocusChanged(hasFocus: Boolean) {
        if (::streamOptimizer.isInitialized) {
            streamOptimizer.setWindowFocused(hasFocus)
        }
    }

    fun onPause() = handleBackgroundTransition()

    fun onStop() {
        handleBackgroundTransition()
        if (::floatingOverlayController.isInitialized) {
            if (activity.isFinishing || activity.isDestroyed) {
                floatingOverlayController.detachOverlay()
            } else {
                floatingOverlayController.setAppInForeground(false)
            }
        }
    }

    private fun handleBackgroundTransition() {
        isActivityVisible = false
        if (::playbackSession.isInitialized) {
            playbackSession.setActivityVisible(false)
        }
        if (::listeningStats.isInitialized) {
            listeningStats.flushAndPersist()
        }
        if (::streamOptimizer.isInitialized) {
            streamOptimizer.setWindowFocused(false)
        }
        if (!backgroundScriptsInjected) {
            backgroundScriptsInjected = true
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
    }

    fun onDestroy() {
        isCoordinatorDestroyed = true
        isActivityVisible = false
        cancelSleepTimer()
        offlineMetadataJob?.cancel()
        offlineMetadataJob = null
        coordinatorScope.cancel()
        if (::downloader.isInitialized) {
            downloader.onAudioDownloaded = null
        }
        if (::playbackSession.isInitialized) {
            playbackSession.destroy()
        }
        if (::syncedLyricsSession.isInitialized) {
            syncedLyricsSession.destroy()
        }
        LyricsRepository.cancelActiveRequests()
        if (::offlineLibraryWorkflow.isInitialized) {
            offlineLibraryWorkflow.destroy()
        }
        if (::listeningStats.isInitialized) {
            listeningStats.shutdown(flushSync = true)
        }
        if (MusicBackgroundService.controlCallback === serviceControlCallback) {
            MusicBackgroundService.controlCallback = null
        }
        if (MusicBackgroundService.seekCallback === serviceSeekCallback) {
            MusicBackgroundService.seekCallback = null
        }
        if (MusicBackgroundService.overlayLifecycleListener === serviceOverlayLifecycleListener) {
            MusicBackgroundService.overlayLifecycleListener = null
        }
        if (MusicBackgroundService.overlayConfigurationChangedListener === serviceOverlayConfigListener) {
            MusicBackgroundService.overlayConfigurationChangedListener = null
        }
        if (::floatingOverlayController.isInitialized) {
            floatingOverlayController.release()
        }
        activeOfflineMediaPlayerRef = null
        if (::audioFxManager.isInitialized) {
            audioFxManager.release()
        }
        if (::offlinePlayer.isInitialized) {
            offlinePlayer.canStartPlayback = null
            offlinePlayer.onTrackCompletedOverride = null
            offlinePlayer.release()
        }
        hybridQueueController.stop()
        if (::adSkipObserver.isInitialized) {
            adSkipObserver.onAdsSkipped = null
        }
        if (::webManager.isInitialized) {
            webManager.isCallAudioActiveProvider = null
            webManager.isExternalAudioBlockingProvider = null
            webManager.onOpenOfflineRequested = null
            webManager.onPageLifecycleInject = null
            webManager.onTitleDetected = null
            webManager.onOnlineTrackEnded = null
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
    }

    fun handleBackPressed(): Boolean {
        if (viewController.dismissTopOverlay()) {
            return true
        }
        if (offlinePlayer.isOfflineActive || viewController.isOfflinePlayerVisible) {
            stopHybridQueue()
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
        if (requestCode == PermissionHelper.STORAGE_PERMISSION_REQUEST && ::offlineLibraryWorkflow.isInitialized) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            offlineLibraryWorkflow.onStoragePermissionResult(granted)
        }
    }
}
