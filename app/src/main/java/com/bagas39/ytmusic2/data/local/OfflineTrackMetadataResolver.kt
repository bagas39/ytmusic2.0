package com.bagas39.ytmusic2.data.local

import android.media.MediaMetadataRetriever
import com.bagas39.ytmusic2.data.local.db.TrackEntity
import com.bagas39.ytmusic2.lyrics.LyricsMatcher
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RawAudioTags(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L
)

fun interface AudioTagExtractor {
    fun extract(file: File): RawAudioTags
}

object MediaMetadataRetrieverTagExtractor : AudioTagExtractor {
    override fun extract(file: File): RawAudioTags {
        if (!file.isFile || !file.canRead()) return RawAudioTags()
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty().trim()
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().trim()
                .ifBlank { retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).orEmpty().trim() }
                .ifBlank { retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_AUTHOR).orEmpty().trim() }
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty().trim()
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?: 0L
            RawAudioTags(
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs
            )
        } catch (_: Throwable) {
            RawAudioTags()
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {}
        }
    }
}

data class OfflineTrackMetadata(
    val trackId: String,
    val canonicalKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val videoId: String,
    val filePath: String,
    val durationMs: Long
)

/**
 * Resolves and caches artist/ID3 metadata for offline audio files and binds them to
 * stable Room [TrackEntity] identities so offline and online listening history share one track record.
 */
class OfflineTrackMetadataResolver(
    private val repository: ListeningStatsRoomRepository,
    private val tagExtractor: AudioTagExtractor = MediaMetadataRetrieverTagExtractor,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val writeScope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher)
) {

    private data class CachedEntry(
        val metadata: OfflineTrackMetadata,
        val sizeBytes: Long,
        val lastModifiedMs: Long
    )

    private val cache = ConcurrentHashMap<String, CachedEntry>()

    fun getCachedOrFilenameFallback(file: File): OfflineTrackMetadata {
        cache[file.absolutePath]?.let { return it.metadata }
        val normalized = TrackIdentity.normalizeTrack(file.nameWithoutExtension, "")
        val title = normalized?.title ?: file.nameWithoutExtension
        val artist = normalized?.artist.orEmpty()
        return OfflineTrackMetadata(
            trackId = "",
            canonicalKey = normalized?.canonicalKey.orEmpty(),
            title = title,
            artist = artist,
            album = "",
            videoId = "",
            filePath = file.absolutePath,
            durationMs = 0L
        )
    }

    suspend fun resolveForFile(
        file: File,
        fallbackDurationMs: Long = 0L
    ): OfflineTrackMetadata = withContext(ioDispatcher) {
        val fileSize = safeFileLength(file)
        val fileLastModified = safeFileLastModified(file)

        val cached = cache[file.absolutePath]
        if (cached != null &&
            cached.sizeBytes == fileSize &&
            cached.lastModifiedMs == fileLastModified &&
            !TrackIdentity.isUnknownArtist(cached.metadata.artist) &&
            (fallbackDurationMs <= 0L || cached.metadata.durationMs > 0L)
        ) {
            return@withContext cached.metadata
        }

        val dbRow = repository.findTrackByLocalFilePath(file.absolutePath)
        if (dbRow != null &&
            dbRow.localFileSizeBytes == fileSize &&
            dbRow.localFileLastModifiedMs == fileLastModified &&
            !TrackIdentity.isUnknownArtist(dbRow.artist) &&
            (fallbackDurationMs <= 0L || dbRow.durationMs > 0L)
        ) {
            return@withContext dbRow.toMetadata().also { meta ->
                cache[file.absolutePath] = CachedEntry(meta, fileSize, fileLastModified)
            }
        }

        val tags = try {
            tagExtractor.extract(file)
        } catch (_: Throwable) {
            RawAudioTags()
        }

        val (fileTitle, fileArtist) = LyricsMatcher.sanitizeTitleAndArtist(
            rawTitle = file.nameWithoutExtension,
            rawArtist = ""
        )
        val candidateTitle = tags.title.trim()
            .ifBlank { dbRow?.title.orEmpty().trim() }
            .ifBlank { fileTitle.ifBlank { file.nameWithoutExtension } }
        val candidateArtist = tags.artist.trim().takeUnless { TrackIdentity.isUnknownArtist(it) }
            ?: dbRow?.artist?.trim()?.takeUnless { TrackIdentity.isUnknownArtist(it) }
            ?: fileArtist.trim()

        val normalized = TrackIdentity.normalizeTrack(candidateTitle, candidateArtist)
        val finalTitle = normalized?.title ?: candidateTitle
        val finalArtist = normalized?.artist ?: candidateArtist
        val canonicalKey = normalized?.canonicalKey
            ?: "::${LyricsMatcher.normalizeForMatch(finalTitle)}"
        val finalAlbum = tags.album.trim().ifBlank { dbRow?.album.orEmpty() }
        val finalDurationMs = listOf(tags.durationMs, fallbackDurationMs, dbRow?.durationMs ?: 0L)
            .firstOrNull { it > 0L }
            ?: 0L

        val entity = repository.upsertTrackMetadata(
            canonicalKey = canonicalKey,
            title = finalTitle,
            artist = finalArtist,
            album = finalAlbum,
            videoId = dbRow?.videoId.orEmpty(),
            localFilePath = file.absolutePath,
            localFileSizeBytes = fileSize,
            localFileLastModifiedMs = fileLastModified,
            durationMs = finalDurationMs,
            artworkSource = dbRow?.artworkSource.orEmpty()
        )
        entity.toMetadata().also { meta ->
            cache[file.absolutePath] = CachedEntry(meta, fileSize, fileLastModified)
        }
    }

    suspend fun registerDownloadedTrack(
        videoId: String,
        rawTitle: String,
        rawArtist: String,
        file: File
    ): OfflineTrackMetadata = withContext(ioDispatcher) {
        val fileSize = safeFileLength(file)
        val fileLastModified = safeFileLastModified(file)
        val tags = try {
            tagExtractor.extract(file)
        } catch (_: Throwable) {
            RawAudioTags()
        }

        val (fileTitle, fileArtist) = LyricsMatcher.sanitizeTitleAndArtist(
            rawTitle = file.nameWithoutExtension,
            rawArtist = ""
        )
        val candidateTitle = rawTitle.trim()
            .ifBlank { tags.title.trim() }
            .ifBlank { fileTitle.ifBlank { file.nameWithoutExtension } }
        val candidateArtist = rawArtist.trim().takeUnless { TrackIdentity.isUnknownArtist(it) }
            ?: tags.artist.trim().takeUnless { TrackIdentity.isUnknownArtist(it) }
            ?: fileArtist.trim()

        val normalized = TrackIdentity.normalizeTrack(candidateTitle, candidateArtist)
        val finalTitle = normalized?.title ?: candidateTitle
        val finalArtist = normalized?.artist ?: candidateArtist
        val canonicalKey = normalized?.canonicalKey
            ?: "::${LyricsMatcher.normalizeForMatch(finalTitle)}"

        val entity = repository.upsertTrackMetadata(
            canonicalKey = canonicalKey,
            title = finalTitle,
            artist = finalArtist,
            album = tags.album.trim(),
            videoId = videoId.trim(),
            localFilePath = file.absolutePath,
            localFileSizeBytes = fileSize,
            localFileLastModifiedMs = fileLastModified,
            durationMs = tags.durationMs
        )
        entity.toMetadata().also { meta ->
            cache[file.absolutePath] = CachedEntry(meta, fileSize, fileLastModified)
        }
    }

    fun onLocalFileDeletedAsync(file: File) {
        val path = file.absolutePath
        cache.remove(path)
        writeScope.launch(NonCancellable) {
            repository.clearLocalFileLink(path)
        }
    }

    private fun safeFileLength(file: File): Long = try {
        if (file.isFile) file.length().coerceAtLeast(0L) else 0L
    } catch (_: SecurityException) {
        0L
    }

    private fun safeFileLastModified(file: File): Long = try {
        if (file.isFile) file.lastModified().coerceAtLeast(0L) else 0L
    } catch (_: SecurityException) {
        0L
    }

    private fun TrackEntity.toMetadata(): OfflineTrackMetadata {
        return OfflineTrackMetadata(
            trackId = trackId,
            canonicalKey = canonicalKey,
            title = title,
            artist = artist,
            album = album,
            videoId = videoId,
            filePath = localFilePath,
            durationMs = durationMs
        )
    }
}
