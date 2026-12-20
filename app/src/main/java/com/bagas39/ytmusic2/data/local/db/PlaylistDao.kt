package com.bagas39.ytmusic2.data.local.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class PlaylistWithCount(
    @ColumnInfo(name = "playlist_id")
    val playlistId: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "normalized_name")
    val normalizedName: String,
    @ColumnInfo(name = "description")
    val description: String,
    @ColumnInfo(name = "created_at_ms")
    val createdAtMs: Long,
    @ColumnInfo(name = "updated_at_ms")
    val updatedAtMs: Long,
    @ColumnInfo(name = "track_count")
    val trackCount: Int
)

@Dao
interface PlaylistDao {

    @Query(
        "SELECT p.playlist_id, p.name, p.normalized_name, p.description, " +
            "p.created_at_ms, p.updated_at_ms, COUNT(pt.entry_id) AS track_count " +
            "FROM playlists p " +
            "LEFT JOIN playlist_tracks pt ON p.playlist_id = pt.playlist_id " +
            "GROUP BY p.playlist_id " +
            "ORDER BY p.updated_at_ms DESC, p.name COLLATE NOCASE ASC"
    )
    fun observePlaylistsWithCount(): Flow<List<PlaylistWithCount>>

    @Query(
        "SELECT p.playlist_id, p.name, p.normalized_name, p.description, " +
            "p.created_at_ms, p.updated_at_ms, COUNT(pt.entry_id) AS track_count " +
            "FROM playlists p " +
            "LEFT JOIN playlist_tracks pt ON p.playlist_id = pt.playlist_id " +
            "GROUP BY p.playlist_id " +
            "ORDER BY p.updated_at_ms DESC, p.name COLLATE NOCASE ASC"
    )
    suspend fun getPlaylistsWithCount(): List<PlaylistWithCount>

    @Query(
        "SELECT * FROM playlist_tracks " +
            "WHERE playlist_id = :playlistId " +
            "ORDER BY sort_order ASC, entry_id ASC"
    )
    fun observePlaylistTracks(playlistId: String): Flow<List<PlaylistTrackEntity>>

    @Query(
        "SELECT * FROM playlist_tracks " +
            "WHERE playlist_id = :playlistId " +
            "ORDER BY sort_order ASC, entry_id ASC"
    )
    suspend fun getPlaylistTracks(playlistId: String): List<PlaylistTrackEntity>

    @Query("SELECT * FROM playlists WHERE playlist_id = :playlistId LIMIT 1")
    suspend fun getPlaylistById(playlistId: String): PlaylistEntity?

    @Query("SELECT * FROM playlists WHERE normalized_name = :normalizedName LIMIT 1")
    suspend fun findPlaylistByNormalizedName(normalizedName: String): PlaylistEntity?

    @Query("SELECT MAX(sort_order) FROM playlist_tracks WHERE playlist_id = :playlistId")
    suspend fun getMaxSortOrder(playlistId: String): Int?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Update
    suspend fun updatePlaylist(playlist: PlaylistEntity): Int

    @Query("UPDATE playlists SET updated_at_ms = :updatedAtMs WHERE playlist_id = :playlistId")
    suspend fun updatePlaylistTimestamp(playlistId: String, updatedAtMs: Long): Int

    @Query("DELETE FROM playlists WHERE playlist_id = :playlistId")
    suspend fun deletePlaylistById(playlistId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTrack(track: PlaylistTrackEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTracks(tracks: List<PlaylistTrackEntity>): List<Long>

    @Query(
        "UPDATE playlist_tracks SET sort_order = :sortOrder " +
            "WHERE entry_id = :entryId AND playlist_id = :playlistId"
    )
    suspend fun updateTrackSortOrder(entryId: Long, playlistId: String, sortOrder: Int): Int

    @Query("DELETE FROM playlist_tracks WHERE entry_id = :entryId AND playlist_id = :playlistId")
    suspend fun deleteTrackEntry(entryId: Long, playlistId: String): Int

    @Query("DELETE FROM playlist_tracks WHERE playlist_id = :playlistId")
    suspend fun deleteTracksForPlaylist(playlistId: String)

    @Transaction
    suspend fun createPlaylistWithTracks(
        playlist: PlaylistEntity,
        tracks: List<PlaylistTrackEntity>
    ) {
        insertPlaylist(playlist)
        if (tracks.isNotEmpty()) {
            val ordered = tracks.mapIndexed { index, track ->
                track.copy(
                    entryId = 0L,
                    playlistId = playlist.playlistId,
                    sortOrder = index
                )
            }
            insertTracks(ordered)
        }
    }

    @Transaction
    suspend fun addTrackToPlaylist(
        track: PlaylistTrackEntity,
        updatedAtMs: Long
    ): PlaylistTrackEntity {
        val nextSortOrder = (getMaxSortOrder(track.playlistId) ?: -1) + 1
        val toInsert = track.copy(
            entryId = 0L,
            sortOrder = nextSortOrder
        )
        val entryId = insertTrack(toInsert)
        updatePlaylistTimestamp(track.playlistId, updatedAtMs)
        return toInsert.copy(entryId = entryId)
    }

    @Transaction
    suspend fun reorderTracks(
        playlistId: String,
        orderedEntryIds: List<Long>,
        updatedAtMs: Long
    ): Boolean {
        val existing = getPlaylistTracks(playlistId)
        val existingIds = existing.map { it.entryId }
        if (orderedEntryIds.size != existingIds.size ||
            orderedEntryIds.toSet() != existingIds.toSet()
        ) {
            return false
        }
        orderedEntryIds.forEachIndexed { index, entryId ->
            updateTrackSortOrder(entryId = entryId, playlistId = playlistId, sortOrder = index)
        }
        updatePlaylistTimestamp(playlistId, updatedAtMs)
        return true
    }

    @Transaction
    suspend fun replacePlaylistTracks(
        playlistId: String,
        tracks: List<PlaylistTrackEntity>,
        updatedAtMs: Long
    ) {
        deleteTracksForPlaylist(playlistId)
        if (tracks.isNotEmpty()) {
            val ordered = tracks.mapIndexed { index, track ->
                track.copy(
                    entryId = 0L,
                    playlistId = playlistId,
                    sortOrder = index
                )
            }
            insertTracks(ordered)
        }
        updatePlaylistTimestamp(playlistId, updatedAtMs)
    }
}
