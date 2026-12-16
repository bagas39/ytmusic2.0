package com.bagas39.ytmusic2

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.media.session.MediaButtonReceiver
import com.bagas39.ytmusic2.player.BackgroundLockController
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MusicBackgroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private lateinit var lockController: BackgroundLockController
    private lateinit var mediaSession: MediaSessionCompat

    private var currentTitle: String = "YouTube Music"
    private var currentArtist: String = "Memutar di latar belakang"
    private var isPlaying: Boolean = false
    private var isForegroundStarted: Boolean = false
    @Volatile private var currentPlaybackSpeed: Float = 1.0f
    @Volatile private var isDestroyed: Boolean = false
    private var currentDurationMs: Long = 0L
    private var currentPositionMs: Long = 0L
    private var currentArtworkUrl: String = ""
    private var currentArtworkBitmap: Bitmap? = null
    private var defaultArtworkBitmap: Bitmap? = null

    private var isNoisyReceiverRegistered: Boolean = false
    private val artworkExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingLockReleaseRunnable: Runnable? = null

    internal val isCpuWakeLockHeldForTest: Boolean
        get() = wakeLock?.isHeld == true

    internal val isWifiLockHeldForTest: Boolean
        get() = wifiLock?.isHeld == true

    private val noisyAudioReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                controlCallback?.invoke(ACTION_PAUSE)
                if (isPlaying) {
                    isPlaying = false
                    lockController.onExplicitPauseOrStop()
                    updateMediaSessionState()
                    refreshNotification()
                }
            }
        }
    }

    companion object {
        const val CHANNEL_ID = "ytm_playback_channel"
        const val NOTIFICATION_ID = 101
        private const val MAX_ARTWORK_BYTES = 4 * 1024 * 1024

        const val ACTION_PREV = "com.bagas39.ytmusic2.ACTION_PREV"
        const val ACTION_PLAY = "com.bagas39.ytmusic2.ACTION_PLAY"
        const val ACTION_PLAY_PAUSE = "com.bagas39.ytmusic2.ACTION_PLAY_PAUSE"
        const val ACTION_PAUSE = "com.bagas39.ytmusic2.ACTION_PAUSE"
        const val ACTION_NEXT = "com.bagas39.ytmusic2.ACTION_NEXT"
        const val ACTION_UPDATE_SONG = "com.bagas39.ytmusic2.ACTION_UPDATE_SONG"

        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_ARTIST = "extra_artist"
        const val EXTRA_IS_PLAYING = "extra_is_playing"
        const val EXTRA_DURATION_MS = "extra_duration_ms"
        const val EXTRA_POSITION_MS = "extra_position_ms"
        const val EXTRA_ARTWORK_SOURCE = "extra_artwork_source"
        const val EXTRA_PLAYBACK_SPEED = "extra_playback_speed"

        @Volatile
        var isRunning: Boolean = false
            private set

        var controlCallback: ((String) -> Unit)? = null
        var seekCallback: ((Long) -> Unit)? = null
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        lockController = BackgroundLockController(
            acquireLocks = ::acquirePlaybackLocks,
            releaseLocks = ::releasePlaybackLocks,
            scheduleRelease = { delayMs, action ->
                cancelPendingLockRelease()
                val task = Runnable {
                    pendingLockReleaseRunnable = null
                    action()
                }
                pendingLockReleaseRunnable = task
                mainHandler.postDelayed(task, delayMs)
            },
            cancelScheduledRelease = ::cancelPendingLockRelease
        )
        defaultArtworkBitmap = BitmapFactory.decodeResource(resources, R.mipmap.ic_launcher)?.let { sanitizeBitmap(it) }
        createNotificationChannel()
        initMediaSession()
        registerNoisyReceiver()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundSafely(buildNotification())
        }
    }

    private fun initMediaSession() {
        val mediaButtonIntent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
            setClass(this@MusicBackgroundService, MediaButtonReceiver::class.java)
        }
        val pendingMediaButton = PendingIntent.getBroadcast(
            this,
            0,
            mediaButtonIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        mediaSession = MediaSessionCompat(this, "YTMusicMediaSession").apply {
            setMediaButtonReceiver(pendingMediaButton)
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    controlCallback?.invoke(ACTION_PLAY)
                }

                override fun onPause() {
                    isPlaying = false
                    lockController.onExplicitPauseOrStop()
                    updateMediaSessionState()
                    refreshNotification()
                    controlCallback?.invoke(ACTION_PAUSE)
                }

                override fun onSkipToNext() {
                    controlCallback?.invoke(ACTION_NEXT)
                }

                override fun onSkipToPrevious() {
                    controlCallback?.invoke(ACTION_PREV)
                }

                override fun onStop() {
                    isPlaying = false
                    lockController.onExplicitPauseOrStop()
                    updateMediaSessionState()
                    refreshNotification()
                    controlCallback?.invoke(ACTION_PAUSE)
                }

                override fun onSeekTo(pos: Long) {
                    currentPositionMs = pos.coerceAtLeast(0L)
                    updateMediaSessionState()
                    refreshNotification()
                    seekCallback?.invoke(currentPositionMs)
                }
            })
            isActive = true
        }
        updateMediaSessionState()
    }

    private data class ArtworkFetchResult(
        val bitmap: Bitmap?,
        val isTransientFailure: Boolean
    )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || controlCallback == null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isForegroundStarted) {
                startForegroundSafely(buildNotification())
            }
            if (isForegroundStarted) {
                @Suppress("DEPRECATION")
                stopForeground(STOP_FOREGROUND_REMOVE)
                isForegroundStarted = false
            }
            lockController.onExplicitPauseOrStop()
            stopSelf()
            return START_NOT_STICKY
        }

        MediaButtonReceiver.handleIntent(mediaSession, intent)

        val action = intent.action
        when (action) {
            ACTION_PREV -> controlCallback?.invoke(ACTION_PREV)
            ACTION_NEXT -> controlCallback?.invoke(ACTION_NEXT)
            ACTION_PLAY -> {
                controlCallback?.invoke(ACTION_PLAY)
            }
            ACTION_PAUSE -> {
                isPlaying = false
                lockController.onExplicitPauseOrStop()
                updateMediaSessionState()
                controlCallback?.invoke(ACTION_PAUSE)
            }
            ACTION_PLAY_PAUSE -> {
                controlCallback?.invoke(ACTION_PLAY_PAUSE)
            }
            ACTION_UPDATE_SONG -> {
                val title = intent.getStringExtra(EXTRA_TITLE)
                val artist = intent.getStringExtra(EXTRA_ARTIST)
                val playing = intent.getBooleanExtra(EXTRA_IS_PLAYING, isPlaying)
                val durationMs = intent.getLongExtra(EXTRA_DURATION_MS, currentDurationMs)
                val positionMs = intent.getLongExtra(EXTRA_POSITION_MS, currentPositionMs)
                val artworkSource = intent.getStringExtra(EXTRA_ARTWORK_SOURCE).orEmpty()
                val speed = intent.getFloatExtra(EXTRA_PLAYBACK_SPEED, currentPlaybackSpeed)

                if (!title.isNullOrEmpty()) currentTitle = title
                if (!artist.isNullOrEmpty()) currentArtist = artist
                isPlaying = playing
                if (speed.isFinite()) {
                    currentPlaybackSpeed = speed.coerceIn(0.5f, 2.0f)
                }
                currentDurationMs = durationMs.coerceAtLeast(0L)
                currentPositionMs = positionMs.coerceAtLeast(0L)

                lockController.onPlaybackStateUpdated(isPlaying)

                if (artworkSource != currentArtworkUrl) {
                    currentArtworkUrl = artworkSource
                    currentArtworkBitmap = null
                    if (artworkSource.isNotBlank()) {
                        loadArtworkAsync(artworkSource)
                    }
                }
                updateMediaSessionState()
            }
        }

        if (!isForegroundStarted) {
            if (!startForegroundSafely(buildNotification())) {
                lockController.onExplicitPauseOrStop()
                stopSelf()
                return START_NOT_STICKY
            }
        } else {
            refreshNotification()
        }
        return START_NOT_STICKY
    }

    private fun startForegroundSafely(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForegroundStarted = true
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun updateMediaSessionState() {
        if (!::mediaSession.isInitialized) return

        val artBitmap = currentArtworkBitmap ?: defaultArtworkBitmap
        val metadataBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, currentArtist)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, "YouTube Music")
            .putLong(
                MediaMetadataCompat.METADATA_KEY_DURATION,
                if (currentDurationMs > 0L) currentDurationMs else -1L
            )

        if (artBitmap != null) {
            metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, artBitmap)
            metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ART, artBitmap)
        }
        mediaSession.setMetadata(metadataBuilder.build())

        val availableActions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_STOP

        val playbackState = if (isPlaying) {
            PlaybackStateCompat.STATE_PLAYING
        } else {
            PlaybackStateCompat.STATE_PAUSED
        }

        val stateBuilder = PlaybackStateCompat.Builder()
            .setActions(availableActions)
            .setState(
                playbackState,
                currentPositionMs,
                if (isPlaying) currentPlaybackSpeed else 0.0f,
                SystemClock.elapsedRealtime()
            )
        mediaSession.setPlaybackState(stateBuilder.build())
    }

    private fun loadArtworkAsync(source: String) {
        if (source.isBlank()) {
            currentArtworkBitmap = null
            updateMediaSessionState()
            refreshNotification()
            return
        }

        artworkExecutor.execute {
            if (isDestroyed) return@execute

            val fetchResult: ArtworkFetchResult = try {
                if (source.startsWith("http://") || source.startsWith("https://")) {
                    val conn = (URL(source).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 5000
                        readTimeout = 5000
                        doInput = true
                        connect()
                    }
                    try {
                        val code = conn.responseCode
                        if (code !in 200..299) {
                            ArtworkFetchResult(null, isTransientFailure = code >= 500 || code == 429)
                        } else {
                            val bytes = conn.inputStream.use { readStreamBounded(it, MAX_ARTWORK_BYTES) }
                            val decoded = bytes?.let { decodeSampledBitmap(it, 512) }
                            ArtworkFetchResult(decoded, isTransientFailure = false)
                        }
                    } finally {
                        conn.disconnect()
                    }
                } else {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(source)
                        val embedded = retriever.embeddedPicture
                        val decoded = if (embedded != null) decodeSampledBitmap(embedded, 512) else null
                        ArtworkFetchResult(decoded, isTransientFailure = false)
                    } finally {
                        try {
                            retriever.release()
                        } catch (_: Exception) {}
                    }
                }
            } catch (_: IOException) {
                ArtworkFetchResult(null, isTransientFailure = true)
            } catch (_: Exception) {
                ArtworkFetchResult(null, isTransientFailure = false)
            }

            val sanitized = fetchResult.bitmap?.let { sanitizeBitmap(it) }

            mainHandler.post {
                if (isDestroyed) {
                    if (sanitized != null && !sanitized.isRecycled) sanitized.recycle()
                    return@post
                }
                if (source == currentArtworkUrl) {
                    if (sanitized == null) {
                        currentArtworkBitmap = null
                        if (fetchResult.isTransientFailure) {
                            currentArtworkUrl = ""
                        }
                    } else {
                        currentArtworkBitmap = sanitized
                    }
                    updateMediaSessionState()
                    refreshNotification()
                } else if (sanitized != null && !sanitized.isRecycled) {
                    sanitized.recycle()
                }
            }
        }
    }

    private fun readStreamBounded(input: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun decodeSampledBitmap(bytes: ByteArray, maxDim: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        var sampleSize = 1
        while ((rawW / sampleSize) > maxDim * 2 || (rawH / sampleSize) > maxDim * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    }

    private fun sanitizeBitmap(raw: Bitmap): Bitmap {
        val maxDim = 512
        val w = raw.width
        val h = raw.height
        if (w <= maxDim && h <= maxDim && raw.config == Bitmap.Config.ARGB_8888) {
            return raw
        }
        val scale = if (w > maxDim || h > maxDim) {
            maxDim.toFloat() / maxOf(w, h)
        } else {
            1.0f
        }
        val targetW = (w * scale).toInt().coerceAtLeast(1)
        val targetH = (h * scale).toInt().coerceAtLeast(1)
        val clean = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(clean)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
        val srcRect = android.graphics.Rect(0, 0, w, h)
        val dstRect = android.graphics.Rect(0, 0, targetW, targetH)
        canvas.drawBitmap(raw, srcRect, dstRect, paint)
        if (!raw.isRecycled) {
            raw.recycle()
        }
        return clean
    }

    private fun refreshNotification() {
        if (isDestroyed) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun cancelPendingLockRelease() {
        pendingLockReleaseRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingLockReleaseRunnable = null
    }

    private fun acquirePlaybackLocks() {
        if (isDestroyed) return
        val lock = wakeLock ?: (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "YTMusic2::CpuWakeLock"
        ).apply {
            setReferenceCounted(false)
        }.also { wakeLock = it }
        try {
            lock.acquire(4 * 60 * 60 * 1000L)
        } catch (_: Exception) {}

        val wLock = wifiLock ?: run {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "YTMusic2::WifiLock")?.apply {
                setReferenceCounted(false)
            }?.also { wifiLock = it }
        }
        try {
            if (wLock != null && !wLock.isHeld) {
                wLock.acquire()
            }
        } catch (_: Exception) {}
    }

    private fun releasePlaybackLocks() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {}
        try {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        } catch (_: Exception) {}
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val prevIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MusicBackgroundService::class.java).setAction(ACTION_PREV),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val playPauseIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, MusicBackgroundService::class.java).setAction(ACTION_PLAY_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val nextIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, MusicBackgroundService::class.java).setAction(ACTION_NEXT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val playPauseIcon = if (isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }
        val playPauseText = if (isPlaying) "Pause" else "Play"
        val largeIcon = currentArtworkBitmap ?: defaultArtworkBitmap

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(currentTitle)
            .setContentText(currentArtist)
            .setSubText("YouTube Music")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setLargeIcon(largeIcon)
            .setContentIntent(contentIntent)
            .setOngoing(isPlaying)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_previous, "Previous", prevIntent)
            .addAction(playPauseIcon, playPauseText, playPauseIntent)
            .addAction(android.R.drawable.ic_media_next, "Next", nextIntent)
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "YouTube Music Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Notifikasi pemutar musik YouTube Music"
                setShowBadge(false)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun registerNoisyReceiver() {
        if (!isNoisyReceiverRegistered) {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(noisyAudioReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(noisyAudioReceiver, filter)
            }
            isNoisyReceiverRegistered = true
        }
    }

    private fun unregisterNoisyReceiver() {
        if (isNoisyReceiverRegistered) {
            try {
                unregisterReceiver(noisyAudioReceiver)
            } catch (_: Exception) {}
            isNoisyReceiverRegistered = false
        }
    }

    override fun onDestroy() {
        isDestroyed = true
        isRunning = false
        isForegroundStarted = false
        cancelPendingLockRelease()
        mainHandler.removeCallbacksAndMessages(null)
        unregisterNoisyReceiver()
        artworkExecutor.shutdownNow()
        if (::mediaSession.isInitialized) {
            mediaSession.isActive = false
            mediaSession.release()
        }
        if (::lockController.isInitialized) {
            lockController.onExplicitPauseOrStop()
        } else {
            releasePlaybackLocks()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
