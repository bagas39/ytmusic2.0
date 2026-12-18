package com.bagas39.ytmusic2.downloader

import com.bagas39.ytmusic2.lyrics.LyricsResult
import com.bagas39.ytmusic2.stats.AutoDownloadCandidate
import com.bagas39.ytmusic2.stats.SmartAutoDownloadMode
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DownloadRequest(
    val videoId: String,
    val title: String,
    val artist: String = "",
    val forceDownload: Boolean = false,
    val isAutomatic: Boolean = false,
    val smartCandidate: AutoDownloadCandidate? = null
)

data class CapturedOnlineSong(
    val videoId: String,
    val title: String,
    val artist: String
)

interface DownloadExecutionPort {
    fun captureCurrentOnlineSong(): CapturedOnlineSong?
    fun checkDuplicateAsync(title: String, artist: String, onResult: (alreadyDownloaded: Boolean) -> Unit)
    fun downloadSong(
        videoId: String,
        title: String,
        artist: String = "",
        forceDownload: Boolean = false,
        onStart: (displayTitle: String) -> Unit,
        onQueued: (displayTitle: String, queuePosition: Int) -> Unit,
        onDuplicateFound: (existingFile: File) -> Unit,
        onSuccess: (displayTitle: String) -> Unit,
        onPartialSuccess: (displayTitle: String, savedFileName: String, warning: String) -> Unit,
        onError: (displayTitle: String, error: String) -> Unit
    )
}

interface OfflineLibraryStoragePort {
    fun getOfflineAudioFiles(): List<File>
    fun getDownloadDirPath(): String
    fun hasLocalLyrics(file: File): Boolean
    fun fetchAndSaveLyricsForFile(file: File, onResult: (LyricsResult?) -> Unit): Job?
    fun deleteSongAndCompanions(file: File): Boolean
    fun deleteLocalLyrics(file: File): Boolean
    fun cleanupStrayThumbnailsAsync()
    fun openDownloadFolder()
    fun openFileWithExternalApp(file: File)
    fun shareFile(file: File)
    fun hasStoragePermission(): Boolean
    fun requestStoragePermission()
    fun hasAllFilesAccess(): Boolean
    fun canRequestAllFilesAccess(): Boolean
    fun requestAllFilesAccess(): Boolean
}

interface OfflineLibraryHostPort {
    fun isUiActive(): Boolean
    fun isCoordinatorDestroyed(): Boolean
    fun activeOfflineFilePath(): String?
    fun stopOfflinePlayback()
    fun updateOfflinePlaylist(files: List<File>)
    fun playOfflineFile(file: File)
    fun playOfflineAtIndex(index: Int, files: List<File>)
    fun onLocalLyricsSaved(file: File)
    fun onLocalLyricsDeleted(file: File)
    fun markAutoDownloadPromptShown(trackKey: String)
    fun dismissAutoDownloadForTrack(trackKey: String)
    fun setShowAllFilesAccessOption(show: Boolean)
    fun showToast(message: String, longDuration: Boolean = false)
    fun showDuplicateConfirmDialog(
        existingFile: File,
        onRedownload: () -> Unit,
        onPlayOffline: () -> Unit
    )
    fun showAllFilesAccessPromptDialog(reason: String, onOpenSettings: () -> Unit)
    fun showOfflineFilesDialog(
        files: List<File>,
        storagePath: String,
        hasLyricsPredicate: (File) -> Boolean,
        onSelectFileIndex: (Int) -> Unit,
        onBatchDeleteClicked: () -> Unit,
        onOpenFolder: () -> Unit,
        onRequestAllFilesAccess: (() -> Unit)?
    )
    fun showBatchDeleteDialog(
        files: List<File>,
        hasLyricsPredicate: (File) -> Boolean,
        onConfirmBatchDelete: (List<File>) -> Unit
    )
    fun showFileActionDialog(
        file: File,
        hasLyrics: Boolean,
        onPlay: () -> Unit,
        onOpenWith: () -> Unit,
        onShare: () -> Unit,
        onDownloadLyrics: () -> Unit,
        onDeleteLyricsOnly: () -> Unit,
        onDelete: () -> Unit
    )
    fun showDeleteConfirmDialog(file: File, onConfirmDelete: () -> Unit)
    fun showSmartAutoDownloadDialog(
        title: String,
        artist: String,
        playCount: Int,
        onDownloadNow: () -> Unit,
        onLater: () -> Unit,
        onNeverForTrack: () -> Unit,
        onDismissed: () -> Unit
    )
}

/**
 * Unifies manual and smart auto-download queues, offline library management, batch deletion,
 * and Android 11+ All Files Access permission transitions in a pure-JVM workflow.
 */
class OfflineLibraryWorkflow(
    private val downloader: DownloadExecutionPort,
    private val storage: OfflineLibraryStoragePort,
    private val host: OfflineLibraryHostPort,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Unconfined
) {
    private val workflowJob = SupervisorJob(scope.coroutineContext[Job])
    private val workflowScope = CoroutineScope(scope.coroutineContext + workflowJob + mainDispatcher)
    private var showOfflineFilesJob: Job? = null
    private var activeLyricsDownloadJob: Job? = null
    private var isSmartDownloadDialogShowing: Boolean = false
    private var pendingSmartDownloadCandidate: AutoDownloadCandidate? = null
    private val inFlightSmartDownloadCheckKeys = mutableSetOf<String>()
    private var pendingAllFilesAccessReturn: Boolean = false
    private var reopenOfflineDialogAfterAllFilesAccess: Boolean = false
    private var destroyed: Boolean = false

    fun startDownloadProcess(forceDownload: Boolean = false) {
        if (destroyed) return
        if (!storage.hasStoragePermission()) {
            storage.requestStoragePermission()
            return
        }

        val captured = downloader.captureCurrentOnlineSong()
        if (captured == null) {
            host.showToast("Putar lagu dulu, lalu tekan Unduh")
            return
        }

        enqueueDownload(
            DownloadRequest(
                videoId = captured.videoId,
                title = captured.title,
                artist = captured.artist,
                forceDownload = forceDownload,
                isAutomatic = false
            )
        )
    }

    fun handleSmartAutoDownloadCandidate(
        candidate: AutoDownloadCandidate,
        mode: SmartAutoDownloadMode
    ) {
        if (destroyed || !host.isUiActive() || mode == SmartAutoDownloadMode.OFF) {
            return
        }
        if (!inFlightSmartDownloadCheckKeys.add(candidate.trackKey)) {
            return
        }

        downloader.checkDuplicateAsync(candidate.title, candidate.artist) { alreadyDownloaded ->
            inFlightSmartDownloadCheckKeys.remove(candidate.trackKey)
            if (destroyed || alreadyDownloaded || !host.isUiActive()) {
                return@checkDuplicateAsync
            }

            if (mode == SmartAutoDownloadMode.AUTO && storage.hasStoragePermission()) {
                host.markAutoDownloadPromptShown(candidate.trackKey)
                enqueueDownload(
                    DownloadRequest(
                        videoId = candidate.videoId,
                        title = candidate.title,
                        artist = candidate.artist,
                        forceDownload = false,
                        isAutomatic = true,
                        smartCandidate = candidate
                    )
                )
            } else {
                if (isSmartDownloadDialogShowing) return@checkDuplicateAsync
                isSmartDownloadDialogShowing = true
                host.markAutoDownloadPromptShown(candidate.trackKey)
                host.showSmartAutoDownloadDialog(
                    title = candidate.title,
                    artist = candidate.artist,
                    playCount = candidate.playCount,
                    onDownloadNow = {
                        enqueueDownload(
                            DownloadRequest(
                                videoId = candidate.videoId,
                                title = candidate.title,
                                artist = candidate.artist,
                                forceDownload = false,
                                isAutomatic = false,
                                smartCandidate = candidate
                            )
                        )
                    },
                    onLater = {},
                    onNeverForTrack = {
                        host.dismissAutoDownloadForTrack(candidate.trackKey)
                        host.showToast("Pengingat unduhan dimatikan untuk lagu ini")
                    },
                    onDismissed = { isSmartDownloadDialogShowing = false }
                )
            }
        }
    }

    fun showOfflineFiles() {
        if (destroyed) return
        showOfflineFilesJob?.cancel()
        showOfflineFilesJob = workflowScope.launch {
            val (files, storagePath, lyricsAvailability) = withContext(ioDispatcher) {
                val scanned = storage.getOfflineAudioFiles()
                val path = storage.getDownloadDirPath()
                val lyricsMap = scanned.associate { it.absolutePath to storage.hasLocalLyrics(it) }
                Triple(scanned, path, lyricsMap)
            }
            if (destroyed || host.isCoordinatorDestroyed()) return@launch
            host.updateOfflinePlaylist(files)

            host.showOfflineFilesDialog(
                files = files,
                storagePath = storagePath,
                hasLyricsPredicate = { file -> lyricsAvailability[file.absolutePath] ?: false },
                onSelectFileIndex = { which -> showFileActions(which, files) },
                onBatchDeleteClicked = {
                    host.showBatchDeleteDialog(
                        files = files,
                        hasLyricsPredicate = { file -> lyricsAvailability[file.absolutePath] ?: false },
                        onConfirmBatchDelete = { selectedFiles -> performBatchDelete(selectedFiles) }
                    )
                },
                onOpenFolder = { storage.openDownloadFolder() },
                onRequestAllFilesAccess = if (shouldOfferAllFilesAccess()) {
                    { launchAllFilesAccessSettings(reopenOfflineOnReturn = true) }
                } else {
                    null
                }
            )
        }
    }

    fun shouldOfferAllFilesAccess(): Boolean =
        !storage.hasAllFilesAccess() && storage.canRequestAllFilesAccess()

    fun refreshAllFilesAccessOption() {
        host.setShowAllFilesAccessOption(shouldOfferAllFilesAccess())
    }

    fun launchAllFilesAccessSettings(reopenOfflineOnReturn: Boolean) {
        if (destroyed) return
        val opened = storage.requestAllFilesAccess()
        if (opened) {
            pendingAllFilesAccessReturn = true
            reopenOfflineDialogAfterAllFilesAccess = reopenOfflineOnReturn
        } else {
            host.showToast("Pengaturan Akses Semua File tidak tersedia di perangkat ini")
        }
    }

    fun onActivityResumed() {
        if (destroyed) return
        refreshAllFilesAccessOption()
        if (pendingAllFilesAccessReturn) {
            pendingAllFilesAccessReturn = false
            val shouldReopenOffline = reopenOfflineDialogAfterAllFilesAccess
            reopenOfflineDialogAfterAllFilesAccess = false
            if (storage.hasAllFilesAccess()) {
                workflowScope.launch {
                    val files = withContext(ioDispatcher) {
                        storage.getOfflineAudioFiles()
                    }
                    if (destroyed || host.isCoordinatorDestroyed()) return@launch
                    host.updateOfflinePlaylist(files)
                    storage.cleanupStrayThumbnailsAsync()
                    host.showToast("Akses semua file aktif — daftar lagu offline diperbarui.")
                    if (shouldReopenOffline) {
                        showOfflineFiles()
                    }
                }
            }
        }
    }

    fun onStoragePermissionResult(granted: Boolean) {
        if (destroyed) return
        if (granted) {
            val pending = pendingSmartDownloadCandidate
            pendingSmartDownloadCandidate = null
            if (pending != null) {
                enqueueDownload(
                    DownloadRequest(
                        videoId = pending.videoId,
                        title = pending.title,
                        artist = pending.artist,
                        forceDownload = false,
                        isAutomatic = false,
                        smartCandidate = pending
                    )
                )
            } else {
                startDownloadProcess()
            }
        } else {
            pendingSmartDownloadCandidate = null
            host.showToast("Izin penyimpanan ditolak")
        }
    }

    fun isPermissionDeniedError(error: String): Boolean {
        val lower = error.lowercase(Locale.US)
        return lower.contains("permission denied") ||
            lower.contains("eacces") ||
            lower.contains("operation not permitted")
    }

    fun destroy() {
        destroyed = true
        showOfflineFilesJob = null
        activeLyricsDownloadJob?.cancel()
        activeLyricsDownloadJob = null
        workflowJob.cancel()
        pendingSmartDownloadCandidate = null
        inFlightSmartDownloadCheckKeys.clear()
        isSmartDownloadDialogShowing = false
        pendingAllFilesAccessReturn = false
        reopenOfflineDialogAfterAllFilesAccess = false
    }

    private fun refreshOfflinePlaylistAsync() {
        if (destroyed || host.isCoordinatorDestroyed()) return
        workflowScope.launch {
            val files = withContext(ioDispatcher) {
                storage.getOfflineAudioFiles()
            }
            if (!destroyed && !host.isCoordinatorDestroyed()) {
                host.updateOfflinePlaylist(files)
            }
        }
    }

    private fun enqueueDownload(request: DownloadRequest) {
        if (!storage.hasStoragePermission()) {
            if (request.smartCandidate != null) {
                pendingSmartDownloadCandidate = request.smartCandidate
            }
            storage.requestStoragePermission()
            return
        }

        downloader.downloadSong(
            videoId = request.videoId,
            title = request.title,
            artist = request.artist,
            forceDownload = request.forceDownload,
            onStart = { displayTitle ->
                if (!destroyed && host.isUiActive()) {
                    val msg = if (request.isAutomatic) {
                        "Smart Auto-Download: mulai mengunduh $displayTitle"
                    } else {
                        "Mulai mengunduh: $displayTitle"
                    }
                    host.showToast(msg)
                }
            },
            onQueued = { displayTitle, queuePosition ->
                if (!destroyed && host.isUiActive()) {
                    host.showToast("Ditambahkan ke antrean (#$queuePosition): $displayTitle")
                }
            },
            onDuplicateFound = { existingFile ->
                if (!destroyed && !request.isAutomatic && host.isUiActive()) {
                    host.showDuplicateConfirmDialog(
                        existingFile = existingFile,
                        onRedownload = {
                            enqueueDownload(
                                request.copy(
                                    forceDownload = true,
                                    isAutomatic = false
                                )
                            )
                        },
                        onPlayOffline = {
                            host.playOfflineFile(existingFile)
                        }
                    )
                }
            },
            onSuccess = { displayTitle ->
                if (!destroyed && host.isUiActive()) {
                    host.showToast("Selesai unduh: $displayTitle", longDuration = true)
                }
                refreshOfflinePlaylistAsync()
            },
            onPartialSuccess = { _, savedFileName, warning ->
                if (!destroyed && host.isUiActive()) {
                    host.showToast(
                        "Lagu & lirik tersimpan ($savedFileName), namun konversi MP3 gagal: $warning",
                        longDuration = true
                    )
                }
                refreshOfflinePlaylistAsync()
            },
            onError = { _, error ->
                if (!destroyed && !request.isAutomatic && host.isUiActive()) {
                    showDownloadError(error)
                }
            }
        )
    }

    private fun showDownloadError(error: String) {
        if (isPermissionDeniedError(error) && shouldOfferAllFilesAccess()) {
            host.showAllFilesAccessPromptDialog(
                reason = ALL_FILES_OVERWRITE_REASON,
                onOpenSettings = { launchAllFilesAccessSettings(reopenOfflineOnReturn = false) }
            )
        } else {
            host.showToast(error, longDuration = true)
        }
    }

    private fun showFileActions(index: Int, files: List<File>) {
        if (destroyed || index !in files.indices) return
        val file = files[index]
        workflowScope.launch {
            val hasLyrics = withContext(ioDispatcher) { storage.hasLocalLyrics(file) }
            if (destroyed || host.isCoordinatorDestroyed()) return@launch

            host.showFileActionDialog(
                file = file,
                hasLyrics = hasLyrics,
                onPlay = {
                    host.playOfflineAtIndex(index, files)
                    host.showToast("Memutar: ${file.name}")
                },
                onOpenWith = { storage.openFileWithExternalApp(file) },
                onShare = { storage.shareFile(file) },
                onDownloadLyrics = {
                    if (host.isUiActive()) {
                        host.showToast("Mencari lirik untuk ${file.nameWithoutExtension}...")
                    }
                    activeLyricsDownloadJob?.cancel()
                    activeLyricsDownloadJob = storage.fetchAndSaveLyricsForFile(file) { result ->
                        if (destroyed || !host.isUiActive()) {
                            return@fetchAndSaveLyricsForFile
                        }
                        if (result != null && result.rawLrc.isNotBlank()) {
                            host.onLocalLyricsSaved(file)
                            val statusMsg = if (result.isSynced) {
                                "Lirik karaoke (.lrc) tersimpan di YTMusic2/Lyrics"
                            } else {
                                "Lirik teks tersimpan di YTMusic2/Lyrics"
                            }
                            host.showToast(statusMsg)
                        } else {
                            host.showToast("Lirik tidak ditemukan di LRCLIB")
                        }
                    }
                },
                onDeleteLyricsOnly = {
                    workflowScope.launch {
                        val deleted = withContext(ioDispatcher) { storage.deleteLocalLyrics(file) }
                        if (destroyed) return@launch
                        if (deleted) {
                            host.onLocalLyricsDeleted(file)
                            host.showToast("File lirik (.lrc) dihapus")
                        } else {
                            host.showToast("File lirik tidak ditemukan")
                        }
                    }
                },
                onDelete = { confirmDelete(file) }
            )
        }
    }

    private fun confirmDelete(file: File) {
        host.showDeleteConfirmDialog(file) {
            if (destroyed) return@showDeleteConfirmDialog
            if (host.activeOfflineFilePath() == file.absolutePath) {
                host.stopOfflinePlayback()
            }
            workflowScope.launch {
                val deleted = withContext(ioDispatcher) {
                    val songDeleted = storage.deleteSongAndCompanions(file)
                    if (songDeleted) {
                        storage.deleteLocalLyrics(file)
                    }
                    songDeleted
                }
                if (destroyed) return@launch
                if (deleted) {
                    host.showToast("Lagu & file pendamping dihapus")
                    showOfflineFiles()
                } else if (shouldOfferAllFilesAccess()) {
                    host.showAllFilesAccessPromptDialog(
                        reason = "File '${file.name}' tidak dapat dihapus karena berasal dari instalasi sebelumnya atau aplikasi lain. Aktifkan Akses Semua File untuk mengelolanya.",
                        onOpenSettings = { launchAllFilesAccessSettings(reopenOfflineOnReturn = true) }
                    )
                } else {
                    host.showToast("Gagal menghapus file")
                }
            }
        }
    }

    private fun performBatchDelete(selectedFiles: List<File>) {
        if (destroyed || selectedFiles.isEmpty()) return

        val activePath = host.activeOfflineFilePath()
        if (activePath != null && selectedFiles.any { it.absolutePath == activePath }) {
            host.stopOfflinePlayback()
        }

        workflowScope.launch {
            val (deletedCount, remainingFiles) = withContext(ioDispatcher) {
                var count = 0
                for (file in selectedFiles) {
                    if (storage.deleteSongAndCompanions(file)) {
                        storage.deleteLocalLyrics(file)
                        count++
                    }
                }
                count to storage.getOfflineAudioFiles()
            }
            if (destroyed) return@launch
            host.updateOfflinePlaylist(remainingFiles)

            if (deletedCount > 0) {
                host.showToast("Berhasil menghapus $deletedCount lagu beserta atributnya")
            } else if (shouldOfferAllFilesAccess()) {
                host.showAllFilesAccessPromptDialog(
                    reason = ALL_FILES_BATCH_DELETE_REASON,
                    onOpenSettings = { launchAllFilesAccessSettings(reopenOfflineOnReturn = true) }
                )
            } else {
                host.showToast("Gagal menghapus file terpilih")
            }

            if (remainingFiles.isNotEmpty()) {
                showOfflineFiles()
            }
        }
    }

    companion object {
        const val ALL_FILES_OVERWRITE_REASON =
            "File lama dengan nama yang sama di folder Download/YTMusic2 dimiliki instalasi sebelumnya. Aktifkan Akses Semua File untuk menimpanya."
        const val ALL_FILES_BATCH_DELETE_REASON =
            "Sebagian file lama tidak dapat dihapus tanpa izin Akses Semua File pada Android 11+. Aktifkan izin di Pengaturan lalu coba lagi."
    }
}
