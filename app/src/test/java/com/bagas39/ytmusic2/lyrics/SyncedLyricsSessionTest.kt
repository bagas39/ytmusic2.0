package com.bagas39.ytmusic2.lyrics

import com.bagas39.ytmusic2.ui.view.LyricsUiState
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SyncedLyricsSessionTest {

    private data class FetchCall(
        val title: String,
        val artist: String,
        val durationMs: Long,
        val offlineFile: File?,
        val ignoreLocalCache: Boolean,
        val callback: (LyricsResult?) -> Unit
    )

    private class FakeDataPort : LyricsDataPort {
        val localFiles = mutableSetOf<String>()
        val localResults = mutableMapOf<String, LyricsResult>()
        val remoteResults = mutableMapOf<String, LyricsResult>()
        val fetchCalls = mutableListOf<FetchCall>()
        val fetchJobs = mutableListOf<CompletableJob>()
        var autoDispatch = true

        override fun sanitizeTitleAndArtist(rawTitle: String, rawArtist: String): Pair<String, String> =
            LyricsMatcher.sanitizeTitleAndArtist(rawTitle, rawArtist)

        override fun hasLocalLyrics(offlineFile: File): Boolean =
            offlineFile.absolutePath in localFiles

        override fun fetchLyricsAsync(
            title: String,
            artist: String,
            durationMs: Long,
            offlineFile: File?,
            ignoreLocalCache: Boolean,
            onResult: (LyricsResult?) -> Unit
        ): Job {
            val call = FetchCall(
                title = title,
                artist = artist,
                durationMs = durationMs,
                offlineFile = offlineFile,
                ignoreLocalCache = ignoreLocalCache,
                callback = onResult
            )
            val job = Job()
            fetchCalls.add(call)
            fetchJobs.add(job)
            if (autoDispatch) {
                val resolved = resolveDefault(call)
                onResult(resolved)
                job.complete()
            }
            return job
        }

        fun dispatchCall(index: Int, result: LyricsResult? = resolveDefault(fetchCalls[index])) {
            fetchCalls[index].callback(result)
        }

        private fun resolveDefault(call: FetchCall): LyricsResult? {
            if (!call.ignoreLocalCache && call.offlineFile != null) {
                localResults[call.offlineFile.absolutePath]?.let { return it }
            }
            val key = "${call.title.lowercase()}|${call.artist.lowercase()}"
            return remoteResults[key]
        }
    }

    private class FakeSurfacePort : LyricsSurfacePort {
        var track = LyricsTrackContext(title = "")
        var surfaceVisible = true
        var active = true
        val metaUpdates = mutableListOf<LyricsTrackMetaPayload>()
        val progressUpdates = mutableListOf<Pair<Long, Long>>()
        val uiStates = mutableListOf<LyricsUiState>()
        val localBadgeUpdates = mutableListOf<Boolean>()

        override fun currentTrack(): LyricsTrackContext = track

        override fun isAnyLyricsSurfaceVisible(): Boolean = surfaceVisible

        override fun isActive(): Boolean = active

        override fun updateTrackMeta(meta: LyricsTrackMetaPayload) {
            metaUpdates.add(meta)
        }

        override fun updatePlaybackProgress(positionMs: Long, durationMs: Long) {
            progressUpdates.add(positionMs to durationMs)
        }

        override fun setUiState(state: LyricsUiState) {
            uiStates.add(state)
        }

        override fun setOfflineHasLocalLyrics(hasLyrics: Boolean) {
            localBadgeUpdates.add(hasLyrics)
        }
    }

    private fun sampleLyrics(title: String = "Lagu Uji", artist: String = "Artis Uji"): LyricsResult {
        return LyricsResult(
            title = title,
            artist = artist,
            isSynced = true,
            lines = listOf(LyricLine(0L, "Baris pertama"), LyricLine(5_000L, "Baris kedua")),
            rawLrc = "[00:00.00]Baris pertama\n[00:05.00]Baris kedua"
        )
    }

    @Test
    fun openSurface_offlineTrackWithLocalLyrics_loadsReadyAndUpdatesMeta() {
        val mp3 = File("offline/Artis Uji - Lagu Uji.mp3")
        val data = FakeDataPort().apply {
            localFiles.add(mp3.absolutePath)
            localResults[mp3.absolutePath] = sampleLyrics()
        }
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(
                title = mp3.nameWithoutExtension,
                durationMs = 180_000L,
                isPlaying = true,
                positionMs = 12_000L,
                artworkSource = mp3.absolutePath,
                offlineFile = mp3
            )
        }
        val session = SyncedLyricsSession(data, surface)

        session.onSurfaceOpened()

        assertEquals(LyricsTrackMetaPayload("Lagu Uji", "Artis Uji", true, 12_000L, 180_000L, mp3.absolutePath, true), surface.metaUpdates.last())
        val finalState = surface.uiStates.last() as LyricsUiState.Ready
        assertTrue(finalState.isOfflineMode)
        assertTrue(finalState.isSavedLocally)
        assertFalse(data.fetchCalls.single().ignoreLocalCache)
        assertEquals(listOf(true), surface.localBadgeUpdates)
    }

    @Test
    fun openSurface_blankTitle_resetsStateToIdleAndInvalidatesPendingRequest() {
        val data = FakeDataPort().apply { autoDispatch = false }
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(title = "Lagu Lama", artist = "Artis", durationMs = 120_000L)
        }
        val session = SyncedLyricsSession(data, surface)

        session.onSurfaceOpened()
        surface.track = LyricsTrackContext(title = "")
        session.onSurfaceOpened()
        data.dispatchCall(0, sampleLyrics())

        assertEquals(LyricsUiState.Idle, surface.uiStates.last())
    }

    @Test
    fun manualSearchFailure_offlineWithLocalLyrics_retryRecoversLocalLyrics() {
        val mp3 = File("offline/Tulus - Monokrom.mp3")
        val localLyrics = sampleLyrics("Monokrom", "Tulus")
        val data = FakeDataPort().apply {
            localFiles.add(mp3.absolutePath)
            localResults[mp3.absolutePath] = localLyrics
        }
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(
                title = mp3.nameWithoutExtension,
                durationMs = 210_000L,
                isPlaying = true,
                offlineFile = mp3
            )
        }
        val session = SyncedLyricsSession(data, surface)

        session.onSurfaceOpened()
        assertTrue(surface.uiStates.last() is LyricsUiState.Ready)

        // Jaringan mati -> pencarian manual gagal -> masuk ke NotFound
        session.searchCustomQuery("typo query", "unknown")
        val missed = surface.uiStates.last() as LyricsUiState.NotFound
        assertEquals(SyncedLyricsSession.MANUAL_SEARCH_OFFLINE_FALLBACK_REASON, missed.reason)

        // Klik Coba Lagi -> memulihkan lirik lokal tanpa perlu internet
        session.retryCurrentTrack()
        val recovered = surface.uiStates.last() as LyricsUiState.Ready
        assertEquals(localLyrics, recovered.result)
        assertTrue(recovered.isOfflineMode)
        assertTrue(recovered.isSavedLocally)
        assertFalse(data.fetchCalls.last().ignoreLocalCache)
    }

    @Test
    fun manualSearchFailure_offlineWithLocalLyrics_reopenSurfaceRecoversLocalLyrics() {
        val mp3 = File("offline/Hindia - Evaluasi.mp3")
        val localLyrics = sampleLyrics("Evaluasi", "Hindia")
        val data = FakeDataPort().apply {
            localFiles.add(mp3.absolutePath)
            localResults[mp3.absolutePath] = localLyrics
        }
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(
                title = mp3.nameWithoutExtension,
                durationMs = 195_000L,
                isPlaying = true,
                offlineFile = mp3
            )
        }
        val session = SyncedLyricsSession(data, surface)

        session.onSurfaceOpened()
        session.searchCustomQuery("query gagal offline", "")
        assertTrue(surface.uiStates.last() is LyricsUiState.NotFound)

        // Tutup sheet lalu buka kembali -> langsung pulih ke lirik lokal
        surface.surfaceVisible = false
        surface.surfaceVisible = true
        session.onSurfaceOpened()

        val recovered = surface.uiStates.last() as LyricsUiState.Ready
        assertEquals(localLyrics, recovered.result)
        assertFalse(data.fetchCalls.last().ignoreLocalCache)
    }

    @Test
    fun manualSearchFailure_onlineWithoutLocalFile_showsStandardManualNotFoundReason() {
        val data = FakeDataPort()
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(title = "Lagu Online", artist = "Artis", durationMs = 200_000L)
        }
        val session = SyncedLyricsSession(data, surface)

        session.searchCustomQuery("Salah Ketik", "Artis")

        val notFound = surface.uiStates.last() as LyricsUiState.NotFound
        assertEquals(SyncedLyricsSession.MANUAL_SEARCH_NOT_FOUND_REASON, notFound.reason)
    }

    @Test
    fun retryAfterNormalMiss_offlineNetworkDown_fallsBackToLocalLyricsWhenPresent() {
        val mp3 = File("offline/Barasuara - Sendu Melagu.mp3")
        val localLyrics = sampleLyrics("Sendu Melagu", "Barasuara")
        val data = FakeDataPort()
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(
                title = mp3.nameWithoutExtension,
                durationMs = 220_000L,
                offlineFile = mp3
            )
        }
        val session = SyncedLyricsSession(data, surface)

        // Awalnya belum ada file lokal -> NotFound
        session.onSurfaceOpened()
        assertTrue(surface.uiStates.last() is LyricsUiState.NotFound)

        // File .lrc muncul di penyimpanan, internet tetap mati -> Retry mencoba remote lalu fallback lokal
        data.localFiles.add(mp3.absolutePath)
        data.localResults[mp3.absolutePath] = localLyrics
        session.retryCurrentTrack()

        assertEquals(3, data.fetchCalls.size)
        assertTrue(data.fetchCalls[1].ignoreLocalCache)
        assertFalse(data.fetchCalls[2].ignoreLocalCache)
        val recovered = surface.uiStates.last() as LyricsUiState.Ready
        assertEquals(localLyrics, recovered.result)
        assertTrue(recovered.isSavedLocally)
    }

    @Test
    fun retryAfterLocalLyricsDeleted_offlineNetworkDown_staysNotFoundWithoutDuplicateFetch() {
        val mp3 = File("offline/Lagu Dihapus Liriknya.mp3")
        val data = FakeDataPort()
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(
                title = mp3.nameWithoutExtension,
                durationMs = 150_000L,
                offlineFile = mp3
            )
        }
        val session = SyncedLyricsSession(data, surface)

        session.onLocalLyricsDeletedForOfflineFile(mp3)
        session.retryCurrentTrack()

        assertEquals(1, data.fetchCalls.size)
        assertTrue(surface.uiStates.last() is LyricsUiState.NotFound)
    }

    @Test
    fun onlineDurationUpgrade_upgradesWithoutFlashingLoadingWhenAlreadyReady() {
        val initialLyrics = sampleLyrics("Lagu", "Artis")
        val upgradedLyrics = LyricsResult(
            title = "Lagu",
            artist = "Artis",
            isSynced = true,
            lines = listOf(LyricLine(0L, "Baris upgrade")),
            rawLrc = "[00:00.00]Baris upgrade"
        )
        val data = FakeDataPort().apply {
            remoteResults["lagu|artis"] = initialLyrics
        }
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(title = "Lagu", artist = "Artis", durationMs = 0L)
        }
        val session = SyncedLyricsSession(data, surface)

        session.onSurfaceOpened()
        data.remoteResults["lagu|artis"] = upgradedLyrics
        surface.uiStates.clear()

        surface.track = LyricsTrackContext(title = "Lagu", artist = "Artis", durationMs = 180_000L)
        session.onOnlineProgressChanged(1_000L, 180_000L)

        assertEquals(1, surface.uiStates.size)
        val ready = surface.uiStates.single() as LyricsUiState.Ready
        assertEquals(upgradedLyrics, ready.result)
        assertTrue(data.fetchCalls.last().ignoreLocalCache)
    }

    @Test
    fun onlineProgressTick_doesNotLoopHttpLookupAfterCacheMiss() {
        val data = FakeDataPort()
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(title = "Lagu Langka", artist = "Artis", durationMs = 200_000L)
        }
        val session = SyncedLyricsSession(data, surface)

        session.onSurfaceOpened()
        repeat(5) { idx ->
            session.onOnlineProgressChanged((idx + 1) * 1_000L, 200_000L)
        }

        assertEquals(1, data.fetchCalls.size)
        assertTrue(surface.uiStates.last() is LyricsUiState.NotFound)
    }

    @Test
    fun staleAsyncResponse_fromPreviousTrack_isDiscarded() {
        val data = FakeDataPort().apply { autoDispatch = false }
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(title = "Lagu 1", artist = "Artis 1", durationMs = 100_000L)
        }
        val session = SyncedLyricsSession(data, surface)

        session.onSurfaceOpened()
        surface.track = LyricsTrackContext(title = "Lagu 2", artist = "Artis 2", durationMs = 110_000L)
        session.onOnlineTrackStateChanged(trackChanged = true, switchedFromOffline = false, durationMs = 110_000L)

        val lyrics2 = sampleLyrics("Lagu 2", "Artis 2")
        data.dispatchCall(1, lyrics2)
        data.dispatchCall(0, sampleLyrics("Lagu 1", "Artis 1"))

        val finalState = surface.uiStates.last() as LyricsUiState.Ready
        assertEquals(lyrics2, finalState.result)
    }

    @Test
    fun switchedFromOfflineToOnline_resetsManualFlagAndInvalidatesStaleRequestWhenSurfaceClosed() {
        val mp3 = File("offline/Offline Song.mp3")
        val data = FakeDataPort().apply { autoDispatch = false }
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(title = mp3.nameWithoutExtension, durationMs = 120_000L, offlineFile = mp3)
        }
        val session = SyncedLyricsSession(data, surface)

        // Manual search masih pending saat lirik ditutup lalu balik ke lagu online berdurasi 0
        session.searchCustomQuery("Manual Pending", "")
        surface.surfaceVisible = false
        surface.track = LyricsTrackContext(title = "Online Song", artist = "Artist", durationMs = 0L)
        session.onOnlineTrackStateChanged(trackChanged = false, switchedFromOffline = true, durationMs = 0L)

        // Callback manual lama tiba belakangan -> harus diabaikan
        data.dispatchCall(0, sampleLyrics("Manual Pending", ""))
        assertFalse(surface.uiStates.last() is LyricsUiState.Ready)

        // Buka lirik saat online berdurasi 0 (miss), lalu durasi online masuk -> harus bisa auto-upgrade karena manual flag sudah di-reset
        surface.surfaceVisible = true
        session.onSurfaceOpened()
        data.dispatchCall(1, null)
        assertTrue(surface.uiStates.last() is LyricsUiState.NotFound)

        surface.track = LyricsTrackContext(title = "Online Song", artist = "Artist", durationMs = 180_000L)
        session.onOnlineProgressChanged(1_000L, 180_000L)
        assertEquals(3, data.fetchCalls.size)
        assertTrue(data.fetchCalls.last().ignoreLocalCache)
    }

    @Test
    fun offlineTrackPrepared_whenSurfaceClosed_resetsManualFlagAndInvalidatesPendingRequest() {
        val mp3A = File("offline/Track A.mp3")
        val mp3B = File("offline/Track B.mp3")
        val data = FakeDataPort().apply {
            autoDispatch = false
            localFiles.add(mp3B.absolutePath)
        }
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(title = mp3A.nameWithoutExtension, durationMs = 120_000L, offlineFile = mp3A)
        }
        val session = SyncedLyricsSession(data, surface)

        session.searchCustomQuery("Manual Track A", "")
        surface.surfaceVisible = false
        surface.track = LyricsTrackContext(title = mp3B.nameWithoutExtension, durationMs = 140_000L, offlineFile = mp3B)
        session.onOfflineTrackPrepared(mp3B)

        // Callback lama dari Track A diabaikan dan badge lokal Track B terpasang
        data.dispatchCall(0, sampleLyrics("Manual Track A", ""))
        assertEquals(listOf(true), surface.localBadgeUpdates)
        assertFalse(surface.uiStates.last() is LyricsUiState.Ready)

        // Membuka lirik di Track B memuat Track B secara normal (bukan state manual lama)
        surface.surfaceVisible = true
        session.onSurfaceOpened()
        val callForB = data.fetchCalls.last()
        assertEquals(mp3B, callForB.offlineFile)
        assertFalse(callForB.ignoreLocalCache)
    }

    @Test
    fun offlinePlayerStopped_clearsCacheInvalidatesPendingAndReloadsOnlineWhenVisible() {
        val mp3 = File("offline/Lagu Offline.mp3")
        val onlineLyrics = sampleLyrics("Online Comeback", "Artis")
        val data = FakeDataPort().apply {
            localFiles.add(mp3.absolutePath)
            localResults[mp3.absolutePath] = sampleLyrics("Lagu Offline", "")
            remoteResults["online comeback|artis"] = onlineLyrics
        }
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(title = mp3.nameWithoutExtension, durationMs = 120_000L, offlineFile = mp3)
        }
        val session = SyncedLyricsSession(data, surface)

        session.onSurfaceOpened()
        assertTrue(surface.uiStates.last() is LyricsUiState.Ready)

        // Stop offline -> kembali ke lagu online yang sedang aktif
        surface.track = LyricsTrackContext(title = "Online Comeback", artist = "Artis", durationMs = 180_000L)
        session.onOfflinePlayerStopped()

        assertFalse(surface.localBadgeUpdates.last())
        val finalState = surface.uiStates.last() as LyricsUiState.Ready
        assertEquals(onlineLyrics, finalState.result)
        assertFalse(finalState.isOfflineMode)
    }

    @Test
    fun customSearch_discardedIfTrackChangesBeforeCallbackReturns() {
        val data = FakeDataPort().apply { autoDispatch = false }
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(title = "Lagu A", artist = "Artis A", durationMs = 150_000L)
        }
        val session = SyncedLyricsSession(data, surface)

        session.searchCustomQuery("Query A", "Artis A")
        surface.track = LyricsTrackContext(title = "Lagu B", artist = "Artis B", durationMs = 160_000L)
        data.dispatchCall(0, sampleLyrics("Query A", "Artis A"))

        assertFalse(surface.uiStates.last() is LyricsUiState.Ready)
    }

    @Test
    fun localLyricsSavedAndDeleted_updatesBadgeAndRefreshesOrShowsNotFound() {
        val mp3 = File("offline/Penyanyi - Judul.mp3")
        val localLyrics = sampleLyrics("Judul", "Penyanyi")
        val data = FakeDataPort()
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(title = mp3.nameWithoutExtension, durationMs = 180_000L, offlineFile = mp3)
        }
        val session = SyncedLyricsSession(data, surface)

        session.onSurfaceOpened()
        assertTrue(surface.uiStates.last() is LyricsUiState.NotFound)

        // File .lrc selesai disimpan dari menu File Actions
        data.localFiles.add(mp3.absolutePath)
        data.localResults[mp3.absolutePath] = localLyrics
        session.onLocalLyricsSavedForOfflineFile(mp3)
        assertTrue(surface.localBadgeUpdates.last())
        assertEquals(localLyrics, (surface.uiStates.last() as LyricsUiState.Ready).result)

        // File .lrc dihapus dari menu File Actions
        data.localFiles.remove(mp3.absolutePath)
        data.localResults.remove(mp3.absolutePath)
        session.onLocalLyricsDeletedForOfflineFile(mp3)
        assertFalse(surface.localBadgeUpdates.last())
        val deletedState = surface.uiStates.last() as LyricsUiState.NotFound
        assertEquals("Judul", deletedState.title)
        assertEquals("Penyanyi", deletedState.artist)
        assertEquals(SyncedLyricsSession.LOCAL_LYRICS_DELETED_REASON, deletedState.reason)
    }

    @Test
    fun destroy_ignoresLateAsyncCallbacks() {
        val data = FakeDataPort().apply { autoDispatch = false }
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(title = "Lagu", artist = "Artis", durationMs = 180_000L)
        }
        val session = SyncedLyricsSession(data, surface)

        session.onSurfaceOpened()
        val countBeforeDestroy = surface.uiStates.size
        session.destroy()
        data.dispatchCall(0, sampleLyrics())

        assertEquals(countBeforeDestroy, surface.uiStates.size)
    }

    @Test
    fun sessionRequests_cancelOnlyOwnPreviousJobWithoutTouchingExternalJob() {
        val data = FakeDataPort().apply { autoDispatch = false }
        val surface = FakeSurfacePort().apply {
            track = LyricsTrackContext(title = "Lagu A", artist = "Artis A", durationMs = 180_000L)
        }
        val externalJob = Job()
        val session = SyncedLyricsSession(data, surface)

        session.onSurfaceOpened()
        val firstJob = data.fetchJobs[0]
        assertTrue(firstJob.isActive)
        assertTrue(externalJob.isActive)

        session.searchCustomQuery("Query B", "Artis B")
        val secondJob = data.fetchJobs[1]
        assertTrue(firstJob.isCancelled)
        assertTrue(secondJob.isActive)
        assertTrue(externalJob.isActive)

        session.destroy()
        assertTrue(secondJob.isCancelled)
        assertTrue(externalJob.isActive)
        externalJob.complete()
    }
}
