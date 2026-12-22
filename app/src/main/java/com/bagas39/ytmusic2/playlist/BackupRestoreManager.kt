package com.bagas39.ytmusic2.playlist

import android.content.ContentResolver
import android.net.Uri
import androidx.room.withTransaction
import com.bagas39.ytmusic2.data.local.ListeningStatsRoomRepository
import com.bagas39.ytmusic2.data.local.TrackIdentity
import com.bagas39.ytmusic2.data.local.db.PlaylistEntity
import com.bagas39.ytmusic2.data.local.db.PlaylistTrackEntity
import com.bagas39.ytmusic2.data.local.db.YtmDatabase
import com.bagas39.ytmusic2.network.YtmNetworkClient
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Handles portable `.json` (playlists + Local Wrapped stats) and `.m3u` (playlists only)
 * backup/restore over SAF [Uri]s and streams. All I/O executes on [ioDispatcher], input reads
 * are bounded to [maxBackupBytes] to avoid OOM, and restores always perform idempotent merges
 * inside Room transactions without deleting existing user data.
 */
class BackupRestoreManager(
    private val database: YtmDatabase,
    private val statsRepository: ListeningStatsRoomRepository = ListeningStatsRoomRepository(database),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val maxBackupBytes: Long = DEFAULT_MAX_BACKUP_BYTES
) {

    private val playlistDao = database.playlistDao()
    private val trackDao = database.trackDao()

    private val exportJson: Json = Json(from = YtmNetworkClient.json) {
        encodeDefaults = true
        prettyPrint = true
    }

    private val importJson: Json = Json(from = YtmNetworkClient.json) {
        encodeDefaults = false
    }

    suspend fun exportJsonToUri(
        contentResolver: ContentResolver,
        uri: Uri,
        includeStats: Boolean = true
    ): BackupResult<BackupSummary> = withContext(ioDispatcher) {
        try {
            val (payload, summary) = buildJsonPayload(includeStats)
            val stream = contentResolver.openOutputStream(uri, "wt")
                ?: contentResolver.openOutputStream(uri)
                ?: return@withContext BackupResult.Error("Gagal membuka lokasi tujuan backup")
            stream.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            BackupResult.Success(summary)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            BackupResult.Error("Gagal mengekspor backup JSON: ${t.message ?: "kesalahan I/O"}")
        }
    }

    suspend fun exportJsonToStream(
        outputStream: OutputStream,
        includeStats: Boolean = true
    ): BackupResult<BackupSummary> = withContext(ioDispatcher) {
        try {
            val (payload, summary) = buildJsonPayload(includeStats)
            outputStream.write(payload.toByteArray(Charsets.UTF_8))
            outputStream.flush()
            BackupResult.Success(summary)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            BackupResult.Error("Gagal mengekspor backup JSON: ${t.message ?: "kesalahan I/O"}")
        }
    }

    suspend fun importJsonFromUri(
        contentResolver: ContentResolver,
        uri: Uri
    ): RestoreResult = withContext(ioDispatcher) {
        try {
            val stream = contentResolver.openInputStream(uri)
                ?: return@withContext RestoreResult.Error("Gagal membuka file backup")
            val rawText = stream.use { input -> readUtf8Bounded(input) }
            importJsonText(rawText)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: BackupTooLargeException) {
            RestoreResult.Error("Ukuran file backup melebihi batas maksimal 20 MB")
        } catch (t: Throwable) {
            RestoreResult.Error("Gagal membaca file backup JSON: ${t.message ?: "kesalahan I/O"}")
        }
    }

    suspend fun importJsonFromStream(
        inputStream: InputStream
    ): RestoreResult = withContext(ioDispatcher) {
        try {
            val rawText = readUtf8Bounded(inputStream)
            importJsonText(rawText)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: BackupTooLargeException) {
            RestoreResult.Error("Ukuran file backup melebihi batas maksimal 20 MB")
        } catch (t: Throwable) {
            RestoreResult.Error("Gagal membaca file backup JSON: ${t.message ?: "kesalahan I/O"}")
        }
    }

    suspend fun exportM3uToUri(
        contentResolver: ContentResolver,
        uri: Uri,
        playlistId: String? = null
    ): BackupResult<BackupSummary> = withContext(ioDispatcher) {
        try {
            val (payload, summary) = buildM3uPayload(playlistId)
                ?: return@withContext BackupResult.Error("Playlist tidak ditemukan")
            val stream = contentResolver.openOutputStream(uri, "wt")
                ?: contentResolver.openOutputStream(uri)
                ?: return@withContext BackupResult.Error("Gagal membuka lokasi tujuan M3U")
            stream.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            BackupResult.Success(summary)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            BackupResult.Error("Gagal mengekspor playlist M3U: ${t.message ?: "kesalahan I/O"}")
        }
    }

    suspend fun exportM3uToStream(
        outputStream: OutputStream,
        playlistId: String? = null
    ): BackupResult<BackupSummary> = withContext(ioDispatcher) {
        try {
            val (payload, summary) = buildM3uPayload(playlistId)
                ?: return@withContext BackupResult.Error("Playlist tidak ditemukan")
            outputStream.write(payload.toByteArray(Charsets.UTF_8))
            outputStream.flush()
            BackupResult.Success(summary)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            BackupResult.Error("Gagal mengekspor playlist M3U: ${t.message ?: "kesalahan I/O"}")
        }
    }

    suspend fun importM3uFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
        fallbackPlaylistName: String = DEFAULT_M3U_PLAYLIST_NAME
    ): RestoreResult = withContext(ioDispatcher) {
        try {
            val stream = contentResolver.openInputStream(uri)
                ?: return@withContext RestoreResult.Error("Gagal membuka file M3U")
            val rawText = stream.use { input -> readUtf8Bounded(input) }
            importM3uText(rawText, fallbackPlaylistName)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: BackupTooLargeException) {
            RestoreResult.Error("Ukuran file M3U melebihi batas maksimal 20 MB")
        } catch (t: Throwable) {
            RestoreResult.Error("Gagal membaca file M3U: ${t.message ?: "kesalahan I/O"}")
        }
    }

    suspend fun importM3uFromStream(
        inputStream: InputStream,
        fallbackPlaylistName: String = DEFAULT_M3U_PLAYLIST_NAME
    ): RestoreResult = withContext(ioDispatcher) {
        try {
            val rawText = readUtf8Bounded(inputStream)
            importM3uText(rawText, fallbackPlaylistName)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: BackupTooLargeException) {
            RestoreResult.Error("Ukuran file M3U melebihi batas maksimal 20 MB")
        } catch (t: Throwable) {
            RestoreResult.Error("Gagal membaca file M3U: ${t.message ?: "kesalahan I/O"}")
        }
    }

    private suspend fun buildJsonPayload(includeStats: Boolean): Pair<String, BackupSummary> {
        val playlistsWithCount = playlistDao.getPlaylistsWithCount()
        val playlistBackups = ArrayList<PlaylistBackupDto>(playlistsWithCount.size)
        var totalTracks = 0
        for (header in playlistsWithCount) {
            val tracks = playlistDao.getPlaylistTracks(header.playlistId)
            totalTracks += tracks.size
            playlistBackups.add(
                PlaylistBackupDto(
                    name = header.name,
                    description = header.description,
                    createdAtMs = header.createdAtMs,
                    updatedAtMs = header.updatedAtMs,
                    tracks = tracks.map { entity ->
                        BackupTrackDto(
                            sourceType = entity.sourceType,
                            title = entity.title,
                            artist = entity.artist,
                            canonicalKey = entity.canonicalKey,
                            videoId = entity.videoId,
                            localFilePath = entity.localFilePath,
                            durationMs = entity.durationMs,
                            artworkSource = entity.artworkSource,
                            sortOrder = entity.sortOrder,
                            addedAtMs = entity.addedAtMs
                        )
                    }
                )
            )
        }

        val statsDto = if (includeStats) {
            statsRepository.exportStatsSnapshot().toStatsBackupDto()
        } else {
            null
        }

        val envelope = BackupEnvelopeDto(
            schemaVersion = BACKUP_SCHEMA_VERSION,
            exportedAtMs = clockMs(),
            playlists = playlistBackups,
            stats = statsDto
        )
        val encoded = exportJson.encodeToString(envelope)
        val summary = BackupSummary(
            playlistCount = playlistBackups.size,
            trackCount = totalTracks,
            statsTrackCount = statsDto?.tracks?.size ?: 0,
            playEventCount = statsDto?.playEvents?.size ?: 0,
            adSkipEventCount = statsDto?.adSkipEvents?.size ?: 0
        )
        return encoded to summary
    }

    private suspend fun buildM3uPayload(playlistId: String?): Pair<String, BackupSummary>? {
        val playlists = if (playlistId != null) {
            val single = playlistDao.getPlaylistById(playlistId) ?: return null
            listOf(single)
        } else {
            playlistDao.getPlaylistsWithCount().map {
                PlaylistEntity(
                    playlistId = it.playlistId,
                    name = it.name,
                    normalizedName = it.normalizedName,
                    description = it.description,
                    createdAtMs = it.createdAtMs,
                    updatedAtMs = it.updatedAtMs
                )
            }
        }

        val sb = StringBuilder()
        sb.append("#EXTM3U\n")
        var exportedTracks = 0
        var exportedPlaylists = 0

        for (playlist in playlists) {
            val tracks = playlistDao.getPlaylistTracks(playlist.playlistId)
            val safePlaylistName = sanitizeM3uText(playlist.name)
            if (safePlaylistName.isNotEmpty()) {
                sb.append("#PLAYLIST:").append(safePlaylistName).append('\n')
            }
            exportedPlaylists++
            for (track in tracks) {
                val target = when (track.sourceType) {
                    PlaylistTrackEntity.SOURCE_ONLINE -> {
                        val vid = track.videoId.trim()
                        if (VIDEO_ID_REGEX.matches(vid)) {
                            "https://music.youtube.com/watch?v=$vid"
                        } else {
                            null
                        }
                    }
                    PlaylistTrackEntity.SOURCE_OFFLINE -> {
                        val path = track.localFilePath.trim()
                        if (isSafeLocalAudioPath(path)) path else null
                    }
                    else -> null
                } ?: continue

                val durSec = if (track.durationMs > 0L) track.durationMs / 1000L else -1L
                val cleanArtist = sanitizeM3uText(track.artist)
                val cleanTitle = sanitizeM3uText(track.title).ifEmpty { "Track" }
                val display = if (cleanArtist.isNotEmpty()) "$cleanArtist - $cleanTitle" else cleanTitle
                sb.append("#EXTINF:").append(durSec).append(',').append(display).append('\n')
                sb.append(target).append('\n')
                exportedTracks++
            }
        }

        return sb.toString() to BackupSummary(
            playlistCount = exportedPlaylists,
            trackCount = exportedTracks
        )
    }

    private suspend fun importJsonText(rawText: String): RestoreResult {
        val cleaned = rawText.removePrefix(UTF8_BOM).trim()
        if (cleaned.isEmpty()) {
            return RestoreResult.Error("File backup JSON kosong")
        }

        val envelope = try {
            val element = importJson.parseToJsonElement(cleaned)
            val root = element as? JsonObject
                ?: return RestoreResult.Error("Format backup JSON tidak valid")
            val versionPrimitive = root["schemaVersion"] as? JsonPrimitive
                ?: return RestoreResult.Error("Field schemaVersion tidak ditemukan")
            if (versionPrimitive.isString) {
                return RestoreResult.Error("Field schemaVersion tidak valid")
            }
            val parsedVersion = versionPrimitive.content.toIntOrNull()
                ?: return RestoreResult.Error("Field schemaVersion tidak valid")
            if (parsedVersion <= 0 || parsedVersion > BACKUP_SCHEMA_VERSION) {
                return RestoreResult.Error("Versi schema backup ($parsedVersion) tidak didukung")
            }
            importJson.decodeFromJsonElement<BackupEnvelopeDto>(root)
        } catch (_: SerializationException) {
            return RestoreResult.Error("File backup JSON rusak atau tidak dapat dibaca")
        } catch (_: IllegalArgumentException) {
            return RestoreResult.Error("File backup JSON rusak atau tidak dapat dibaca")
        }

        if (envelope.playlists.isEmpty() && envelope.stats == null) {
            return RestoreResult.Error("File backup JSON tidak memuat playlist atau statistik")
        }

        val now = clockMs()
        return database.withTransaction {
            // Merge stats first so newly restored playlist entries link to the same `tracks.track_id` UUIDs.
            val statsOutcome = envelope.stats?.let { statsDto ->
                statsRepository.mergeStatsBackup(statsDto.toPersistSnapshot())
            }
            val playlistOutcome = mergePlaylistsLocked(envelope.playlists, now)
            if (envelope.stats == null &&
                playlistOutcome.playlistsCreated == 0 &&
                playlistOutcome.playlistsMerged == 0
            ) {
                return@withTransaction RestoreResult.Error("File backup JSON tidak memiliki playlist atau lagu yang valid")
            }
            RestoreResult.Success(
                RestoreSummary(
                    playlistsCreated = playlistOutcome.playlistsCreated,
                    playlistsMerged = playlistOutcome.playlistsMerged,
                    tracksAdded = playlistOutcome.tracksAdded,
                    tracksSkippedDuplicate = playlistOutcome.tracksSkippedDuplicate,
                    tracksSkippedInvalid = playlistOutcome.tracksSkippedInvalid,
                    statsTracksMerged = statsOutcome?.tracksMerged ?: 0,
                    playEventsAdded = statsOutcome?.playEventsAdded ?: 0,
                    adSkipEventsAdded = statsOutcome?.adSkipEventsAdded ?: 0
                )
            )
        }
    }

    private suspend fun importM3uText(
        rawText: String,
        fallbackPlaylistName: String
    ): RestoreResult {
        val parsed = parseM3uContent(rawText, fallbackPlaylistName)
            ?: return RestoreResult.Error("Header #EXTM3U tidak ditemukan atau file M3U tidak valid")

        if (parsed.playlists.all { it.tracks.isEmpty() }) {
            return RestoreResult.Error("File M3U tidak memiliki lagu yang valid")
        }

        val now = clockMs()
        return database.withTransaction {
            val outcome = mergePlaylistsLocked(parsed.playlists, now)
            if (outcome.playlistsCreated == 0 && outcome.playlistsMerged == 0) {
                return@withTransaction RestoreResult.Error("File M3U tidak memiliki lagu yang valid")
            }
            RestoreResult.Success(
                RestoreSummary(
                    playlistsCreated = outcome.playlistsCreated,
                    playlistsMerged = outcome.playlistsMerged,
                    tracksAdded = outcome.tracksAdded,
                    tracksSkippedDuplicate = outcome.tracksSkippedDuplicate,
                    tracksSkippedInvalid = outcome.tracksSkippedInvalid + parsed.invalidEntryCount
                )
            )
        }
    }

    private suspend fun mergePlaylistsLocked(
        playlists: List<PlaylistBackupDto>,
        nowMs: Long
    ): PlaylistMergeOutcome {
        var playlistsCreated = 0
        var playlistsMerged = 0
        var tracksAdded = 0
        var tracksSkippedDuplicate = 0
        var tracksSkippedInvalid = 0

        for (dto in playlists) {
            val trimmedName = dto.name.trim()
            if (trimmedName.isEmpty()) {
                tracksSkippedInvalid += dto.tracks.size
                continue
            }
            val normalizedName = PlaylistRepository.normalizePlaylistName(trimmedName)
            val existingPlaylist = playlistDao.findPlaylistByNormalizedName(normalizedName)
            val targetPlaylistId = existingPlaylist?.playlistId ?: UUID.randomUUID().toString()

            val seenDedupKeys = HashSet<String>()
            var nextSortOrder = 0
            if (existingPlaylist != null) {
                val existingTracks = playlistDao.getPlaylistTracks(targetPlaylistId)
                for (existing in existingTracks) {
                    seenDedupKeys.addAll(
                        dedupKeysFor(
                            sourceType = existing.sourceType,
                            canonicalKey = existing.canonicalKey,
                            videoId = existing.videoId,
                            localFilePath = existing.localFilePath
                        )
                    )
                }
                nextSortOrder = (existingTracks.maxOfOrNull { it.sortOrder } ?: -1) + 1
            }

            val orderedInputs = dto.tracks.sortedBy { it.sortOrder }
            val toInsert = ArrayList<PlaylistTrackEntity>()
            var validTrackCount = 0
            var skippedInvalidForPlaylist = 0
            var skippedDuplicateForPlaylist = 0

            for (trackDto in orderedInputs) {
                val candidate = resolveBackupTrack(
                    playlistId = targetPlaylistId,
                    dto = trackDto,
                    sortOrder = nextSortOrder,
                    nowMs = nowMs
                )
                if (candidate == null) {
                    skippedInvalidForPlaylist++
                    continue
                }
                validTrackCount++
                val keys = dedupKeysFor(
                    sourceType = candidate.sourceType,
                    canonicalKey = candidate.canonicalKey,
                    videoId = candidate.videoId,
                    localFilePath = candidate.localFilePath
                )
                if (keys.any { it in seenDedupKeys }) {
                    skippedDuplicateForPlaylist++
                    continue
                }
                seenDedupKeys.addAll(keys)
                toInsert.add(candidate)
                nextSortOrder++
            }

            tracksSkippedInvalid += skippedInvalidForPlaylist
            tracksSkippedDuplicate += skippedDuplicateForPlaylist

            if (dto.tracks.isNotEmpty() && validTrackCount == 0) {
                continue
            }

            if (existingPlaylist == null) {
                val created = PlaylistEntity(
                    playlistId = targetPlaylistId,
                    name = trimmedName,
                    normalizedName = normalizedName,
                    description = dto.description.trim(),
                    createdAtMs = dto.createdAtMs.takeIf { it > 0L } ?: nowMs,
                    updatedAtMs = dto.updatedAtMs.takeIf { it > 0L } ?: nowMs
                )
                playlistDao.insertPlaylist(created)
                playlistsCreated++
            } else {
                playlistsMerged++
            }

            if (toInsert.isNotEmpty()) {
                playlistDao.insertTracks(toInsert)
                tracksAdded += toInsert.size
                if (existingPlaylist != null) {
                    playlistDao.updatePlaylistTimestamp(targetPlaylistId, nowMs)
                }
            }
        }

        return PlaylistMergeOutcome(
            playlistsCreated = playlistsCreated,
            playlistsMerged = playlistsMerged,
            tracksAdded = tracksAdded,
            tracksSkippedDuplicate = tracksSkippedDuplicate,
            tracksSkippedInvalid = tracksSkippedInvalid
        )
    }

    private suspend fun resolveBackupTrack(
        playlistId: String,
        dto: BackupTrackDto,
        sortOrder: Int,
        nowMs: Long
    ): PlaylistTrackEntity? {
        val sourceType = dto.sourceType.trim().uppercase(Locale.ROOT)
        val trimmedVideoId = dto.videoId.trim()
        val trimmedPath = dto.localFilePath.trim()

        when (sourceType) {
            PlaylistTrackEntity.SOURCE_ONLINE -> {
                if (!VIDEO_ID_REGEX.matches(trimmedVideoId)) return null
            }
            PlaylistTrackEntity.SOURCE_OFFLINE -> {
                if (!isSafeLocalAudioPath(trimmedPath)) return null
            }
            else -> return null
        }

        val normalized = TrackIdentity.normalizeTrack(dto.title, dto.artist) ?: return null
        val canonicalKey = dto.canonicalKey.trim().ifEmpty { normalized.canonicalKey }

        // Link to existing Room track UUID without mutating listening stats.
        val existingTrack = trackDao.findByCanonicalKey(canonicalKey)
            ?: trimmedVideoId.takeIf { it.isNotEmpty() }?.let { trackDao.findByVideoId(it) }
            ?: trimmedPath.takeIf { it.isNotEmpty() }?.let { trackDao.findByLocalFilePath(it) }

        val resolvedTrackId = existingTrack?.trackId ?: TrackIdentity.newTrackId()
        return PlaylistTrackEntity(
            playlistId = playlistId,
            trackId = resolvedTrackId,
            canonicalKey = canonicalKey,
            sourceType = sourceType,
            title = normalized.title,
            artist = normalized.artist,
            videoId = if (sourceType == PlaylistTrackEntity.SOURCE_ONLINE) trimmedVideoId else trimmedVideoId.ifEmpty { existingTrack?.videoId.orEmpty() },
            localFilePath = if (sourceType == PlaylistTrackEntity.SOURCE_OFFLINE) trimmedPath else trimmedPath.ifEmpty { existingTrack?.localFilePath.orEmpty() },
            durationMs = dto.durationMs.takeIf { it > 0L } ?: existingTrack?.durationMs ?: 0L,
            artworkSource = dto.artworkSource.trim().ifEmpty { existingTrack?.artworkSource.orEmpty() },
            sortOrder = sortOrder,
            addedAtMs = dto.addedAtMs.takeIf { it > 0L } ?: nowMs
        )
    }

    private suspend fun readUtf8Bounded(inputStream: InputStream): String {
        val buffer = ByteArray(READ_BUFFER_BYTES)
        val out = ByteArrayOutputStream()
        var totalRead = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = inputStream.read(buffer)
            if (count == -1) break
            totalRead += count.toLong()
            if (totalRead > maxBackupBytes) {
                throw BackupTooLargeException()
            }
            out.write(buffer, 0, count)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private data class PlaylistMergeOutcome(
        val playlistsCreated: Int,
        val playlistsMerged: Int,
        val tracksAdded: Int,
        val tracksSkippedDuplicate: Int,
        val tracksSkippedInvalid: Int
    )

    private data class ParsedM3u(
        val playlists: List<PlaylistBackupDto>,
        val invalidEntryCount: Int
    )

    private class BackupTooLargeException : Exception()

    companion object {
        const val DEFAULT_MAX_BACKUP_BYTES: Long = 20L * 1024L * 1024L
        const val DEFAULT_M3U_PLAYLIST_NAME = "Imported Playlist"

        private const val READ_BUFFER_BYTES = 8 * 1024
        private const val UTF8_BOM = "\uFEFF"

        private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
        private val LINE_SPLIT_REGEX = Regex("\\r\\n|\\n|\\r")
        private val MULTISPACE_REGEX = Regex("\\s+")
        private val CONTROL_CHARS_REGEX = Regex("[\\u0000-\\u001F\\u007F]")
        private val URI_SCHEME_REGEX = Regex("^([A-Za-z][A-Za-z0-9+.-]*):(.*)$")
        private val WINDOWS_DRIVE_REGEX = Regex("^[A-Za-z]:[\\\\/].*")
        private val ALLOWED_YOUTUBE_HOSTS = setOf(
            "music.youtube.com",
            "www.youtube.com",
            "m.youtube.com",
            "youtu.be"
        )

        private fun isExtM3uHeader(line: String): Boolean {
            return line.equals("#EXTM3U", ignoreCase = true) ||
                line.startsWith("#EXTM3U ", ignoreCase = true) ||
                line.startsWith("#EXTM3U\t", ignoreCase = true)
        }

        private fun sanitizeM3uText(raw: String): String {
            return MULTISPACE_REGEX.replace(
                CONTROL_CHARS_REGEX.replace(raw, " "),
                " "
            ).trim()
        }

        private fun dedupKeysFor(
            sourceType: String,
            canonicalKey: String,
            videoId: String,
            localFilePath: String
        ): List<String> {
            val keys = ArrayList<String>(2)
            if (canonicalKey.isNotBlank()) {
                keys.add("ck:$sourceType:$canonicalKey")
            }
            if (sourceType == PlaylistTrackEntity.SOURCE_ONLINE && videoId.isNotBlank()) {
                keys.add("vid:$videoId")
            } else if (sourceType == PlaylistTrackEntity.SOURCE_OFFLINE && localFilePath.isNotBlank()) {
                keys.add("path:$localFilePath")
            }
            return keys
        }

        internal fun isSafeLocalAudioPath(path: String): Boolean {
            if (path.isBlank()) return false
            if (CONTROL_CHARS_REGEX.containsMatchIn(path)) return false
            if (path.contains('\u0000')) return false
            val isWindowsDrive = WINDOWS_DRIVE_REGEX.matches(path)
            val isUnixAbsolute = path.startsWith("/")
            if (!isUnixAbsolute && !isWindowsDrive) {
                return false
            }
            if (path.endsWith("/") || path.endsWith("\\")) {
                return false
            }
            val schemeMatch = URI_SCHEME_REGEX.matchEntire(path)
            if (schemeMatch != null && !isWindowsDrive) {
                return false
            }
            val segments = path.split('/', '\\')
            if (segments.any { it == ".." }) {
                return false
            }
            val nonEmptySegments = segments.filter { it.isNotEmpty() }
            if (isWindowsDrive && nonEmptySegments.size < 2) {
                return false
            }
            if (!isWindowsDrive && nonEmptySegments.isEmpty()) {
                return false
            }
            return true
        }

        internal fun extractYouTubeVideoId(rawUrl: String): String? {
            if (rawUrl.isBlank() || CONTROL_CHARS_REGEX.containsMatchIn(rawUrl)) return null
            val uri = try {
                URI(rawUrl.trim())
            } catch (_: Exception) {
                return null
            }
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
            if (scheme != "https" && scheme != "http") return null
            if (uri.rawUserInfo != null) return null
            val host = uri.host?.lowercase(Locale.ROOT) ?: return null
            if (host !in ALLOWED_YOUTUBE_HOSTS) return null

            val path = uri.path.orEmpty()
            val candidate = if (host == "youtu.be") {
                val trimmed = path.removePrefix("/")
                if (trimmed.contains('/')) return null else trimmed
            } else {
                when {
                    path == "/watch" -> parseQueryParam(uri.rawQuery, "v")
                    path.startsWith("/shorts/") -> path.removePrefix("/shorts/").substringBefore('/')
                    path.startsWith("/embed/") -> path.removePrefix("/embed/").substringBefore('/')
                    else -> null
                }
            } ?: return null

            return candidate.takeIf { VIDEO_ID_REGEX.matches(it) }
        }

        private fun parseQueryParam(rawQuery: String?, key: String): String? {
            if (rawQuery.isNullOrBlank()) return null
            for (pair in rawQuery.split('&')) {
                val idx = pair.indexOf('=')
                if (idx <= 0) continue
                val paramKey = pair.substring(0, idx)
                if (paramKey == key) {
                    return pair.substring(idx + 1)
                }
            }
            return null
        }

        private fun parseM3uContent(
            rawText: String,
            fallbackPlaylistName: String
        ): ParsedM3u? {
            val cleaned = rawText.removePrefix(UTF8_BOM)
            val lines = LINE_SPLIT_REGEX.split(cleaned)
            val firstNonEmpty = lines.firstOrNull { it.trim().isNotEmpty() }?.trim() ?: return null
            if (!isExtM3uHeader(firstNonEmpty)) {
                return null
            }

            val safeFallback = sanitizeM3uText(fallbackPlaylistName).ifEmpty { DEFAULT_M3U_PLAYLIST_NAME }
            var currentPlaylistName = safeFallback
            val groupedTracks = LinkedHashMap<String, Pair<String, MutableList<BackupTrackDto>>>()
            var pendingDurationMs = 0L
            var pendingDisplayTitle = ""
            var invalidEntries = 0
            var nextOrder = 0

            fun bucketFor(name: String): MutableList<BackupTrackDto> {
                val norm = PlaylistRepository.normalizePlaylistName(name)
                return groupedTracks.getOrPut(norm) { name to mutableListOf() }.second
            }

            for (rawLine in lines) {
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                if (isExtM3uHeader(line)) continue

                if (line.startsWith("#PLAYLIST:", ignoreCase = true)) {
                    val parsedName = sanitizeM3uText(line.substringAfter(':'))
                    if (parsedName.isNotEmpty()) {
                        currentPlaylistName = parsedName
                        bucketFor(currentPlaylistName)
                    }
                    pendingDurationMs = 0L
                    pendingDisplayTitle = ""
                    continue
                }

                if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                    val payload = line.substringAfter(':')
                    val commaIdx = payload.indexOf(',')
                    if (commaIdx >= 0) {
                        val sec = payload.substring(0, commaIdx).trim().toLongOrNull() ?: 0L
                        pendingDurationMs = if (sec > 0L) sec * 1000L else 0L
                        pendingDisplayTitle = sanitizeM3uText(payload.substring(commaIdx + 1))
                    } else {
                        val sec = payload.trim().toLongOrNull() ?: 0L
                        pendingDurationMs = if (sec > 0L) sec * 1000L else 0L
                        pendingDisplayTitle = ""
                    }
                    continue
                }

                if (line.startsWith("#")) {
                    continue
                }

                val videoId = extractYouTubeVideoId(line)
                if (videoId != null) {
                    val title = pendingDisplayTitle.ifEmpty { "YouTube Track $videoId" }
                    bucketFor(currentPlaylistName).add(
                        BackupTrackDto(
                            sourceType = PlaylistTrackEntity.SOURCE_ONLINE,
                            title = title,
                            videoId = videoId,
                            durationMs = pendingDurationMs,
                            sortOrder = nextOrder++
                        )
                    )
                } else if (isSafeLocalAudioPath(line)) {
                    val fallbackTitle = File(line).nameWithoutExtension.ifBlank { line }
                    val title = pendingDisplayTitle.ifEmpty { fallbackTitle }
                    bucketFor(currentPlaylistName).add(
                        BackupTrackDto(
                            sourceType = PlaylistTrackEntity.SOURCE_OFFLINE,
                            title = title,
                            localFilePath = line,
                            durationMs = pendingDurationMs,
                            sortOrder = nextOrder++
                        )
                    )
                } else {
                    invalidEntries++
                }

                pendingDurationMs = 0L
                pendingDisplayTitle = ""
            }

            val playlists = groupedTracks.values.map { (displayName, tracks) ->
                PlaylistBackupDto(
                    name = displayName,
                    tracks = tracks
                )
            }
            return ParsedM3u(playlists = playlists, invalidEntryCount = invalidEntries)
        }
    }
}
