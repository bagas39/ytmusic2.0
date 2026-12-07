package com.bagas39.ytmusic2.stats

import android.content.Context
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class ListeningStatsManager(context: Context) {

    private data class VersionedSnapshot(
        val version: Long,
        val snapshot: ListeningStatsStore.PersistSnapshot
    )

    private val appContext = context.applicationContext
    private val statsPrefs = appContext.getSharedPreferences(STATS_PREFS_NAME, Context.MODE_PRIVATE)
    private val legacyPrefs = appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
    private val store = ListeningStatsStore()
    private val lock = Any()
    private val prefsWriteLock = Any()
    private val persistExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ytm-stats-persist").apply { isDaemon = true }
    }
    private val latestVersion = AtomicLong(0L)
    private val persistedVersion = AtomicLong(0L)
    private val pendingSnapshot = AtomicReference<VersionedSnapshot?>(null)
    private val persistScheduled = AtomicBoolean(false)
    private val isShutDown = AtomicBoolean(false)

    var onAutoDownloadSuggested: ((candidate: AutoDownloadCandidate, mode: SmartAutoDownloadMode) -> Unit)? = null

    init {
        synchronized(lock) {
            store.restore(statsPrefs.getString(KEY_STATS_PAYLOAD, null))
            val legacyAds = legacyPrefs.getInt(KEY_LEGACY_ADS_SKIPPED, 0)
            val legacySeconds = legacyPrefs.getInt(KEY_LEGACY_AD_SECONDS, 0)
            store.syncLegacyAdTotals(legacyAds, legacySeconds)
            persistIfDirtyLocked()
        }
    }

    fun onOnlineTrackStateChanged(
        title: String,
        artist: String,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        videoId: String?
    ) {
        var candidate: AutoDownloadCandidate? = null
        var mode = SmartAutoDownloadMode.SUGGEST
        synchronized(lock) {
            candidate = store.onTrackStateChanged(
                rawTitle = title,
                rawArtist = artist,
                isPlaying = isPlaying,
                positionMs = positionMs,
                durationMs = durationMs,
                isOffline = false,
                videoId = videoId.orEmpty()
            )
            mode = store.getSmartAutoDownloadMode()
            persistIfDirtyLocked()
        }
        candidate?.let { notifyAutoDownloadCandidate(it, mode) }
    }

    fun onOnlinePlaybackProgress(positionMs: Long, durationMs: Long) {
        var candidate: AutoDownloadCandidate? = null
        var mode = SmartAutoDownloadMode.SUGGEST
        synchronized(lock) {
            candidate = store.onPlaybackProgress(
                positionMs = positionMs,
                durationMs = durationMs,
                isOffline = false
            )
            mode = store.getSmartAutoDownloadMode()
            persistIfDirtyLocked()
        }
        candidate?.let { notifyAutoDownloadCandidate(it, mode) }
    }

    fun onOfflineTrackPrepared(rawTitle: String, durationMs: Long) {
        synchronized(lock) {
            currentOfflineFallbackTitle = rawTitle.takeIf { it.isNotBlank() }
            store.onTrackStateChanged(
                rawTitle = rawTitle,
                rawArtist = "",
                isPlaying = true,
                positionMs = 0L,
                durationMs = durationMs,
                isOffline = true,
                videoId = ""
            )
            persistIfDirtyLocked()
        }
    }

    fun onOfflinePlaybackStateChanged(isPlaying: Boolean, positionMs: Long, durationMs: Long) {
        synchronized(lock) {
            val activeSummaryTitle = currentOfflineFallbackTitle
            if (activeSummaryTitle != null) {
                store.onTrackStateChanged(
                    rawTitle = activeSummaryTitle,
                    rawArtist = "",
                    isPlaying = isPlaying,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    isOffline = true,
                    videoId = ""
                )
            } else {
                store.onPlaybackProgress(positionMs, durationMs, isOffline = true)
            }
            persistIfDirtyLocked()
        }
    }

    fun onOfflinePlaybackProgress(positionMs: Long, durationMs: Long) {
        synchronized(lock) {
            store.onPlaybackProgress(
                positionMs = positionMs,
                durationMs = durationMs,
                isOffline = true
            )
            persistIfDirtyLocked()
        }
    }

    fun onOfflinePlayerStopped() {
        synchronized(lock) {
            currentOfflineFallbackTitle = null
            store.onPlaybackStopped(isOffline = true)
            persistIfDirtyLocked()
        }
    }

    fun recordAdsSkipped(count: Int, durationSeconds: Int): AdStatsSnapshot {
        synchronized(lock) {
            val snapshot = store.recordAdsSkipped(count, durationSeconds)
            persistIfDirtyLocked()
            enqueuePersistTask {
                legacyPrefs.edit()
                    .putInt(KEY_LEGACY_ADS_SKIPPED, snapshot.totalAdsSkipped)
                    .putInt(KEY_LEGACY_AD_SECONDS, snapshot.totalAdSecondsSaved)
                    .apply()
            }
            return snapshot
        }
    }

    fun getAdStatsSnapshot(): AdStatsSnapshot {
        synchronized(lock) {
            return store.getAdStatsSnapshot()
        }
    }

    fun getSummary(
        window: StatsTimeWindow = StatsTimeWindow.LAST_7_DAYS,
        topLimit: Int = 5
    ): ListeningStatsSummary {
        synchronized(lock) {
            store.flush()
            persistIfDirtyLocked()
            return store.getSummary(window = window, topLimit = topLimit)
        }
    }

    fun getSmartAutoDownloadMode(): SmartAutoDownloadMode {
        synchronized(lock) {
            return store.getSmartAutoDownloadMode()
        }
    }

    fun setSmartAutoDownloadMode(mode: SmartAutoDownloadMode) {
        synchronized(lock) {
            store.setSmartAutoDownloadMode(mode)
            persistIfDirtyLocked()
        }
    }

    fun markAutoDownloadPromptShown(trackKey: String) {
        synchronized(lock) {
            store.markAutoDownloadPromptShown(trackKey)
            persistIfDirtyLocked()
        }
    }

    fun dismissAutoDownloadForTrack(trackKey: String) {
        synchronized(lock) {
            store.dismissAutoDownloadForTrack(trackKey)
            persistIfDirtyLocked()
        }
    }

    fun clearListeningHistory(includeAdStats: Boolean = false) {
        synchronized(lock) {
            store.clearListeningHistory(includeAdStats = includeAdStats)
            persistIfDirtyLocked()
            if (includeAdStats) {
                enqueuePersistTask {
                    legacyPrefs.edit()
                        .putInt(KEY_LEGACY_ADS_SKIPPED, 0)
                        .putInt(KEY_LEGACY_AD_SECONDS, 0)
                        .apply()
                }
            }
        }
    }

    fun flushAndPersist() {
        synchronized(lock) {
            store.flush()
            persistIfDirtyLocked()
        }
    }

    fun shutdown(flushSync: Boolean = true) {
        if (!isShutDown.compareAndSet(false, true)) return
        persistExecutor.shutdown()
        try {
            persistExecutor.awaitTermination(500, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        val shutdownWrite: Pair<String, AdStatsSnapshot>? = synchronized(lock) {
            if (flushSync) {
                store.flush()
                val hasUnpersistedSnapshot = persistedVersion.get() < latestVersion.get() ||
                    pendingSnapshot.get() != null
                val needsWrite = store.isDirty || hasUnpersistedSnapshot
                pendingSnapshot.set(null)
                if (needsWrite) {
                    val snapshot = store.captureSnapshot()
                    store.markPersisted()
                    ListeningStatsStore.serializeSnapshot(snapshot) to store.getAdStatsSnapshot()
                } else {
                    null
                }
            } else {
                pendingSnapshot.set(null)
                null
            }
        }
        if (shutdownWrite != null) {
            val (payloadToWrite, adSnapshot) = shutdownWrite
            synchronized(prefsWriteLock) {
                statsPrefs.edit()
                    .putString(KEY_STATS_PAYLOAD, payloadToWrite)
                    .apply()
                legacyPrefs.edit()
                    .putInt(KEY_LEGACY_ADS_SKIPPED, adSnapshot.totalAdsSkipped)
                    .putInt(KEY_LEGACY_AD_SECONDS, adSnapshot.totalAdSecondsSaved)
                    .apply()
                persistedVersion.set(latestVersion.get())
            }
        }
    }

    @Volatile
    private var currentOfflineFallbackTitle: String? = null

    fun updateOfflineTrackTitle(rawTitle: String) {
        currentOfflineFallbackTitle = rawTitle.takeIf { it.isNotBlank() }
    }

    private fun notifyAutoDownloadCandidate(
        candidate: AutoDownloadCandidate,
        mode: SmartAutoDownloadMode
    ) {
        onAutoDownloadSuggested?.invoke(candidate, mode)
    }

    private fun persistIfDirtyLocked() {
        if (!store.isDirty || isShutDown.get()) return
        val snapshot = store.captureSnapshot()
        store.markPersisted()
        val version = latestVersion.incrementAndGet()
        pendingSnapshot.set(VersionedSnapshot(version, snapshot))
        if (persistScheduled.compareAndSet(false, true)) {
            enqueuePersistTask {
                drainPendingSnapshots()
            }
        }
    }

    private fun enqueuePersistTask(block: () -> Unit) {
        if (isShutDown.get()) return
        try {
            persistExecutor.execute(block)
        } catch (_: RejectedExecutionException) {}
    }

    private fun drainPendingSnapshots() {
        try {
            while (!isShutDown.get()) {
                val item = pendingSnapshot.getAndSet(null) ?: break
                val payload = ListeningStatsStore.serializeSnapshot(item.snapshot)
                synchronized(prefsWriteLock) {
                    if (isShutDown.get()) return
                    statsPrefs.edit()
                        .putString(KEY_STATS_PAYLOAD, payload)
                        .apply()
                    persistedVersion.set(item.version)
                }
            }
        } finally {
            persistScheduled.set(false)
            if (!isShutDown.get() && pendingSnapshot.get() != null && persistScheduled.compareAndSet(false, true)) {
                enqueuePersistTask {
                    drainPendingSnapshots()
                }
            }
        }
    }

    companion object {
        private const val STATS_PREFS_NAME = "ytm_listening_stats"
        private const val LEGACY_PREFS_NAME = "ytm_prefs"
        private const val KEY_STATS_PAYLOAD = "stats_payload_v1"
        private const val KEY_LEGACY_ADS_SKIPPED = "total_ads_skipped"
        private const val KEY_LEGACY_AD_SECONDS = "total_ad_seconds_saved"
    }
}
