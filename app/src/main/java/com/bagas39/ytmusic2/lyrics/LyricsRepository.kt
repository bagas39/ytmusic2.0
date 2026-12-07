package com.bagas39.ytmusic2.lyrics

import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.bagas39.ytmusic2.util.FileUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

object LyricsRepository {

    private const val LRCLIB_SEARCH_URL = "https://lrclib.net/api/search"
    private const val NETEASE_SEARCH_URL = "https://music.163.com/api/search/get"
    private const val NETEASE_LYRIC_URL = "https://music.163.com/api/song/lyric"
    private const val KUGOU_SEARCH_URL = "https://lyrics.kugou.com/search"
    private const val KUGOU_DOWNLOAD_URL = "https://lyrics.kugou.com/download"
    private const val LYRICS_OVH_BASE_URL = "https://api.lyrics.ovh/v1"
    private const val USER_AGENT = "ytmusic2.0/1.3.2 (https://github.com/bagas39/ytmusic2.0)"
    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    private const val CONNECT_TIMEOUT_MS = 8000
    private const val READ_TIMEOUT_MS = 8000
    private const val DURATION_REVALIDATE_TOLERANCE_MS = 2500L
    private const val MEMORY_CACHE_MAX_ENTRIES = 20

    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
    private val memoryCache = object : LinkedHashMap<String, LyricsResult>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricsResult>?): Boolean {
            return size > MEMORY_CACHE_MAX_ENTRIES
        }
    }
    private val fetchExecutor: ExecutorService by lazy {
        val nextThreadId = AtomicInteger(1)
        Executors.newFixedThreadPool(2) { runnable ->
            Thread(runnable, "ytm-lyrics-fetch-${nextThreadId.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
    }

    private val INVALID_FILENAME_REGEX = Regex("""[\\/:*?"<>|\u0000-\u001f]""")
    private val OVH_HEADER_REGEX = Regex("""^Paroles de la chanson [^\r\n]+[\r\n]+""", RegexOption.IGNORE_CASE)
    private val NETEASE_WORD_TIMING_REGEX = Regex("""^\[\d+,\d+]""", RegexOption.MULTILINE)

    internal data class ScoredLyricsCandidate(
        val score: Int,
        val result: LyricsResult
    )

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
        val companion = File(lyricsDir, "$baseName.lrc")
        val legacy = audioFile.parentFile?.let { File(it, "$baseName.lrc") }
        return listOfNotNull(companion, legacy).distinctBy { it.absolutePath }
    }

    internal fun hasLocalLyricsFiles(audioFile: File, lyricsDir: File): Boolean {
        return companionAndLegacyLrcFiles(audioFile, lyricsDir).any { it.isFile && it.canRead() }
    }

    internal fun deleteLocalLyricsFiles(audioFile: File, lyricsDir: File): Boolean {
        var deletedAny = false
        for (candidate in companionAndLegacyLrcFiles(audioFile, lyricsDir)) {
            if (candidate.exists() && candidate.delete()) {
                deletedAny = true
            }
        }
        evictMemoryCacheForTrack(audioFile.nameWithoutExtension)
        return deletedAny
    }

    internal fun evictMemoryCacheForTrack(rawTitle: String, rawArtist: String = "") {
        val (cleanTitle, cleanArtist) = sanitizeTitleAndArtist(rawTitle, rawArtist)
        val normTitle = normalizeForMatch(cleanTitle.ifBlank { rawTitle })
        if (normTitle.isEmpty()) return
        val normArtist = normalizeForMatch(cleanArtist)
        val prefix = "$normTitle|$normArtist|"
        synchronized(memoryCache) {
            val keysToRemove = memoryCache.keys.filter { it.startsWith(prefix) }
            keysToRemove.forEach { memoryCache.remove(it) }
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
            // Fallback when destination already exists on Windows or Android shared storage.
            if (targetFile.exists()) {
                val candidateBackup = File(parent, ".${targetFile.name}.${System.nanoTime()}.bak")
                if (targetFile.renameTo(candidateBackup)) {
                    backupFile = candidateBackup
                    if (tmpFile.renameTo(targetFile)) {
                        candidateBackup.delete()
                        return true
                    }
                    candidateBackup.renameTo(targetFile)
                }
            }
            targetFile.writeText(lrcContent, Charsets.UTF_8)
            true
        } catch (_: Exception) {
            false
        } finally {
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
            backupFile?.let { backup ->
                if (backup.exists() && targetFile.exists()) {
                    backup.delete()
                }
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
            mainHandler.post { onResult(null) }
            return
        }

        val effectiveTitle = title.ifBlank { offlineFile?.nameWithoutExtension.orEmpty() }
        val (cleanTitle, cleanArtist) = sanitizeTitleAndArtist(effectiveTitle, artist)

        fetchExecutor.execute {
            val result = try {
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
                            val refreshed = fetchLyricsWithFallbacks(cleanTitle, cleanArtist, resolvedDurationMs)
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
                                    // Stamp [duration:...] onto plain or synced offline .lrc so it does not re-query on every play.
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
                    val resolved = cached
                        ?: fetchLyricsWithFallbacks(cleanTitle, cleanArtist, resolvedDurationMs)?.also { fetched ->
                            putCachedLyrics(cacheKey, fetched)
                        }
                    if (offlineFile != null && resolved != null && resolved.rawLrc.isNotBlank()) {
                        val companion = FileUtils.getCompanionLrcFile(offlineFile)
                        saveLrcToFile(formatLrcWithDurationTag(resolved.rawLrc, resolvedDurationMs), companion)
                    }
                    resolved
                }
            } catch (_: Exception) {
                null
            }

            mainHandler.post { onResult(result) }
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
            ?: fetchLyricsWithFallbacks(cleanTitle, cleanArtist, resolvedDurationMs)?.also {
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

    private fun fetchLyricsWithFallbacks(
        cleanTitle: String,
        cleanArtist: String,
        durationMs: Long
    ): LyricsResult? {
        val titleVariants = extractTitleSearchVariants(cleanTitle)
        if (titleVariants.isEmpty()) return null

        var plainFallback: LyricsResult? = null
        val syncedCapableFetchers: List<(String, String, Long) -> ScoredLyricsCandidate?> = listOf(
            ::fetchFromLrclib,
            ::fetchFromNetease,
            ::fetchFromKugou
        )
        for (fetcher in syncedCapableFetchers) {
            val primary = fetcher(titleVariants.first(), cleanArtist, durationMs)
            if (primary != null) {
                if (primary.result.isSynced) return primary.result
                if (plainFallback == null) plainFallback = primary.result
            }
            if (titleVariants.size > 1) {
                var bestSegment: ScoredLyricsCandidate? = null
                for (segment in titleVariants.drop(1)) {
                    val candidate = fetcher(segment, cleanArtist, durationMs) ?: continue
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
            val ovh = fetchFromLyricsOvh(variant, cleanArtist)
            if (ovh != null) return ovh
        }
        return null
    }

    private fun fetchFromLrclib(cleanTitle: String, cleanArtist: String, durationMs: Long): ScoredLyricsCandidate? {
        val query = listOf(cleanTitle, cleanArtist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        if (query.isEmpty()) return null

        val primaryResults = requestLrclibSearch(query)
        val primaryBest = if (primaryResults != null && primaryResults.length() > 0) {
            selectBestCandidate(primaryResults, cleanTitle, cleanArtist, durationMs)
        } else {
            null
        }
        if (primaryBest != null) return primaryBest

        if (cleanArtist.isNotBlank() && cleanTitle.isNotBlank()) {
            val titleOnlyResults = requestLrclibSearch(cleanTitle)
            if (titleOnlyResults != null && titleOnlyResults.length() > 0) {
                return selectBestCandidate(titleOnlyResults, cleanTitle, cleanArtist, durationMs)
            }
        }
        return null
    }

    private fun requestLrclibSearch(query: String): JSONArray? {
        val encodedQuery = URLEncoder.encode(query, "UTF-8")
        val body = requestUrlText("$LRCLIB_SEARCH_URL?q=$encodedQuery") ?: return null
        return try {
            JSONArray(body)
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFromNetease(cleanTitle: String, cleanArtist: String, durationMs: Long): ScoredLyricsCandidate? {
        val primaryQuery = listOf(cleanTitle, cleanArtist)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        if (primaryQuery.isEmpty()) return null

        val neteaseHeaders = mapOf(
            "Referer" to "https://music.163.com",
            "User-Agent" to BROWSER_USER_AGENT
        )

        val pickNeteaseSong: (JSONArray) -> Pair<JSONObject, Int>? = { arr ->
            pickBestJsonCandidate(arr, cleanTitle, cleanArtist, durationMs) { song ->
                val songId = song.optLong("id", -1L)
                if (songId <= 0L) return@pickBestJsonCandidate null
                val trackName = song.optNonNullString("name").trim()
                val artistName = song.optJSONArray("artists")
                    ?.optJSONObject(0)
                    ?.optNonNullString("name")
                    ?.trim()
                    .orEmpty()
                Triple(trackName, artistName, song.optDouble("duration", -1.0) / 1000.0)
            }
        }

        val primarySongs = requestNeteaseSearch(primaryQuery, neteaseHeaders)
        val primaryMatch = if (primarySongs != null && primarySongs.length() > 0) pickNeteaseSong(primarySongs) else null
        val bestMatch = primaryMatch ?: run {
            if (cleanArtist.isNotBlank() && cleanTitle.isNotBlank()) {
                val titleOnlySongs = requestNeteaseSearch(cleanTitle, neteaseHeaders)
                if (titleOnlySongs != null && titleOnlySongs.length() > 0) pickNeteaseSong(titleOnlySongs) else null
            } else {
                null
            }
        } ?: return null

        val (bestSong, metaScore) = bestMatch
        val bestSongId = bestSong.optLong("id", -1L)
        val bestTrackName = bestSong.optNonNullString("name").trim().ifBlank { cleanTitle }
        val bestArtistName = bestSong.optJSONArray("artists")
            ?.optJSONObject(0)
            ?.optNonNullString("name")
            ?.trim()
            .orEmpty()
            .ifBlank { cleanArtist }

        val lyricBody = requestUrlText(
            "$NETEASE_LYRIC_URL?id=$bestSongId&lv=1&kv=1&tv=-1",
            neteaseHeaders
        ) ?: return null

        return try {
            val json = JSONObject(lyricBody)
            val standardLrc = json.optJSONObject("lrc")?.optNonNullString("lyric")?.trim().orEmpty()
            val karaokeLrc = json.optJSONObject("klyric")?.optNonNullString("lyric")?.trim().orEmpty()
            val usableKaraokeLrc = karaokeLrc.takeIf { it.isNotEmpty() && !isNeteaseWordTimingMarkup(it) }.orEmpty()
            val rawLrc = standardLrc.ifEmpty { usableKaraokeLrc }
            if (rawLrc.isEmpty()) return null
            val parsed = parseLrcToResult(rawLrc, bestTrackName, bestArtistName) ?: return null
            ScoredLyricsCandidate(score = (if (parsed.isSynced) 100 else 0) + metaScore, result = parsed)
        } catch (_: Exception) {
            null
        }
    }

    internal fun isNeteaseWordTimingMarkup(raw: String): Boolean {
        return NETEASE_WORD_TIMING_REGEX.containsMatchIn(raw.trim())
    }

    private fun requestNeteaseSearch(query: String, headers: Map<String, String>): JSONArray? {
        val encodedQuery = URLEncoder.encode(query, "UTF-8")
        val body = requestUrlText("$NETEASE_SEARCH_URL?s=$encodedQuery&type=1&limit=5", headers) ?: return null
        return try {
            JSONObject(body).optJSONObject("result")?.optJSONArray("songs")
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFromKugou(cleanTitle: String, cleanArtist: String, durationMs: Long): ScoredLyricsCandidate? {
        val query = listOf(cleanArtist, cleanTitle)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
        if (query.isEmpty()) return null

        val durationCandidates = if (durationMs > 0L) requestKugouCandidates(query, durationMs) else null
        val candidates = if (durationCandidates != null && durationCandidates.length() > 0) {
            durationCandidates
        } else {
            requestKugouCandidates(query, durationMs = null)
        }
        if (candidates == null || candidates.length() == 0) return null

        val bestMatch = pickBestJsonCandidate(candidates, cleanTitle, cleanArtist, durationMs) { item ->
            val id = item.optNonNullString("id").trim()
            val accessKey = item.optNonNullString("accesskey").trim()
            if (id.isEmpty() || accessKey.isEmpty()) return@pickBestJsonCandidate null
            val trackName = item.optNonNullString("song").trim()
            val artistName = item.optNonNullString("singer").trim()
            Triple(trackName, artistName, item.optDouble("duration", -1.0) / 1000.0)
        } ?: return null

        val (bestCandidate, metaScore) = bestMatch
        val bestId = bestCandidate.optNonNullString("id").trim()
        val bestAccessKey = bestCandidate.optNonNullString("accesskey").trim()
        val bestTrackName = bestCandidate.optNonNullString("song").trim().ifBlank { cleanTitle }
        val bestArtistName = bestCandidate.optNonNullString("singer").trim().ifBlank { cleanArtist }

        val downloadUrl = "$KUGOU_DOWNLOAD_URL?ver=1&client=pc" +
            "&id=${URLEncoder.encode(bestId, "UTF-8")}" +
            "&accesskey=${URLEncoder.encode(bestAccessKey, "UTF-8")}" +
            "&fmt=lrc&charset=utf8"
        val downloadBody = requestUrlText(downloadUrl) ?: return null

        return try {
            val base64Content = JSONObject(downloadBody).optNonNullString("content").trim()
            if (base64Content.isEmpty()) return null
            val decodedBytes = Base64.decode(base64Content, Base64.DEFAULT)
            val rawLrc = String(decodedBytes, Charsets.UTF_8).trim()
            if (rawLrc.isEmpty()) return null
            val parsed = parseLrcToResult(rawLrc, bestTrackName, bestArtistName) ?: return null
            ScoredLyricsCandidate(score = (if (parsed.isSynced) 100 else 0) + metaScore, result = parsed)
        } catch (_: Exception) {
            null
        }
    }

    private fun requestKugouCandidates(query: String, durationMs: Long?): JSONArray? {
        val encodedQuery = URLEncoder.encode(query, "UTF-8")
        // Jangan kirim &duration=0 ke KuGou karena KuGou akan mengembalikan 0 kandidat
        val durationParam = if (durationMs != null && durationMs > 0L) "&duration=$durationMs" else ""
        val body = requestUrlText("$KUGOU_SEARCH_URL?ver=1&man=yes&client=pc&keyword=$encodedQuery$durationParam")
            ?: return null
        return try {
            JSONObject(body).optJSONArray("candidates")
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchFromLyricsOvh(cleanTitle: String, cleanArtist: String): LyricsResult? {
        if (cleanTitle.isBlank() || cleanArtist.isBlank()) return null

        val encodedArtist = encodeUrlPathSegment(cleanArtist)
        val encodedTitle = encodeUrlPathSegment(cleanTitle)
        val body = requestUrlText("$LYRICS_OVH_BASE_URL/$encodedArtist/$encodedTitle") ?: return null

        return try {
            val rawLyrics = JSONObject(body).optNonNullString("lyrics")
            val cleaned = OVH_HEADER_REGEX.replace(rawLyrics, "")
                .replace("\r\n", "\n")
                .trim()
            if (cleaned.isEmpty()) return null
            parseLrcToResult(cleaned, cleanTitle, cleanArtist)
        } catch (_: Exception) {
            null
        }
    }

    private fun requestUrlText(urlString: String, headers: Map<String, String> = emptyMap()): String? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(urlString)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
                headers.forEach { (key, value) -> setRequestProperty(key, value) }
            }

            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            body.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun encodeUrlPathSegment(segment: String): String {
        return URLEncoder.encode(segment.trim(), "UTF-8").replace("+", "%20")
    }

    private fun selectBestCandidate(
        array: JSONArray,
        targetTitle: String,
        targetArtist: String,
        durationMs: Long
    ): ScoredLyricsCandidate? {
        val normTargetTitle = normalizeForMatch(targetTitle)
        val normTargetArtist = normalizeForMatch(targetArtist)
        val targetDurationSec = if (durationMs > 0L) durationMs / 1000.0 else -1.0

        var bestCandidate: ScoredLyricsCandidate? = null

        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val synced = item.optNonNullString("syncedLyrics").trim()
            val plain = item.optNonNullString("plainLyrics").trim()
            if (synced.isEmpty() && plain.isEmpty()) continue

            val trackName = item.optNonNullString("trackName").trim()
            val artistName = item.optNonNullString("artistName").trim()
            val durationSec = item.optDouble("duration", -1.0)
            val normTrack = normalizeForMatch(trackName)
            val normArtist = normalizeForMatch(artistName)
            val metaScore = scoreCandidateMetadata(
                normTrack = normTrack,
                normArtist = normArtist,
                candidateDurationSec = durationSec,
                normTargetTitle = normTargetTitle,
                normTargetArtist = normTargetArtist,
                targetDurationSec = targetDurationSec
            )
            val artistMismatch = normTargetArtist.isNotEmpty() && !artistsMatch(normArtist, normTargetArtist)
            if (artistMismatch && normTrack != normTargetTitle) {
                continue
            }
            val minMetaScore = if (artistMismatch) 70 else 20
            if (!LyricsMatcher.shouldAcceptLrclibCandidate(normTrack, normTargetTitle, metaScore, minMetaScore)) {
                continue
            }

            val parsedSelection = selectParsedLyrics(synced, plain) ?: continue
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

    private fun pickBestJsonCandidate(
        array: JSONArray,
        cleanTitle: String,
        cleanArtist: String,
        durationMs: Long,
        extractMeta: (JSONObject) -> Triple<String, String, Double>?
    ): Pair<JSONObject, Int>? {
        val normTargetTitle = normalizeForMatch(cleanTitle)
        val normTargetArtist = normalizeForMatch(cleanArtist)
        val targetDurationSec = if (durationMs > 0L) durationMs / 1000.0 else -1.0

        var bestItem: JSONObject? = null
        var bestScore = Int.MIN_VALUE

        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val (trackName, artistName, durationSec) = extractMeta(item) ?: continue
            val normTrack = normalizeForMatch(trackName)
            val normArtist = normalizeForMatch(artistName)

            val score = scoreCandidateMetadata(
                normTrack = normTrack,
                normArtist = normArtist,
                candidateDurationSec = durationSec,
                normTargetTitle = normTargetTitle,
                normTargetArtist = normTargetArtist,
                targetDurationSec = targetDurationSec
            )
            val artistMismatch = normTargetArtist.isNotEmpty() && !artistsMatch(normArtist, normTargetArtist)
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

    private fun parseLrcToResult(raw: String, title: String, artist: String): LyricsResult? {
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

    private fun JSONObject.optNonNullString(key: String): String {
        // Android's JSONObject.optString converts explicit JSON null values to literal "null".
        return if (isNull(key)) "" else optString(key, "")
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
