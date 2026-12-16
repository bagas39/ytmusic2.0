package com.bagas39.ytmusic2.data.local

import android.content.Context
import androidx.room.Room
import com.bagas39.ytmusic2.data.local.db.YtmDatabase
import com.bagas39.ytmusic2.stats.ListeningStatsManager
import com.bagas39.ytmusic2.stats.ListeningStatsStore
import com.bagas39.ytmusic2.stats.SmartAutoDownloadMode
import com.bagas39.ytmusic2.stats.StatsTimeWindow
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ListeningStatsRoomMigrationAndIdentityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: YtmDatabase
    private lateinit var repository: ListeningStatsRoomRepository
    private var nowMs: Long = 1_700_000_000_000L
    private var writeScope: CoroutineScope? = null

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, YtmDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = ListeningStatsRoomRepository(database, clockMs = { nowMs })
    }

    @After
    fun tearDown() {
        writeScope?.cancel()
        writeScope = null
        database.close()
    }

    @Test
    fun oneTimeMigration_importsLegacyTsvAndAdTotalsAndRemainsIdempotent() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val legacyStatsPrefs = context.getSharedPreferences("stats_mig_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val legacyAppPrefs = context.getSharedPreferences("app_mig_${UUID.randomUUID()}", Context.MODE_PRIVATE)

        val legacyStore = ListeningStatsStore(clockMs = { nowMs })
        legacyStore.setSmartAutoDownloadMode(SmartAutoDownloadMode.AUTO)
        legacyStore.onTrackStateChanged(
            rawTitle = "Evaluasi",
            rawArtist = "Hindia",
            isPlaying = true,
            positionMs = 0L,
            durationMs = 180_000L,
            isOffline = false,
            videoId = "vid_eval"
        )
        repeat(3) { idx ->
            nowMs += 8_000L
            legacyStore.onPlaybackProgress(positionMs = (idx + 1) * 8_000L, durationMs = 180_000L, isOffline = false)
        }
        legacyStore.onPlaybackStopped(isOffline = false)
        legacyStore.recordAdsSkipped(count = 2, durationSeconds = 30)
        val rawTsv = legacyStore.serialize()

        legacyStatsPrefs.edit().putString(ListeningStatsRoomRepository.KEY_LEGACY_STATS_PAYLOAD, rawTsv).commit()
        legacyAppPrefs.edit()
            .putInt(ListeningStatsRoomRepository.KEY_LEGACY_ADS_SKIPPED, 40)
            .putInt(ListeningStatsRoomRepository.KEY_LEGACY_AD_SECONDS, 600)
            .commit()

        val migrated = repository.loadOrMigrateInitialSnapshot(legacyStatsPrefs, legacyAppPrefs)

        assertEquals(SmartAutoDownloadMode.AUTO, migrated.smartAutoDownloadMode)
        assertEquals(1, migrated.tracks.size)
        assertEquals(1, migrated.tracks.first().playCount)
        assertEquals("vid_eval", migrated.tracks.first().lastVideoId)
        assertEquals(1, migrated.playEvents.size)
        assertEquals(1, migrated.adEvents.size)
        assertEquals(40, migrated.allTimeAdsSkipped)
        assertEquals(600, migrated.allTimeAdSecondsSaved)

        val meta = database.listeningStatsDao().getMeta()
        assertNotNull(meta)
        assertTrue(meta!!.legacyMigrationDone)
        val entities = database.trackDao().getAllTracks()
        assertEquals(1, entities.size)
        assertTrue(entities.first().trackId.isNotBlank())
        assertEquals("hindia::evaluasi", entities.first().canonicalKey)

        assertFalse(legacyStatsPrefs.contains(ListeningStatsRoomRepository.KEY_LEGACY_STATS_PAYLOAD))
        assertFalse(legacyAppPrefs.contains(ListeningStatsRoomRepository.KEY_LEGACY_ADS_SKIPPED))
        assertFalse(legacyAppPrefs.contains(ListeningStatsRoomRepository.KEY_LEGACY_AD_SECONDS))

        // Even if legacy prefs were untouched or mutated later, Room remains authoritative.
        legacyStatsPrefs.edit().putString(ListeningStatsRoomRepository.KEY_LEGACY_STATS_PAYLOAD, "").commit()
        val secondLoad = repository.loadOrMigrateInitialSnapshot(legacyStatsPrefs, legacyAppPrefs)
        assertEquals(1, secondLoad.tracks.size)
        assertEquals(40, secondLoad.allTimeAdsSkipped)
    }

    @Test
    fun onlineAndOfflinePlayback_shareSingleTrackIdAndCombineArtistStats() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val mp3File = tempFolder.newFile("Evaluasi.mp3").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val resolverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { writeScope = it }
        val resolver = OfflineTrackMetadataResolver(
            repository = repository,
            tagExtractor = AudioTagExtractor {
                RawAudioTags(
                    title = "Evaluasi",
                    artist = "Hindia",
                    album = "Menari Dengan Bayangan",
                    durationMs = 195_000L
                )
            },
            ioDispatcher = Dispatchers.IO,
            writeScope = resolverScope
        )
        val statsManager = ListeningStatsManager(
            context = context,
            repository = repository,
            ioDispatcher = Dispatchers.IO,
            clockMs = { nowMs }
        )
        statsManager.awaitInitialized()

        // 1) Play online first.
        statsManager.onOnlineTrackStateChanged(
            title = "Evaluasi",
            artist = "Hindia",
            isPlaying = true,
            positionMs = 0L,
            durationMs = 195_000L,
            videoId = "abc123"
        )
        repeat(3) { idx ->
            nowMs += 8_000L
            statsManager.onOnlinePlaybackProgress(positionMs = (idx + 1) * 8_000L, durationMs = 195_000L)
        }
        statsManager.onOnlineTrackStateChanged("", "", isPlaying = false, positionMs = 0L, durationMs = 0L, videoId = null)

        // 2) Register downloaded file with bare filename (no artist in filename).
        val registered = resolver.registerDownloadedTrack(
            videoId = "abc123",
            rawTitle = "Evaluasi",
            rawArtist = "Hindia",
            file = mp3File
        )
        assertEquals("hindia::evaluasi", registered.canonicalKey)

        // 3) Play offline file using resolved ID3/Room metadata.
        val resolvedOffline = resolver.resolveForFile(mp3File, fallbackDurationMs = 195_000L)
        assertEquals(registered.trackId, resolvedOffline.trackId)

        nowMs += 5_000L
        statsManager.onOfflineTrackPrepared(
            rawTitle = resolvedOffline.title,
            rawArtist = resolvedOffline.artist,
            durationMs = resolvedOffline.durationMs,
            videoId = resolvedOffline.videoId
        )
        repeat(3) { idx ->
            nowMs += 8_000L
            statsManager.onOfflinePlaybackProgress(positionMs = (idx + 1) * 8_000L, durationMs = 195_000L)
        }
        statsManager.onOfflinePlayerStopped()
        statsManager.flushAndPersistSync()

        val allTracks = database.trackDao().getAllTracks()
        assertEquals(1, allTracks.size)
        val unified = allTracks.single()
        assertEquals(registered.trackId, unified.trackId)
        assertEquals("hindia::evaluasi", unified.canonicalKey)
        assertEquals("abc123", unified.videoId)
        assertEquals(mp3File.absolutePath, unified.localFilePath)
        assertEquals(2, unified.playCount)
        assertTrue(unified.totalListenMs >= 40_000L)

        val summary = statsManager.getSummary(window = StatsTimeWindow.ALL_TIME)
        assertEquals(1, summary.topArtists.size)
        assertEquals("Hindia", summary.topArtists.first().artist)
        assertEquals(2, summary.topArtists.first().playCount)

        statsManager.shutdown(flushSync = true)
    }

    @Test
    fun id3TagResolution_resolvesBareFilenameFromId3AndFallsBackToFilename() = runBlocking {
        val bareMp3 = tempFolder.newFile("Kuning.mp3").apply { writeBytes(byteArrayOf(7, 8, 9)) }
        val namedMp3 = tempFolder.newFile("Feast - Nina.mp3").apply { writeBytes(byteArrayOf(4, 5, 6)) }

        val resolver = OfflineTrackMetadataResolver(
            repository = repository,
            tagExtractor = AudioTagExtractor { file ->
                if (file.name == "Kuning.mp3") {
                    RawAudioTags(
                        title = "Kuning",
                        artist = "Rumahsakit",
                        album = "1+2",
                        durationMs = 240_000L
                    )
                } else {
                    RawAudioTags()
                }
            },
            ioDispatcher = Dispatchers.IO
        )

        val id3Meta = resolver.resolveForFile(bareMp3)
        assertEquals("Kuning", id3Meta.title)
        assertEquals("Rumahsakit", id3Meta.artist)
        assertEquals("1+2", id3Meta.album)
        assertEquals("rumahsakit::kuning", id3Meta.canonicalKey)
        assertEquals(240_000L, id3Meta.durationMs)

        val filenameFallbackMeta = resolver.resolveForFile(namedMp3)
        assertEquals("Nina", filenameFallbackMeta.title)
        assertEquals("Feast", filenameFallbackMeta.artist)
        assertEquals("feast::nina", filenameFallbackMeta.canonicalKey)
    }

    @Test
    fun saveSnapshot_preservesTrackIdAndClearHistoryRetainsLinkedLocalFile() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val mp3File = tempFolder.newFile("Secukupnya.mp3").apply { writeBytes(byteArrayOf(1, 2)) }
        val resolver = OfflineTrackMetadataResolver(
            repository = repository,
            tagExtractor = AudioTagExtractor {
                RawAudioTags(
                    title = "Secukupnya",
                    artist = "Hindia",
                    album = "Menari Dengan Bayangan",
                    durationMs = 205_000L
                )
            },
            ioDispatcher = Dispatchers.IO
        )
        val initialMeta = resolver.resolveForFile(mp3File)

        val statsManager = ListeningStatsManager(
            context = context,
            repository = repository,
            ioDispatcher = Dispatchers.IO,
            clockMs = { nowMs }
        )
        statsManager.awaitInitialized()
        statsManager.recordAdsSkipped(count = 3, durationSeconds = 45)
        statsManager.onOfflineTrackPrepared(
            rawTitle = initialMeta.title,
            rawArtist = initialMeta.artist,
            durationMs = initialMeta.durationMs
        )
        repeat(3) { idx ->
            nowMs += 8_000L
            statsManager.onOfflinePlaybackProgress(positionMs = (idx + 1) * 8_000L, durationMs = 205_000L)
        }
        statsManager.onOfflinePlayerStopped()
        statsManager.flushAndPersistSync()

        val afterPlay = database.trackDao().findByCanonicalKey("hindia::secukupnya")
        assertNotNull(afterPlay)
        assertEquals(initialMeta.trackId, afterPlay!!.trackId)
        assertEquals("Menari Dengan Bayangan", afterPlay.album)
        assertEquals(mp3File.absolutePath, afterPlay.localFilePath)
        assertEquals(1, afterPlay.playCount)

        statsManager.clearListeningHistory(includeAdStats = false)
        statsManager.flushAndPersistSync()

        val afterClear = database.trackDao().findByCanonicalKey("hindia::secukupnya")
        assertNotNull(afterClear)
        assertEquals(initialMeta.trackId, afterClear!!.trackId)
        assertEquals(mp3File.absolutePath, afterClear.localFilePath)
        assertEquals(0, afterClear.playCount)
        assertEquals(0L, afterClear.totalListenMs)
        assertTrue(database.listeningStatsDao().getAllPlayEvents().isEmpty())
        assertEquals(3, statsManager.getAdStatsSnapshot().totalAdsSkipped)

        statsManager.shutdown(flushSync = true)
    }

    @Test
    fun clearLocalFileLink_clearsPathWhilePreservingStats() = runBlocking {
        val path = File(tempFolder.root, "Deleted.mp3").absolutePath
        val created = repository.upsertTrackMetadata(
            canonicalKey = "hindia::besok mungkin kita sampai",
            title = "Besok Mungkin Kita Sampai",
            artist = "Hindia",
            localFilePath = path,
            localFileSizeBytes = 1024L,
            localFileLastModifiedMs = 9999L
        )
        repository.saveSnapshot(
            ListeningStatsStore.PersistSnapshot(
                smartAutoDownloadMode = SmartAutoDownloadMode.SUGGEST,
                autoDownloadThreshold = 4,
                allTimeListenMs = 30_000L,
                allTimePlayCount = 2,
                allTimeAdsSkipped = 0,
                allTimeAdSecondsSaved = 0,
                tracks = listOf(
                    com.bagas39.ytmusic2.stats.TrackStatEntry(
                        trackKey = created.canonicalKey,
                        title = created.title,
                        artist = created.artist,
                        playCount = 2,
                        totalListenMs = 30_000L,
                        lastPlayedAtMs = nowMs
                    )
                ),
                playEvents = emptyList(),
                adEvents = emptyList()
            )
        )

        repository.clearLocalFileLink(path)

        val afterDelete = database.trackDao().findByTrackId(created.trackId)
        assertNotNull(afterDelete)
        assertEquals("", afterDelete!!.localFilePath)
        assertEquals(2, afterDelete.playCount)
        assertEquals(30_000L, afterDelete.totalListenMs)
    }
}
