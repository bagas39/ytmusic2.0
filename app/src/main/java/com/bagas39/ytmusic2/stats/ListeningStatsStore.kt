package com.bagas39.ytmusic2.stats

import com.bagas39.ytmusic2.data.local.TrackIdentity
import com.bagas39.ytmusic2.lyrics.LyricsMatcher

class ListeningStatsStore(
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    private data class ActiveSession(
        var trackKey: String,
        var title: String,
        var artist: String,
        var videoId: String,
        val isOffline: Boolean,
        var durationMs: Long,
        var isPlaying: Boolean,
        var lastPositionMs: Long,
        var lastTickWallMs: Long,
        var sessionListenedMs: Long = 0L,
        var unflushedListenMs: Long = 0L,
        var playCounted: Boolean = false,
        var attachedEventIndex: Int = -1,
        var autoDownloadEvaluated: Boolean = false,
        var isPositionStalled: Boolean = false
    )

    data class PersistSnapshot(
        val smartAutoDownloadMode: SmartAutoDownloadMode,
        val autoDownloadThreshold: Int,
        val allTimeListenMs: Long,
        val allTimePlayCount: Int,
        val allTimeAdsSkipped: Int,
        val allTimeAdSecondsSaved: Int,
        val tracks: List<TrackStatEntry>,
        val playEvents: List<PlayEventRecord>,
        val adEvents: List<AdSkipEventRecord>
    )

    private val trackStats = linkedMapOf<String, TrackStatEntry>()
    private val playEvents = mutableListOf<PlayEventRecord>()
    private val adEvents = mutableListOf<AdSkipEventRecord>()

    private var smartAutoDownloadMode: SmartAutoDownloadMode = SmartAutoDownloadMode.SUGGEST
    private var autoDownloadThreshold: Int = DEFAULT_AUTO_DOWNLOAD_THRESHOLD
    private var allTimeListenMs: Long = 0L
    private var allTimePlayCount: Int = 0
    private var allTimeAdsSkipped: Int = 0
    private var allTimeAdSecondsSaved: Int = 0

    private var activeSession: ActiveSession? = null

    var isDirty: Boolean = false
        private set

    fun markPersisted() {
        isDirty = false
    }

    fun getSmartAutoDownloadMode(): SmartAutoDownloadMode = smartAutoDownloadMode

    fun setSmartAutoDownloadMode(mode: SmartAutoDownloadMode) {
        if (smartAutoDownloadMode != mode) {
            smartAutoDownloadMode = mode
            isDirty = true
        }
    }

    fun getAutoDownloadThreshold(): Int = autoDownloadThreshold

    // Migrate legacy ad-block totals from SharedPreferences.
    fun syncLegacyAdTotals(legacyAdsSkipped: Int, legacyAdSecondsSaved: Int) {
        val safeAds = legacyAdsSkipped.coerceAtLeast(0)
        val safeSec = when {
            legacyAdSecondsSaved > 0 -> legacyAdSecondsSaved
            safeAds > 0 -> safeAds * FALLBACK_AD_SECONDS
            else -> 0
        }
        val mergedAds = maxOf(allTimeAdsSkipped, safeAds)
        val mergedSec = maxOf(allTimeAdSecondsSaved, safeSec)
        if (mergedAds != allTimeAdsSkipped || mergedSec != allTimeAdSecondsSaved) {
            allTimeAdsSkipped = mergedAds
            allTimeAdSecondsSaved = mergedSec
            isDirty = true
        }
    }

    fun onTrackStateChanged(
        rawTitle: String,
        rawArtist: String,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        isOffline: Boolean,
        videoId: String = ""
    ): AutoDownloadCandidate? {
        val now = clockMs()
        val normalized = normalizeTrack(rawTitle, rawArtist)
        if (normalized == null) {
            closeSession(now)
            return null
        }

        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = durationMs.coerceAtLeast(0L)
        val cleanVideoId = videoId.trim()
        val current = activeSession

        if (current != null &&
            current.trackKey == normalized.canonicalKey &&
            current.isOffline == isOffline
        ) {
            val isReplay = handlePotentialReplayOrAccumulate(
                session = current,
                positionMs = safePos,
                durationMs = safeDur,
                now = now
            )
            current.title = normalized.title
            if (normalized.artist.isNotBlank()) {
                current.artist = normalized.artist
            }
            if (cleanVideoId.isNotBlank()) {
                current.videoId = cleanVideoId
                updateTrackVideoIdIfPresent(current.trackKey, cleanVideoId)
            }
            if (safeDur > 0L) {
                current.durationMs = safeDur
            }
            current.isPlaying = isPlaying
            current.lastPositionMs = safePos
            current.lastTickWallMs = now

            if (!isPlaying || isReplay || shouldFlushSession(current)) {
                flushSession(current, now)
            }
            return evaluateAutoDownloadCandidate(current, now)
        }

        if (current != null) {
            closeSession(now)
        }

        val existing = trackStats[normalized.canonicalKey]
        val resolvedVideoId = cleanVideoId.ifBlank { existing?.lastVideoId.orEmpty() }
        val nextSession = ActiveSession(
            trackKey = normalized.canonicalKey,
            title = normalized.title,
            artist = normalized.artist,
            videoId = resolvedVideoId,
            isOffline = isOffline,
            durationMs = safeDur,
            isPlaying = isPlaying,
            lastPositionMs = safePos,
            lastTickWallMs = now
        )
        activeSession = nextSession
        if (cleanVideoId.isNotBlank()) {
            updateTrackVideoIdIfPresent(normalized.canonicalKey, cleanVideoId)
        }
        return null
    }

    /**
     * Upgrades the active offline session's title, artist, and video ID once async ID3/Room
     * metadata finishes loading, merging any temporary artist-less record into the canonical track.
     */
    fun upgradeActiveOfflineMetadata(
        rawTitle: String,
        rawArtist: String,
        videoId: String = ""
    ): Boolean {
        val session = activeSession ?: return false
        if (!session.isOffline) return false
        val normalized = normalizeTrack(rawTitle, rawArtist) ?: return false
        val cleanVideoId = videoId.trim()
        val oldKey = session.trackKey

        if (oldKey == normalized.canonicalKey) {
            session.title = normalized.title
            if (normalized.artist.isNotBlank()) {
                session.artist = normalized.artist
            }
            if (cleanVideoId.isNotBlank()) {
                session.videoId = cleanVideoId
                updateTrackVideoIdIfPresent(oldKey, cleanVideoId)
            }
            return false
        }

        if (oldKey.startsWith("::")) {
            val oldEntry = trackStats.remove(oldKey)
            if (oldEntry != null) {
                val targetPrev = trackStats[normalized.canonicalKey]
                val mergedArtist = normalized.artist.ifBlank {
                    oldEntry.artist.ifBlank { targetPrev?.artist.orEmpty() }
                }
                val mergedVideoId = cleanVideoId.ifBlank {
                    targetPrev?.lastVideoId.orEmpty().ifBlank { oldEntry.lastVideoId }
                }
                trackStats[normalized.canonicalKey] = TrackStatEntry(
                    trackKey = normalized.canonicalKey,
                    title = normalized.title,
                    artist = mergedArtist,
                    lastVideoId = mergedVideoId,
                    playCount = (targetPrev?.playCount ?: 0) + oldEntry.playCount,
                    totalListenMs = (targetPrev?.totalListenMs ?: 0L) + oldEntry.totalListenMs,
                    lastPlayedAtMs = maxOf(targetPrev?.lastPlayedAtMs ?: 0L, oldEntry.lastPlayedAtMs),
                    autoDownloadDismissed = (targetPrev?.autoDownloadDismissed ?: false) || oldEntry.autoDownloadDismissed,
                    lastAutoDownloadPromptAtMs = maxOf(
                        targetPrev?.lastAutoDownloadPromptAtMs ?: 0L,
                        oldEntry.lastAutoDownloadPromptAtMs
                    )
                )
                for (i in playEvents.indices) {
                    val event = playEvents[i]
                    if (event.trackKey == oldKey) {
                        playEvents[i] = event.copy(
                            trackKey = normalized.canonicalKey,
                            title = normalized.title,
                            artist = mergedArtist
                        )
                    }
                }
                isDirty = true
            }
        }

        val existingTarget = trackStats[normalized.canonicalKey]
        session.trackKey = normalized.canonicalKey
        session.title = normalized.title
        session.artist = normalized.artist.ifBlank { existingTarget?.artist.orEmpty() }
        val resolvedVideoId = cleanVideoId.ifBlank {
            session.videoId.ifBlank { existingTarget?.lastVideoId.orEmpty() }
        }
        session.videoId = resolvedVideoId
        if (cleanVideoId.isNotBlank()) {
            updateTrackVideoIdIfPresent(normalized.canonicalKey, cleanVideoId)
        }
        return true
    }

    fun onPlaybackProgress(
        positionMs: Long,
        durationMs: Long,
        isOffline: Boolean
    ): AutoDownloadCandidate? {
        val session = activeSession ?: return null
        if (session.isOffline != isOffline) return null

        val now = clockMs()
        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = if (durationMs > 0L) durationMs else session.durationMs
        session.durationMs = safeDur

        val isReplay = handlePotentialReplayOrAccumulate(
            session = session,
            positionMs = safePos,
            durationMs = safeDur,
            now = now
        )
        session.lastPositionMs = safePos
        session.lastTickWallMs = now

        if (isReplay || shouldFlushSession(session)) {
            flushSession(session, now)
        }
        return evaluateAutoDownloadCandidate(session, now)
    }

    fun onPlaybackStopped(isOffline: Boolean) {
        val session = activeSession ?: return
        if (session.isOffline != isOffline) return
        closeSession(clockMs())
    }

    fun flush(): Boolean {
        val session = activeSession ?: return false
        val now = clockMs()
        accumulateWallTime(session, now)
        session.lastTickWallMs = now
        return flushSession(session, now)
    }

    fun recordAdsSkipped(count: Int, durationSeconds: Int): AdStatsSnapshot {
        val safeCount = count.coerceAtLeast(0)
        if (safeCount <= 0) return getAdStatsSnapshot()

        val safeSeconds = if (durationSeconds > 0) durationSeconds else safeCount * FALLBACK_AD_SECONDS
        val now = clockMs()
        allTimeAdsSkipped += safeCount
        allTimeAdSecondsSaved += safeSeconds
        adEvents.add(
            AdSkipEventRecord(
                timestampMs = now,
                count = safeCount,
                durationSeconds = safeSeconds
            )
        )
        pruneEvents(now)
        isDirty = true
        return getAdStatsSnapshot()
    }

    fun getAdStatsSnapshot(): AdStatsSnapshot {
        val now = clockMs()
        val cutoff = now - StatsTimeWindow.LAST_7_DAYS.durationMs!!
        var weeklyCount = 0
        var weeklySeconds = 0
        for (event in adEvents) {
            if (event.timestampMs >= cutoff) {
                weeklyCount += event.count
                weeklySeconds += event.durationSeconds
            }
        }
        return AdStatsSnapshot(
            totalAdsSkipped = allTimeAdsSkipped,
            totalAdSecondsSaved = allTimeAdSecondsSaved,
            weeklyAdsSkipped = weeklyCount,
            weeklyAdSecondsSaved = weeklySeconds
        )
    }

    fun markAutoDownloadPromptShown(trackKey: String) {
        val existing = trackStats[trackKey] ?: return
        val now = clockMs()
        if (existing.lastAutoDownloadPromptAtMs != now) {
            trackStats[trackKey] = existing.copy(lastAutoDownloadPromptAtMs = now)
            isDirty = true
        }
    }

    fun dismissAutoDownloadForTrack(trackKey: String) {
        val existing = trackStats[trackKey] ?: return
        if (!existing.autoDownloadDismissed) {
            trackStats[trackKey] = existing.copy(autoDownloadDismissed = true)
            isDirty = true
        }
    }

    fun markAutoDownloadCheckedForSession(trackKey: String? = null) {
        val session = activeSession ?: return
        if (trackKey == null || session.trackKey == trackKey) {
            session.autoDownloadEvaluated = true
        }
    }

    fun getTrackPlayCount(rawTitle: String, rawArtist: String): Int {
        val normalized = normalizeTrack(rawTitle, rawArtist) ?: return 0
        return trackStats[normalized.canonicalKey]?.playCount ?: 0
    }

    fun getSummary(
        window: StatsTimeWindow = StatsTimeWindow.LAST_7_DAYS,
        topLimit: Int = 5
    ): ListeningStatsSummary {
        val safeLimit = topLimit.coerceAtLeast(1)
        val now = clockMs()
        val adSnapshot = getAdStatsSnapshot()

        return if (window == StatsTimeWindow.ALL_TIME) {
            val playedTracks = trackStats.values.filter { it.playCount > 0 }
            val topTracks = playedTracks
                .sortedWith(
                    compareByDescending<TrackStatEntry> { it.playCount }
                        .thenByDescending { it.totalListenMs }
                        .thenByDescending { it.lastPlayedAtMs }
                )
                .take(safeLimit)
            val topArtists = aggregateArtistsFromTracks(playedTracks).take(safeLimit)
            val uniqueArtists = playedTracks
                .mapNotNull { artistKeyOrNull(it.artist) }
                .distinct()
                .size

            ListeningStatsSummary(
                window = window,
                totalListenMs = allTimeListenMs,
                totalPlays = allTimePlayCount,
                uniqueTracksCount = playedTracks.size,
                uniqueArtistsCount = uniqueArtists,
                topTracks = topTracks,
                topArtists = topArtists,
                adsSkipped = adSnapshot.totalAdsSkipped,
                adSecondsSaved = adSnapshot.totalAdSecondsSaved,
                allTimeTotalListenMs = allTimeListenMs,
                allTimeTotalPlays = allTimePlayCount,
                allTimeAdsSkipped = adSnapshot.totalAdsSkipped,
                allTimeAdSecondsSaved = adSnapshot.totalAdSecondsSaved,
                smartAutoDownloadMode = smartAutoDownloadMode,
                smartAutoDownloadThreshold = autoDownloadThreshold
            )
        } else {
            val cutoff = now - (window.durationMs ?: 0L)
            val windowTrackMap = linkedMapOf<String, TrackStatEntry>()
            var windowListenMs = 0L
            var windowPlays = 0

            for (event in playEvents) {
                if (event.timestampMs < cutoff) continue
                windowListenMs += event.listenMs
                if (event.countedPlay) {
                    windowPlays += 1
                }
                val prev = windowTrackMap[event.trackKey]
                val persistent = trackStats[event.trackKey]
                val nextCount = (prev?.playCount ?: 0) + if (event.countedPlay) 1 else 0
                val nextListen = (prev?.totalListenMs ?: 0L) + event.listenMs
                val nextLastPlayed = maxOf(prev?.lastPlayedAtMs ?: 0L, event.timestampMs)
                val resolvedTitle = persistent?.title ?: prev?.title ?: event.title
                val resolvedArtist = persistent?.artist?.ifBlank { null }
                    ?: prev?.artist?.ifBlank { null }
                    ?: event.artist

                windowTrackMap[event.trackKey] = TrackStatEntry(
                    trackKey = event.trackKey,
                    title = resolvedTitle,
                    artist = resolvedArtist,
                    lastVideoId = persistent?.lastVideoId.orEmpty(),
                    playCount = nextCount,
                    totalListenMs = nextListen,
                    lastPlayedAtMs = nextLastPlayed,
                    autoDownloadDismissed = persistent?.autoDownloadDismissed ?: false,
                    lastAutoDownloadPromptAtMs = persistent?.lastAutoDownloadPromptAtMs ?: 0L
                )
            }

            val playedWindowTracks = windowTrackMap.values.filter { it.playCount > 0 }
            val topTracks = playedWindowTracks
                .sortedWith(
                    compareByDescending<TrackStatEntry> { it.playCount }
                        .thenByDescending { it.totalListenMs }
                        .thenByDescending { it.lastPlayedAtMs }
                )
                .take(safeLimit)
            val topArtists = aggregateArtistsFromTracks(playedWindowTracks).take(safeLimit)
            val uniqueArtists = playedWindowTracks
                .mapNotNull { artistKeyOrNull(it.artist) }
                .distinct()
                .size

            ListeningStatsSummary(
                window = window,
                totalListenMs = windowListenMs,
                totalPlays = windowPlays,
                uniqueTracksCount = playedWindowTracks.size,
                uniqueArtistsCount = uniqueArtists,
                topTracks = topTracks,
                topArtists = topArtists,
                adsSkipped = adSnapshot.weeklyAdsSkipped,
                adSecondsSaved = adSnapshot.weeklyAdSecondsSaved,
                allTimeTotalListenMs = allTimeListenMs,
                allTimeTotalPlays = allTimePlayCount,
                allTimeAdsSkipped = adSnapshot.totalAdsSkipped,
                allTimeAdSecondsSaved = adSnapshot.totalAdSecondsSaved,
                smartAutoDownloadMode = smartAutoDownloadMode,
                smartAutoDownloadThreshold = autoDownloadThreshold
            )
        }
    }

    fun clearListeningHistory(includeAdStats: Boolean = false) {
        val now = clockMs()
        activeSession?.let { session ->
            session.sessionListenedMs = 0L
            session.unflushedListenMs = 0L
            session.playCounted = false
            session.attachedEventIndex = -1
            session.autoDownloadEvaluated = false
            session.lastTickWallMs = now
        }
        trackStats.clear()
        playEvents.clear()
        allTimeListenMs = 0L
        allTimePlayCount = 0
        if (includeAdStats) {
            adEvents.clear()
            allTimeAdsSkipped = 0
            allTimeAdSecondsSaved = 0
        }
        isDirty = true
    }

    fun captureSnapshot(): PersistSnapshot {
        return PersistSnapshot(
            smartAutoDownloadMode = smartAutoDownloadMode,
            autoDownloadThreshold = autoDownloadThreshold,
            allTimeListenMs = allTimeListenMs,
            allTimePlayCount = allTimePlayCount,
            allTimeAdsSkipped = allTimeAdsSkipped,
            allTimeAdSecondsSaved = allTimeAdSecondsSaved,
            tracks = trackStats.values.toList(),
            playEvents = playEvents.toList(),
            adEvents = adEvents.toList()
        )
    }

    fun serialize(): String = serializeSnapshot(captureSnapshot())

    fun restoreSnapshot(snapshot: PersistSnapshot) {
        activeSession = null
        trackStats.clear()
        playEvents.clear()
        adEvents.clear()

        smartAutoDownloadMode = snapshot.smartAutoDownloadMode
        autoDownloadThreshold = snapshot.autoDownloadThreshold.coerceAtLeast(2)
        allTimeListenMs = snapshot.allTimeListenMs.coerceAtLeast(0L)
        allTimePlayCount = snapshot.allTimePlayCount.coerceAtLeast(0)
        allTimeAdsSkipped = snapshot.allTimeAdsSkipped.coerceAtLeast(0)
        allTimeAdSecondsSaved = snapshot.allTimeAdSecondsSaved.coerceAtLeast(0)

        for (entry in snapshot.tracks) {
            if (entry.trackKey.isNotBlank() && entry.title.isNotBlank()) {
                trackStats[entry.trackKey] = entry
            }
        }
        for (event in snapshot.playEvents) {
            if (event.trackKey.isNotBlank() && event.title.isNotBlank()) {
                playEvents.add(event)
            }
        }
        for (ad in snapshot.adEvents) {
            if (ad.count > 0) {
                adEvents.add(ad)
            }
        }
        finalizeRestoredState()
    }

    fun restore(serialized: String?) {
        if (serialized.isNullOrBlank()) return

        val lines = serialized.lineSequence().toList()
        if (lines.firstOrNull()?.trim() != SERIALIZATION_VERSION) return

        activeSession = null
        trackStats.clear()
        playEvents.clear()
        adEvents.clear()
        smartAutoDownloadMode = SmartAutoDownloadMode.SUGGEST
        autoDownloadThreshold = DEFAULT_AUTO_DOWNLOAD_THRESHOLD
        allTimeListenMs = 0L
        allTimePlayCount = 0
        allTimeAdsSkipped = 0
        allTimeAdSecondsSaved = 0

        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isBlank()) continue
            val cols = line.split('\t')
            when (cols.firstOrNull()) {
                "META" -> if (cols.size >= 7) {
                    smartAutoDownloadMode = SmartAutoDownloadMode.fromName(cols[1])
                    autoDownloadThreshold = (cols[2].toIntOrNull() ?: DEFAULT_AUTO_DOWNLOAD_THRESHOLD)
                        .coerceAtLeast(2)
                    allTimeListenMs = (cols[3].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    allTimePlayCount = (cols[4].toIntOrNull() ?: 0).coerceAtLeast(0)
                    allTimeAdsSkipped = (cols[5].toIntOrNull() ?: 0).coerceAtLeast(0)
                    allTimeAdSecondsSaved = (cols[6].toIntOrNull() ?: 0).coerceAtLeast(0)
                }
                "TRACK" -> if (cols.size >= 10) {
                    val key = unescapeField(cols[1])
                    val title = unescapeField(cols[2])
                    if (key.isBlank() || title.isBlank()) continue
                    trackStats[key] = TrackStatEntry(
                        trackKey = key,
                        title = title,
                        artist = unescapeField(cols[3]),
                        lastVideoId = unescapeField(cols[4]),
                        playCount = (cols[5].toIntOrNull() ?: 0).coerceAtLeast(0),
                        totalListenMs = (cols[6].toLongOrNull() ?: 0L).coerceAtLeast(0L),
                        lastPlayedAtMs = (cols[7].toLongOrNull() ?: 0L).coerceAtLeast(0L),
                        autoDownloadDismissed = cols[8].toBooleanStrictOrNull() ?: false,
                        lastAutoDownloadPromptAtMs = (cols[9].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    )
                }
                "PLAY" -> if (cols.size >= 8) {
                    val key = unescapeField(cols[1])
                    val title = unescapeField(cols[2])
                    val ts = cols[4].toLongOrNull() ?: continue
                    val listenMs = (cols[5].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    if (key.isBlank() || title.isBlank()) continue
                    playEvents.add(
                        PlayEventRecord(
                            trackKey = key,
                            title = title,
                            artist = unescapeField(cols[3]),
                            timestampMs = ts,
                            listenMs = listenMs,
                            countedPlay = cols[6].toBooleanStrictOrNull() ?: false,
                            isOffline = cols[7].toBooleanStrictOrNull() ?: false
                        )
                    )
                }
                "AD" -> if (cols.size >= 4) {
                    val ts = cols[1].toLongOrNull() ?: continue
                    val count = (cols[2].toIntOrNull() ?: 0).coerceAtLeast(0)
                    val sec = (cols[3].toIntOrNull() ?: 0).coerceAtLeast(0)
                    if (count > 0) {
                        adEvents.add(AdSkipEventRecord(timestampMs = ts, count = count, durationSeconds = sec))
                    }
                }
            }
        }

        finalizeRestoredState()
    }

    private fun finalizeRestoredState() {
        // Pastikan total all-time minimal selaras dengan agregat record track yang tersimpan.
        val sumTrackListen = trackStats.values.sumOf { it.totalListenMs }
        val sumTrackPlays = trackStats.values.sumOf { it.playCount }
        if (allTimeListenMs < sumTrackListen) allTimeListenMs = sumTrackListen
        if (allTimePlayCount < sumTrackPlays) allTimePlayCount = sumTrackPlays

        pruneTracks()
        pruneEvents(clockMs())
        isDirty = false
    }

    private fun handlePotentialReplayOrAccumulate(
        session: ActiveSession,
        positionMs: Long,
        durationMs: Long,
        now: Long
    ): Boolean {
        val prevPos = session.lastPositionMs
        val isReplayLoop = session.playCounted &&
            durationMs >= REPLAY_MIN_DURATION_MS &&
            prevPos >= (durationMs * REPLAY_END_RATIO).toLong() &&
            positionMs in 0L..REPLAY_START_MAX_MS

        accumulateWallTime(session, now, positionMs = positionMs, isReplayLoop = isReplayLoop)
        if (!isReplayLoop) return false

        // Akhiri siklus putar sebelumnya lalu buka siklus baru untuk pemutaran berulang (repeat-one).
        flushSession(session, now)
        session.sessionListenedMs = 0L
        session.unflushedListenMs = 0L
        session.playCounted = false
        session.attachedEventIndex = -1
        session.autoDownloadEvaluated = false
        session.isPositionStalled = false
        return true
    }

    private fun accumulateWallTime(
        session: ActiveSession,
        now: Long,
        positionMs: Long? = null,
        isReplayLoop: Boolean = false
    ) {
        if (!session.isPlaying) {
            session.isPositionStalled = false
            session.lastTickWallMs = now
            return
        }
        val positionAdvancedOrChanged = positionMs != null && (positionMs != session.lastPositionMs || isReplayLoop)
        if (positionAdvancedOrChanged) {
            session.isPositionStalled = false
        }
        val rawElapsed = now - session.lastTickWallMs
        if (rawElapsed <= 0L) {
            session.lastTickWallMs = now
            return
        }
        if (positionMs != null) {
            if (!positionAdvancedOrChanged) {
                session.isPositionStalled = true
                session.lastTickWallMs = now
                return
            }
        } else if (session.isPositionStalled) {
            session.lastTickWallMs = now
            return
        }

        val delta = rawElapsed.coerceAtMost(MAX_SINGLE_TICK_DELTA_MS)
        session.sessionListenedMs += delta
        session.unflushedListenMs += delta
        session.lastTickWallMs = now
    }

    private fun closeSession(now: Long) {
        val current = activeSession ?: return
        accumulateWallTime(current, now)
        flushSession(current, now)
        activeSession = null
    }

    private fun shouldFlushSession(session: ActiveSession): Boolean {
        if (session.unflushedListenMs >= FLUSH_LISTEN_INTERVAL_MS) return true
        return !session.playCounted &&
            session.sessionListenedMs >= requiredPlayListenMs(session.durationMs)
    }

    private fun flushSession(session: ActiveSession, now: Long): Boolean {
        val requiredMs = requiredPlayListenMs(session.durationMs)
        val isNewQualifiedPlay = !session.playCounted && session.sessionListenedMs >= requiredMs
        val deltaListenMs = session.unflushedListenMs

        // Abaikan fragmen skip < 1 detik yang belum memenuhi syarat 1x putar agar histori tetap bersih.
        if (deltaListenMs < MIN_MEANINGFUL_FRAGMENT_MS && !isNewQualifiedPlay) {
            return false
        }

        if (isNewQualifiedPlay) {
            session.playCounted = true
            allTimePlayCount += 1
        }
        if (deltaListenMs > 0L) {
            allTimeListenMs += deltaListenMs
            session.unflushedListenMs = 0L
        }

        val prevTrack = trackStats[session.trackKey]
        val resolvedTitle = session.title.ifBlank { prevTrack?.title.orEmpty() }
        val resolvedArtist = session.artist.ifBlank { prevTrack?.artist.orEmpty() }
        val resolvedVideoId = session.videoId.ifBlank { prevTrack?.lastVideoId.orEmpty() }
        val updatedPlayCount = (prevTrack?.playCount ?: 0) + if (isNewQualifiedPlay) 1 else 0
        val updatedListenMs = (prevTrack?.totalListenMs ?: 0L) + deltaListenMs

        trackStats[session.trackKey] = TrackStatEntry(
            trackKey = session.trackKey,
            title = resolvedTitle,
            artist = resolvedArtist,
            lastVideoId = resolvedVideoId,
            playCount = updatedPlayCount,
            totalListenMs = updatedListenMs,
            lastPlayedAtMs = now,
            autoDownloadDismissed = prevTrack?.autoDownloadDismissed ?: false,
            lastAutoDownloadPromptAtMs = prevTrack?.lastAutoDownloadPromptAtMs ?: 0L
        )

        val attachedIdx = session.attachedEventIndex
        val existingEvent = playEvents.getOrNull(attachedIdx)
        if (existingEvent != null &&
            existingEvent.trackKey == session.trackKey &&
            existingEvent.isOffline == session.isOffline
        ) {
            playEvents[attachedIdx] = existingEvent.copy(
                title = resolvedTitle,
                artist = resolvedArtist,
                timestampMs = now,
                listenMs = existingEvent.listenMs + deltaListenMs,
                countedPlay = existingEvent.countedPlay || isNewQualifiedPlay
            )
        } else {
            playEvents.add(
                PlayEventRecord(
                    trackKey = session.trackKey,
                    title = resolvedTitle,
                    artist = resolvedArtist,
                    timestampMs = now,
                    listenMs = deltaListenMs,
                    countedPlay = isNewQualifiedPlay,
                    isOffline = session.isOffline
                )
            )
            session.attachedEventIndex = playEvents.lastIndex
        }

        pruneTracks()
        pruneEvents(now)
        isDirty = true
        return true
    }

    private fun evaluateAutoDownloadCandidate(
        session: ActiveSession,
        now: Long
    ): AutoDownloadCandidate? {
        if (session.autoDownloadEvaluated) return null
        if (smartAutoDownloadMode == SmartAutoDownloadMode.OFF) return null
        if (session.isOffline || !session.playCounted) return null

        val track = trackStats[session.trackKey] ?: return null
        val videoId = session.videoId.ifBlank { track.lastVideoId }
        if (videoId.isBlank()) return null
        if (track.autoDownloadDismissed) return null
        if (track.playCount < autoDownloadThreshold) return null

        val lastPrompt = track.lastAutoDownloadPromptAtMs
        if (lastPrompt > 0L && (now - lastPrompt) < AUTO_DOWNLOAD_PROMPT_COOLDOWN_MS) {
            return null
        }

        session.autoDownloadEvaluated = true
        return AutoDownloadCandidate(
            trackKey = track.trackKey,
            videoId = videoId,
            title = track.title,
            artist = track.artist,
            playCount = track.playCount
        )
    }

    private fun updateTrackVideoIdIfPresent(trackKey: String, videoId: String) {
        val existing = trackStats[trackKey] ?: return
        if (existing.lastVideoId != videoId) {
            trackStats[trackKey] = existing.copy(lastVideoId = videoId)
            isDirty = true
        }
    }

    private fun requiredPlayListenMs(durationMs: Long): Long {
        return if (durationMs in 1L..29_999L) {
            (durationMs / 2L).coerceAtLeast(MIN_SHORT_TRACK_PLAY_MS)
        } else {
            MIN_PLAY_LISTEN_MS
        }
    }

    private fun normalizeTrack(
        rawTitle: String,
        rawArtist: String
    ): TrackIdentity.NormalizedTrackIdentity? {
        return TrackIdentity.normalizeTrack(rawTitle, rawArtist)
    }

    private fun artistKeyOrNull(artist: String): String? {
        val norm = LyricsMatcher.normalizeForMatch(artist)
        return norm.ifEmpty { null }
    }

    private fun aggregateArtistsFromTracks(tracks: List<TrackStatEntry>): List<ArtistStatEntry> {
        val grouped = linkedMapOf<String, ArtistStatEntry>()
        for (track in tracks) {
            val artistKey = artistKeyOrNull(track.artist) ?: continue
            val existing = grouped[artistKey]
            if (existing == null) {
                grouped[artistKey] = ArtistStatEntry(
                    artistKey = artistKey,
                    artist = track.artist.trim(),
                    playCount = track.playCount,
                    totalListenMs = track.totalListenMs,
                    uniqueTrackCount = 1
                )
            } else {
                grouped[artistKey] = existing.copy(
                    playCount = existing.playCount + track.playCount,
                    totalListenMs = existing.totalListenMs + track.totalListenMs,
                    uniqueTrackCount = existing.uniqueTrackCount + 1
                )
            }
        }
        return grouped.values.sortedWith(
            compareByDescending<ArtistStatEntry> { it.playCount }
                .thenByDescending { it.totalListenMs }
                .thenByDescending { it.uniqueTrackCount }
        )
    }

    private fun pruneTracks() {
        if (trackStats.size <= MAX_TRACK_RECORDS) return
        val activeKey = activeSession?.trackKey
        val removableCount = trackStats.size - MAX_TRACK_RECORDS
        val sortedForRemoval = trackStats.values
            .filter { it.trackKey != activeKey }
            .sortedWith(compareBy<TrackStatEntry> { it.lastPlayedAtMs }.thenBy { it.playCount })
        sortedForRemoval.take(removableCount).forEach { trackStats.remove(it.trackKey) }
    }

    private fun pruneEvents(now: Long) {
        val cutoff = now - EVENT_RETENTION_MS
        val session = activeSession
        val attachedRecord = session?.attachedEventIndex?.let { playEvents.getOrNull(it) }

        if (playEvents.any { it.timestampMs < cutoff } || playEvents.size > MAX_PLAY_EVENTS) {
            playEvents.removeAll { it.timestampMs < cutoff }
            if (playEvents.size > MAX_PLAY_EVENTS) {
                val excess = playEvents.size - MAX_PLAY_EVENTS
                repeat(excess) {
                    if (playEvents.isNotEmpty()) playEvents.removeAt(0)
                }
            }
            if (session != null) {
                session.attachedEventIndex = if (attachedRecord != null) {
                    playEvents.indexOfFirst { it === attachedRecord }
                } else {
                    -1
                }
            }
        }

        if (adEvents.any { it.timestampMs < cutoff } || adEvents.size > MAX_AD_EVENTS) {
            adEvents.removeAll { it.timestampMs < cutoff }
            if (adEvents.size > MAX_AD_EVENTS) {
                val excess = adEvents.size - MAX_AD_EVENTS
                repeat(excess) {
                    if (adEvents.isNotEmpty()) adEvents.removeAt(0)
                }
            }
        }
    }

    private fun unescapeField(raw: String): String {
        if (!raw.contains('\\')) return raw
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    '\\' -> sb.append('\\')
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    else -> {
                        sb.append('\\')
                        sb.append(next)
                    }
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    companion object {
        const val DEFAULT_AUTO_DOWNLOAD_THRESHOLD = 4
        const val MIN_PLAY_LISTEN_MS = 15_000L
        const val MIN_SHORT_TRACK_PLAY_MS = 5_000L
        const val MIN_MEANINGFUL_FRAGMENT_MS = 1_000L
        const val MAX_SINGLE_TICK_DELTA_MS = 10_000L
        const val FLUSH_LISTEN_INTERVAL_MS = 10_000L
        const val REPLAY_MIN_DURATION_MS = 20_000L
        const val REPLAY_END_RATIO = 0.70
        const val REPLAY_START_MAX_MS = 5_000L
        const val AUTO_DOWNLOAD_PROMPT_COOLDOWN_MS = 24L * 60L * 60L * 1000L
        const val EVENT_RETENTION_MS = 30L * 24L * 60L * 60L * 1000L
        const val MAX_TRACK_RECORDS = 500
        const val MAX_PLAY_EVENTS = 1200
        const val MAX_AD_EVENTS = 600
        const val FALLBACK_AD_SECONDS = 15
        const val SERIALIZATION_VERSION = "v1"

        fun serializeSnapshot(snapshot: PersistSnapshot): String {
            val sb = StringBuilder()
            sb.append(SERIALIZATION_VERSION).append('\n')
            sb.append("META\t")
                .append(snapshot.smartAutoDownloadMode.name).append('\t')
                .append(snapshot.autoDownloadThreshold).append('\t')
                .append(snapshot.allTimeListenMs).append('\t')
                .append(snapshot.allTimePlayCount).append('\t')
                .append(snapshot.allTimeAdsSkipped).append('\t')
                .append(snapshot.allTimeAdSecondsSaved)
                .append('\n')

            for (track in snapshot.tracks) {
                sb.append("TRACK\t")
                    .append(escapeField(track.trackKey)).append('\t')
                    .append(escapeField(track.title)).append('\t')
                    .append(escapeField(track.artist)).append('\t')
                    .append(escapeField(track.lastVideoId)).append('\t')
                    .append(track.playCount).append('\t')
                    .append(track.totalListenMs).append('\t')
                    .append(track.lastPlayedAtMs).append('\t')
                    .append(track.autoDownloadDismissed).append('\t')
                    .append(track.lastAutoDownloadPromptAtMs)
                    .append('\n')
            }

            for (event in snapshot.playEvents) {
                sb.append("PLAY\t")
                    .append(escapeField(event.trackKey)).append('\t')
                    .append(escapeField(event.title)).append('\t')
                    .append(escapeField(event.artist)).append('\t')
                    .append(event.timestampMs).append('\t')
                    .append(event.listenMs).append('\t')
                    .append(event.countedPlay).append('\t')
                    .append(event.isOffline)
                    .append('\n')
            }

            for (ad in snapshot.adEvents) {
                sb.append("AD\t")
                    .append(ad.timestampMs).append('\t')
                    .append(ad.count).append('\t')
                    .append(ad.durationSeconds)
                    .append('\n')
            }

            return sb.toString()
        }

        private fun escapeField(raw: String): String {
            val sb = StringBuilder(raw.length)
            for (ch in raw) {
                when (ch) {
                    '\\' -> sb.append("\\\\")
                    '\t' -> sb.append("\\t")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }
    }
}
