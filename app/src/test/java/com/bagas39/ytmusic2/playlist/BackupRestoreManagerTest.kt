package com.bagas39.ytmusic2.playlist

import android.net.Uri
import androidx.room.Room
import com.bagas39.ytmusic2.data.local.ListeningStatsRoomRepository
import com.bagas39.ytmusic2.data.local.db.AdSkipEventEntity
import com.bagas39.ytmusic2.data.local.db.ListeningMetaEntity
import com.bagas39.ytmusic2.data.local.db.PlayEventEntity
import com.bagas39.ytmusic2.data.local.db.PlaylistTrackEntity
import com.bagas39.ytmusic2.data.local.db.TrackEntity
import com.bagas39.ytmusic2.data.local.db.YtmDatabase
import com.bagas39.ytmusic2.network.YtmNetworkClient
import com.bagas39.ytmusic2.stats.SmartAutoDownloadMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
class BackupRestoreManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var sourceDb: YtmDatabase
    private lateinit var targetDb: YtmDatabase
    private lateinit var sourcePlaylists: PlaylistRepository
    private lateinit var targetPlaylists: PlaylistRepository
    private lateinit var sourceStats: ListeningStatsRoomRepository
    private lateinit var targetStats: ListeningStatsRoomRepository
    private lateinit var sourceManager: BackupRestoreManager
    private lateinit var targetManager: BackupRestoreManager
    private var nowMs: Long = 1_720_000_000_000L

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        sourceDb = Room.inMemoryDatabaseBuilder(context, YtmDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        targetDb = Room.inMemoryDatabaseBuilder(context, YtmDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        sourcePlaylists = PlaylistRepository(sourceDb, Dispatchers.Unconfined) { nowMs }
        targetPlaylists = PlaylistRepository(targetDb, Dispatchers.Unconfined) { nowMs }
        sourceStats = ListeningStatsRoomRepository(sourceDb) { nowMs }
        targetStats = ListeningStatsRoomRepository(targetDb) { nowMs }
        sourceManager = BackupRestoreManager(
            database = sourceDb,
            statsRepository = sourceStats,
            ioDispatcher = Dispatchers.Unconfined,
            clockMs = { nowMs }
        )
        targetManager = BackupRestoreManager(
            database = targetDb,
            statsRepository = targetStats,
            ioDispatcher = Dispatchers.Unconfined,
            clockMs = { nowMs }
        )
    }

    @After
    fun tearDown() {
        sourceDb.close()
        targetDb.close()
    }

    @Test
    fun jsonRoundTripViaSafFileUri_preservesSchemaVersionMixedPlaylistsAndStats(): Unit = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val resolver = context.contentResolver

        sourceDb.trackDao().upsert(
            TrackEntity(
                trackId = "uuid-src-1",
                canonicalKey = "muse::hysteria",
                title = "Hysteria",
                artist = "Muse",
                videoId = "3dm_5qWWDV8",
                durationMs = 227_000L,
                playCount = 12,
                totalListenMs = 2_724_000L,
                lastPlayedAtMs = 1_719_999_000_000L,
                autoDownloadDismissed = true,
                lastAutoDownloadPromptAtMs = 1_719_900_000_000L
            )
        )
        sourceDb.listeningStatsDao().insertPlayEvents(
            listOf(
                PlayEventEntity(
                    trackId = "uuid-src-1",
                    canonicalKey = "muse::hysteria",
                    title = "Hysteria",
                    artist = "Muse",
                    timestampMs = 1_719_999_000_000L,
                    listenMs = 227_000L,
                    countedPlay = true,
                    isOffline = false
                )
            )
        )
        sourceDb.listeningStatsDao().insertAdSkipEvents(
            listOf(
                AdSkipEventEntity(
                    timestampMs = 1_719_998_000_000L,
                    count = 4,
                    durationSeconds = 60
                )
            )
        )
        sourceDb.listeningStatsDao().upsertMeta(
            ListeningMetaEntity(
                id = ListeningMetaEntity.SINGLETON_ID,
                smartAutoDownloadMode = SmartAutoDownloadMode.AUTO.name,
                autoDownloadThreshold = 3,
                allTimeListenMs = 2_724_000L,
                allTimePlayCount = 12,
                allTimeAdsSkipped = 4,
                allTimeAdSecondsSaved = 60,
                legacyMigrationDone = true
            )
        )

        val created = sourcePlaylists.createPlaylist(
            name = "Drive Mix",
            description = "Online + offline",
            initialTracks = listOf(
                PlaylistTrackInput(
                    sourceType = PlaylistSourceType.ONLINE,
                    title = "Hysteria",
                    artist = "Muse",
                    videoId = "3dm_5qWWDV8",
                    durationMs = 227_000L
                ),
                PlaylistTrackInput(
                    sourceType = PlaylistSourceType.OFFLINE,
                    title = "Nina",
                    artist = "Feast",
                    localFilePath = "/storage/emulated/0/Download/YTMusic2/Downloads/Feast - Nina.mp3",
                    durationMs = 240_000L
                )
            )
        )
        assertTrue(created is PlaylistWriteResult.Success)

        val backupFile = File(tempFolder.newFolder("saf_json"), "ytm_backup.json")
        val uri = Uri.fromFile(backupFile)

        val exportResult = sourceManager.exportJsonToUri(resolver, uri, includeStats = true)
        assertTrue(exportResult is BackupResult.Success)
        val exportSummary = (exportResult as BackupResult.Success).value
        assertEquals(1, exportSummary.playlistCount)
        assertEquals(2, exportSummary.trackCount)
        assertEquals(1, exportSummary.statsTrackCount)
        assertEquals(1, exportSummary.playEventCount)
        assertEquals(1, exportSummary.adSkipEventCount)

        // Verify schemaVersion = 1 is explicitly written even though YtmNetworkClient.json defaults encodeDefaults=false.
        val rawJson = backupFile.readText(Charsets.UTF_8)
        val rootObj = YtmNetworkClient.json.parseToJsonElement(rawJson).jsonObject
        assertEquals("1", rootObj["schemaVersion"]?.jsonPrimitive?.content)

        val restoreResult = targetManager.importJsonFromUri(resolver, uri)
        assertTrue(restoreResult is RestoreResult.Success)
        val summary = (restoreResult as RestoreResult.Success).summary
        assertEquals(1, summary.playlistsCreated)
        assertEquals(0, summary.playlistsMerged)
        assertEquals(2, summary.tracksAdded)
        assertEquals(0, summary.tracksSkippedDuplicate)
        assertEquals(0, summary.tracksSkippedInvalid)
        assertEquals(1, summary.statsTracksMerged)
        assertEquals(1, summary.playEventsAdded)
        assertEquals(1, summary.adSkipEventsAdded)

        val restoredPlaylists = targetPlaylists.getPlaylistsWithCount()
        assertEquals(1, restoredPlaylists.size)
        assertEquals("Drive Mix", restoredPlaylists.first().name)
        assertEquals(2, restoredPlaylists.first().trackCount)

        val restoredTracks = targetPlaylists.getPlaylistTracks(restoredPlaylists.first().playlistId)
        assertEquals(PlaylistTrackEntity.SOURCE_ONLINE, restoredTracks[0].sourceType)
        assertEquals("3dm_5qWWDV8", restoredTracks[0].videoId)
        assertEquals(PlaylistTrackEntity.SOURCE_OFFLINE, restoredTracks[1].sourceType)
        assertEquals(
            "/storage/emulated/0/Download/YTMusic2/Downloads/Feast - Nina.mp3",
            restoredTracks[1].localFilePath
        )

        val restoredStatTrack = targetDb.trackDao().findByCanonicalKey("muse::hysteria")
        assertNotNull(restoredStatTrack)
        assertEquals(restoredStatTrack!!.trackId, restoredTracks[0].trackId)
        assertEquals(12, restoredStatTrack.playCount)
        assertEquals(2_724_000L, restoredStatTrack.totalListenMs)
        assertTrue(restoredStatTrack.autoDownloadDismissed)
        assertEquals(1, targetDb.listeningStatsDao().getAllPlayEvents().size)
        assertEquals(1, targetDb.listeningStatsDao().getAllAdSkipEvents().size)

        val restoredMeta = targetDb.listeningStatsDao().getMeta()
        assertNotNull(restoredMeta)
        assertEquals(SmartAutoDownloadMode.AUTO.name, restoredMeta!!.smartAutoDownloadMode)
        assertEquals(3, restoredMeta.autoDownloadThreshold)
        assertEquals(2_724_000L, restoredMeta.allTimeListenMs)
        assertEquals(12, restoredMeta.allTimePlayCount)
        assertEquals(4, restoredMeta.allTimeAdsSkipped)
        assertEquals(60, restoredMeta.allTimeAdSecondsSaved)
        assertTrue(restoredMeta.legacyMigrationDone)
    }

    @Test
    fun m3uRoundTrip_sanitizesNewlinesAndParsesYoutubeUrlVariantsAndLocalPaths(): Unit = runBlocking {
        val created = (sourcePlaylists.createPlaylist(
            name = "Roadtrip\r\nMix",
            initialTracks = listOf(
                PlaylistTrackInput(
                    sourceType = PlaylistSourceType.ONLINE,
                    title = "Starlight\nLive",
                    artist = "Muse\r\nBand",
                    videoId = "Pgum6OT_VH8",
                    durationMs = 240_500L
                ),
                PlaylistTrackInput(
                    sourceType = PlaylistSourceType.OFFLINE,
                    title = "Evaluasi",
                    artist = "Hindia",
                    localFilePath = "/storage/emulated/0/Music/Hindia - Evaluasi.mp3",
                    durationMs = 195_000L
                )
            )
        ) as PlaylistWriteResult.Success).value

        val out = ByteArrayOutputStream()
        val exportResult = sourceManager.exportM3uToStream(out, playlistId = created.playlistId)
        assertTrue(exportResult is BackupResult.Success)
        val m3uText = out.toString(Charsets.UTF_8.name())
        val lines = m3uText.trimEnd().lines()
        assertEquals("#EXTM3U", lines[0])
        assertEquals("#PLAYLIST:Roadtrip Mix", lines[1])
        assertEquals("#EXTINF:240,Muse Band - Starlight Live", lines[2])
        assertEquals("https://music.youtube.com/watch?v=Pgum6OT_VH8", lines[3])
        assertEquals("#EXTINF:195,Hindia - Evaluasi", lines[4])
        assertEquals("/storage/emulated/0/Music/Hindia - Evaluasi.mp3", lines[5])

        val restoreExported = targetManager.importM3uFromStream(ByteArrayInputStream(m3uText.toByteArray(Charsets.UTF_8)))
        assertTrue(restoreExported is RestoreResult.Success)
        val restoredHeader = targetPlaylists.getPlaylistsWithCount().single()
        assertEquals("Roadtrip Mix", restoredHeader.name)
        assertEquals(2, restoredHeader.trackCount)

        // Verify parsing of all supported YouTube hosts, Windows drive paths, and skipping unsafe lines.
        val variantM3u = """
            #EXTM3U
            #PLAYLIST:Variants
            #EXTINF:180,Artist One - Track One
            https://www.youtube.com/watch?v=AAAAAAAAAAA&list=PL123
            #EXTINF:200,Artist Two - Track Two
            https://m.youtube.com/watch?v=BBBBBBBBBBB
            #EXTINF:210,Artist Three - Track Three
            https://youtu.be/CCCCCCCCCCC?si=abc
            #EXTINF:150,Evil Host - Bad
            https://evil.example.com/watch?v=DDDDDDDDDDD
            #EXTINF:150,Userinfo Trick - Bad
            https://music.youtube.com@evil.example.com/watch?v=EEEEEEEEEEE
            #EXTINF:150,JS - Bad
            javascript:alert(1)
            #EXTINF:150,Traversal - Bad
            /storage/emulated/0/Music/../../etc/passwd
            #EXTINF:190,Local Win - Song
            C:\Users\Music\Song.mp3
        """.trimIndent()

        val variantRestore = targetManager.importM3uFromStream(ByteArrayInputStream(variantM3u.toByteArray(Charsets.UTF_8)))
        assertTrue(variantRestore is RestoreResult.Success)
        val variantSummary = (variantRestore as RestoreResult.Success).summary
        assertEquals(4, variantSummary.tracksAdded)
        assertEquals(4, variantSummary.tracksSkippedInvalid)
        val variantPlaylist = targetPlaylists.getPlaylistsWithCount().first { it.name == "Variants" }
        val variantTracks = targetPlaylists.getPlaylistTracks(variantPlaylist.playlistId)
        assertEquals(listOf("AAAAAAAAAAA", "BBBBBBBBBBB", "CCCCCCCCCCC", ""), variantTracks.map { it.videoId })
        assertEquals("C:\\Users\\Music\\Song.mp3", variantTracks.last().localFilePath)
    }

    @Test
    fun idempotentMerge_restoringJsonAndM3uTwicePreservesLocalDataWithoutDuplicatesOrDoubleCount(): Unit = runBlocking {
        // Pre-populate target DB with distinct local playlist, overlapping playlist track, local file binding, and stats.
        targetDb.trackDao().upsert(
            TrackEntity(
                trackId = "local-uuid-1",
                canonicalKey = "muse::hysteria",
                title = "Hysteria",
                artist = "Muse",
                videoId = "3dm_5qWWDV8",
                localFilePath = "/storage/emulated/0/Download/YTMusic2/Downloads/Muse - Hysteria.mp3",
                localFileUri = "content://media/external/audio/1",
                playCount = 10,
                totalListenMs = 2_270_000L,
                lastPlayedAtMs = 1_719_500_000_000L
            )
        )
        targetDb.listeningStatsDao().insertPlayEvents(
            listOf(
                PlayEventEntity(
                    trackId = "local-uuid-1",
                    canonicalKey = "muse::hysteria",
                    title = "Hysteria",
                    artist = "Muse",
                    timestampMs = 1_719_500_000_000L,
                    listenMs = 227_000L,
                    countedPlay = true,
                    isOffline = true
                )
            )
        )
        targetDb.listeningStatsDao().upsertMeta(
            ListeningMetaEntity(
                id = ListeningMetaEntity.SINGLETON_ID,
                smartAutoDownloadMode = SmartAutoDownloadMode.SUGGEST.name,
                autoDownloadThreshold = 5,
                allTimeListenMs = 5_000_000L,
                allTimePlayCount = 20,
                allTimeAdsSkipped = 8,
                allTimeAdSecondsSaved = 120,
                legacyMigrationDone = true
            )
        )
        targetPlaylists.createPlaylist(
            name = "Keep Local",
            initialTracks = listOf(
                PlaylistTrackInput(
                    sourceType = PlaylistSourceType.OFFLINE,
                    title = "Local Only",
                    artist = "Indie",
                    localFilePath = "/tmp/local_only.mp3"
                )
            )
        )
        targetPlaylists.createPlaylist(
            name = "Shared Mix",
            initialTracks = listOf(
                PlaylistTrackInput(
                    sourceType = PlaylistSourceType.ONLINE,
                    title = "Hysteria",
                    artist = "Muse",
                    videoId = "3dm_5qWWDV8"
                )
            )
        )

        // Build backup JSON containing duplicate entries inside the payload itself plus overlapping stats.
        val backupJson = """
            {
              "schemaVersion": 1,
              "exportedAtMs": 1720000000000,
              "playlists": [
                {
                  "name": "  shared   mix ",
                  "tracks": [
                    {
                      "sourceType": "ONLINE",
                      "title": "Hysteria",
                      "artist": "Muse",
                      "canonicalKey": "muse::hysteria",
                      "videoId": "3dm_5qWWDV8",
                      "sortOrder": 0
                    },
                    {
                      "sourceType": "ONLINE",
                      "title": "New Song",
                      "artist": "Artist X",
                      "canonicalKey": "artist x::new song",
                      "videoId": "11111111111",
                      "sortOrder": 1
                    },
                    {
                      "sourceType": "ONLINE",
                      "title": "New Song Duplicate",
                      "artist": "Artist X",
                      "canonicalKey": "artist x::new song",
                      "videoId": "11111111111",
                      "sortOrder": 2
                    }
                  ]
                }
              ],
              "stats": {
                "meta": {
                  "smartAutoDownloadMode": "AUTO",
                  "autoDownloadThreshold": 2,
                  "allTimeListenMs": 3000000,
                  "allTimePlayCount": 30,
                  "allTimeAdsSkipped": 5,
                  "allTimeAdSecondsSaved": 200
                },
                "tracks": [
                  {
                    "trackKey": "muse::hysteria",
                    "title": "Hysteria",
                    "artist": "Muse",
                    "lastVideoId": "3dm_5qWWDV8",
                    "playCount": 15,
                    "totalListenMs": 1000000,
                    "lastPlayedAtMs": 1719600000000
                  }
                ],
                "playEvents": [
                  {
                    "trackKey": "muse::hysteria",
                    "title": "Hysteria",
                    "artist": "Muse",
                    "timestampMs": 1719500000000,
                    "listenMs": 227000,
                    "countedPlay": true,
                    "isOffline": true
                  },
                  {
                    "trackKey": "muse::hysteria",
                    "title": "Hysteria",
                    "artist": "Muse",
                    "timestampMs": 1719600000000,
                    "listenMs": 227000,
                    "countedPlay": true,
                    "isOffline": false
                  }
                ],
                "adSkipEvents": [
                  {
                    "timestampMs": 1719700000000,
                    "count": 2,
                    "durationSeconds": 30
                  }
                ]
              }
            }
        """.trimIndent()

        val firstJson = targetManager.importJsonFromStream(ByteArrayInputStream(backupJson.toByteArray(Charsets.UTF_8)))
        assertTrue(firstJson is RestoreResult.Success)
        val firstSummary = (firstJson as RestoreResult.Success).summary
        assertEquals(0, firstSummary.playlistsCreated)
        assertEquals(1, firstSummary.playlistsMerged)
        assertEquals(1, firstSummary.tracksAdded)
        assertEquals(2, firstSummary.tracksSkippedDuplicate)
        assertEquals(1, firstSummary.statsTracksMerged)
        assertEquals(1, firstSummary.playEventsAdded)
        assertEquals(1, firstSummary.adSkipEventsAdded)

        val secondJson = targetManager.importJsonFromStream(ByteArrayInputStream(backupJson.toByteArray(Charsets.UTF_8)))
        assertTrue(secondJson is RestoreResult.Success)
        val secondSummary = (secondJson as RestoreResult.Success).summary
        assertEquals(0, secondSummary.tracksAdded)
        assertEquals(3, secondSummary.tracksSkippedDuplicate)
        assertEquals(0, secondSummary.statsTracksMerged)
        assertEquals(0, secondSummary.playEventsAdded)
        assertEquals(0, secondSummary.adSkipEventsAdded)

        // Verify local file bindings survived and maxOf prevented double-counting.
        val mergedTrack = targetDb.trackDao().findByCanonicalKey("muse::hysteria")!!
        assertEquals("local-uuid-1", mergedTrack.trackId)
        assertEquals(
            "/storage/emulated/0/Download/YTMusic2/Downloads/Muse - Hysteria.mp3",
            mergedTrack.localFilePath
        )
        assertEquals("content://media/external/audio/1", mergedTrack.localFileUri)
        assertEquals(15, mergedTrack.playCount)
        assertEquals(2_270_000L, mergedTrack.totalListenMs)
        assertEquals(1_719_600_000_000L, mergedTrack.lastPlayedAtMs)

        val meta = targetDb.listeningStatsDao().getMeta()!!
        assertEquals(SmartAutoDownloadMode.SUGGEST.name, meta.smartAutoDownloadMode)
        assertEquals(5, meta.autoDownloadThreshold)
        assertEquals(5_000_000L, meta.allTimeListenMs)
        assertEquals(30, meta.allTimePlayCount)
        assertEquals(8, meta.allTimeAdsSkipped)
        assertEquals(200, meta.allTimeAdSecondsSaved)
        assertEquals(2, targetDb.listeningStatsDao().getAllPlayEvents().size)
        assertEquals(1, targetDb.listeningStatsDao().getAllAdSkipEvents().size)

        // Now restore the same M3U twice into the same existing playlist.
        val m3u = """
            #EXTM3U
            #PLAYLIST:shared mix
            #EXTINF:227,Muse - Hysteria
            https://music.youtube.com/watch?v=3dm_5qWWDV8
            #EXTINF:210,Artist Y - M3u Added
            https://music.youtube.com/watch?v=22222222222
            #EXTINF:210,Artist Y - M3u Added
            https://music.youtube.com/watch?v=22222222222
        """.trimIndent()
        val firstM3u = targetManager.importM3uFromStream(ByteArrayInputStream(m3u.toByteArray(Charsets.UTF_8)))
        assertTrue(firstM3u is RestoreResult.Success)
        assertEquals(1, (firstM3u as RestoreResult.Success).summary.tracksAdded)
        assertEquals(2, firstM3u.summary.tracksSkippedDuplicate)

        val secondM3u = targetManager.importM3uFromStream(ByteArrayInputStream(m3u.toByteArray(Charsets.UTF_8)))
        assertTrue(secondM3u is RestoreResult.Success)
        assertEquals(0, (secondM3u as RestoreResult.Success).summary.tracksAdded)
        assertEquals(3, secondM3u.summary.tracksSkippedDuplicate)

        assertEquals(2, targetPlaylists.getPlaylistsWithCount().size)
        val shared = targetPlaylists.getPlaylistsWithCount().first { it.name == "Shared Mix" }
        assertEquals(3, shared.trackCount)
        val keepLocal = targetPlaylists.getPlaylistsWithCount().first { it.name == "Keep Local" }
        assertEquals(1, keepLocal.trackCount)
    }

    @Test
    fun invalidCorruptUnsupportedUnsafeAndOversizedInputs_failCleanlyWithoutMutatingDb(): Unit = runBlocking {
        val existingPlaylist = (targetPlaylists.createPlaylist(
            name = "Protected",
            initialTracks = listOf(
                PlaylistTrackInput(
                    sourceType = PlaylistSourceType.ONLINE,
                    title = "Safe Track",
                    artist = "Safe Artist",
                    videoId = "Pgum6OT_VH8"
                )
            )
        ) as PlaylistWriteResult.Success).value
        targetDb.trackDao().upsert(
            TrackEntity(
                trackId = "safe-track-uuid",
                canonicalKey = "safe artist::safe track",
                title = "Safe Track",
                artist = "Safe Artist",
                videoId = "Pgum6OT_VH8",
                playCount = 3
            )
        )

        val corruptPayloads = listOf(
            "",
            "{bad json",
            "[]",
            """{"playlists": []}""",
            """{"schemaVersion": "1", "playlists": []}""",
            """{"schemaVersion": 0, "playlists": []}""",
            """{"schemaVersion": 2, "playlists": []}""",
            """{"schemaVersion": 1, "playlists": "not-an-array"}""",
            """{"schemaVersion": 1, "playlists": []}""",
            """{"schemaVersion": 1, "playlists": [{"name": "Evil Shell", "tracks": [{"sourceType": "ONLINE", "title": "Bad", "videoId": "invalid"}, {"sourceType": "OFFLINE", "title": "Traversal", "localFilePath": "/storage/emulated/0/Music/../../etc/passwd"}]}]}"""
        )
        for (payload in corruptPayloads) {
            val res = targetManager.importJsonFromStream(ByteArrayInputStream(payload.toByteArray(Charsets.UTF_8)))
            assertTrue("Expected error for payload=$payload", res is RestoreResult.Error)
        }

        val badM3uPayloads = listOf(
            "",
            "not an m3u header\nhttps://music.youtube.com/watch?v=Pgum6OT_VH8",
            "#EXTM3UFOO\nhttps://music.youtube.com/watch?v=Pgum6OT_VH8",
            "#EXTM3U\n",
            "#EXTM3U\nhello world random garbage\n<script>alert(1)</script>",
            "#EXTM3U\nhttps://evil.example.com/watch?v=Pgum6OT_VH8\njavascript:alert(1)\n../secret.mp3"
        )
        for (payload in badM3uPayloads) {
            val res = targetManager.importM3uFromStream(ByteArrayInputStream(payload.toByteArray(Charsets.UTF_8)))
            assertTrue("Expected M3U error for payload=$payload", res is RestoreResult.Error)
        }

        // Stream exceeding default 20 MB limit must abort cleanly without OOM or DB mutation.
        val oversizedBytes = BackupRestoreManager.DEFAULT_MAX_BACKUP_BYTES + 1L
        val oversizedJsonRes = targetManager.importJsonFromStream(repeatingByteStream(oversizedBytes, ' '.code))
        assertTrue(oversizedJsonRes is RestoreResult.Error)
        assertTrue((oversizedJsonRes as RestoreResult.Error).message.contains("20 MB"))

        val oversizedM3uRes = targetManager.importM3uFromStream(repeatingByteStream(oversizedBytes, 'a'.code))
        assertTrue(oversizedM3uRes is RestoreResult.Error)
        assertTrue((oversizedM3uRes as RestoreResult.Error).message.contains("20 MB"))

        // Verify existing DB remained completely untouched.
        val playlists = targetPlaylists.getPlaylistsWithCount()
        assertEquals(1, playlists.size)
        assertEquals(existingPlaylist.playlistId, playlists.first().playlistId)
        assertEquals(1, playlists.first().trackCount)
        assertEquals(3, targetDb.trackDao().findByTrackId("safe-track-uuid")?.playCount)
        assertEquals(0, targetDb.listeningStatsDao().getAllPlayEvents().size)
        assertFalse(BackupRestoreManager.isSafeLocalAudioPath("/a/b\u0000.mp3"))
        assertFalse(BackupRestoreManager.isSafeLocalAudioPath("data:audio/mp3;base64,AAAA"))
        assertFalse(BackupRestoreManager.isSafeLocalAudioPath("hello world garbage"))
        assertFalse(BackupRestoreManager.isSafeLocalAudioPath("<script>alert(1)</script>"))
        assertFalse(BackupRestoreManager.isSafeLocalAudioPath("/"))
        assertFalse(BackupRestoreManager.isSafeLocalAudioPath("C:\\"))
    }

    private fun repeatingByteStream(totalBytes: Long, byteValue: Int): InputStream {
        return object : InputStream() {
            private var remaining = totalBytes

            override fun read(): Int {
                if (remaining <= 0L) return -1
                remaining--
                return byteValue
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (remaining <= 0L) return -1
                val toWrite = minOf(len.toLong(), remaining).toInt()
                b.fill(byteValue.toByte(), off, off + toWrite)
                remaining -= toWrite.toLong()
                return toWrite
            }
        }
    }
}
