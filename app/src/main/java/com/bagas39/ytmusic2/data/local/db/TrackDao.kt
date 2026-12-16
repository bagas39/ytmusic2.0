package com.bagas39.ytmusic2.data.local.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface TrackDao {

    @Query("SELECT * FROM tracks")
    suspend fun getAllTracks(): List<TrackEntity>

    @Query(
        "SELECT * FROM tracks WHERE play_count > 0 OR total_listen_ms > 0 " +
            "OR auto_download_dismissed = 1 OR last_auto_download_prompt_at_ms > 0"
    )
    suspend fun getTracksWithStats(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE track_id = :trackId LIMIT 1")
    suspend fun findByTrackId(trackId: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE canonical_key = :canonicalKey LIMIT 1")
    suspend fun findByCanonicalKey(canonicalKey: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE video_id = :videoId AND video_id != '' LIMIT 1")
    suspend fun findByVideoId(videoId: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE local_file_path = :filePath AND local_file_path != '' LIMIT 1")
    suspend fun findByLocalFilePath(filePath: String): TrackEntity?

    @Upsert
    suspend fun upsert(track: TrackEntity)

    @Upsert
    suspend fun upsertAll(tracks: List<TrackEntity>)

    @Query(
        "UPDATE tracks SET local_file_path = '', local_file_size_bytes = 0, " +
            "local_file_last_modified_ms = 0, updated_at_ms = :updatedAtMs " +
            "WHERE local_file_path = :filePath"
    )
    suspend fun clearLocalFilePath(filePath: String, updatedAtMs: Long)

    @Query("DELETE FROM tracks WHERE track_id IN (:trackIds)")
    suspend fun deleteByTrackIds(trackIds: List<String>)
}
