package com.bagas39.ytmusic2.playlist

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.room.Room
import com.bagas39.ytmusic2.data.local.db.ListeningMetaEntity
import com.bagas39.ytmusic2.data.local.db.PlaylistTrackEntity
import com.bagas39.ytmusic2.data.local.db.TrackEntity
import com.bagas39.ytmusic2.data.local.db.YtmDatabase
import com.bagas39.ytmusic2.network.YtmNetworkClient
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class PlaylistRepositoryAndMigrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var database: YtmDatabase
    private lateinit var repository: PlaylistRepository
    private var nowMs: Long = 1_710_000_000_000L

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, YtmDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = PlaylistRepository(
            database = database,
            ioDispatcher = Dispatchers.Unconfined,
            clockMs = { nowMs }
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun migration1To2_validatesSchemaAndPreservesAllV1Data(): Unit = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val dbFile = File(tempFolder.newFolder("migration_v1_v2"), "ytmusic_migration_test.db")
        val schemaJson = readV1SchemaFile().readText(Charsets.UTF_8)
        val schemaRoot = YtmNetworkClient.json.parseToJsonElement(schemaJson).jsonObject
        val dbObject = schemaRoot.getValue("database").jsonObject
        val entities = dbObject.getValue("entities").jsonArray
        val setupQueries = dbObject.getValue("setupQueries").jsonArray

        val v1Helper = object : SQLiteOpenHelper(context, dbFile.absolutePath, null, 1) {
            override fun onCreate(db: SQLiteDatabase) {
                for (entityElem in entities) {
                    val entity = entityElem.jsonObject
                    val tableName = entity.getValue("tableName").jsonPrimitive.content
                    val createSql = entity.getValue("createSql").jsonPrimitive.content
                        .replace("\${TABLE_NAME}", tableName)
                    db.execSQL(createSql)
                    val indices = entity["indices"]?.jsonArray ?: continue
                    for (idxElem in indices) {
                        val idxSql = idxElem.jsonObject.getValue("createSql").jsonPrimitive.content
                            .replace("\${TABLE_NAME}", tableName)
                        db.execSQL(idxSql)
                    }
                }
                for (setupElem in setupQueries) {
                    db.execSQL(setupElem.jsonPrimitive.content)
                }
            }

            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }

        val trackValues = ContentValues().apply {
            put("track_id", "uuid-v1-track-1")
            put("canonical_key", "muse::hysteria")
            put("title", "Hysteria")
            put("artist", "Muse")
            put("album", "Absolution")
            put("video_id", "3dm_5qWWDV8")
            put("local_file_path", "/storage/emulated/0/Download/YTMusic2/Downloads/Muse - Hysteria.mp3")
            put("local_file_uri", "")
            put("local_file_size_bytes", 4_200_000L)
            put("local_file_last_modified_ms", 1_700_000_000_000L)
            put("duration_ms", 227_000L)
            put("artwork_source", "https://example.com/hysteria.jpg")
            put("play_count", 7)
            put("total_listen_ms", 1_589_000L)
            put("last_played_at_ms", 1_700_123_456_000L)
            put("auto_download_dismissed", 0)
            put("last_auto_download_prompt_at_ms", 0L)
            put("created_at_ms", 1_699_000_000_000L)
            put("updated_at_ms", 1_700_123_456_000L)
        }
        val playEventValues = ContentValues().apply {
            put("track_id", "uuid-v1-track-1")
            put("canonical_key", "muse::hysteria")
            put("title", "Hysteria")
            put("artist", "Muse")
            put("timestamp_ms", 1_700_123_456_000L)
            put("listen_ms", 227_000L)
            put("counted_play", 1)
            put("is_offline", 0)
        }
        val adSkipValues = ContentValues().apply {
            put("timestamp_ms", 1_700_123_000_000L)
            put("count", 3)
            put("duration_seconds", 45)
        }
        val metaValues = ContentValues().apply {
            put("id", ListeningMetaEntity.SINGLETON_ID)
            put("smart_auto_download_mode", "AUTO")
            put("auto_download_threshold", 4)
            put("all_time_listen_ms", 1_589_000L)
            put("all_time_play_count", 7)
            put("all_time_ads_skipped", 3)
            put("all_time_ad_seconds_saved", 45)
            put("legacy_migration_done", 1)
        }

        v1Helper.writableDatabase.use { v1Db ->
            assertEquals(1, v1Db.version)
            assertTrue(v1Db.insert("tracks", null, trackValues) > 0L)
            assertTrue(v1Db.insert("play_events", null, playEventValues) > 0L)
            assertTrue(v1Db.insert("ad_skip_events", null, adSkipValues) > 0L)
            assertTrue(v1Db.insert("listening_meta", null, metaValues) > 0L)
        }
        v1Helper.close()

        val migratedDb = Room.databaseBuilder(context, YtmDatabase::class.java, dbFile.absolutePath)
            .addMigrations(YtmDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()
        try {
            // Triggers MIGRATION_1_2 plus Room's built-in onValidateSchema verification against v2.
            val migratedTracks = migratedDb.trackDao().getAllTracks()
            assertEquals(1, migratedTracks.size)
            assertEquals("uuid-v1-track-1", migratedTracks.first().trackId)
            assertEquals("muse::hysteria", migratedTracks.first().canonicalKey)
            assertEquals(7, migratedTracks.first().playCount)
            assertEquals(1_589_000L, migratedTracks.first().totalListenMs)

            val migratedPlayEvents = migratedDb.listeningStatsDao().getAllPlayEvents()
            assertEquals(1, migratedPlayEvents.size)
            assertEquals("uuid-v1-track-1", migratedPlayEvents.first().trackId)
            assertTrue(migratedPlayEvents.first().countedPlay)

            val migratedAds = migratedDb.listeningStatsDao().getAllAdSkipEvents()
            assertEquals(1, migratedAds.size)
            assertEquals(3, migratedAds.first().count)
            assertEquals(45, migratedAds.first().durationSeconds)

            val migratedMeta = migratedDb.listeningStatsDao().getMeta()
            assertNotNull(migratedMeta)
            assertEquals("AUTO", migratedMeta!!.smartAutoDownloadMode)
            assertEquals(4, migratedMeta.autoDownloadThreshold)
            assertEquals(7, migratedMeta.allTimePlayCount)
            assertTrue(migratedMeta.legacyMigrationDone)

            assertEquals(2, migratedDb.openHelper.readableDatabase.version)

            val migratedRepo = PlaylistRepository(
                database = migratedDb,
                ioDispatcher = Dispatchers.Unconfined,
                clockMs = { nowMs }
            )
            val created = migratedRepo.createPlaylist(
                name = "Favorites",
                initialTracks = listOf(
                    PlaylistTrackInput(
                        sourceType = PlaylistSourceType.ONLINE,
                        title = "Hysteria (Official Video)",
                        artist = "Muse • Topic",
                        videoId = "3dm_5qWWDV8"
                    )
                )
            )
            assertTrue(created is PlaylistWriteResult.Success)
            val playlistId = (created as PlaylistWriteResult.Success).value.playlistId
            val savedTracks = migratedRepo.getPlaylistTracks(playlistId)
            assertEquals(1, savedTracks.size)
            assertEquals("uuid-v1-track-1", savedTracks.first().trackId)
            assertEquals("muse::hysteria", savedTracks.first().canonicalKey)

            assertTrue(migratedRepo.deletePlaylist(playlistId))
            assertTrue(migratedRepo.getPlaylistTracks(playlistId).isEmpty())
            assertEquals(1, migratedDb.trackDao().getAllTracks().size)
        } finally {
            migratedDb.close()
        }
    }

    @Test
    fun createRenameAndMixedTracks_enforceValidationAndLinkExistingTrackUuid(): Unit = runBlocking {
        val existing = TrackEntity(
            trackId = "existing-uuid-42",
            canonicalKey = "hindia::evaluasi",
            title = "Evaluasi",
            artist = "Hindia",
            videoId = "vEval123456",
            playCount = 5,
            totalListenMs = 950_000L
        )
        database.trackDao().upsert(existing)

        assertTrue(repository.createPlaylist("   ") is PlaylistWriteResult.ValidationError)

        val invalidOnline = repository.createPlaylist(
            name = "Invalid Online",
            initialTracks = listOf(
                PlaylistTrackInput(
                    sourceType = PlaylistSourceType.ONLINE,
                    title = "No VideoId",
                    artist = "Artist",
                    videoId = "   "
                )
            )
        )
        assertTrue(invalidOnline is PlaylistWriteResult.ValidationError)
        assertTrue(repository.getPlaylistsWithCount().isEmpty())

        val invalidOffline = repository.createPlaylist(
            name = "Invalid Offline",
            initialTracks = listOf(
                PlaylistTrackInput(
                    sourceType = PlaylistSourceType.OFFLINE,
                    title = "No Path",
                    artist = "Artist",
                    localFilePath = ""
                )
            )
        )
        assertTrue(invalidOffline is PlaylistWriteResult.ValidationError)
        assertTrue(repository.getPlaylistsWithCount().isEmpty())

        val created = repository.createPlaylist(
            name = "Lagu Kerja",
            description = "Campuran online & offline",
            initialTracks = listOf(
                PlaylistTrackInput(
                    sourceType = PlaylistSourceType.ONLINE,
                    title = "Evaluasi (Official Video)",
                    artist = "Hindia • Topic",
                    videoId = "vEval123456",
                    durationMs = 195_000L
                ),
                PlaylistTrackInput(
                    sourceType = PlaylistSourceType.OFFLINE,
                    title = "Feast - Nina",
                    localFilePath = "/storage/emulated/0/Download/YTMusic2/Downloads/Feast - Nina.mp3",
                    durationMs = 240_000L
                )
            )
        )
        assertTrue(created is PlaylistWriteResult.Success)
        val playlist = (created as PlaylistWriteResult.Success).value

        // Case-insensitive and whitespace-collapsed duplicate names must be rejected cleanly.
        assertTrue(repository.createPlaylist("  lagu   kerja ") is PlaylistWriteResult.DuplicateName)

        val second = repository.createPlaylist("Gym") as PlaylistWriteResult.Success
        assertTrue(repository.renamePlaylist(second.value.playlistId, "LAGU KERJA") is PlaylistWriteResult.DuplicateName)
        assertTrue(repository.renamePlaylist(playlist.playlistId, "   ") is PlaylistWriteResult.ValidationError)

        // Renaming the same playlist with different casing is allowed.
        nowMs += 5_000L
        val renamed = repository.renamePlaylist(playlist.playlistId, "Lagu   Kerja Fokus", "Updated")
        assertTrue(renamed is PlaylistWriteResult.Success)
        assertEquals("Lagu   Kerja Fokus", (renamed as PlaylistWriteResult.Success).value.name)
        assertEquals("lagu kerja fokus", renamed.value.normalizedName)

        val playlists = repository.observePlaylistsWithCount().first()
        assertEquals(2, playlists.size)
        val workSummary = playlists.first { it.playlistId == playlist.playlistId }
        assertEquals(2, workSummary.trackCount)
        val gymSummary = playlists.first { it.playlistId == second.value.playlistId }
        assertEquals(0, gymSummary.trackCount)

        val tracks = repository.observePlaylistTracks(playlist.playlistId).first()
        assertEquals(2, tracks.size)
        assertEquals(PlaylistTrackEntity.SOURCE_ONLINE, tracks[0].sourceType)
        assertEquals("existing-uuid-42", tracks[0].trackId)
        assertEquals("hindia::evaluasi", tracks[0].canonicalKey)
        assertEquals(0, tracks[0].sortOrder)
        assertEquals(PlaylistTrackEntity.SOURCE_OFFLINE, tracks[1].sourceType)
        assertEquals("feast::nina", tracks[1].canonicalKey)
        assertEquals(1, tracks[1].sortOrder)

        // Existing track listening stats remain untouched.
        val untouchedStats = database.trackDao().findByTrackId("existing-uuid-42")
        assertEquals(5, untouchedStats?.playCount)
        assertEquals(950_000L, untouchedStats?.totalListenMs)
    }

    @Test
    fun reorderAddRemoveAndReplace_keepDeterministicSortOrder(): Unit = runBlocking {
        val playlist = (repository.createPlaylist("Mix") as PlaylistWriteResult.Success).value
        val pid = playlist.playlistId

        val t1 = (repository.addTrackToPlaylist(
            pid,
            PlaylistTrackInput(PlaylistSourceType.ONLINE, "Song One", "Artist A", videoId = "vid11111111")
        ) as PlaylistWriteResult.Success).value
        val t2 = (repository.addTrackToPlaylist(
            pid,
            PlaylistTrackInput(PlaylistSourceType.OFFLINE, "Song Two", "Artist B", localFilePath = "/tmp/two.mp3")
        ) as PlaylistWriteResult.Success).value
        val t3 = (repository.addTrackToPlaylist(
            pid,
            PlaylistTrackInput(PlaylistSourceType.ONLINE, "Song Three", "Artist C", videoId = "vid33333333")
        ) as PlaylistWriteResult.Success).value

        assertEquals(listOf(0, 1, 2), listOf(t1.sortOrder, t2.sortOrder, t3.sortOrder))
        assertTrue(t1.entryId > 0L && t2.entryId > t1.entryId && t3.entryId > t2.entryId)
        assertEquals(listOf(0, 1, 2), repository.getPlaylistTracks(pid).map { it.sortOrder })

        // Invalid reorder payloads must fail without mutating existing ordering.
        assertTrue(repository.reorderTracks(pid, listOf(t1.entryId, t2.entryId)) is PlaylistWriteResult.ValidationError)
        assertTrue(repository.reorderTracks(pid, listOf(t1.entryId, t1.entryId, t3.entryId)) is PlaylistWriteResult.ValidationError)
        assertTrue(repository.reorderTracks(pid, listOf(t1.entryId, t2.entryId, 9999L)) is PlaylistWriteResult.ValidationError)
        assertEquals(
            listOf(t1.entryId, t2.entryId, t3.entryId),
            repository.getPlaylistTracks(pid).map { it.entryId }
        )

        nowMs += 1_000L
        assertTrue(repository.reorderTracks(pid, listOf(t3.entryId, t1.entryId, t2.entryId)) is PlaylistWriteResult.Success)
        val reordered = repository.getPlaylistTracks(pid)
        assertEquals(listOf(t3.entryId, t1.entryId, t2.entryId), reordered.map { it.entryId })
        assertEquals(listOf(0, 1, 2), reordered.map { it.sortOrder })

        assertTrue(repository.removeTrackEntry(pid, t1.entryId))
        val afterRemove = repository.getPlaylistTracks(pid)
        assertEquals(listOf(t3.entryId, t2.entryId), afterRemove.map { it.entryId })
        assertEquals(listOf(0, 1), afterRemove.map { it.sortOrder })

        // Invalid replace must not wipe existing tracks.
        val invalidReplace = repository.replacePlaylistTracks(
            pid,
            listOf(PlaylistTrackInput(PlaylistSourceType.ONLINE, "Bad", "Artist", videoId = ""))
        )
        assertTrue(invalidReplace is PlaylistWriteResult.ValidationError)
        assertEquals(2, repository.getPlaylistTracks(pid).size)

        val validReplace = repository.replacePlaylistTracks(
            pid,
            listOf(
                PlaylistTrackInput(PlaylistSourceType.OFFLINE, "Replaced A", "Band", localFilePath = "/tmp/a.mp3"),
                PlaylistTrackInput(PlaylistSourceType.ONLINE, "Replaced B", "Band", videoId = "vidBBBBBBBB")
            )
        )
        assertTrue(validReplace is PlaylistWriteResult.Success)
        val replaced = repository.getPlaylistTracks(pid)
        assertEquals(listOf("Replaced A", "Replaced B"), replaced.map { it.title })
        assertEquals(listOf(0, 1), replaced.map { it.sortOrder })
    }

    @Test
    fun deletePlaylist_cascadesPlaylistTracksWithoutTouchingTracksOrOtherPlaylists(): Unit = runBlocking {
        val sharedTrack = TrackEntity(
            trackId = "keep-track-uuid",
            canonicalKey = "muse::starlight",
            title = "Starlight",
            artist = "Muse",
            videoId = "Pgum6OT_VH8",
            playCount = 9
        )
        database.trackDao().upsert(sharedTrack)

        val p1 = (repository.createPlaylist(
            name = "To Delete",
            initialTracks = listOf(
                PlaylistTrackInput(PlaylistSourceType.ONLINE, "Starlight", "Muse", videoId = "Pgum6OT_VH8"),
                PlaylistTrackInput(PlaylistSourceType.OFFLINE, "Local Song", "Artist", localFilePath = "/tmp/local.mp3")
            )
        ) as PlaylistWriteResult.Success).value
        val p2 = (repository.createPlaylist(
            name = "Keeper",
            initialTracks = listOf(
                PlaylistTrackInput(PlaylistSourceType.ONLINE, "Starlight", "Muse", videoId = "Pgum6OT_VH8")
            )
        ) as PlaylistWriteResult.Success).value

        assertEquals(2, countPlaylistTrackRows(p1.playlistId))
        assertEquals(1, countPlaylistTrackRows(p2.playlistId))

        assertTrue(repository.deletePlaylist(p1.playlistId))
        assertFalse(repository.deletePlaylist(p1.playlistId))
        assertNull(repository.getPlaylist(p1.playlistId))
        assertEquals(0, countPlaylistTrackRows(p1.playlistId))
        assertEquals(1, countPlaylistTrackRows(p2.playlistId))

        val preservedTrack = database.trackDao().findByTrackId("keep-track-uuid")
        assertNotNull(preservedTrack)
        assertEquals(9, preservedTrack!!.playCount)
    }

    private fun countPlaylistTrackRows(playlistId: String): Int {
        database.openHelper.readableDatabase.query(
            "SELECT COUNT(*) FROM playlist_tracks WHERE playlist_id = ?",
            arrayOf<Any>(playlistId)
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    private fun readV1SchemaFile(): File {
        val relative = "com.bagas39.ytmusic2.data.local.db.YtmDatabase/1.json"
        val candidates = listOf(
            File("schemas/$relative"),
            File("app/schemas/$relative")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate Room v1 schema JSON in $candidates (cwd=${File(".").absolutePath})")
    }
}
