package com.bagas39.ytmusic2.data.local.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.bagas39.ytmusic2.stats.ListeningStatsStore
import com.bagas39.ytmusic2.stats.SmartAutoDownloadMode

/**
 * Unified track entity uniting online YouTube Music metadata, offline MP3 file identity,
 * and cumulative Local Wrapped statistics under a stable UUID primary key.
 */
@Entity(
    tableName = "tracks",
    indices = [
        Index(value = ["canonical_key"], unique = true),
        Index(value = ["video_id"]),
        Index(value = ["local_file_path"]),
        Index(value = ["last_played_at_ms"])
    ]
)
data class TrackEntity(
    @PrimaryKey
    @ColumnInfo(name = "track_id")
    val trackId: String,
    @ColumnInfo(name = "canonical_key")
    val canonicalKey: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "artist")
    val artist: String = "",
    @ColumnInfo(name = "album")
    val album: String = "",
    @ColumnInfo(name = "video_id")
    val videoId: String = "",
    @ColumnInfo(name = "local_file_path")
    val localFilePath: String = "",
    @ColumnInfo(name = "local_file_uri")
    val localFileUri: String = "",
    @ColumnInfo(name = "local_file_size_bytes")
    val localFileSizeBytes: Long = 0L,
    @ColumnInfo(name = "local_file_last_modified_ms")
    val localFileLastModifiedMs: Long = 0L,
    @ColumnInfo(name = "duration_ms")
    val durationMs: Long = 0L,
    @ColumnInfo(name = "artwork_source")
    val artworkSource: String = "",
    @ColumnInfo(name = "play_count")
    val playCount: Int = 0,
    @ColumnInfo(name = "total_listen_ms")
    val totalListenMs: Long = 0L,
    @ColumnInfo(name = "last_played_at_ms")
    val lastPlayedAtMs: Long = 0L,
    @ColumnInfo(name = "auto_download_dismissed")
    val autoDownloadDismissed: Boolean = false,
    @ColumnInfo(name = "last_auto_download_prompt_at_ms")
    val lastAutoDownloadPromptAtMs: Long = 0L,
    @ColumnInfo(name = "created_at_ms")
    val createdAtMs: Long = 0L,
    @ColumnInfo(name = "updated_at_ms")
    val updatedAtMs: Long = 0L
)

@Entity(
    tableName = "play_events",
    indices = [
        Index(value = ["timestamp_ms"]),
        Index(value = ["track_id"]),
        Index(value = ["canonical_key"])
    ]
)
data class PlayEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(name = "track_id")
    val trackId: String,
    @ColumnInfo(name = "canonical_key")
    val canonicalKey: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "artist")
    val artist: String,
    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long,
    @ColumnInfo(name = "listen_ms")
    val listenMs: Long,
    @ColumnInfo(name = "counted_play")
    val countedPlay: Boolean,
    @ColumnInfo(name = "is_offline")
    val isOffline: Boolean
)

@Entity(
    tableName = "ad_skip_events",
    indices = [
        Index(value = ["timestamp_ms"])
    ]
)
data class AdSkipEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long,
    @ColumnInfo(name = "count")
    val count: Int,
    @ColumnInfo(name = "duration_seconds")
    val durationSeconds: Int
)

@Entity(tableName = "listening_meta")
data class ListeningMetaEntity(
    @PrimaryKey
    val id: Int = SINGLETON_ID,
    @ColumnInfo(name = "smart_auto_download_mode")
    val smartAutoDownloadMode: String = SmartAutoDownloadMode.SUGGEST.name,
    @ColumnInfo(name = "auto_download_threshold")
    val autoDownloadThreshold: Int = ListeningStatsStore.DEFAULT_AUTO_DOWNLOAD_THRESHOLD,
    @ColumnInfo(name = "all_time_listen_ms")
    val allTimeListenMs: Long = 0L,
    @ColumnInfo(name = "all_time_play_count")
    val allTimePlayCount: Int = 0,
    @ColumnInfo(name = "all_time_ads_skipped")
    val allTimeAdsSkipped: Int = 0,
    @ColumnInfo(name = "all_time_ad_seconds_saved")
    val allTimeAdSecondsSaved: Int = 0,
    @ColumnInfo(name = "legacy_migration_done")
    val legacyMigrationDone: Boolean = false
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}

/**
 * Custom playlist header supporting mixed online YouTube Music streams and offline local audio files.
 */
@Entity(
    tableName = "playlists",
    indices = [
        Index(value = ["normalized_name"], unique = true)
    ]
)
data class PlaylistEntity(
    @PrimaryKey
    @ColumnInfo(name = "playlist_id")
    val playlistId: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "normalized_name")
    val normalizedName: String,
    @ColumnInfo(name = "description")
    val description: String = "",
    @ColumnInfo(name = "created_at_ms")
    val createdAtMs: Long = 0L,
    @ColumnInfo(name = "updated_at_ms")
    val updatedAtMs: Long = 0L
)

/**
 * Ordered track entry inside a [PlaylistEntity]. Uses a CASCADE foreign key to `playlists`
 * while keeping `track_id` as a non-destructive reference to `tracks` so clearing listening
 * stats never deletes user playlists.
 */
@Entity(
    tableName = "playlist_tracks",
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["playlist_id"],
            childColumns = ["playlist_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["playlist_id"]),
        Index(value = ["playlist_id", "sort_order"]),
        Index(value = ["track_id"])
    ]
)
data class PlaylistTrackEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "entry_id")
    val entryId: Long = 0L,
    @ColumnInfo(name = "playlist_id")
    val playlistId: String,
    @ColumnInfo(name = "track_id")
    val trackId: String,
    @ColumnInfo(name = "canonical_key")
    val canonicalKey: String,
    @ColumnInfo(name = "source_type")
    val sourceType: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "artist")
    val artist: String = "",
    @ColumnInfo(name = "video_id")
    val videoId: String = "",
    @ColumnInfo(name = "local_file_path")
    val localFilePath: String = "",
    @ColumnInfo(name = "duration_ms")
    val durationMs: Long = 0L,
    @ColumnInfo(name = "artwork_source")
    val artworkSource: String = "",
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int = 0,
    @ColumnInfo(name = "added_at_ms")
    val addedAtMs: Long = 0L
) {
    companion object {
        const val SOURCE_ONLINE = "ONLINE"
        const val SOURCE_OFFLINE = "OFFLINE"
    }
}
