package com.bagas39.ytmusic2.lyrics

import android.content.Context
import android.media.MediaMetadataRetriever
import com.bagas39.ytmusic2.network.YtmNetworkClient
import com.bagas39.ytmusic2.util.FileUtils
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.decodeBase64

internal data class ScoredLyricsCandidate(
    val score: Int,
    val result: LyricsResult
)

/**
 * Remote lyrics client backed by shared OkHttp timeouts/cache/cancellation and
 * strongly typed `kotlinx.serialization` DTO models across LRCLIB, NetEase, KuGou, and Lyrics.ovh.
 */
internal class LyricsRemoteClient(
    private val httpClientProvider: () -> OkHttpClient = { YtmNetworkClient.lyricsHttpClient() },
    private val endpoints: LyricsEndpoints = LyricsEndpoints(),
    private val json: Json = YtmNetworkClient.json
) {

    suspend fun fetchLyricsWithFallbacks(
        cleanTitle: String,
        cleanArtist: String,
        durationMs: Long,
        bypassHttpCache: Boolean = false
    ): LyricsResult? {
        val titleVariants = LyricsMatcher.extractTitleSearchVariants(cleanTitle)
        if (titleVariants.isEmpty()) return null

        var plainFallback: LyricsResult? = null
        val syncedCapableFetchers: List<suspend (String, String, Long, Boolean) -> ScoredLyricsCandidate?> = listOf(
            ::fetchFromLrclib,
            ::fetchFromNetease,
            ::fetchFromKugou
        )
        for (fetcher in syncedCapableFetchers) {
            val primary = fetcher(titleVariants.first(), cleanArtist, durationMs, bypassHttpCache)
            if (primary != null) {
                if (primary.result.isSynced) return primary.result
                if (plainFallback == null) plainFallback = primary.result
            }
            if (titleVariants.size > 1) {
                var bestSegment: ScoredLyricsCandidate? = null
                for (segment in titleVariants.drop(1)) {
                    val candidate = fetcher(segment, cleanArtist, durationMs, bypassHttpCache) ?: continue
                    if (candidate.result.isSynced) {
                        if (bestSegment == null || candidate.score > bestSegment.score) {
                            bestSegment = candidate
                        }
                    } else if (plainFallback == null) {
                        plainFallback = candidate.result
                    }
                }
                if (bestSegment != null) return bestSegment.result
            }
        }
        if (plainFallback != null) return plainFallback
        for (variant in titleVariants) {
            val ovh = fetchFromLyricsOvh(variant, cleanArtist, bypassHttpCache)
            if (ovh != null) return ovh
        }
        return null
    }

    private suspend fun fetchFromLrclib(
        cleanTitle: String,
        cleanArtist: String,
        durationMs: Long,
        bypassHttpCache: Boolean
    ): ScoredLyricsCandidate? {
        val query = listOf(cleanTitle, cleanArtist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        if (query.isEmpty()) return null

        val primaryResults = requestLrclibSearch(query, bypassHttpCache)
        val primaryBest = if (primaryResults.isNotEmpty()) {
            selectBestLrclibCandidate(primaryResults, cleanTitle, cleanArtist, durationMs)
        } else {
            null
        }
        if (primaryBest != null) return primaryBest

        if (cleanArtist.isNotBlank() && cleanTitle.isNotBlank()) {
            val titleOnlyResults = requestLrclibSearch(cleanTitle, bypassHttpCache)
            if (titleOnlyResults.isNotEmpty()) {
                return selectBestLrclibCandidate(titleOnlyResults, cleanTitle, cleanArtist, durationMs)
            }
        }
        return null
    }

    private suspend fun requestLrclibSearch(
        query: String,
        bypassHttpCache: Boolean
    ): List<LrclibTrackDto> {
        val url = endpoints.lrclibSearchUrl.toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("q", query)
            ?.build()
            ?.toString()
            ?: return emptyList()
        val body = requestUrlText(url, bypassHttpCache = bypassHttpCache) ?: return emptyList()
        return decodeJsonOrNull<List<LrclibTrackDto>>(body).orEmpty()
    }

    private suspend fun fetchFromNetease(
        cleanTitle: String,
        cleanArtist: String,
        durationMs: Long,
        bypassHttpCache: Boolean
    ): ScoredLyricsCandidate? {
        val primaryQuery = listOf(cleanTitle, cleanArtist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        if (primaryQuery.isEmpty()) return null

        val neteaseHeaders = mapOf(
            "Referer" to "https://music.163.com",
            "User-Agent" to BROWSER_USER_AGENT
        )

        val pickNeteaseSong: (List<NeteaseSongDto>) -> Pair<NeteaseSongDto, Int>? = { songs ->
            pickBestCandidate(songs, cleanTitle, cleanArtist, durationMs) { song ->
                val songId = song.id ?: -1L
                if (songId <= 0L) return@pickBestCandidate null
                val trackName = song.name.orEmpty().trim()
                val artistName = song.artists?.firstOrNull()?.name.orEmpty().trim()
                Triple(trackName, artistName, (song.duration ?: -1.0) / 1000.0)
            }
        }

        val primarySongs = requestNeteaseSearch(primaryQuery, neteaseHeaders, bypassHttpCache)
        val primaryMatch = if (primarySongs.isNotEmpty()) pickNeteaseSong(primarySongs) else null
        val bestMatch = primaryMatch ?: run {
            if (cleanArtist.isNotBlank() && cleanTitle.isNotBlank()) {
                val titleOnlySongs = requestNeteaseSearch(cleanTitle, neteaseHeaders, bypassHttpCache)
                if (titleOnlySongs.isNotEmpty()) pickNeteaseSong(titleOnlySongs) else null
            } else {
                null
            }
        } ?: return null

        val (bestSong, metaScore) = bestMatch
        val bestSongId = bestSong.id ?: -1L
        val bestTrackName = bestSong.name.orEmpty().trim().ifBlank { cleanTitle }
        val bestArtistName = bestSong.artists?.firstOrNull()?.name.orEmpty().trim().ifBlank { cleanArtist }

        val lyricUrl = endpoints.neteaseLyricUrl.toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("id", bestSongId.toString())
            ?.addQueryParameter("lv", "1")
            ?.addQueryParameter("kv", "1")
            ?.addQueryParameter("tv", "-1")
            ?.build()
            ?.toString()
            ?: return null

        val lyricBody = requestUrlText(lyricUrl, neteaseHeaders, bypassHttpCache) ?: return null
        val parsedDto = decodeJsonOrNull<NeteaseLyricResponseDto>(lyricBody) ?: return null

        val standardLrc = parsedDto.lrc?.lyric.orEmpty().trim()
        val karaokeLrc = parsedDto.klyric?.lyric.orEmpty().trim()
        val usableKaraokeLrc = karaokeLrc.takeIf { it.isNotEmpty() && !LyricsRepository.isNeteaseWordTimingMarkup(it) }.orEmpty()
        val rawLrc = standardLrc.ifEmpty { usableKaraokeLrc }
        if (rawLrc.isEmpty()) return null

        val parsed = LyricsRepository.parseLrcToResult(rawLrc, bestTrackName, bestArtistName) ?: return null
        return ScoredLyricsCandidate(score = (if (parsed.isSynced) 100 else 0) + metaScore, result = parsed)
    }

    private suspend fun requestNeteaseSearch(
        query: String,
        headers: Map<String, String>,
        bypassHttpCache: Boolean
    ): List<NeteaseSongDto> {
        val url = endpoints.neteaseSearchUrl.toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("s", query)
            ?.addQueryParameter("type", "1")
            ?.addQueryParameter("limit", "5")
            ?.build()
            ?.toString()
            ?: return emptyList()
        val body = requestUrlText(url, headers, bypassHttpCache) ?: return emptyList()
        return decodeJsonOrNull<NeteaseSearchResponseDto>(body)?.result?.songs.orEmpty()
    }

    private suspend fun fetchFromKugou(
        cleanTitle: String,
        cleanArtist: String,
        durationMs: Long,
        bypassHttpCache: Boolean
    ): ScoredLyricsCandidate? {
        val query = listOf(cleanArtist, cleanTitle)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        if (query.isEmpty()) return null

        val durationCandidates = if (durationMs > 0L) requestKugouCandidates(query, durationMs, bypassHttpCache) else emptyList()
        val candidates = if (durationCandidates.isNotEmpty()) {
            durationCandidates
        } else {
            requestKugouCandidates(query, durationMs = null, bypassHttpCache = bypassHttpCache)
        }
        if (candidates.isEmpty()) return null

        val bestMatch = pickBestCandidate(candidates, cleanTitle, cleanArtist, durationMs) { item ->
            val id = item.id.orEmpty().trim()
            val accessKey = item.accesskey.orEmpty().trim()
            if (id.isEmpty() || accessKey.isEmpty()) return@pickBestCandidate null
            val trackName = item.song.orEmpty().trim()
            val artistName = item.singer.orEmpty().trim()
            Triple(trackName, artistName, (item.duration ?: -1.0) / 1000.0)
        } ?: return null

        val (bestCandidate, metaScore) = bestMatch
        val bestId = bestCandidate.id.orEmpty().trim()
        val bestAccessKey = bestCandidate.accesskey.orEmpty().trim()
        val bestTrackName = bestCandidate.song.orEmpty().trim().ifBlank { cleanTitle }
        val bestArtistName = bestCandidate.singer.orEmpty().trim().ifBlank { cleanArtist }

        val downloadUrl = endpoints.kugouDownloadUrl.toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("ver", "1")
            ?.addQueryParameter("client", "pc")
            ?.addQueryParameter("id", bestId)
            ?.addQueryParameter("accesskey", bestAccessKey)
            ?.addQueryParameter("fmt", "lrc")
            ?.addQueryParameter("charset", "utf8")
            ?.build()
            ?.toString()
            ?: return null

        val downloadBody = requestUrlText(downloadUrl, bypassHttpCache = bypassHttpCache) ?: return null
        val base64Content = decodeJsonOrNull<KugouDownloadResponseDto>(downloadBody)?.content.orEmpty().trim()
        if (base64Content.isEmpty()) return null

        val decodedBytes = try {
            base64Content.decodeBase64()
        } catch (_: Throwable) {
            null
        } ?: return null
        val rawLrc = decodedBytes.utf8().trim()
        if (rawLrc.isEmpty()) return null

        val parsed = LyricsRepository.parseLrcToResult(rawLrc, bestTrackName, bestArtistName) ?: return null
        return ScoredLyricsCandidate(score = (if (parsed.isSynced) 100 else 0) + metaScore, result = parsed)
    }

    private suspend fun requestKugouCandidates(
        query: String,
        durationMs: Long?,
        bypassHttpCache: Boolean
    ): List<KugouCandidateDto> {
        val url = endpoints.kugouSearchUrl.toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("ver", "1")
            ?.addQueryParameter("man", "yes")
            ?.addQueryParameter("client", "pc")
            ?.addQueryParameter("keyword", query)
            ?.apply {
                // Jangan kirim &duration=0 ke KuGou karena KuGou akan mengembalikan 0 kandidat
                if (durationMs != null && durationMs > 0L) {
                    addQueryParameter("duration", durationMs.toString())
                }
            }
            ?.build()
            ?.toString()
            ?: return emptyList()
        val body = requestUrlText(url, bypassHttpCache = bypassHttpCache) ?: return emptyList()
        return decodeJsonOrNull<KugouSearchResponseDto>(body)?.candidates.orEmpty()
    }

    private suspend fun fetchFromLyricsOvh(
        cleanTitle: String,
        cleanArtist: String,
        bypassHttpCache: Boolean
    ): LyricsResult? {
        if (cleanTitle.isBlank() || cleanArtist.isBlank()) return null
        val url = endpoints.lyricsOvhBaseUrl.toHttpUrlOrNull()
            ?.newBuilder()
            ?.addPathSegment(cleanArtist.trim())
            ?.addPathSegment(cleanTitle.trim())
            ?.build()
            ?.toString()
            ?: return null
        val body = requestUrlText(url, bypassHttpCache = bypassHttpCache) ?: return null
        val rawLyrics = decodeJsonOrNull<LyricsOvhResponseDto>(body)?.lyrics.orEmpty()
        val cleaned = OVH_HEADER_REGEX.replace(rawLyrics, "")
            .replace("\r\n", "\n")
            .trim()
        if (cleaned.isEmpty()) return null
        return LyricsRepository.parseLrcToResult(cleaned, cleanTitle, cleanArtist)
    }

    private suspend fun requestUrlText(
        urlString: String,
        headers: Map<String, String> = emptyMap(),
        bypassHttpCache: Boolean = false
    ): String? {
        val requestBuilder = Request.Builder()
            .url(urlString)
            .get()
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
        if (bypassHttpCache) {
            requestBuilder.cacheControl(CacheControl.FORCE_NETWORK)
        }
        headers.forEach { (key, value) ->
            requestBuilder.header(key, value)
        }
        return YtmNetworkClient.executeTextRequest(
            request = requestBuilder.build(),
            client = httpClientProvider()
        )
    }

    private inline fun <reified T> decodeJsonOrNull(raw: String): T? {
        return try {
            json.decodeFromString<T>(raw)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun selectBestLrclibCandidate(
        items: List<LrclibTrackDto>,
        targetTitle: String,
        targetArtist: String,
        durationMs: Long
    ): ScoredLyricsCandidate? {
        val normTargetTitle = LyricsMatcher.normalizeForMatch(targetTitle)
        val normTargetArtist = LyricsMatcher.normalizeForMatch(targetArtist)
        val targetDurationSec = if (durationMs > 0L) durationMs / 1000.0 else -1.0

        var bestCandidate: ScoredLyricsCandidate? = null
        for (item in items) {
            val synced = item.syncedLyrics.orEmpty().trim()
            val plain = item.plainLyrics.orEmpty().trim()
            if (synced.isEmpty() && plain.isEmpty()) continue

            val trackName = item.trackName.orEmpty().trim()
            val artistName = item.artistName.orEmpty().trim()
            val durationSec = item.duration ?: -1.0
            val normTrack = LyricsMatcher.normalizeForMatch(trackName)
            val normArtist = LyricsMatcher.normalizeForMatch(artistName)
            val metaScore = LyricsMatcher.scoreCandidateMetadata(
                normTrack = normTrack,
                normArtist = normArtist,
                candidateDurationSec = durationSec,
                normTargetTitle = normTargetTitle,
                normTargetArtist = normTargetArtist,
                targetDurationSec = targetDurationSec
            )
            val artistMismatch = normTargetArtist.isNotEmpty() && !LyricsMatcher.artistsMatch(normArtist, normTargetArtist)
            if (artistMismatch && normTrack != normTargetTitle) {
                continue
            }
            val minMetaScore = if (artistMismatch) 70 else 20
            if (!LyricsMatcher.shouldAcceptLrclibCandidate(normTrack, normTargetTitle, metaScore, minMetaScore)) {
                continue
            }

            val parsedSelection = LyricsRepository.selectParsedLyrics(synced, plain) ?: continue
            val (effectiveIsSynced, lines, rawLrc) = parsedSelection
            val baseScore = (if (effectiveIsSynced) 100 else 0) + metaScore
            val finalScore = baseScore + if (effectiveIsSynced) LyricsMatcher.scoreSyncedLineCadence(lines) else 0
            if (bestCandidate == null || finalScore > bestCandidate.score) {
                bestCandidate = ScoredLyricsCandidate(
                    score = finalScore,
                    result = LyricsResult(
                        title = trackName.ifBlank { targetTitle },
                        artist = artistName.ifBlank { targetArtist },
                        isSynced = effectiveIsSynced,
                        lines = lines,
                        rawLrc = rawLrc
                    )
                )
            }
        }
        return bestCandidate
    }

    private fun <T> pickBestCandidate(
        items: List<T>,
        cleanTitle: String,
        cleanArtist: String,
        durationMs: Long,
        extractMeta: (T) -> Triple<String, String, Double>?
    ): Pair<T, Int>? {
        val normTargetTitle = LyricsMatcher.normalizeForMatch(cleanTitle)
        val normTargetArtist = LyricsMatcher.normalizeForMatch(cleanArtist)
        val targetDurationSec = if (durationMs > 0L) durationMs / 1000.0 else -1.0

        var bestItem: T? = null
        var bestScore = Int.MIN_VALUE

        for (item in items) {
            val (trackName, artistName, durationSec) = extractMeta(item) ?: continue
            val normTrack = LyricsMatcher.normalizeForMatch(trackName)
            val normArtist = LyricsMatcher.normalizeForMatch(artistName)

            val score = LyricsMatcher.scoreCandidateMetadata(
                normTrack = normTrack,
                normArtist = normArtist,
                candidateDurationSec = durationSec,
                normTargetTitle = normTargetTitle,
                normTargetArtist = normTargetArtist,
                targetDurationSec = targetDurationSec
            )
            val artistMismatch = normTargetArtist.isNotEmpty() && !LyricsMatcher.artistsMatch(normArtist, normTargetArtist)
            if (artistMismatch && normTrack != normTargetTitle) continue
            val minMetaScore = if (artistMismatch) 70 else 20
            if (!LyricsMatcher.shouldAcceptLrclibCandidate(normTrack, normTargetTitle, score, minMetaScore)) continue

            if (score > bestScore) {
                bestScore = score
                bestItem = item
            }
        }
        return bestItem?.let { it to bestScore }
    }

    companion object {
        private const val USER_AGENT = "ytmusic2.0/1.3.4 (https://github.com/bagas39/ytmusic2.0)"
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        private val OVH_HEADER_REGEX = Regex("""^Paroles de la chanson [^\r\n]+[\r\n]+""", RegexOption.IGNORE_CASE)
    }
}

object LyricsRepository {

    private const val DURATION_REVALIDATE_TOLERANCE_MS = 2500L
    private const val MEMORY_CACHE_MAX_ENTRIES = 20

    private val fetchLock = Any()
    private val fetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeAsyncJob: Job? = null
    private val remoteClient = LyricsRemoteClient()

    private val memoryCache = object : LinkedHashMap<String, LyricsResult>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricsResult>?): Boolean {
            return size > MEMORY_CACHE_MAX_ENTRIES
        }
    }

    private val INVALID_FILENAME_REGEX = Regex("""[\\/:*?"<>|\u0000-\u001f]""")
    private val NETEASE_WORD_TIMING_REGEX = Regex("""^\[\d+,\d+]""", RegexOption.MULTILINE)

    fun init(context: Context) {
        YtmNetworkClient.init(context)
    }

    fun cancelActiveRequests() {
        synchronized(fetchLock) {
            activeAsyncJob?.cancel()
            activeAsyncJob = null
        }
        fetchScope.coroutineContext.cancelChildren()
    }

    fun sanitizeTitleAndArtist(rawTitle: String, rawArtist: String): Pair<String, String> =
        LyricsMatcher.sanitizeTitleAndArtist(rawTitle, rawArtist)

    internal fun extractTitleSearchVariants(cleanTitle: String): List<String> =
        LyricsMatcher.extractTitleSearchVariants(cleanTitle)

    fun findLocalLrcFile(title: String, artist: String = "", offlineFile: File? = null): File? {
        return findLocalLrcFileInDirs(
            title = title,
            artist = artist,
            offlineFile = offlineFile,
            lyricsDir = FileUtils.getLyricsDir(),
            downloadDir = FileUtils.getDownloadDir()
        )
    }

    internal fun findLocalLrcFileInDirs(
        title: String,
        artist: String = "",
        offlineFile: File? = null,
        lyricsDir: File,
        downloadDir: File
    ): File? {
        if (offlineFile != null) {
            for (candidate in companionAndLegacyLrcFiles(offlineFile, lyricsDir)) {
                if (candidate.isFile && candidate.canRead()) {
                    return candidate
                }
            }
        }

        val (cleanTitle, cleanArtist) = sanitizeTitleAndArtist(title, artist)
        val normInput = normalizeForMatch(title)
        val normCleanTitle = normalizeForMatch(cleanTitle)
        val normCleanArtist = normalizeForMatch(cleanArtist)

        if (offlineFile == null) {
            // Online playback requires a matching artist so another artist's local .lrc is never reused.
            if (normCleanArtist.isEmpty() || normCleanTitle.isEmpty()) return null
        } else if (normInput.isEmpty() && normCleanTitle.isEmpty()) {
            return null
        }

        val dirsToScan = listOf(lyricsDir, downloadDir).distinctBy { it.absolutePath }
        for (dir in dirsToScan) {
            val lrcFiles = dir.listFiles { f ->
                f.isFile && f.canRead() && f.extension.equals("lrc", ignoreCase = true)
            } ?: continue
            val matched = lrcFiles.firstOrNull { f ->
                val (fileTitle, fileArtist) = sanitizeTitleAndArtist(f.nameWithoutExtension, "")
                val normFile = normalizeForMatch(f.nameWithoutExtension)
                val normFileTitle = normalizeForMatch(fileTitle)
                val normFileArtist = normalizeForMatch(fileArtist)

                if (normCleanArtist.isNotEmpty()) {
                    normFileTitle == normCleanTitle &&
                        normFileArtist.isNotEmpty() &&
                        artistsMatch(normFileArtist, normCleanArtist)
                } else {
                    offlineFile != null && (
                        normFile == normInput ||
                            (normCleanTitle.isNotEmpty() &&
                                (normFile == normCleanTitle || normFileTitle == normCleanTitle) &&
                                normFileArtist.isEmpty())
                        )
                }
            }
            if (matched != null) return matched
        }
        return null
    }

    internal fun companionAndLegacyLrcFiles(audioFile: File, lyricsDir: File): List<File> {
        val baseName = audioFile.nameWithoutExtension
        val primary = File(lyricsDir, "$baseName.lrc")
        val legacySibling = File(audioFile.parentFile ?: FileUtils.getDownloadDir(), "$baseName.lrc")
        return listOf(primary, legacySibling).distinctBy { it.absolutePath }
    }

    internal fun hasLocalLyricsFiles(audioFile: File, lyricsDir: File): Boolean {
        return companionAndLegacyLrcFiles(audioFile, lyricsDir).any { it.isFile && it.canRead() }
    }

    internal fun deleteLocalLyricsFiles(audioFile: File, lyricsDir: File): Boolean {
        var deleted = false
        for (candidate in companionAndLegacyLrcFiles(audioFile, lyricsDir)) {
            if (candidate.exists() && candidate.delete()) {
                deleted = true
            }
        }
        evictMemoryCacheForTrack(audioFile.nameWithoutExtension)
        return deleted
    }

    internal fun evictMemoryCacheForTrack(rawTitle: String, rawArtist: String = "") {
        val (cleanTitle, cleanArtist) = sanitizeTitleAndArtist(rawTitle, rawArtist)
        val normTitle = normalizeForMatch(cleanTitle)
        val normArtist = normalizeForMatch(cleanArtist)
        if (normTitle.isEmpty()) return
        val expectedPrefix = "$normTitle|$normArtist|"
        synchronized(memoryCache) {
            val iterator = memoryCache.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().key.startsWith(expectedPrefix)) {
                    iterator.remove()
                }
            }
        }
    }

    private fun getCachedLyrics(key: String): LyricsResult? = synchronized(memoryCache) {
        memoryCache[key]
    }

    internal fun putCachedLyrics(key: String, result: LyricsResult) {
        synchronized(memoryCache) {
            memoryCache[key] = result
        }
    }

    internal fun memoryCacheKeysSnapshot(): Set<String> = synchronized(memoryCache) {
        memoryCache.keys.toSet()
    }

    private fun artistsMatch(normCandidateArtist: String, normTargetArtist: String): Boolean {
        return LyricsMatcher.artistsMatch(normCandidateArtist, normTargetArtist)
    }

    fun hasLocalLyrics(audioFile: File): Boolean {
        return hasLocalLyricsFiles(audioFile, FileUtils.getLyricsDir())
    }

    fun deleteLocalLyrics(audioFile: File): Boolean {
        return deleteLocalLyricsFiles(audioFile, FileUtils.getLyricsDir())
    }

    fun extractAudioDurationMs(audioFile: File?): Long {
        if (audioFile == null || !audioFile.isFile || !audioFile.canRead()) return 0L
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(audioFile.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?: 0L
        } catch (_: Throwable) {
            0L
        } finally {
            try {
                retriever.release()
            } catch (_: Throwable) {}
        }
    }

    internal fun extractDurationTagMs(rawLrc: String): Long =
        LyricsMatcher.extractDurationTagMs(rawLrc)

    internal fun formatLrcWithDurationTag(rawLrc: String, durationMs: Long): String =
        LyricsMatcher.formatLrcWithDurationTag(rawLrc, durationMs)

    fun saveLrcToFile(lrcContent: String, targetFile: File): Boolean {
        if (lrcContent.isBlank() || targetFile.isDirectory) return false
        val parent = targetFile.absoluteFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return false
        }
        val tmpFile = File(parent, ".${targetFile.name}.${System.nanoTime()}.tmp")
        var backupFile: File? = null
        return try {
            tmpFile.writeText(lrcContent, Charsets.UTF_8)
            if (tmpFile.renameTo(targetFile)) {
                return true
            }
            if (targetFile.exists()) {
                val candidateBackup = File(parent, ".${targetFile.name}.${System.nanoTime()}.bak")
                if (targetFile.renameTo(candidateBackup)) {
                    backupFile = candidateBackup
                    if (tmpFile.renameTo(targetFile)) {
                        candidateBackup.delete()
                        return true
                    }
                }
            }
            targetFile.writeText(lrcContent, Charsets.UTF_8)
            true
        } catch (_: Exception) {
            if (backupFile != null && !targetFile.exists() && backupFile.exists()) {
                backupFile.renameTo(targetFile)
            }
            false
        } finally {
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
            if (backupFile != null && backupFile.exists() && targetFile.exists()) {
                backupFile.delete()
            }
        }
    }

    fun getLyricsAsync(
        title: String,
        artist: String = "",
        durationMs: Long = 0L,
        offlineFile: File? = null,
        ignoreLocalCache: Boolean = false,
        onResult: (LyricsResult?) -> Unit
    ) {
        if (title.isBlank() && offlineFile == null) {
            fetchScope.launch(Dispatchers.Main.immediate) {
                onResult(null)
            }
            return
        }

        val effectiveTitle = title.ifBlank { offlineFile?.nameWithoutExtension.orEmpty() }
        val (cleanTitle, cleanArtist) = sanitizeTitleAndArtist(effectiveTitle, artist)

        synchronized(fetchLock) {
            activeAsyncJob?.cancel()
            activeAsyncJob = fetchScope.launch {
                val result = resolveLyricsSuspend(
                    effectiveTitle = effectiveTitle,
                    cleanTitle = cleanTitle,
                    cleanArtist = cleanArtist,
                    durationMs = durationMs,
                    offlineFile = offlineFile,
                    ignoreLocalCache = ignoreLocalCache
                )
                withContext(Dispatchers.Main.immediate) {
                    onResult(result)
                }
            }
        }
    }

    private suspend fun resolveLyricsSuspend(
        effectiveTitle: String,
        cleanTitle: String,
        cleanArtist: String,
        durationMs: Long,
        offlineFile: File?,
        ignoreLocalCache: Boolean
    ): LyricsResult? {
        return try {
            val resolvedDurationMs = if (durationMs > 0L) durationMs else extractAudioDurationMs(offlineFile)
            val cacheKey = buildCacheKey(cleanTitle, cleanArtist, resolvedDurationMs)

            val localFile = if (!ignoreLocalCache) {
                findLocalLrcFile(
                    title = cleanTitle.ifBlank { effectiveTitle },
                    artist = cleanArtist,
                    offlineFile = offlineFile
                )
            } else {
                null
            }
            if (localFile != null) {
                val raw = localFile.readText(Charsets.UTF_8)
                val localParsed = parseLrcToResult(
                    raw = raw,
                    title = cleanTitle.ifBlank { effectiveTitle },
                    artist = cleanArtist
                )
                val stampedDurMs = extractDurationTagMs(raw)
                val needsDurationRevalidation = resolvedDurationMs > 0L &&
                    (stampedDurMs <= 0L || abs(stampedDurMs - resolvedDurationMs) > DURATION_REVALIDATE_TOLERANCE_MS)

                val finalLocal = if (needsDurationRevalidation) {
                    val cached = if (!ignoreLocalCache) getCachedLyrics(cacheKey) else null
                    if (cached != null) {
                        cached
                    } else {
                        val refreshed = remoteClient.fetchLyricsWithFallbacks(
                            cleanTitle = cleanTitle,
                            cleanArtist = cleanArtist,
                            durationMs = resolvedDurationMs,
                            bypassHttpCache = ignoreLocalCache
                        )
                        when {
                            refreshed != null && refreshed.isSynced -> {
                                if (offlineFile != null) {
                                    val targetSave = FileUtils.getCompanionLrcFile(offlineFile)
                                    saveLrcToFile(formatLrcWithDurationTag(refreshed.rawLrc, resolvedDurationMs), targetSave)
                                }
                                refreshed
                            }
                            refreshed != null && localParsed == null -> {
                                if (offlineFile != null) {
                                    val targetSave = FileUtils.getCompanionLrcFile(offlineFile)
                                    saveLrcToFile(formatLrcWithDurationTag(refreshed.rawLrc, resolvedDurationMs), targetSave)
                                }
                                refreshed
                            }
                            localParsed != null -> {
                                if (offlineFile != null) {
                                    val targetSave = FileUtils.getCompanionLrcFile(offlineFile)
                                    saveLrcToFile(formatLrcWithDurationTag(raw, resolvedDurationMs), targetSave)
                                }
                                localParsed
                            }
                            else -> null
                        }
                    }
                } else {
                    localParsed
                }
                finalLocal?.also { putCachedLyrics(cacheKey, it) }
            } else {
                val cached = if (!ignoreLocalCache) getCachedLyrics(cacheKey) else null
                val resolved = cached ?: remoteClient.fetchLyricsWithFallbacks(
                    cleanTitle = cleanTitle,
                    cleanArtist = cleanArtist,
                    durationMs = resolvedDurationMs,
                    bypassHttpCache = ignoreLocalCache
                )?.also { fetched ->
                    putCachedLyrics(cacheKey, fetched)
                }
                if (offlineFile != null && resolved != null && resolved.rawLrc.isNotBlank()) {
                    val companion = FileUtils.getCompanionLrcFile(offlineFile)
                    saveLrcToFile(formatLrcWithDurationTag(resolved.rawLrc, resolvedDurationMs), companion)
                }
                resolved
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    fun downloadAndSaveLrcForOfflineSong(
        title: String,
        artist: String = "",
        targetDir: File = FileUtils.getLyricsDir(),
        mp3File: File? = null,
        durationMs: Long = 0L
    ): File? {
        val effectiveTitle = title.ifBlank { mp3File?.nameWithoutExtension.orEmpty() }
        if (effectiveTitle.isBlank()) return null

        val resolvedDurationMs = if (durationMs > 0L) durationMs else extractAudioDurationMs(mp3File)
        val (cleanTitle, cleanArtist) = sanitizeTitleAndArtist(effectiveTitle, artist)
        val cacheKey = buildCacheKey(cleanTitle, cleanArtist, resolvedDurationMs)

        val result = getCachedLyrics(cacheKey)
            ?: runBlocking(Dispatchers.IO) {
                remoteClient.fetchLyricsWithFallbacks(cleanTitle, cleanArtist, resolvedDurationMs)
            }?.also {
                putCachedLyrics(cacheKey, it)
            }
            ?: return null

        val contentToSave = formatLrcWithDurationTag(result.rawLrc, resolvedDurationMs)
        if (contentToSave.isEmpty()) return null

        val targetFile = if (mp3File != null) {
            FileUtils.getCompanionLrcFile(mp3File)
        } else {
            val safeBaseName = INVALID_FILENAME_REGEX.replace(effectiveTitle, "_").trim().ifBlank { "lyrics" }
            File(targetDir, "$safeBaseName.lrc")
        }

        return if (saveLrcToFile(contentToSave, targetFile)) targetFile else null
    }

    internal fun isNeteaseWordTimingMarkup(raw: String): Boolean {
        return NETEASE_WORD_TIMING_REGEX.containsMatchIn(raw.trim())
    }

    internal fun scoreCandidateMetadata(
        normTrack: String,
        normArtist: String,
        candidateDurationSec: Double,
        normTargetTitle: String,
        normTargetArtist: String,
        targetDurationSec: Double
    ): Int = LyricsMatcher.scoreCandidateMetadata(
        normTrack = normTrack,
        normArtist = normArtist,
        candidateDurationSec = candidateDurationSec,
        normTargetTitle = normTargetTitle,
        normTargetArtist = normTargetArtist,
        targetDurationSec = targetDurationSec
    )

    internal fun parseLrcToResult(raw: String, title: String, artist: String): LyricsResult? {
        val syncedLines = LrcParser.parse(raw)
        if (syncedLines.isNotEmpty()) {
            return LyricsResult(
                title = title,
                artist = artist,
                isSynced = true,
                lines = syncedLines,
                rawLrc = raw
            )
        }
        val plainLines = LrcParser.parsePlain(raw)
        if (plainLines.isNotEmpty()) {
            return LyricsResult(
                title = title,
                artist = artist,
                isSynced = false,
                lines = plainLines,
                rawLrc = raw
            )
        }
        return null
    }

    internal fun selectParsedLyrics(synced: String, plain: String): Triple<Boolean, List<LyricLine>, String>? {
        val trimmedSynced = synced.trim()
        val trimmedPlain = plain.trim()
        if (trimmedSynced.isNotEmpty()) {
            val syncedLines = LrcParser.parse(trimmedSynced)
            if (syncedLines.isNotEmpty()) {
                return Triple(true, syncedLines, trimmedSynced)
            }
        }
        if (trimmedPlain.isNotEmpty()) {
            val plainLines = LrcParser.parsePlain(trimmedPlain)
            if (plainLines.isNotEmpty()) {
                return Triple(false, plainLines, trimmedPlain)
            }
        }
        return null
    }

    internal fun buildCacheKey(cleanTitle: String, cleanArtist: String, durationMs: Long = 0L): String =
        LyricsMatcher.buildCacheKey(cleanTitle, cleanArtist, durationMs)

    internal fun normalizeForMatch(raw: String): String =
        LyricsMatcher.normalizeForMatch(raw)
}
