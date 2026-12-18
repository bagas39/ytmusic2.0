package com.bagas39.ytmusic2.downloader

import com.bagas39.ytmusic2.lyrics.LyricLine
import com.bagas39.ytmusic2.lyrics.LyricsResult
import com.bagas39.ytmusic2.stats.AutoDownloadCandidate
import com.bagas39.ytmusic2.stats.SmartAutoDownloadMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

class OfflineLibraryWorkflowTest {

    private data class RecordedDownloadCall(
        val videoId: String,
        val title: String,
        val artist: String,
        val forceDownload: Boolean,
        val onStart: (String) -> Unit,
        val onQueued: (String, Int) -> Unit,
        val onDuplicateFound: (File) -> Unit,
        val onSuccess: (String) -> Unit,
        val onPartialSuccess: (String, String, String) -> Unit,
        val onError: (String, String) -> Unit
    )

    private class FakeDownloadPort : DownloadExecutionPort {
        var capturedSong: CapturedOnlineSong? = CapturedOnlineSong("vid123", "Monokrom", "Tulus")
        var autoDispatchDupCheck = true
        var dupResult = false
        val dupCheckCalls = mutableListOf<Triple<String, String, (Boolean) -> Unit>>()
        val downloadCalls = mutableListOf<RecordedDownloadCall>()

        override fun captureCurrentOnlineSong(): CapturedOnlineSong? = capturedSong

        override fun checkDuplicateAsync(
            title: String,
            artist: String,
            onResult: (alreadyDownloaded: Boolean) -> Unit
        ) {
            dupCheckCalls.add(Triple(title, artist, onResult))
            if (autoDispatchDupCheck) {
                onResult(dupResult)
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
            downloadCalls.add(
                RecordedDownloadCall(
                    videoId = videoId,
                    title = title,
                    artist = artist,
                    forceDownload = forceDownload,
                    onStart = onStart,
                    onQueued = onQueued,
                    onDuplicateFound = onDuplicateFound,
                    onSuccess = onSuccess,
                    onPartialSuccess = onPartialSuccess,
                    onError = onError
                )
            )
        }
    }

    private class FakeStoragePort : OfflineLibraryStoragePort {
        var offlineFiles = listOf<File>()
        val localLyricsPaths = mutableSetOf<String>()
        val deletablePaths = mutableSetOf<String>()
        var storagePermission = true
        var allFilesAccess = true
        var canRequestAllFiles = false
        var requestAllFilesResult = true
        var nextLyricsFetchResult: LyricsResult? = null
        var autoDispatchLyricsFetch = true
        val lyricsFetchJobs = mutableListOf<CompletableJob>()

        var requestStoragePermissionCount = 0
        var requestAllFilesCount = 0
        var cleanupThumbnailsCount = 0
        var openFolderCount = 0
        val deletedSongs = mutableListOf<File>()
        val deletedLyrics = mutableListOf<File>()
        val openedExternal = mutableListOf<File>()
        val sharedFiles = mutableListOf<File>()

        override fun getOfflineAudioFiles(): List<File> = offlineFiles
        override fun getDownloadDirPath(): String = "/storage/emulated/0/Download/YTMusic2/Downloads"
        override fun hasLocalLyrics(file: File): Boolean = file.absolutePath in localLyricsPaths

        override fun fetchAndSaveLyricsForFile(file: File, onResult: (LyricsResult?) -> Unit): Job {
            val job = Job()
            lyricsFetchJobs.add(job)
            if (autoDispatchLyricsFetch) {
                if (nextLyricsFetchResult != null) {
                    localLyricsPaths.add(file.absolutePath)
                }
                onResult(nextLyricsFetchResult)
                job.complete()
            }
            return job
        }

        override fun deleteSongAndCompanions(file: File): Boolean {
            if (file.absolutePath in deletablePaths) {
                deletedSongs.add(file)
                offlineFiles = offlineFiles.filterNot { it.absolutePath == file.absolutePath }
                return true
            }
            return false
        }

        override fun deleteLocalLyrics(file: File): Boolean {
            val removed = localLyricsPaths.remove(file.absolutePath)
            if (removed) deletedLyrics.add(file)
            return removed
        }

        override fun cleanupStrayThumbnailsAsync() { cleanupThumbnailsCount++ }
        override fun openDownloadFolder() { openFolderCount++ }
        override fun openFileWithExternalApp(file: File) { openedExternal.add(file) }
        override fun shareFile(file: File) { sharedFiles.add(file) }
        override fun hasStoragePermission(): Boolean = storagePermission
        override fun requestStoragePermission() { requestStoragePermissionCount++ }
        override fun hasAllFilesAccess(): Boolean = allFilesAccess
        override fun canRequestAllFilesAccess(): Boolean = canRequestAllFiles
        override fun requestAllFilesAccess(): Boolean {
            requestAllFilesCount++
            return requestAllFilesResult
        }
    }

    private class FakeHostPort : OfflineLibraryHostPort {
        var uiActive = true
        var destroyed = false
        var activeFilePath: String? = null
        var stopPlaybackCount = 0

        val playlistsUpdated = mutableListOf<List<File>>()
        val playedFiles = mutableListOf<File>()
        val playedIndices = mutableListOf<Int>()
        val lyricsSavedFiles = mutableListOf<File>()
        val lyricsDeletedFiles = mutableListOf<File>()
        val promptsShown = mutableListOf<String>()
        val dismissedTracks = mutableListOf<String>()
        val allFilesOptionStates = mutableListOf<Boolean>()
        val toasts = mutableListOf<Pair<String, Boolean>>()
        val duplicateDialogs = mutableListOf<Triple<File, () -> Unit, () -> Unit>>()
        val allFilesDialogs = mutableListOf<Pair<String, () -> Unit>>()

        var offlineDialogCount = 0
        var lastOfflineOnSelect: ((Int) -> Unit)? = null
        var lastOfflineOnBatchDelete: (() -> Unit)? = null
        var lastOfflineOnRequestAllFiles: (() -> Unit)? = null
        var lastBatchDeleteConfirm: ((List<File>) -> Unit)? = null
        var lastFileActions: FakeFileActions? = null
        var lastDeleteConfirm: (() -> Unit)? = null
        var lastSmartDialog: FakeSmartDialog? = null

        data class FakeFileActions(
            val file: File,
            val hasLyrics: Boolean,
            val onPlay: () -> Unit,
            val onOpenWith: () -> Unit,
            val onShare: () -> Unit,
            val onDownloadLyrics: () -> Unit,
            val onDeleteLyricsOnly: () -> Unit,
            val onDelete: () -> Unit
        )

        data class FakeSmartDialog(
            val title: String,
            val artist: String,
            val playCount: Int,
            val onDownloadNow: () -> Unit,
            val onLater: () -> Unit,
            val onNeverForTrack: () -> Unit,
            val onDismissed: () -> Unit
        )

        override fun isUiActive(): Boolean = uiActive
        override fun isCoordinatorDestroyed(): Boolean = destroyed
        override fun activeOfflineFilePath(): String? = activeFilePath
        override fun stopOfflinePlayback() { stopPlaybackCount++; activeFilePath = null }
        override fun updateOfflinePlaylist(files: List<File>) { playlistsUpdated.add(files) }
        override fun playOfflineFile(file: File) { playedFiles.add(file) }
        override fun playOfflineAtIndex(index: Int, files: List<File>) { playedIndices.add(index) }
        override fun onLocalLyricsSaved(file: File) { lyricsSavedFiles.add(file) }
        override fun onLocalLyricsDeleted(file: File) { lyricsDeletedFiles.add(file) }
        override fun markAutoDownloadPromptShown(trackKey: String) { promptsShown.add(trackKey) }
        override fun dismissAutoDownloadForTrack(trackKey: String) { dismissedTracks.add(trackKey) }
        override fun setShowAllFilesAccessOption(show: Boolean) { allFilesOptionStates.add(show) }
        override fun showToast(message: String, longDuration: Boolean) { toasts.add(message to longDuration) }

        override fun showDuplicateConfirmDialog(existingFile: File, onRedownload: () -> Unit, onPlayOffline: () -> Unit) {
            duplicateDialogs.add(Triple(existingFile, onRedownload, onPlayOffline))
        }

        override fun showAllFilesAccessPromptDialog(reason: String, onOpenSettings: () -> Unit) {
            allFilesDialogs.add(reason to onOpenSettings)
        }

        override fun showOfflineFilesDialog(
            files: List<File>,
            storagePath: String,
            hasLyricsPredicate: (File) -> Boolean,
            onSelectFileIndex: (Int) -> Unit,
            onBatchDeleteClicked: () -> Unit,
            onOpenFolder: () -> Unit,
            onRequestAllFilesAccess: (() -> Unit)?
        ) {
            offlineDialogCount++
            lastOfflineOnSelect = onSelectFileIndex
            lastOfflineOnBatchDelete = onBatchDeleteClicked
            lastOfflineOnRequestAllFiles = onRequestAllFilesAccess
        }

        override fun showBatchDeleteDialog(
            files: List<File>,
            hasLyricsPredicate: (File) -> Boolean,
            onConfirmBatchDelete: (List<File>) -> Unit
        ) {
            lastBatchDeleteConfirm = onConfirmBatchDelete
        }

        override fun showFileActionDialog(
            file: File,
            hasLyrics: Boolean,
            onPlay: () -> Unit,
            onOpenWith: () -> Unit,
            onShare: () -> Unit,
            onDownloadLyrics: () -> Unit,
            onDeleteLyricsOnly: () -> Unit,
            onDelete: () -> Unit
        ) {
            lastFileActions = FakeFileActions(file, hasLyrics, onPlay, onOpenWith, onShare, onDownloadLyrics, onDeleteLyricsOnly, onDelete)
        }

        override fun showDeleteConfirmDialog(file: File, onConfirmDelete: () -> Unit) {
            lastDeleteConfirm = onConfirmDelete
        }

        override fun showSmartAutoDownloadDialog(
            title: String,
            artist: String,
            playCount: Int,
            onDownloadNow: () -> Unit,
            onLater: () -> Unit,
            onNeverForTrack: () -> Unit,
            onDismissed: () -> Unit
        ) {
            lastSmartDialog = FakeSmartDialog(title, artist, playCount, onDownloadNow, onLater, onNeverForTrack, onDismissed)
        }
    }

    private fun createWorkflow(): Triple<OfflineLibraryWorkflow, FakeDownloadPort, Pair<FakeStoragePort, FakeHostPort>> {
        val downloader = FakeDownloadPort()
        val storage = FakeStoragePort()
        val host = FakeHostPort()
        return Triple(OfflineLibraryWorkflow(downloader, storage, host), downloader, storage to host)
    }

    private fun candidate(key: String = "tulus::monokrom") = AutoDownloadCandidate(
        trackKey = key,
        videoId = "vidABC",
        title = "Monokrom",
        artist = "Tulus",
        playCount = 4
    )

    @Test
    fun startDownloadProcess_missingStoragePermission_requestsPermissionWithoutCapturing() {
        val (workflow, downloader, pair) = createWorkflow()
        val (storage, _) = pair
        storage.storagePermission = false

        workflow.startDownloadProcess()

        assertEquals(1, storage.requestStoragePermissionCount)
        assertTrue(downloader.downloadCalls.isEmpty())
    }

    @Test
    fun startDownloadProcess_noActiveVideoId_showsPromptToast() {
        val (workflow, downloader, pair) = createWorkflow()
        val (_, host) = pair
        downloader.capturedSong = null

        workflow.startDownloadProcess()

        assertTrue(downloader.downloadCalls.isEmpty())
        assertEquals("Putar lagu dulu, lalu tekan Unduh" to false, host.toasts.single())
    }

    @Test
    fun startDownloadProcess_duplicateFound_redownloadUsesCapturedSongAndPlayOfflinePlaysExisting() {
        val (workflow, downloader, pair) = createWorkflow()
        val (_, host) = pair
        val existing = File("offline/Tulus - Monokrom.mp3")

        workflow.startDownloadProcess()
        downloader.downloadCalls.single().onDuplicateFound(existing)
        assertEquals(1, host.duplicateDialogs.size)

        // Ganti lagu yang sedang diputar -> redownload harus tetap pakai lagu yang ter-capture awal
        downloader.capturedSong = CapturedOnlineSong("vid999", "Lagu Baru", "Artis Baru")
        host.duplicateDialogs.single().second.invoke()
        assertEquals(2, downloader.downloadCalls.size)
        assertEquals("vid123", downloader.downloadCalls[1].videoId)
        assertTrue(downloader.downloadCalls[1].forceDownload)

        // Klik putar versi offline
        host.duplicateDialogs.single().third.invoke()
        assertEquals(listOf(existing), host.playedFiles)
    }

    @Test
    fun startDownloadProcess_permissionDeniedErrorWithAllFilesAvailable_offersAllFilesAccessDialog() {
        val (workflow, downloader, pair) = createWorkflow()
        val (storage, host) = pair
        storage.allFilesAccess = false
        storage.canRequestAllFiles = true

        workflow.startDownloadProcess()
        downloader.downloadCalls.single().onError("Monokrom", "EACCES (Permission denied)")

        assertEquals(1, host.allFilesDialogs.size)
        assertEquals(OfflineLibraryWorkflow.ALL_FILES_OVERWRITE_REASON, host.allFilesDialogs.single().first)

        // Membuka settings mengaktifkan pendingAllFilesAccessReturn tanpa membuka ulang dialog offline
        host.allFilesDialogs.single().second.invoke()
        assertEquals(1, storage.requestAllFilesCount)
        storage.allFilesAccess = true
        workflow.onActivityResumed()
        assertEquals(0, host.offlineDialogCount)
    }

    @Test
    fun startDownloadProcess_genericError_showsLongToast() {
        val (workflow, downloader, pair) = createWorkflow()
        val (_, host) = pair

        workflow.startDownloadProcess()
        downloader.downloadCalls.single().onError("Monokrom", "Network timeout")

        assertEquals("Network timeout" to true, host.toasts.single())
    }

    @Test
    fun startDownloadProcess_successAndPartialSuccess_refreshOfflinePlaylist() {
        val (workflow, downloader, pair) = createWorkflow()
        val (storage, host) = pair
        val songFile = File("offline/Monokrom.mp3")
        storage.offlineFiles = listOf(songFile)

        workflow.startDownloadProcess()
        val call = downloader.downloadCalls.single()
        call.onStart("Monokrom")
        call.onQueued("Monokrom", 2)
        call.onSuccess("Monokrom")
        call.onPartialSuccess("Monokrom", "Monokrom.m4a", "ffmpeg warning")

        assertEquals(2, host.playlistsUpdated.size)
        assertEquals(listOf(songFile), host.playlistsUpdated[0])
        assertTrue(host.toasts.any { it.first.contains("Selesai unduh: Monokrom") && it.second })
        assertTrue(host.toasts.any { it.first.contains("Monokrom.m4a") && it.second })
    }

    @Test
    fun smartAutoDownload_alreadyDownloaded_skipsDialogAndDownloadUsingUnifiedArtistTitleCheck() {
        val (workflow, downloader, pair) = createWorkflow()
        val (_, host) = pair
        downloader.dupResult = true

        workflow.handleSmartAutoDownloadCandidate(candidate(), SmartAutoDownloadMode.SUGGEST)

        assertEquals(1, downloader.dupCheckCalls.size)
        assertEquals("Monokrom", downloader.dupCheckCalls.single().first)
        assertEquals("Tulus", downloader.dupCheckCalls.single().second)
        assertNull(host.lastSmartDialog)
        assertTrue(downloader.downloadCalls.isEmpty())
    }

    @Test
    fun smartAutoDownload_deduplicatesInFlightCheckKeysUntilResolved() {
        val (workflow, downloader, pair) = createWorkflow()
        val (_, host) = pair
        downloader.autoDispatchDupCheck = false

        workflow.handleSmartAutoDownloadCandidate(candidate(), SmartAutoDownloadMode.SUGGEST)
        workflow.handleSmartAutoDownloadCandidate(candidate(), SmartAutoDownloadMode.SUGGEST)
        assertEquals(1, downloader.dupCheckCalls.size)

        downloader.dupCheckCalls.single().third.invoke(true)
        assertNull(host.lastSmartDialog)

        // Setelah selesai, kandidat yang sama bisa dicek lagi
        workflow.handleSmartAutoDownloadCandidate(candidate(), SmartAutoDownloadMode.SUGGEST)
        assertEquals(2, downloader.dupCheckCalls.size)
    }

    @Test
    fun smartAutoDownload_autoModeWithPermission_enqueuesSilentlyAndSuppressesDuplicateAndErrorDialogs() {
        val (workflow, downloader, pair) = createWorkflow()
        val (_, host) = pair

        workflow.handleSmartAutoDownloadCandidate(candidate(), SmartAutoDownloadMode.AUTO)

        assertEquals(listOf("tulus::monokrom"), host.promptsShown)
        val call = downloader.downloadCalls.single()
        call.onStart("Monokrom")
        call.onDuplicateFound(File("offline/Monokrom.mp3"))
        call.onError("Monokrom", "Gagal")

        assertTrue(host.duplicateDialogs.isEmpty())
        assertEquals(1, host.toasts.size)
        assertEquals("Smart Auto-Download: mulai mengunduh Monokrom", host.toasts.single().first)
    }

    @Test
    fun smartAutoDownload_suggestMode_showsDialogAndNeverOptionDismissesTrack() {
        val (workflow, downloader, pair) = createWorkflow()
        val (_, host) = pair

        workflow.handleSmartAutoDownloadCandidate(candidate(), SmartAutoDownloadMode.SUGGEST)
        val dialog = host.lastSmartDialog
        assertNotNull(dialog)

        // Abaikan dialog kedua saat dialog pertama masih terbuka
        workflow.handleSmartAutoDownloadCandidate(candidate("other::key"), SmartAutoDownloadMode.SUGGEST)
        assertEquals(1, host.promptsShown.size)

        dialog!!.onNeverForTrack()
        dialog.onDismissed()
        assertEquals(listOf("tulus::monokrom"), host.dismissedTracks)

        // Setelah dismiss, kandidat berikutnya bisa tampil lagi
        workflow.handleSmartAutoDownloadCandidate(candidate("other::key"), SmartAutoDownloadMode.SUGGEST)
        assertEquals(2, host.promptsShown.size)
        assertTrue(downloader.downloadCalls.isEmpty())
    }

    @Test
    fun smartAutoDownload_missingStoragePermission_storesPendingAndResumesOnPermissionGranted() {
        val (workflow, downloader, pair) = createWorkflow()
        val (storage, host) = pair
        storage.storagePermission = false

        // AUTO tanpa izin jatuh ke dialog saran -> user klik Download Sekarang -> simpan pending & minta izin
        workflow.handleSmartAutoDownloadCandidate(candidate(), SmartAutoDownloadMode.AUTO)
        host.lastSmartDialog!!.onDownloadNow()
        assertEquals(1, storage.requestStoragePermissionCount)
        assertTrue(downloader.downloadCalls.isEmpty())

        storage.storagePermission = true
        workflow.onStoragePermissionResult(granted = true)
        assertEquals(1, downloader.downloadCalls.size)
        assertEquals("vidABC", downloader.downloadCalls.single().videoId)
    }

    @Test
    fun storagePermissionResult_grantedWithoutPendingCandidate_startsManualDownloadAndDeniedClearsPending() {
        val (workflow, downloader, pair) = createWorkflow()
        val (storage, host) = pair

        workflow.onStoragePermissionResult(granted = true)
        assertEquals(1, downloader.downloadCalls.size)
        assertEquals("vid123", downloader.downloadCalls.single().videoId)

        storage.storagePermission = false
        workflow.handleSmartAutoDownloadCandidate(candidate(), SmartAutoDownloadMode.SUGGEST)
        host.lastSmartDialog!!.onDownloadNow()
        workflow.onStoragePermissionResult(granted = false)
        assertEquals("Izin penyimpanan ditolak" to false, host.toasts.last())

        storage.storagePermission = true
        workflow.onStoragePermissionResult(granted = true)
        assertEquals("vid123", downloader.downloadCalls.last().videoId)
    }

    @Test
    fun allFilesAccessReturn_whenGranted_refreshesPlaylistCleansThumbnailsAndReopensOfflineDialogIfRequested() {
        val (workflow, _, pair) = createWorkflow()
        val (storage, host) = pair
        storage.allFilesAccess = false
        storage.canRequestAllFiles = true

        workflow.refreshAllFilesAccessOption()
        workflow.showOfflineFiles()
        assertEquals(1, host.offlineDialogCount)
        assertNotNull(host.lastOfflineOnRequestAllFiles)

        host.lastOfflineOnRequestAllFiles!!.invoke()
        storage.allFilesAccess = true
        workflow.onActivityResumed()

        assertEquals(1, storage.cleanupThumbnailsCount)
        assertEquals(2, host.offlineDialogCount)
        assertEquals(listOf(true, false), host.allFilesOptionStates)
        assertTrue(host.toasts.any { it.first.contains("Akses semua file aktif") })
    }

    @Test
    fun allFilesAccessSettingsUnavailable_showsFallbackToastWithoutSettingPending() {
        val (workflow, _, pair) = createWorkflow()
        val (storage, host) = pair
        storage.requestAllFilesResult = false

        workflow.launchAllFilesAccessSettings(reopenOfflineOnReturn = true)
        storage.allFilesAccess = true
        workflow.onActivityResumed()

        assertEquals("Pengaturan Akses Semua File tidak tersedia di perangkat ini", host.toasts.single().first)
        assertEquals(0, storage.cleanupThumbnailsCount)
        assertEquals(0, host.offlineDialogCount)
    }

    @Test
    fun confirmDelete_activeTrackStopsPlaybackDeletesCompanionsAndOffersAllFilesOnFailure() {
        val (workflow, _, pair) = createWorkflow()
        val (storage, host) = pair
        val trackA = File("offline/A.mp3")
        val trackB = File("offline/B.mp3")
        storage.offlineFiles = listOf(trackA, trackB)
        storage.deletablePaths.add(trackA.absolutePath)
        storage.localLyricsPaths.add(trackA.absolutePath)
        host.activeFilePath = trackA.absolutePath

        workflow.showOfflineFiles()
        host.lastOfflineOnSelect!!.invoke(0)
        host.lastFileActions!!.onDelete()
        host.lastDeleteConfirm!!.invoke()

        assertEquals(1, host.stopPlaybackCount)
        assertEquals(listOf(trackA), storage.deletedSongs)
        assertEquals(listOf(trackA), storage.deletedLyrics)
        assertEquals(2, host.offlineDialogCount)

        // Track B gagal dihapus pada Android 11+ tanpa All Files Access -> tawarkan dialog izin
        storage.allFilesAccess = false
        storage.canRequestAllFiles = true
        host.lastOfflineOnSelect!!.invoke(0)
        host.lastFileActions!!.onDelete()
        host.lastDeleteConfirm!!.invoke()
        assertEquals(1, host.allFilesDialogs.size)
    }

    @Test
    fun performBatchDelete_stopsActiveTrackDeletesSelectedRefreshesPlaylistAndOffersAllFilesWhenZeroDeleted() {
        val (workflow, _, pair) = createWorkflow()
        val (storage, host) = pair
        val trackA = File("offline/A.mp3")
        val trackB = File("offline/B.mp3")
        storage.offlineFiles = listOf(trackA, trackB)
        host.activeFilePath = trackB.absolutePath

        // Skenario 1: semua gagal dihapus & All Files Access tersedia -> tawarkan dialog + tetap buka ulang daftar
        storage.allFilesAccess = false
        storage.canRequestAllFiles = true
        workflow.showOfflineFiles()
        host.lastOfflineOnBatchDelete!!.invoke()
        host.lastBatchDeleteConfirm!!.invoke(listOf(trackA, trackB))

        assertEquals(1, host.stopPlaybackCount)
        assertEquals(OfflineLibraryWorkflow.ALL_FILES_BATCH_DELETE_REASON, host.allFilesDialogs.single().first)
        assertEquals(2, host.offlineDialogCount)

        // Skenario 2: berhasil hapus sebagian -> tampilkan jumlah terhapus dan perbarui playlist
        storage.deletablePaths.add(trackA.absolutePath)
        storage.localLyricsPaths.add(trackA.absolutePath)
        host.lastOfflineOnBatchDelete!!.invoke()
        host.lastBatchDeleteConfirm!!.invoke(listOf(trackA))

        assertTrue(host.toasts.any { it.first == "Berhasil menghapus 1 lagu beserta atributnya" })
        assertEquals(listOf(trackB), host.playlistsUpdated.last())
    }

    @Test
    fun fileActions_downloadAndDeleteLyrics_updatesLyricsSessionAndToasts() {
        val (workflow, _, pair) = createWorkflow()
        val (storage, host) = pair
        val track = File("offline/Lagu.mp3")
        storage.offlineFiles = listOf(track)
        storage.nextLyricsFetchResult = LyricsResult(
            title = "Lagu",
            artist = "",
            isSynced = true,
            lines = listOf(LyricLine(0L, "Halo")),
            rawLrc = "[00:00.00]Halo"
        )

        workflow.showOfflineFiles()
        host.lastOfflineOnSelect!!.invoke(0)
        assertFalse(host.lastFileActions!!.hasLyrics)

        host.lastFileActions!!.onDownloadLyrics()
        assertEquals(listOf(track), host.lyricsSavedFiles)
        assertEquals("Lirik karaoke (.lrc) tersimpan di YTMusic2/Lyrics", host.toasts.last().first)

        host.lastFileActions!!.onDeleteLyricsOnly()
        assertEquals(listOf(track), host.lyricsDeletedFiles)
        assertEquals("File lirik (.lrc) dihapus", host.toasts.last().first)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun showOfflineFiles_runsScanOffMainThreadAndUpdatesHostOnMainDispatcher() = runTest {
        val ioDispatcher = StandardTestDispatcher(testScheduler)
        val mainDispatcher = StandardTestDispatcher(testScheduler)
        val downloader = FakeDownloadPort()
        val storage = FakeStoragePort().apply {
            val song = File("offline/Starlight.mp3")
            offlineFiles = listOf(song)
            localLyricsPaths.add(song.absolutePath)
        }
        val host = FakeHostPort()
        val workflow = OfflineLibraryWorkflow(
            downloader = downloader,
            storage = storage,
            host = host,
            scope = this,
            ioDispatcher = ioDispatcher,
            mainDispatcher = mainDispatcher
        )

        try {
            workflow.showOfflineFiles()
            assertEquals(0, host.offlineDialogCount)

            advanceUntilIdle()
            assertEquals(1, host.offlineDialogCount)
            assertEquals(1, host.playlistsUpdated.single().size)
        } finally {
            workflow.destroy()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun showOfflineFiles_doubleCallCancelsPriorPendingScan() = runTest {
        val ioDispatcher = StandardTestDispatcher(testScheduler)
        val mainDispatcher = StandardTestDispatcher(testScheduler)
        val downloader = FakeDownloadPort()
        val storage = FakeStoragePort().apply {
            offlineFiles = listOf(File("offline/Starlight.mp3"))
        }
        val host = FakeHostPort()
        val workflow = OfflineLibraryWorkflow(
            downloader = downloader,
            storage = storage,
            host = host,
            scope = this,
            ioDispatcher = ioDispatcher,
            mainDispatcher = mainDispatcher
        )

        try {
            workflow.showOfflineFiles()
            workflow.showOfflineFiles()
            advanceUntilIdle()

            assertEquals(1, host.offlineDialogCount)
        } finally {
            workflow.destroy()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun showOfflineFiles_destroyCancelsInFlightScanWithoutOpeningDialog() = runTest {
        val ioDispatcher = StandardTestDispatcher(testScheduler)
        val mainDispatcher = StandardTestDispatcher(testScheduler)
        val downloader = FakeDownloadPort()
        val storage = FakeStoragePort().apply {
            offlineFiles = listOf(File("offline/Starlight.mp3"))
        }
        val host = FakeHostPort()
        val workflow = OfflineLibraryWorkflow(
            downloader = downloader,
            storage = storage,
            host = host,
            scope = this,
            ioDispatcher = ioDispatcher,
            mainDispatcher = mainDispatcher
        )

        workflow.showOfflineFiles()
        workflow.destroy()
        advanceUntilIdle()

        assertEquals(0, host.offlineDialogCount)
        assertTrue(host.playlistsUpdated.isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun confirmAndBatchDelete_executeFileDeletionOffMainThreadAndRefreshUiAfterward() = runTest {
        val ioDispatcher = StandardTestDispatcher(testScheduler)
        val mainDispatcher = StandardTestDispatcher(testScheduler)
        val downloader = FakeDownloadPort()
        val trackA = File("offline/A.mp3")
        val trackB = File("offline/B.mp3")
        val trackC = File("offline/C.mp3")
        val storage = FakeStoragePort().apply {
            offlineFiles = listOf(trackA, trackB, trackC)
            deletablePaths.add(trackA.absolutePath)
            deletablePaths.add(trackB.absolutePath)
        }
        val host = FakeHostPort().apply {
            activeFilePath = trackA.absolutePath
        }
        val workflow = OfflineLibraryWorkflow(
            downloader = downloader,
            storage = storage,
            host = host,
            scope = this,
            ioDispatcher = ioDispatcher,
            mainDispatcher = mainDispatcher
        )

        try {
            workflow.showOfflineFiles()
            advanceUntilIdle()

            host.lastOfflineOnSelect!!.invoke(0)
            advanceUntilIdle()
            host.lastFileActions!!.onDelete()
            host.lastDeleteConfirm!!.invoke()
            assertEquals(1, host.stopPlaybackCount)
            assertTrue(storage.deletedSongs.isEmpty())

            advanceUntilIdle()
            assertEquals(listOf(trackA), storage.deletedSongs)
            assertEquals(2, host.offlineDialogCount)

            host.lastOfflineOnBatchDelete!!.invoke()
            host.lastBatchDeleteConfirm!!.invoke(listOf(trackB))
            assertEquals(listOf(trackA), storage.deletedSongs)

            advanceUntilIdle()
            assertEquals(listOf(trackA, trackB), storage.deletedSongs)
            assertEquals(listOf(trackC), host.playlistsUpdated.last())
            assertEquals(3, host.offlineDialogCount)
        } finally {
            workflow.destroy()
        }
    }

    @Test
    fun destroy_cancelsActiveOfflineLyricsDownloadJobWithoutAffectingExternalJob() {
        val downloader = FakeDownloadPort()
        val track = File("offline/Test.mp3")
        val storage = FakeStoragePort().apply {
            offlineFiles = listOf(track)
            autoDispatchLyricsFetch = false
        }
        val host = FakeHostPort()
        val externalJob = Job()
        val workflow = OfflineLibraryWorkflow(downloader, storage, host)

        workflow.showOfflineFiles()
        host.lastOfflineOnSelect!!.invoke(0)
        host.lastFileActions!!.onDownloadLyrics()
        val firstJob = storage.lyricsFetchJobs[0]
        assertTrue(firstJob.isActive)
        assertTrue(externalJob.isActive)

        host.lastFileActions!!.onDownloadLyrics()
        val secondJob = storage.lyricsFetchJobs[1]
        assertTrue(firstJob.isCancelled)
        assertTrue(secondJob.isActive)
        assertTrue(externalJob.isActive)

        workflow.destroy()
        assertTrue(secondJob.isCancelled)
        assertTrue(externalJob.isActive)
        externalJob.complete()
    }
}
