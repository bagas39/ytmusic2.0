package com.bagas39.ytmusic2.playlist

import com.bagas39.ytmusic2.stats.AdSkipEventRecord
import com.bagas39.ytmusic2.stats.ListeningStatsStore
import com.bagas39.ytmusic2.stats.PlayEventRecord
import com.bagas39.ytmusic2.stats.SmartAutoDownloadMode
import com.bagas39.ytmusic2.stats.TrackStatEntry
import kotlinx.serialization.Serializable

const val BACKUP_SCHEMA_VERSION = 1

@Serializable
data class BackupEnvelopeDto(
    val schemaVersion: Int = BACKUP_SCHEMA_VERSION,
    val exportedAtMs: Long = 0L,
    val playlists: List<PlaylistBackupDto> = emptyList(),
    val stats: StatsBackupDto? = null
)

@Serializable
data class PlaylistBackupDto(
    val name: String,
    val description: String = "",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val tracks: List<BackupTrackDto> = emptyList()
)

@Serializable
data class BackupTrackDto(
    val sourceType: String,
    val title: String,
    val artist: String = "",
    val canonicalKey: String = "",
    val videoId: String = "",
    val localFilePath: String = "",
    val durationMs: Long = 0L,
    val artworkSource: String = "",
    val sortOrder: Int = 0,
    val addedAtMs: Long = 0L
)

@Serializable
data class StatsBackupDto(
    val meta: ListeningMetaBackupDto = ListeningMetaBackupDto(),
    val tracks: List<TrackStatBackupDto> = emptyList(),
    val playEvents: List<PlayEventBackupDto> = emptyList(),
    val adSkipEvents: List<AdSkipEventBackupDto> = emptyList()
)

@Serializable
data class ListeningMetaBackupDto(
    val smartAutoDownloadMode: String = SmartAutoDownloadMode.SUGGEST.name,
    val autoDownloadThreshold: Int = ListeningStatsStore.DEFAULT_AUTO_DOWNLOAD_THRESHOLD,
    val allTimeListenMs: Long = 0L,
    val allTimePlayCount: Int = 0,
    val allTimeAdsSkipped: Int = 0,
    val allTimeAdSecondsSaved: Int = 0
)

@Serializable
data class TrackStatBackupDto(
    val trackKey: String,
    val title: String,
    val artist: String = "",
    val lastVideoId: String = "",
    val playCount: Int = 0,
    val totalListenMs: Long = 0L,
    val lastPlayedAtMs: Long = 0L,
    val autoDownloadDismissed: Boolean = false,
    val lastAutoDownloadPromptAtMs: Long = 0L
)

@Serializable
data class PlayEventBackupDto(
    val trackKey: String,
    val title: String,
    val artist: String = "",
    val timestampMs: Long = 0L,
    val listenMs: Long = 0L,
    val countedPlay: Boolean = false,
    val isOffline: Boolean = false
)

@Serializable
data class AdSkipEventBackupDto(
    val timestampMs: Long = 0L,
    val count: Int = 0,
    val durationSeconds: Int = 0
)

data class BackupSummary(
    val playlistCount: Int,
    val trackCount: Int,
    val statsTrackCount: Int = 0,
    val playEventCount: Int = 0,
    val adSkipEventCount: Int = 0
)

data class RestoreSummary(
    val playlistsCreated: Int,
    val playlistsMerged: Int,
    val tracksAdded: Int,
    val tracksSkippedDuplicate: Int,
    val tracksSkippedInvalid: Int,
    val statsTracksMerged: Int = 0,
    val playEventsAdded: Int = 0,
    val adSkipEventsAdded: Int = 0
)

sealed interface BackupResult<out T> {
    data class Success<T>(val value: T) : BackupResult<T>
    data class Error(val message: String) : BackupResult<Nothing>
}

sealed interface RestoreResult {
    data class Success(val summary: RestoreSummary) : RestoreResult
    data class Error(val message: String) : RestoreResult
}

internal fun ListeningStatsStore.PersistSnapshot.toStatsBackupDto(): StatsBackupDto {
    return StatsBackupDto(
        meta = ListeningMetaBackupDto(
            smartAutoDownloadMode = smartAutoDownloadMode.name,
            autoDownloadThreshold = autoDownloadThreshold.coerceAtLeast(2),
            allTimeListenMs = allTimeListenMs.coerceAtLeast(0L),
            allTimePlayCount = allTimePlayCount.coerceAtLeast(0),
            allTimeAdsSkipped = allTimeAdsSkipped.coerceAtLeast(0),
            allTimeAdSecondsSaved = allTimeAdSecondsSaved.coerceAtLeast(0)
        ),
        tracks = tracks.map { entry ->
            TrackStatBackupDto(
                trackKey = entry.trackKey,
                title = entry.title,
                artist = entry.artist,
                lastVideoId = entry.lastVideoId,
                playCount = entry.playCount.coerceAtLeast(0),
                totalListenMs = entry.totalListenMs.coerceAtLeast(0L),
                lastPlayedAtMs = entry.lastPlayedAtMs.coerceAtLeast(0L),
                autoDownloadDismissed = entry.autoDownloadDismissed,
                lastAutoDownloadPromptAtMs = entry.lastAutoDownloadPromptAtMs.coerceAtLeast(0L)
            )
        },
        playEvents = playEvents.map { event ->
            PlayEventBackupDto(
                trackKey = event.trackKey,
                title = event.title,
                artist = event.artist,
                timestampMs = event.timestampMs,
                listenMs = event.listenMs,
                countedPlay = event.countedPlay,
                isOffline = event.isOffline
            )
        },
        adSkipEvents = adEvents.map { ad ->
            AdSkipEventBackupDto(
                timestampMs = ad.timestampMs,
                count = ad.count,
                durationSeconds = ad.durationSeconds
            )
        }
    )
}

internal fun StatsBackupDto.toPersistSnapshot(): ListeningStatsStore.PersistSnapshot {
    return ListeningStatsStore.PersistSnapshot(
        smartAutoDownloadMode = SmartAutoDownloadMode.fromName(meta.smartAutoDownloadMode),
        autoDownloadThreshold = meta.autoDownloadThreshold.coerceAtLeast(2),
        allTimeListenMs = meta.allTimeListenMs.coerceAtLeast(0L),
        allTimePlayCount = meta.allTimePlayCount.coerceAtLeast(0),
        allTimeAdsSkipped = meta.allTimeAdsSkipped.coerceAtLeast(0),
        allTimeAdSecondsSaved = meta.allTimeAdSecondsSaved.coerceAtLeast(0),
        tracks = tracks.map { dto ->
            TrackStatEntry(
                trackKey = dto.trackKey,
                title = dto.title,
                artist = dto.artist,
                lastVideoId = dto.lastVideoId,
                playCount = dto.playCount.coerceAtLeast(0),
                totalListenMs = dto.totalListenMs.coerceAtLeast(0L),
                lastPlayedAtMs = dto.lastPlayedAtMs.coerceAtLeast(0L),
                autoDownloadDismissed = dto.autoDownloadDismissed,
                lastAutoDownloadPromptAtMs = dto.lastAutoDownloadPromptAtMs.coerceAtLeast(0L)
            )
        },
        playEvents = playEvents.map { dto ->
            PlayEventRecord(
                trackKey = dto.trackKey,
                title = dto.title,
                artist = dto.artist,
                timestampMs = dto.timestampMs,
                listenMs = dto.listenMs,
                countedPlay = dto.countedPlay,
                isOffline = dto.isOffline
            )
        },
        adEvents = adSkipEvents.map { dto ->
            AdSkipEventRecord(
                timestampMs = dto.timestampMs,
                count = dto.count,
                durationSeconds = dto.durationSeconds
            )
        }
    )
}
