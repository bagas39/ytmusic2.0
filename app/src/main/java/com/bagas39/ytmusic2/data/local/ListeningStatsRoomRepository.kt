package com.bagas39.ytmusic2.data.local

import android.content.SharedPreferences
import androidx.room.withTransaction
import com.bagas39.ytmusic2.data.local.db.AdSkipEventEntity
import com.bagas39.ytmusic2.data.local.db.ListeningMetaEntity
import com.bagas39.ytmusic2.data.local.db.PlayEventEntity
import com.bagas39.ytmusic2.data.local.db.TrackEntity
import com.bagas39.ytmusic2.data.local.db.YtmDatabase
import com.bagas39.ytmusic2.stats.AdSkipEventRecord
import com.bagas39.ytmusic2.stats.ListeningStatsStore
import com.bagas39.ytmusic2.stats.PlayEventRecord
import com.bagas39.ytmusic2.stats.SmartAutoDownloadMode
import com.bagas39.ytmusic2.stats.TrackStatEntry

/**
 * Room-backed persistence repository for Local Wrapped history, one-time v1.3.4 TSV migration,
 * and unified track identity across online playback and offline MP3 files.
 */
class ListeningStatsRoomRepository(
    private val database: YtmDatabase,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    private val trackDao = database.trackDao()
    private val statsDao = database.listeningStatsDao()

    suspend fun loadOrMigrateInitialSnapshot(
        legacyStatsPrefs: SharedPreferences?,
        legacyAppPrefs: SharedPreferences?
    ): ListeningStatsStore.PersistSnapshot {
        val meta = statsDao.getMeta()
        if (meta != null && meta.legacyMigrationDone) {
            return readPersistedSnapshot(meta)
        }

        val rawTsv = legacyStatsPrefs?.getString(KEY_LEGACY_STATS_PAYLOAD, null)
        val legacyAds = legacyAppPrefs?.getInt(KEY_LEGACY_ADS_SKIPPED, 0) ?: 0
        val legacyAdSeconds = legacyAppPrefs?.getInt(KEY_LEGACY_AD_SECONDS, 0) ?: 0

        val migratedSnapshot = ListeningStatsStore(clockMs = clockMs).apply {
            restore(rawTsv)
            syncLegacyAdTotals(legacyAds, legacyAdSeconds)
        }.captureSnapshot()

        database.withTransaction {
            saveSnapshotInternal(migratedSnapshot, markMigrationDone = true)
        }

        // Clear legacy prefs only after the Room transaction has committed safely.
        if (!rawTsv.isNullOrBlank()) {
            legacyStatsPrefs?.edit()?.remove(KEY_LEGACY_STATS_PAYLOAD)?.apply()
        }
        if (legacyAppPrefs != null &&
            (legacyAppPrefs.contains(KEY_LEGACY_ADS_SKIPPED) || legacyAppPrefs.contains(KEY_LEGACY_AD_SECONDS))
        ) {
            legacyAppPrefs.edit()
                .remove(KEY_LEGACY_ADS_SKIPPED)
                .remove(KEY_LEGACY_AD_SECONDS)
                .apply()
        }

        return migratedSnapshot
    }

    suspend fun saveSnapshot(snapshot: ListeningStatsStore.PersistSnapshot) {
        database.withTransaction {
            saveSnapshotInternal(snapshot, markMigrationDone = true)
        }
    }

    /**
     * Reads the current Local Wrapped snapshot safely even before `listening_meta` has been initialized.
     */
    suspend fun exportStatsSnapshot(): ListeningStatsStore.PersistSnapshot {
        val meta = statsDao.getMeta() ?: ListeningMetaEntity()
        return readPersistedSnapshot(meta)
    }

    /**
     * Merges a backed-up Local Wrapped snapshot into Room idempotently without deleting or
     * overwriting existing local tracks, file bindings, or event history.
     *
     * `tracksMerged` counts tracks newly inserted or updated from the backup payload.
     */
    suspend fun mergeStatsBackup(backup: ListeningStatsStore.PersistSnapshot): StatsMergeSummary {
        val now = clockMs()
        return database.withTransaction {
            val existingTracks = trackDao.getAllTracks()
            val byKey = existingTracks.associateByTo(HashMap()) { it.canonicalKey }
            val byVideoId = existingTracks
                .filter { it.videoId.isNotBlank() }
                .associateByTo(HashMap()) { it.videoId }

            val canonicalToTrackId = HashMap<String, String>(existingTracks.size + backup.tracks.size)
            existingTracks.forEach { entity ->
                canonicalToTrackId[entity.canonicalKey] = entity.trackId
            }

            val tracksToUpsert = LinkedHashMap<String, TrackEntity>()
            var tracksMerged = 0

            for (entry in backup.tracks) {
                val trimmedKey = entry.trackKey.trim()
                if (trimmedKey.isEmpty()) continue
                val trimmedVideoId = entry.lastVideoId.trim()
                val existing = byKey[trimmedKey]
                    ?: trimmedVideoId.takeIf { it.isNotEmpty() }?.let { byVideoId[it] }

                if (existing == null) {
                    val created = TrackEntity(
                        trackId = TrackIdentity.newTrackId(),
                        canonicalKey = trimmedKey,
                        title = entry.title.trim(),
                        artist = entry.artist.trim(),
                        videoId = trimmedVideoId,
                        playCount = entry.playCount.coerceAtLeast(0),
                        totalListenMs = entry.totalListenMs.coerceAtLeast(0L),
                        lastPlayedAtMs = entry.lastPlayedAtMs.coerceAtLeast(0L),
                        autoDownloadDismissed = entry.autoDownloadDismissed,
                        lastAutoDownloadPromptAtMs = entry.lastAutoDownloadPromptAtMs.coerceAtLeast(0L),
                        createdAtMs = now,
                        updatedAtMs = now
                    )
                    byKey[created.canonicalKey] = created
                    if (created.videoId.isNotBlank()) byVideoId[created.videoId] = created
                    canonicalToTrackId[trimmedKey] = created.trackId
                    tracksToUpsert[created.trackId] = created
                    tracksMerged++
                } else {
                    val merged = existing.copy(
                        title = existing.title.ifBlank { entry.title.trim() },
                        artist = existing.artist.ifBlank { entry.artist.trim() },
                        videoId = existing.videoId.ifBlank { trimmedVideoId },
                        playCount = maxOf(existing.playCount, entry.playCount.coerceAtLeast(0)),
                        totalListenMs = maxOf(existing.totalListenMs, entry.totalListenMs.coerceAtLeast(0L)),
                        lastPlayedAtMs = maxOf(existing.lastPlayedAtMs, entry.lastPlayedAtMs.coerceAtLeast(0L)),
                        autoDownloadDismissed = existing.autoDownloadDismissed || entry.autoDownloadDismissed,
                        lastAutoDownloadPromptAtMs = maxOf(
                            existing.lastAutoDownloadPromptAtMs,
                            entry.lastAutoDownloadPromptAtMs.coerceAtLeast(0L)
                        )
                    )
                    canonicalToTrackId[trimmedKey] = existing.trackId
                    if (merged != existing) {
                        val updated = merged.copy(updatedAtMs = now)
                        byKey[updated.canonicalKey] = updated
                        if (updated.videoId.isNotBlank()) byVideoId[updated.videoId] = updated
                        tracksToUpsert[updated.trackId] = updated
                        tracksMerged++
                    }
                }
            }

            if (tracksToUpsert.isNotEmpty()) {
                trackDao.upsertAll(tracksToUpsert.values.toList())
            }

            val seenPlayKeys = statsDao.getAllPlayEvents()
                .mapTo(HashSet()) {
                    PlayEventNaturalKey(
                        canonicalKey = it.canonicalKey,
                        timestampMs = it.timestampMs,
                        listenMs = it.listenMs,
                        countedPlay = it.countedPlay,
                        isOffline = it.isOffline
                    )
                }
            val newPlayEvents = ArrayList<PlayEventEntity>()
            for (event in backup.playEvents) {
                val trimmedKey = event.trackKey.trim()
                if (trimmedKey.isEmpty() || event.timestampMs < 0L || event.listenMs < 0L) continue
                val key = PlayEventNaturalKey(
                    canonicalKey = trimmedKey,
                    timestampMs = event.timestampMs,
                    listenMs = event.listenMs,
                    countedPlay = event.countedPlay,
                    isOffline = event.isOffline
                )
                if (!seenPlayKeys.add(key)) continue
                newPlayEvents.add(
                    PlayEventEntity(
                        trackId = canonicalToTrackId[trimmedKey] ?: trimmedKey,
                        canonicalKey = trimmedKey,
                        title = event.title.trim(),
                        artist = event.artist.trim(),
                        timestampMs = event.timestampMs,
                        listenMs = event.listenMs,
                        countedPlay = event.countedPlay,
                        isOffline = event.isOffline
                    )
                )
            }
            if (newPlayEvents.isNotEmpty()) {
                statsDao.insertPlayEvents(newPlayEvents)
            }

            val seenAdKeys = statsDao.getAllAdSkipEvents()
                .mapTo(HashSet()) {
                    AdSkipEventNaturalKey(
                        timestampMs = it.timestampMs,
                        count = it.count,
                        durationSeconds = it.durationSeconds
                    )
                }
            val newAdEvents = ArrayList<AdSkipEventEntity>()
            for (ad in backup.adEvents) {
                if (ad.timestampMs < 0L || ad.count <= 0 || ad.durationSeconds < 0) continue
                val key = AdSkipEventNaturalKey(
                    timestampMs = ad.timestampMs,
                    count = ad.count,
                    durationSeconds = ad.durationSeconds
                )
                if (!seenAdKeys.add(key)) continue
                newAdEvents.add(
                    AdSkipEventEntity(
                        timestampMs = ad.timestampMs,
                        count = ad.count,
                        durationSeconds = ad.durationSeconds
                    )
                )
            }
            if (newAdEvents.isNotEmpty()) {
                statsDao.insertAdSkipEvents(newAdEvents)
            }

            val existingMeta = statsDao.getMeta()
            val mergedMeta = ListeningMetaEntity(
                id = ListeningMetaEntity.SINGLETON_ID,
                smartAutoDownloadMode = existingMeta?.smartAutoDownloadMode ?: backup.smartAutoDownloadMode.name,
                autoDownloadThreshold = existingMeta?.autoDownloadThreshold?.coerceAtLeast(2)
                    ?: backup.autoDownloadThreshold.coerceAtLeast(2),
                allTimeListenMs = maxOf(existingMeta?.allTimeListenMs ?: 0L, backup.allTimeListenMs.coerceAtLeast(0L)),
                allTimePlayCount = maxOf(existingMeta?.allTimePlayCount ?: 0, backup.allTimePlayCount.coerceAtLeast(0)),
                allTimeAdsSkipped = maxOf(existingMeta?.allTimeAdsSkipped ?: 0, backup.allTimeAdsSkipped.coerceAtLeast(0)),
                allTimeAdSecondsSaved = maxOf(
                    existingMeta?.allTimeAdSecondsSaved ?: 0,
                    backup.allTimeAdSecondsSaved.coerceAtLeast(0)
                ),
                legacyMigrationDone = true
            )
            statsDao.upsertMeta(mergedMeta)

            StatsMergeSummary(
                tracksMerged = tracksMerged,
                playEventsAdded = newPlayEvents.size,
                adSkipEventsAdded = newAdEvents.size
            )
        }
    }

    data class StatsMergeSummary(
        val tracksMerged: Int,
        val playEventsAdded: Int,
        val adSkipEventsAdded: Int
    )

    private data class PlayEventNaturalKey(
        val canonicalKey: String,
        val timestampMs: Long,
        val listenMs: Long,
        val countedPlay: Boolean,
        val isOffline: Boolean
    )

    private data class AdSkipEventNaturalKey(
        val timestampMs: Long,
        val count: Int,
        val durationSeconds: Int
    )

    suspend fun findTrackByLocalFilePath(filePath: String): TrackEntity? {
        if (filePath.isBlank()) return null
        return trackDao.findByLocalFilePath(filePath)
    }

    suspend fun clearLocalFileLink(filePath: String) {
        if (filePath.isBlank()) return
        trackDao.clearLocalFilePath(filePath = filePath, updatedAtMs = clockMs())
    }

    suspend fun upsertTrackMetadata(
        canonicalKey: String,
        title: String,
        artist: String,
        album: String = "",
        videoId: String = "",
        localFilePath: String = "",
        localFileSizeBytes: Long = 0L,
        localFileLastModifiedMs: Long = 0L,
        durationMs: Long = 0L,
        artworkSource: String = ""
    ): TrackEntity {
        val now = clockMs()
        return database.withTransaction {
            val byKey = canonicalKey.takeIf { it.isNotBlank() }?.let { trackDao.findByCanonicalKey(it) }
            val byVideoId = videoId.takeIf { it.isNotBlank() }?.let { trackDao.findByVideoId(it) }
            val byPath = localFilePath.takeIf { it.isNotBlank() }?.let { trackDao.findByLocalFilePath(it) }

            val candidates = linkedMapOf<String, TrackEntity>()
            listOfNotNull(byKey, byVideoId, byPath).forEach { entity ->
                candidates[entity.trackId] = entity
            }

            val primary = byKey ?: byVideoId ?: byPath
            if (primary == null) {
                val created = TrackEntity(
                    trackId = TrackIdentity.newTrackId(),
                    canonicalKey = canonicalKey,
                    title = title,
                    artist = artist,
                    album = album,
                    videoId = videoId,
                    localFilePath = localFilePath,
                    localFileSizeBytes = localFileSizeBytes.coerceAtLeast(0L),
                    localFileLastModifiedMs = localFileLastModifiedMs.coerceAtLeast(0L),
                    durationMs = durationMs.coerceAtLeast(0L),
                    artworkSource = artworkSource,
                    createdAtMs = now,
                    updatedAtMs = now
                )
                trackDao.upsert(created)
                return@withTransaction created
            }

            val secondary = candidates.values.filter { it.trackId != primary.trackId }
            val resolvedArtist = firstNonBlank(artist, primary.artist, *secondary.map { it.artist }.toTypedArray())
            val resolvedTitle = firstNonBlank(title, primary.title, *secondary.map { it.title }.toTypedArray())
            val resolvedAlbum = firstNonBlank(album, primary.album, *secondary.map { it.album }.toTypedArray())
            val resolvedVideoId = firstNonBlank(videoId, primary.videoId, *secondary.map { it.videoId }.toTypedArray())
            val resolvedPath = firstNonBlank(localFilePath, primary.localFilePath, *secondary.map { it.localFilePath }.toTypedArray())
            val resolvedUri = firstNonBlank(primary.localFileUri, *secondary.map { it.localFileUri }.toTypedArray())
            val resolvedArtwork = firstNonBlank(artworkSource, primary.artworkSource, *secondary.map { it.artworkSource }.toTypedArray())
            val resolvedSize = when {
                localFilePath.isNotBlank() && localFileSizeBytes > 0L -> localFileSizeBytes
                primary.localFileSizeBytes > 0L -> primary.localFileSizeBytes
                else -> secondary.firstOrNull { it.localFileSizeBytes > 0L }?.localFileSizeBytes ?: 0L
            }
            val resolvedLastMod = when {
                localFilePath.isNotBlank() && localFileLastModifiedMs > 0L -> localFileLastModifiedMs
                primary.localFileLastModifiedMs > 0L -> primary.localFileLastModifiedMs
                else -> secondary.firstOrNull { it.localFileLastModifiedMs > 0L }?.localFileLastModifiedMs ?: 0L
            }
            val resolvedDuration = when {
                durationMs > 0L -> durationMs
                primary.durationMs > 0L -> primary.durationMs
                else -> secondary.firstOrNull { it.durationMs > 0L }?.durationMs ?: 0L
            }

            val merged = primary.copy(
                canonicalKey = canonicalKey.ifBlank { primary.canonicalKey },
                title = resolvedTitle,
                artist = resolvedArtist,
                album = resolvedAlbum,
                videoId = resolvedVideoId,
                localFilePath = resolvedPath,
                localFileUri = resolvedUri,
                localFileSizeBytes = resolvedSize,
                localFileLastModifiedMs = resolvedLastMod,
                durationMs = resolvedDuration,
                artworkSource = resolvedArtwork,
                playCount = primary.playCount + secondary.sumOf { it.playCount },
                totalListenMs = primary.totalListenMs + secondary.sumOf { it.totalListenMs },
                lastPlayedAtMs = maxOf(
                    primary.lastPlayedAtMs,
                    secondary.maxOfOrNull { it.lastPlayedAtMs } ?: 0L
                ),
                autoDownloadDismissed = primary.autoDownloadDismissed || secondary.any { it.autoDownloadDismissed },
                lastAutoDownloadPromptAtMs = maxOf(
                    primary.lastAutoDownloadPromptAtMs,
                    secondary.maxOfOrNull { it.lastAutoDownloadPromptAtMs } ?: 0L
                ),
                createdAtMs = minPositive(primary.createdAtMs, *secondary.map { it.createdAtMs }.toLongArray(), fallback = now),
                updatedAtMs = now
            )

            if (secondary.isNotEmpty()) {
                val secondaryIds = secondary.map { it.trackId }
                // Delete duplicate rows first so updating canonicalKey never violates the unique index.
                secondaryIds.chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
                    trackDao.deleteByTrackIds(chunk)
                    statsDao.reassignPlayEvents(
                        sourceTrackIds = chunk,
                        targetTrackId = merged.trackId,
                        targetCanonicalKey = merged.canonicalKey,
                        title = merged.title,
                        artist = merged.artist
                    )
                }
            }
            trackDao.upsert(merged)
            merged
        }
    }

    private suspend fun readPersistedSnapshot(meta: ListeningMetaEntity): ListeningStatsStore.PersistSnapshot {
        val tracks = trackDao.getTracksWithStats().map { entity ->
            TrackStatEntry(
                trackKey = entity.canonicalKey,
                title = entity.title,
                artist = entity.artist,
                lastVideoId = entity.videoId,
                playCount = entity.playCount,
                totalListenMs = entity.totalListenMs,
                lastPlayedAtMs = entity.lastPlayedAtMs,
                autoDownloadDismissed = entity.autoDownloadDismissed,
                lastAutoDownloadPromptAtMs = entity.lastAutoDownloadPromptAtMs
            )
        }
        val playEvents = statsDao.getAllPlayEvents().map { entity ->
            PlayEventRecord(
                trackKey = entity.canonicalKey,
                title = entity.title,
                artist = entity.artist,
                timestampMs = entity.timestampMs,
                listenMs = entity.listenMs,
                countedPlay = entity.countedPlay,
                isOffline = entity.isOffline
            )
        }
        val adEvents = statsDao.getAllAdSkipEvents().map { entity ->
            AdSkipEventRecord(
                timestampMs = entity.timestampMs,
                count = entity.count,
                durationSeconds = entity.durationSeconds
            )
        }
        return ListeningStatsStore.PersistSnapshot(
            smartAutoDownloadMode = SmartAutoDownloadMode.fromName(meta.smartAutoDownloadMode),
            autoDownloadThreshold = meta.autoDownloadThreshold.coerceAtLeast(2),
            allTimeListenMs = meta.allTimeListenMs.coerceAtLeast(0L),
            allTimePlayCount = meta.allTimePlayCount.coerceAtLeast(0),
            allTimeAdsSkipped = meta.allTimeAdsSkipped.coerceAtLeast(0),
            allTimeAdSecondsSaved = meta.allTimeAdSecondsSaved.coerceAtLeast(0),
            tracks = tracks,
            playEvents = playEvents,
            adEvents = adEvents
        )
    }

    private suspend fun saveSnapshotInternal(
        snapshot: ListeningStatsStore.PersistSnapshot,
        markMigrationDone: Boolean
    ) {
        val now = clockMs()
        val existingTracks = trackDao.getAllTracks()
        val byKey = existingTracks.associateBy { it.canonicalKey }
        val byVideoId = existingTracks.filter { it.videoId.isNotBlank() }.associateBy { it.videoId }

        val claimedTrackIds = HashSet<String>(snapshot.tracks.size)
        val canonicalToTrackId = HashMap<String, String>(snapshot.tracks.size)
        val tracksToUpsert = ArrayList<TrackEntity>(existingTracks.size + snapshot.tracks.size)

        for (entry in snapshot.tracks) {
            val matchedByKey = byKey[entry.trackKey]
            val matchedByVideo = if (matchedByKey == null && entry.lastVideoId.isNotBlank()) {
                byVideoId[entry.lastVideoId]?.takeIf { it.trackId !in claimedTrackIds }
            } else {
                null
            }
            val existing = matchedByKey ?: matchedByVideo
            val trackId = existing?.trackId ?: TrackIdentity.newTrackId()
            claimedTrackIds.add(trackId)
            canonicalToTrackId[entry.trackKey] = trackId

            tracksToUpsert.add(
                TrackEntity(
                    trackId = trackId,
                    canonicalKey = entry.trackKey,
                    title = entry.title,
                    artist = entry.artist.ifBlank { existing?.artist.orEmpty() },
                    album = existing?.album.orEmpty(),
                    videoId = entry.lastVideoId.ifBlank { existing?.videoId.orEmpty() },
                    localFilePath = existing?.localFilePath.orEmpty(),
                    localFileUri = existing?.localFileUri.orEmpty(),
                    localFileSizeBytes = existing?.localFileSizeBytes ?: 0L,
                    localFileLastModifiedMs = existing?.localFileLastModifiedMs ?: 0L,
                    durationMs = existing?.durationMs ?: 0L,
                    artworkSource = existing?.artworkSource.orEmpty(),
                    playCount = entry.playCount.coerceAtLeast(0),
                    totalListenMs = entry.totalListenMs.coerceAtLeast(0L),
                    lastPlayedAtMs = entry.lastPlayedAtMs.coerceAtLeast(0L),
                    autoDownloadDismissed = entry.autoDownloadDismissed,
                    lastAutoDownloadPromptAtMs = entry.lastAutoDownloadPromptAtMs.coerceAtLeast(0L),
                    createdAtMs = existing?.createdAtMs?.takeIf { it > 0L } ?: now,
                    updatedAtMs = now
                )
            )
        }

        val trackIdsToDelete = ArrayList<String>()
        for (existing in existingTracks) {
            if (existing.trackId in claimedTrackIds) continue
            canonicalToTrackId[existing.canonicalKey] = existing.trackId
            val hasLocalBinding = existing.localFilePath.isNotBlank() || existing.localFileUri.isNotBlank()
            if (hasLocalBinding) {
                tracksToUpsert.add(
                    existing.copy(
                        playCount = 0,
                        totalListenMs = 0L,
                        lastPlayedAtMs = 0L,
                        autoDownloadDismissed = false,
                        lastAutoDownloadPromptAtMs = 0L,
                        updatedAtMs = now
                    )
                )
            } else {
                trackIdsToDelete.add(existing.trackId)
            }
        }

        trackIdsToDelete.chunked(SQLITE_BIND_CHUNK_SIZE).forEach { chunk ->
            trackDao.deleteByTrackIds(chunk)
        }
        if (tracksToUpsert.isNotEmpty()) {
            trackDao.upsertAll(tracksToUpsert)
        }

        statsDao.deleteAllPlayEvents()
        if (snapshot.playEvents.isNotEmpty()) {
            val playEntities = snapshot.playEvents.map { event ->
                PlayEventEntity(
                    trackId = canonicalToTrackId[event.trackKey] ?: event.trackKey,
                    canonicalKey = event.trackKey,
                    title = event.title,
                    artist = event.artist,
                    timestampMs = event.timestampMs,
                    listenMs = event.listenMs,
                    countedPlay = event.countedPlay,
                    isOffline = event.isOffline
                )
            }
            statsDao.insertPlayEvents(playEntities)
        }

        statsDao.deleteAllAdSkipEvents()
        if (snapshot.adEvents.isNotEmpty()) {
            val adEntities = snapshot.adEvents.map { ad ->
                AdSkipEventEntity(
                    timestampMs = ad.timestampMs,
                    count = ad.count,
                    durationSeconds = ad.durationSeconds
                )
            }
            statsDao.insertAdSkipEvents(adEntities)
        }

        statsDao.upsertMeta(
            ListeningMetaEntity(
                id = ListeningMetaEntity.SINGLETON_ID,
                smartAutoDownloadMode = snapshot.smartAutoDownloadMode.name,
                autoDownloadThreshold = snapshot.autoDownloadThreshold.coerceAtLeast(2),
                allTimeListenMs = snapshot.allTimeListenMs.coerceAtLeast(0L),
                allTimePlayCount = snapshot.allTimePlayCount.coerceAtLeast(0),
                allTimeAdsSkipped = snapshot.allTimeAdsSkipped.coerceAtLeast(0),
                allTimeAdSecondsSaved = snapshot.allTimeAdSecondsSaved.coerceAtLeast(0),
                legacyMigrationDone = markMigrationDone
            )
        )
    }

    private fun firstNonBlank(vararg values: String): String {
        return values.firstOrNull { it.isNotBlank() }.orEmpty()
    }

    private fun minPositive(vararg values: Long, fallback: Long): Long {
        return values.filter { it > 0L }.minOrNull() ?: fallback
    }

    companion object {
        const val KEY_LEGACY_STATS_PAYLOAD = "stats_payload_v1"
        const val KEY_LEGACY_ADS_SKIPPED = "total_ads_skipped"
        const val KEY_LEGACY_AD_SECONDS = "total_ad_seconds_saved"
        private const val SQLITE_BIND_CHUNK_SIZE = 500
    }
}
