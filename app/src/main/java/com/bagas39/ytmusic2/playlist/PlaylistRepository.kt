package com.bagas39.ytmusic2.playlist

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.bagas39.ytmusic2.data.local.TrackIdentity
import com.bagas39.ytmusic2.data.local.db.PlaylistEntity
import com.bagas39.ytmusic2.data.local.db.PlaylistTrackEntity
import com.bagas39.ytmusic2.data.local.db.PlaylistWithCount
import com.bagas39.ytmusic2.data.local.db.YtmDatabase
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

enum class PlaylistSourceType(val dbValue: String) {
    ONLINE(PlaylistTrackEntity.SOURCE_ONLINE),
    OFFLINE(PlaylistTrackEntity.SOURCE_OFFLINE)
}

data class PlaylistTrackInput(
    val sourceType: PlaylistSourceType,
    val title: String,
    val artist: String = "",
    val videoId: String = "",
    val localFilePath: String = "",
    val durationMs: Long = 0L,
    val artworkSource: String = "",
    val trackId: String = "",
    val canonicalKey: String = ""
)

sealed interface PlaylistWriteResult<out T> {
    data class Success<T>(val value: T) : PlaylistWriteResult<T>
    data class ValidationError(val message: String) : PlaylistWriteResult<Nothing>
    data object DuplicateName : PlaylistWriteResult<Nothing>
    data object NotFound : PlaylistWriteResult<Nothing>
}

/**
 * Room-backed repository for unified custom playlists mixing online YouTube Music streams
 * and offline local audio files. All operations execute off the main thread with per-caller
 * suspend cancellation ownership and transactional multi-table writes.
 */
class PlaylistRepository(
    private val database: YtmDatabase,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    private val playlistDao = database.playlistDao()
    private val trackDao = database.trackDao()

    fun observePlaylistsWithCount(): Flow<List<PlaylistWithCount>> =
        playlistDao.observePlaylistsWithCount().flowOn(ioDispatcher)

    suspend fun getPlaylistsWithCount(): List<PlaylistWithCount> = withContext(ioDispatcher) {
        playlistDao.getPlaylistsWithCount()
    }

    fun observePlaylistTracks(playlistId: String): Flow<List<PlaylistTrackEntity>> =
        playlistDao.observePlaylistTracks(playlistId).flowOn(ioDispatcher)

    suspend fun getPlaylistTracks(playlistId: String): List<PlaylistTrackEntity> =
        withContext(ioDispatcher) {
            playlistDao.getPlaylistTracks(playlistId)
        }

    suspend fun getPlaylist(playlistId: String): PlaylistEntity? = withContext(ioDispatcher) {
        playlistDao.getPlaylistById(playlistId)
    }

    suspend fun createPlaylist(
        name: String,
        description: String = "",
        initialTracks: List<PlaylistTrackInput> = emptyList()
    ): PlaylistWriteResult<PlaylistEntity> = withContext(ioDispatcher) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) {
            return@withContext PlaylistWriteResult.ValidationError("Nama playlist tidak boleh kosong")
        }
        val normalizedName = normalizePlaylistName(trimmedName)
        val now = clockMs()
        val playlistId = UUID.randomUUID().toString()
        val playlist = PlaylistEntity(
            playlistId = playlistId,
            name = trimmedName,
            normalizedName = normalizedName,
            description = description.trim(),
            createdAtMs = now,
            updatedAtMs = now
        )

        try {
            database.withTransaction {
                if (playlistDao.findPlaylistByNormalizedName(normalizedName) != null) {
                    return@withTransaction PlaylistWriteResult.DuplicateName
                }
                val resolvedTracks = ArrayList<PlaylistTrackEntity>(initialTracks.size)
                for ((index, input) in initialTracks.withIndex()) {
                    val draft = resolveTrackEntity(
                        playlistId = playlistId,
                        input = input,
                        sortOrder = index,
                        addedAtMs = now
                    ) ?: return@withTransaction PlaylistWriteResult.ValidationError(
                        trackValidationMessage(input)
                    )
                    resolvedTracks.add(draft)
                }
                playlistDao.createPlaylistWithTracks(playlist, resolvedTracks)
                PlaylistWriteResult.Success(playlist)
            }
        } catch (_: SQLiteConstraintException) {
            PlaylistWriteResult.DuplicateName
        }
    }

    suspend fun renamePlaylist(
        playlistId: String,
        newName: String,
        newDescription: String? = null
    ): PlaylistWriteResult<PlaylistEntity> = withContext(ioDispatcher) {
        val trimmedName = newName.trim()
        if (trimmedName.isEmpty()) {
            return@withContext PlaylistWriteResult.ValidationError("Nama playlist tidak boleh kosong")
        }
        val normalizedName = normalizePlaylistName(trimmedName)
        try {
            database.withTransaction {
                val existing = playlistDao.getPlaylistById(playlistId)
                    ?: return@withTransaction PlaylistWriteResult.NotFound
                val duplicate = playlistDao.findPlaylistByNormalizedName(normalizedName)
                if (duplicate != null && duplicate.playlistId != playlistId) {
                    return@withTransaction PlaylistWriteResult.DuplicateName
                }
                val updated = existing.copy(
                    name = trimmedName,
                    normalizedName = normalizedName,
                    description = newDescription?.trim() ?: existing.description,
                    updatedAtMs = clockMs()
                )
                playlistDao.updatePlaylist(updated)
                PlaylistWriteResult.Success(updated)
            }
        } catch (_: SQLiteConstraintException) {
            PlaylistWriteResult.DuplicateName
        }
    }

    suspend fun deletePlaylist(playlistId: String): Boolean = withContext(ioDispatcher) {
        playlistDao.deletePlaylistById(playlistId) > 0
    }

    suspend fun addTrackToPlaylist(
        playlistId: String,
        track: PlaylistTrackInput
    ): PlaylistWriteResult<PlaylistTrackEntity> = withContext(ioDispatcher) {
        val now = clockMs()
        database.withTransaction {
            if (playlistDao.getPlaylistById(playlistId) == null) {
                return@withTransaction PlaylistWriteResult.NotFound
            }
            val draft = resolveTrackEntity(
                playlistId = playlistId,
                input = track,
                sortOrder = 0,
                addedAtMs = now
            ) ?: return@withTransaction PlaylistWriteResult.ValidationError(
                trackValidationMessage(track)
            )
            val saved = playlistDao.addTrackToPlaylist(track = draft, updatedAtMs = now)
            PlaylistWriteResult.Success(saved)
        }
    }

    suspend fun removeTrackEntry(playlistId: String, entryId: Long): Boolean =
        withContext(ioDispatcher) {
            database.withTransaction {
                val removed = playlistDao.deleteTrackEntry(entryId = entryId, playlistId = playlistId)
                if (removed <= 0) {
                    return@withTransaction false
                }
                val remaining = playlistDao.getPlaylistTracks(playlistId)
                remaining.forEachIndexed { index, entity ->
                    if (entity.sortOrder != index) {
                        playlistDao.updateTrackSortOrder(
                            entryId = entity.entryId,
                            playlistId = playlistId,
                            sortOrder = index
                        )
                    }
                }
                playlistDao.updatePlaylistTimestamp(playlistId, clockMs())
                true
            }
        }

    suspend fun reorderTracks(
        playlistId: String,
        orderedEntryIds: List<Long>
    ): PlaylistWriteResult<Unit> = withContext(ioDispatcher) {
        database.withTransaction {
            if (playlistDao.getPlaylistById(playlistId) == null) {
                return@withTransaction PlaylistWriteResult.NotFound
            }
            val applied = playlistDao.reorderTracks(
                playlistId = playlistId,
                orderedEntryIds = orderedEntryIds,
                updatedAtMs = clockMs()
            )
            if (applied) {
                PlaylistWriteResult.Success(Unit)
            } else {
                PlaylistWriteResult.ValidationError("Daftar urutan lagu tidak cocok dengan isi playlist")
            }
        }
    }

    suspend fun replacePlaylistTracks(
        playlistId: String,
        tracks: List<PlaylistTrackInput>
    ): PlaylistWriteResult<Unit> = withContext(ioDispatcher) {
        val now = clockMs()
        database.withTransaction {
            if (playlistDao.getPlaylistById(playlistId) == null) {
                return@withTransaction PlaylistWriteResult.NotFound
            }
            val resolvedTracks = ArrayList<PlaylistTrackEntity>(tracks.size)
            for ((index, input) in tracks.withIndex()) {
                val draft = resolveTrackEntity(
                    playlistId = playlistId,
                    input = input,
                    sortOrder = index,
                    addedAtMs = now
                ) ?: return@withTransaction PlaylistWriteResult.ValidationError(
                    trackValidationMessage(input)
                )
                resolvedTracks.add(draft)
            }
            playlistDao.replacePlaylistTracks(
                playlistId = playlistId,
                tracks = resolvedTracks,
                updatedAtMs = now
            )
            PlaylistWriteResult.Success(Unit)
        }
    }

    private suspend fun resolveTrackEntity(
        playlistId: String,
        input: PlaylistTrackInput,
        sortOrder: Int,
        addedAtMs: Long
    ): PlaylistTrackEntity? {
        val trimmedVideoId = input.videoId.trim()
        val trimmedPath = input.localFilePath.trim()
        when (input.sourceType) {
            PlaylistSourceType.ONLINE -> if (trimmedVideoId.isEmpty()) return null
            PlaylistSourceType.OFFLINE -> if (trimmedPath.isEmpty()) return null
        }

        val normalized = TrackIdentity.normalizeTrack(input.title, input.artist) ?: return null
        val canonicalKey = input.canonicalKey.trim().ifEmpty { normalized.canonicalKey }

        // Link to an existing Room track UUID when present without mutating listening stats.
        val existingTrack = trackDao.findByCanonicalKey(canonicalKey)
            ?: trimmedVideoId.takeIf { it.isNotEmpty() }?.let { trackDao.findByVideoId(it) }
            ?: trimmedPath.takeIf { it.isNotEmpty() }?.let { trackDao.findByLocalFilePath(it) }

        val resolvedTrackId = existingTrack?.trackId
            ?: input.trackId.trim().ifEmpty { TrackIdentity.newTrackId() }

        return PlaylistTrackEntity(
            playlistId = playlistId,
            trackId = resolvedTrackId,
            canonicalKey = canonicalKey,
            sourceType = input.sourceType.dbValue,
            title = normalized.title,
            artist = normalized.artist,
            videoId = trimmedVideoId.ifEmpty { existingTrack?.videoId.orEmpty() },
            localFilePath = trimmedPath.ifEmpty { existingTrack?.localFilePath.orEmpty() },
            durationMs = input.durationMs.takeIf { it > 0L } ?: existingTrack?.durationMs ?: 0L,
            artworkSource = input.artworkSource.trim().ifEmpty { existingTrack?.artworkSource.orEmpty() },
            sortOrder = sortOrder,
            addedAtMs = addedAtMs
        )
    }

    private fun trackValidationMessage(input: PlaylistTrackInput): String {
        return when {
            input.sourceType == PlaylistSourceType.ONLINE && input.videoId.isBlank() ->
                "Lagu online wajib memiliki videoId"
            input.sourceType == PlaylistSourceType.OFFLINE && input.localFilePath.isBlank() ->
                "Lagu offline wajib memiliki path file lokal"
            else -> "Judul lagu tidak valid"
        }
    }

    companion object {
        private val MULTISPACE_REGEX = Regex("\\s+")

        fun normalizePlaylistName(name: String): String {
            return MULTISPACE_REGEX.replace(name.trim(), " ").lowercase(Locale.ROOT)
        }
    }
}
