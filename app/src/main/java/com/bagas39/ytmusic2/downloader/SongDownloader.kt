package com.bagas39.ytmusic2.downloader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.bagas39.ytmusic2.MainActivity
import com.bagas39.ytmusic2.lyrics.LyricsRepository
import com.bagas39.ytmusic2.player.AudioQuality
import com.bagas39.ytmusic2.util.FileUtils
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SongDownloader(
    context: Context,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) {

    companion object {
        const val DOWNLOAD_CHANNEL_ID = "ytm_download_channel"
        const val DOWNLOAD_NOTIFICATION_ID = 202

        private val INVALID_FILENAME_CHARS_REGEX =
            Regex("[\\\\/:*?\"<>|\\u0000-\\u001f\\u29f8\\uff0f\\uff1a\\uff0a\\uff1f\\uff02\\uff1c\\uff1e\\uff5c]+")
        private val MATCH_SEPARATORS_REGEX =
            Regex("[\\\\/:*?\"<>|\\u29f8\\uff0f\\uff1a\\uff0a\\uff1f\\uff02\\uff1c\\uff1e\\uff5c_\\-]+")
        private val PROMO_SUFFIX_REGEX = Regex(
            """[(\[]\s*(?:(?:official\s+(?:music\s+|lyric\s+|lyrics\s+|hd\s+|4k\s+)?(?:audio|video|visualizer|mv)(?:\s*(?:[-/]\s*)?(?:hd|hq|4k|remastered))?)|(?:music\s+video)|(?:lyric(?:s)?(?:\s+video)?)|(?:with\s+lyrics)|(?:audio(?:\s+only)?)|(?:visualizer)|(?:mv)|(?:hd)|(?:hq))\s*[)\]]""",
            RegexOption.IGNORE_CASE
        )

        fun normalizeForMatch(raw: String): String {
            return raw.lowercase()
                .replace(MATCH_SEPARATORS_REGEX, " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        fun stripPromoSuffix(raw: String): String {
            return normalizeForMatch(raw.replace(PROMO_SUFFIX_REGEX, ""))
        }

        fun extractPrimaryArtist(rawArtist: String): String {
            return rawArtist.split(Regex("[•·]")).firstOrNull()?.trim().orEmpty()
        }

        fun sanitizeFilenameComponent(raw: String): String {
            return raw
                .replace(INVALID_FILENAME_CHARS_REGEX, " ")
                .replace(Regex("\\s+"), " ")
                .trim { it == '.' || it.isWhitespace() }
        }

        private fun hasArtistPrefix(title: String, artist: String): Boolean {
            val primaryArtist = extractPrimaryArtist(artist)
            val rawArtist = primaryArtist.trim()
            val cleanArtist = sanitizeFilenameComponent(primaryArtist)
            if (rawArtist.isEmpty() && cleanArtist.isEmpty()) return false

            val rawTitle = title.trim()
            val cleanTitle = sanitizeFilenameComponent(title)

            fun matchesPrefix(candidateTitle: String, candidateArtist: String): Boolean {
                if (candidateTitle.isEmpty() || candidateArtist.isEmpty()) return false
                return Regex(
                    "^${Regex.escape(candidateArtist)}\\s*[-\\u2013\\u2014]\\s*",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(candidateTitle)
            }

            if (matchesPrefix(rawTitle, rawArtist) || matchesPrefix(cleanTitle, cleanArtist)) {
                return true
            }

            val dashMatch = Regex("^(.+?)\\s+[-\\u2013\\u2014]\\s+").find(rawTitle) ?: return false
            val cleanTitlePrefix = sanitizeFilenameComponent(dashMatch.groupValues[1])
            return cleanArtist.isNotEmpty() && (
                cleanTitlePrefix.equals(cleanArtist, ignoreCase = true) ||
                    normalizeForMatch(cleanTitlePrefix) == normalizeForMatch(cleanArtist)
                )
        }

        fun buildOutputTemplate(title: String, artist: String = ""): String {
            val primaryArtist = extractPrimaryArtist(artist)
            val cleanArtist = sanitizeFilenameComponent(primaryArtist)
            if (cleanArtist.isBlank()) return "%(title)s.%(ext)s"
            if (hasArtistPrefix(title, primaryArtist)) return "%(title)s.%(ext)s"

            val escapedArtist = cleanArtist.replace("%", "%%")
            return "$escapedArtist - %(title)s.%(ext)s"
        }

        fun findMatchingAudioFile(files: List<File>, title: String, artist: String = ""): File? {
            if (title.isBlank()) return null

            val audioFiles = files.filter { FileUtils.isAudio(it.name) }
            if (audioFiles.isEmpty()) return null

            val normTitle = normalizeForMatch(title)
            val coreTitle = stripPromoSuffix(title)
            if (normTitle.isEmpty()) return null

            val primaryArtist = extractPrimaryArtist(artist)
            val cleanArtist = sanitizeFilenameComponent(primaryArtist)
            val alreadyPrefixed = hasArtistPrefix(title, primaryArtist)

            if (cleanArtist.isNotEmpty() && !alreadyPrefixed) {
                val artistTitle = "$cleanArtist - $title"
                val normArtistTitle = normalizeForMatch(artistTitle)
                val coreArtistTitle = stripPromoSuffix(artistTitle)
                val doubleArtistTitle = "$cleanArtist - $cleanArtist - $title"
                val normDoubleArtistTitle = normalizeForMatch(doubleArtistTitle)
                val coreDoubleArtistTitle = stripPromoSuffix(doubleArtistTitle)
                val artistMatch = audioFiles.firstOrNull { f ->
                    val rawName = f.nameWithoutExtension
                    val normFile = normalizeForMatch(rawName)
                    val coreFile = stripPromoSuffix(rawName)
                    normFile == normArtistTitle ||
                        (coreArtistTitle.isNotEmpty() && coreFile == coreArtistTitle) ||
                        normFile == normDoubleArtistTitle ||
                        (coreDoubleArtistTitle.isNotEmpty() && coreFile == coreDoubleArtistTitle)
                }
                if (artistMatch != null) return artistMatch
            }

            return audioFiles.firstOrNull { f ->
                val rawName = f.nameWithoutExtension
                val normFile = normalizeForMatch(rawName)
                val coreFile = stripPromoSuffix(rawName)
                normFile == normTitle || (coreTitle.isNotEmpty() && coreFile == coreTitle)
            }
        }

        fun isTempDownloadFile(name: String): Boolean {
            val lower = name.lowercase()
            return lower.endsWith(".part") ||
                lower.endsWith(".ytdl") ||
                lower.endsWith(".temp") ||
                lower.contains(".temp.")
        }
    }

    private val appContext: Context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = ConcurrentLinkedQueue<DownloadTask>()
    private val pendingDuplicateChecks = HashSet<String>()
    private val activeDupCheckTokens = HashMap<String, Long>()
    private val dupCheckTokenGen = AtomicLong(0L)
    private val ytdlpLock = Any()
    private val statusNotificationIdGen = AtomicInteger(DOWNLOAD_NOTIFICATION_ID + 1)

    @Volatile
    private var isInitialized: Boolean = false

    @Volatile
    private var isInitializing: Boolean = false

    @Volatile
    private var initFailed: Boolean = false

    @Volatile
    private var initErrorMessage: String? = null

    @Volatile
    private var initDeferred: CompletableDeferred<Unit> =
        CompletableDeferred<Unit>().apply { complete(Unit) }

    @Volatile
    var isBusy: Boolean = false
        private set

    @Volatile
    private var activeVideoId: String? = null

    @Volatile
    var audioQuality: AudioQuality = AudioQuality.AUTO

    var onAudioDownloaded: (suspend (videoId: String, title: String, artist: String, file: File) -> Unit)? = null

    val queueSize: Int
        get() = queue.size

    init {
        createDownloadNotificationChannel()
    }

    private fun postToMain(block: () -> Unit) {
        scope.launch(mainDispatcher) {
            block()
        }
    }

    fun init(onInitFailed: ((String) -> Unit)? = null) {
        if (isInitialized || isInitializing) return
        val deferred = CompletableDeferred<Unit>()
        synchronized(this) {
            if (isInitialized || isInitializing) return
            isInitializing = true
            initFailed = false
            initErrorMessage = null
            initDeferred = deferred
        }

        try {
            scope.launch(Dispatchers.IO) {
                try {
                    synchronized(ytdlpLock) {
                        if (!isInitialized) {
                            YoutubeDL.getInstance().init(appContext)
                            // Remove legacy bundled FFmpeg cache left by older installs.
                            try {
                                val legacyFfmpegDir = File(appContext.noBackupFilesDir, "youtubedl-android/packages/ffmpeg")
                                if (legacyFfmpegDir.exists()) {
                                    legacyFfmpegDir.deleteRecursively()
                                }
                            } catch (_: Exception) {}
                            isInitialized = true
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    val msg = e.message ?: "Gagal inisialisasi yt-dlp"
                    initFailed = true
                    initErrorMessage = msg
                    postToMain {
                        onInitFailed?.invoke(msg)
                    }
                } finally {
                    isInitializing = false
                    deferred.complete(Unit)
                }

                if (isInitialized && !initFailed) {
                    try {
                        synchronized(ytdlpLock) {
                            YoutubeDL.getInstance().updateYoutubeDL(appContext, YoutubeDL.UpdateChannel.STABLE)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {}
                }
            }
        } catch (e: Throwable) {
            isInitializing = false
            val msg = e.message ?: "Gagal inisialisasi yt-dlp"
            initFailed = true
            initErrorMessage = msg
            deferred.complete(Unit)
            postToMain {
                onInitFailed?.invoke(msg)
            }
        }
    }

    @JvmOverloads
    fun findDuplicateFile(title: String, artist: String = ""): File? {
        if (title.isBlank()) return null
        return findMatchingAudioFile(FileUtils.getOfflineAudioFiles(), title, artist)
    }

    fun downloadSong(
        videoId: String,
        title: String,
        artist: String = "",
        forceDownload: Boolean = false,
        onStart: ((displayTitle: String) -> Unit)? = null,
        onDuplicateFound: ((existingFile: File) -> Unit)? = null,
        onSuccess: ((displayTitle: String) -> Unit)? = null,
        onPartialSuccess: ((displayTitle: String, savedFileName: String, warning: String) -> Unit)? = null,
        onError: ((displayTitle: String, error: String) -> Unit)? = null,
        onQueued: ((displayTitle: String, queuePosition: Int) -> Unit)? = null
    ) {
        val displayTitle = if (title.isNotBlank()) title else "Lagu ($videoId)"
        val task = DownloadTask(
            videoId = videoId,
            title = title,
            artist = artist,
            forceDownload = forceDownload,
            audioQuality = audioQuality,
            onStart = onStart,
            onDuplicateFound = onDuplicateFound,
            onSuccess = onSuccess,
            onPartialSuccess = onPartialSuccess,
            onError = onError
        )

        var dupCheckToken = 0L
        val shouldCheckDuplicate = synchronized(this) {
            if (activeVideoId == videoId) {
                postToMain {
                    onError?.invoke(displayTitle, "Lagu ini sedang dalam proses pengunduhan")
                }
                return
            }
            if (queue.any { it.videoId == videoId }) {
                postToMain {
                    onError?.invoke(displayTitle, "Lagu sudah ada di antrean unduhan")
                }
                return
            }
            if (!forceDownload && title.isNotBlank()) {
                if (!pendingDuplicateChecks.add(videoId)) {
                    return
                }
                dupCheckToken = dupCheckTokenGen.incrementAndGet()
                activeDupCheckTokens[videoId] = dupCheckToken
                true
            } else {
                if (forceDownload) {
                    activeDupCheckTokens.remove(videoId)
                }
                false
            }
        }

        if (shouldCheckDuplicate) {
            val assignedToken = dupCheckToken
            try {
                scope.launch(Dispatchers.IO) {
                    try {
                        val duplicate = try {
                            findDuplicateFile(title, artist)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                        val stillActive = synchronized(this@SongDownloader) {
                            activeDupCheckTokens[videoId] == assignedToken
                        }
                        if (stillActive) {
                            if (duplicate != null) {
                                postToMain {
                                    onDuplicateFound?.invoke(duplicate)
                                }
                            } else {
                                enqueueTask(task, displayTitle, onQueued, onError)
                            }
                        }
                    } finally {
                        synchronized(this@SongDownloader) {
                            if (activeDupCheckTokens[videoId] == assignedToken) {
                                activeDupCheckTokens.remove(videoId)
                            }
                            pendingDuplicateChecks.remove(videoId)
                        }
                    }
                }
            } catch (e: Throwable) {
                synchronized(this) {
                    if (activeDupCheckTokens[videoId] == assignedToken) {
                        activeDupCheckTokens.remove(videoId)
                    }
                    pendingDuplicateChecks.remove(videoId)
                }
                val msg = e.message ?: "Gagal memulai pemeriksaan duplikat"
                postToMain {
                    onError?.invoke(displayTitle, msg)
                }
            }
            return
        }

        enqueueTask(task, displayTitle, onQueued, onError)
    }

    private fun enqueueTask(
        task: DownloadTask,
        displayTitle: String,
        onQueued: ((displayTitle: String, queuePosition: Int) -> Unit)?,
        onError: ((displayTitle: String, error: String) -> Unit)?
    ) {
        synchronized(this) {
            if (activeVideoId == task.videoId) {
                postToMain {
                    onError?.invoke(displayTitle, "Lagu ini sedang dalam proses pengunduhan")
                }
                return
            }
            if (queue.any { it.videoId == task.videoId }) {
                postToMain {
                    onError?.invoke(displayTitle, "Lagu sudah ada di antrean unduhan")
                }
                return
            }

            if (isBusy) {
                queue.add(task)
                val position = queue.size
                postToMain {
                    onQueued?.invoke(displayTitle, position)
                }
            } else {
                isBusy = true
                activeVideoId = task.videoId
                processTask(task)
            }
        }
    }

    private fun processNextInQueue() {
        synchronized(this) {
            val nextTask = queue.poll()
            if (nextTask != null) {
                isBusy = true
                activeVideoId = nextTask.videoId
                processTask(nextTask)
            } else {
                isBusy = false
                activeVideoId = null
                cancelProgressNotification()
            }
        }
    }

    private fun processTask(task: DownloadTask) {
        val displayTitle = if (task.title.isNotBlank()) task.title else "Lagu (${task.videoId})"

        postToMain {
            task.onStart?.invoke(displayTitle)
        }

        val remainingText = if (queue.isNotEmpty()) " [Antrean: ${queue.size}]" else ""
        updateDownloadNotification(
            title = "Mengunduh Lagu",
            text = "$displayTitle (Menyiapkan...)$remainingText",
            progress = -1,
            ongoing = true
        )

        try {
            scope.launch(Dispatchers.IO) {
                runTaskInBackground(task, displayTitle)
            }
        } catch (e: Throwable) {
            postToMain {
                try {
                    task.onError?.invoke(displayTitle, e.message ?: "Gagal memulai unduhan")
                } finally {
                    processNextInQueue()
                }
            }
        }
    }

    private suspend fun runTaskInBackground(task: DownloadTask, displayTitle: String) {
        var exitCode = -1
        var output: String? = null
        var errorMessage: String? = null
        var recentAudio: File? = null
        var downloadedAudio: File? = null

        try {
            initDeferred.await()

            if (!isInitialized) {
                synchronized(ytdlpLock) {
                    if (!isInitialized) {
                        initFailed = false
                        initErrorMessage = null
                        try {
                            YoutubeDL.getInstance().init(appContext)
                            isInitialized = true
                        } catch (e: Throwable) {
                            initFailed = true
                            initErrorMessage = e.message ?: "Gagal inisialisasi yt-dlp"
                        }
                    }
                }
            }

            if (initFailed || !isInitialized) {
                errorMessage = initErrorMessage ?: "yt-dlp gagal diinisialisasi"
            } else {
                val dir = FileUtils.getDownloadDir()
                val outputTemplate = buildOutputTemplate(task.title, task.artist)
                val request = YoutubeDLRequest("https://music.youtube.com/watch?v=${task.videoId}").apply {
                    addOption("-f", task.audioQuality.ytDlpFormatSpec)
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                    addOption("--audio-quality", task.audioQuality.ytDlpQuality)
                    addOption("--write-thumbnail")
                    addOption("--embed-thumbnail")
                    addOption("--add-metadata")
                    addOption("--no-playlist")
                    addOption("--no-mtime")
                    addOption("--socket-timeout", "30")
                    addOption("--retries", "3")
                    addOption("--fragment-retries", "3")
                    if (task.forceDownload) {
                        addOption("--force-overwrites")
                    }
                    addOption("-o", File(dir, outputTemplate).absolutePath)
                }

                var preSnapshot: Map<String, Long> = emptyMap()
                var preTempFiles: Map<String, Long> = emptyMap()

                synchronized(ytdlpLock) {
                    preSnapshot = FileUtils.getOfflineAudioFiles().associate { it.absolutePath to it.lastModified() }
                    preTempFiles = listTempFiles(dir).associate { it.absolutePath to it.lastModified() }

                    try {
                        var lastProgress = -1
                        val response = YoutubeDL.getInstance().execute(request) { progress, etaInSeconds, _ ->
                            val p = progress.toInt()
                            if (p != lastProgress) {
                                lastProgress = p
                                val etaText = if (etaInSeconds > 0) " (sisa ${etaInSeconds}s)" else ""
                                val queueStatus = if (queue.isNotEmpty()) " [Antrean: ${queue.size}]" else ""
                                updateDownloadNotification(
                                    title = "Mengunduh: $displayTitle",
                                    text = if (p > 0) "$p%$etaText$queueStatus" else "Memproses audio...$queueStatus",
                                    progress = p,
                                    ongoing = true
                                )
                            }
                        }
                        output = response.out
                        exitCode = response.exitCode
                    } catch (e: Exception) {
                        errorMessage = e.message ?: "Kesalahan tidak diketahui"
                    }
                }

                recentAudio = FileUtils.getOfflineAudioFiles().firstOrNull { f ->
                    val prevModified = preSnapshot[f.absolutePath]
                    prevModified == null || f.lastModified() > prevModified
                }
                downloadedAudio = recentAudio ?: if (exitCode == 0) findDuplicateFile(task.title, task.artist) else null

                if (exitCode == 0 || recentAudio != null) {
                    try {
                        FileUtils.moveStrayThumbnailsToCoversDir()
                    } catch (_: Exception) {}

                    val resolvedTitle = task.title.ifBlank { downloadedAudio?.nameWithoutExtension.orEmpty() }
                    if (downloadedAudio != null) {
                        try {
                            onAudioDownloaded?.invoke(task.videoId, resolvedTitle, task.artist, downloadedAudio)
                        } catch (_: Exception) {}
                    }
                    try {
                        LyricsRepository.downloadAndSaveLrcForOfflineSong(
                            title = resolvedTitle,
                            artist = task.artist,
                            targetDir = FileUtils.getLyricsDir(),
                            mp3File = downloadedAudio
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {}
                } else {
                    cleanupOrphanedTempFiles(dir, preTempFiles)
                }
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            if (errorMessage == null) {
                errorMessage = e.message ?: "Kesalahan tidak diketahui"
            }
        } finally {
            val finalRecentAudio = recentAudio
            val finalExitCode = exitCode
            val resolvedTitle = task.title.ifBlank { downloadedAudio?.nameWithoutExtension.orEmpty() }
            val finalDisplayTitle = resolvedTitle.ifBlank { displayTitle }
            val fullErrMsg = errorMessage
                ?: output?.lines()?.lastOrNull { it.isNotBlank() }
                ?: "Gagal memproses konversi audio (FFmpeg)"
            val compactErrMsg = fullErrMsg.lines()
                .lastOrNull { it.isNotBlank() }
                ?.trim()
                ?.take(160)
                ?: fullErrMsg

            withContext(NonCancellable + mainDispatcher) {
                try {
                    when {
                        finalExitCode == 0 -> {
                            updateDownloadNotification(
                                title = "Unduhan Selesai",
                                text = "$finalDisplayTitle tersimpan di offline",
                                ongoing = false,
                                isDone = true
                            )
                            task.onSuccess?.invoke(finalDisplayTitle)
                        }
                        finalRecentAudio != null -> {
                            Log.e(
                                "SongDownloader",
                                "Post-processing/FFmpeg gagal untuk $finalDisplayTitle (exitCode=$finalExitCode): $fullErrMsg"
                            )
                            updateDownloadNotification(
                                title = "Tersimpan (${finalRecentAudio.extension.uppercase()}) - Konversi MP3 Gagal",
                                text = "$finalDisplayTitle tersimpan tanpa konversi MP3: $compactErrMsg",
                                ongoing = false,
                                isDone = true
                            )
                            val partialCallback = task.onPartialSuccess
                            if (partialCallback != null) {
                                partialCallback.invoke(finalDisplayTitle, finalRecentAudio.name, compactErrMsg)
                            } else {
                                task.onSuccess?.invoke(finalDisplayTitle)
                            }
                        }
                        else -> {
                            Log.e("SongDownloader", "Unduh gagal untuk $displayTitle (exitCode=$finalExitCode): $fullErrMsg")
                            val failTitle = if (finalExitCode != -1) "Unduh Gagal (Kode $finalExitCode)" else "Unduh Gagal"
                            updateDownloadNotification(
                                title = failTitle,
                                text = compactErrMsg,
                                ongoing = false,
                                isDone = false
                            )
                            val callbackMsg = if (finalExitCode != -1) "Unduh gagal (kode $finalExitCode): $compactErrMsg" else compactErrMsg
                            task.onError?.invoke(displayTitle, callbackMsg)
                        }
                    }
                } catch (e: Throwable) {
                    Log.e("SongDownloader", "Gagal memproses hasil unduhan", e)
                } finally {
                    processNextInQueue()
                }
            }
        }
    }

    private fun listTempFiles(dir: File): List<File> {
        return dir.listFiles { f -> f.isFile && isTempDownloadFile(f.name) }?.toList() ?: emptyList()
    }

    private fun cleanupOrphanedTempFiles(dir: File, preTempFiles: Map<String, Long>) {
        try {
            listTempFiles(dir).forEach { f ->
                val prevModified = preTempFiles[f.absolutePath]
                if (prevModified == null || f.lastModified() > prevModified) {
                    try {
                        f.delete()
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
    }

    private fun createDownloadNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                DOWNLOAD_CHANNEL_ID,
                "Status Unduhan Lagu",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menampilkan progres dan status unduhan file lagu"
                setShowBadge(false)
            }
            val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun updateDownloadNotification(
        title: String,
        text: String,
        progress: Int = -1,
        ongoing: Boolean = false,
        isDone: Boolean = false
    ) {
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val builder = NotificationCompat.Builder(appContext, DOWNLOAD_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)

        if (isDone) {
            builder.setSmallIcon(android.R.drawable.stat_sys_download_done)
            val contentIntent = PendingIntent.getActivity(
                appContext,
                4,
                Intent(appContext, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.setContentIntent(contentIntent)
        } else {
            builder.setSmallIcon(android.R.drawable.stat_sys_download)
        }

        if (progress in 0..100) {
            builder.setProgress(100, progress, false)
        } else if (ongoing && progress < 0) {
            builder.setProgress(100, 0, true)
        } else {
            builder.setProgress(0, 0, false)
        }

        val notificationId = if (ongoing) {
            DOWNLOAD_NOTIFICATION_ID
        } else {
            statusNotificationIdGen.getAndIncrement()
        }
        try {
            manager.notify(notificationId, builder.build())
        } catch (_: Exception) {}
    }

    private fun cancelProgressNotification() {
        try {
            val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(DOWNLOAD_NOTIFICATION_ID)
        } catch (_: Exception) {}
    }
}
