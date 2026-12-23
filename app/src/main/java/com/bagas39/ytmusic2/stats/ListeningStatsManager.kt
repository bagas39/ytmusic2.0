package com.bagas39.ytmusic2.stats

import android.content.Context
import com.bagas39.ytmusic2.data.local.ListeningStatsRoomRepository
import com.bagas39.ytmusic2.data.local.db.YtmDatabase
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Thread-safe coordinator for Local Wrapped listening statistics persisted in Room SQLite
 * with conflated single-writer coroutine scheduling and one-time legacy TSV migration.
 */
class ListeningStatsManager(
    context: Context,
    private val repository: ListeningStatsRoomRepository =
        ListeningStatsRoomRepository(YtmDatabase.getInstance(context)),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {

    private data class VersionedSnapshot(
        val version: Long,
        val snapshot: ListeningStatsStore.PersistSnapshot
    )

    private val appContext = context.applicationContext
    private val legacyStatsPrefs = appContext.getSharedPreferences(STATS_PREFS_NAME, Context.MODE_PRIVATE)
    private val legacyPrefs = appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
    private val store = ListeningStatsStore(clockMs = clockMs)
    private val lock = Any()
    private val persistScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val persistMutex = Mutex()
    private val initMutex = Mutex()
    private val initDeferred = CompletableDeferred<Unit>()

    private val latestVersion = AtomicLong(0L)
    private val persistedVersion = AtomicLong(0L)
    private val pendingSnapshot = AtomicReference<VersionedSnapshot?>(null)
    private val persistScheduled = AtomicBoolean(false)
    private val isShutDown = AtomicBoolean(false)

    private var isLoaded = false
    private val pendingPreInitOps = mutableListOf<() -> (() -> Unit)?>()

    private var currentOfflineTitle: String = ""
    private var currentOfflineArtist: String = ""
    private var currentOfflineVideoId: String = ""

    var onAutoDownloadSuggested: ((candidate: AutoDownloadCandidate, mode: SmartAutoDownloadMode) -> Unit)? = null

    suspend fun awaitInitialized() {
        if (initDeferred.isCompleted || isShutDown.get()) {
            if (!initDeferred.isCompleted) {
                initDeferred.complete(Unit)
            }
            return
        }
        var replayCallbacks: List<() -> Unit> = emptyList()
        initMutex.withLock {
            if (initDeferred.isCompleted) return@withLock
            if (isShutDown.get()) {
                initDeferred.complete(Unit)
                return@withLock
            }
            try {
                val loaded = withContext(ioDispatcher) {
                    repository.loadOrMigrateInitialSnapshot(legacyStatsPrefs, legacyPrefs)
                }
                val collected = mutableListOf<() -> Unit>()
                synchronized(lock) {
                    store.restoreSnapshot(loaded)
                    isLoaded = true
                    val ops = pendingPreInitOps.toList()
                    pendingPreInitOps.clear()
                    ops.forEach { op ->
                        op.invoke()?.let { collected.add(it) }
                    }
                    persistIfDirtyLocked()
                }
                replayCallbacks = collected
                initDeferred.complete(Unit)
            } catch (t: Throwable) {
                initDeferred.completeExceptionally(t)
                throw t
            }
        }
        replayCallbacks.forEach { it.invoke() }
    }

    fun onOnlineTrackStateChanged(
        title: String,
        artist: String,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        videoId: String?
    ) {
        val callback = mutateOrEnqueue {
            val candidate = store.onTrackStateChanged(
                rawTitle = title,
                rawArtist = artist,
                isPlaying = isPlaying,
                positionMs = positionMs,
                durationMs = durationMs,
                isOffline = false,
                videoId = videoId.orEmpty()
            )
            val mode = store.getSmartAutoDownloadMode()
            candidate?.let { { notifyAutoDownloadCandidate(it, mode) } }
        }
        callback?.invoke()
    }

    fun onOnlinePlaybackProgress(positionMs: Long, durationMs: Long) {
        val callback = mutateOrEnqueue {
            val candidate = store.onPlaybackProgress(
                positionMs = positionMs,
                durationMs = durationMs,
                isOffline = false
            )
            val mode = store.getSmartAutoDownloadMode()
            candidate?.let { { notifyAutoDownloadCandidate(it, mode) } }
        }
        callback?.invoke()
    }

    fun onOfflineTrackPrepared(
        rawTitle: String,
        rawArtist: String = "",
        durationMs: Long,
        videoId: String = ""
    ) {
        mutateOrEnqueue {
            currentOfflineTitle = rawTitle.trim()
            currentOfflineArtist = rawArtist.trim()
            currentOfflineVideoId = videoId.trim()
            store.onTrackStateChanged(
                rawTitle = currentOfflineTitle,
                rawArtist = currentOfflineArtist,
                isPlaying = true,
                positionMs = 0L,
                durationMs = durationMs,
                isOffline = true,
                videoId = currentOfflineVideoId
            )
            null
        }
    }

    fun updateOfflineTrackMetadata(
        rawTitle: String,
        rawArtist: String = "",
        videoId: String = "",
        isPlaying: Boolean? = null,
        positionMs: Long = 0L,
        durationMs: Long = 0L
    ) {
        mutateOrEnqueue {
            currentOfflineTitle = rawTitle.trim()
            currentOfflineArtist = rawArtist.trim()
            if (videoId.isNotBlank()) {
                currentOfflineVideoId = videoId.trim()
            }
            val upgraded = store.upgradeActiveOfflineMetadata(
                rawTitle = currentOfflineTitle,
                rawArtist = currentOfflineArtist,
                videoId = currentOfflineVideoId
            )
            if (!upgraded && isPlaying != null && currentOfflineTitle.isNotBlank()) {
                store.onTrackStateChanged(
                    rawTitle = currentOfflineTitle,
                    rawArtist = currentOfflineArtist,
                    isPlaying = isPlaying,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    isOffline = true,
                    videoId = currentOfflineVideoId
                )
            }
            null
        }
    }

    fun onOfflinePlaybackStateChanged(isPlaying: Boolean, positionMs: Long, durationMs: Long) {
        mutateOrEnqueue {
            if (currentOfflineTitle.isNotBlank()) {
                store.onTrackStateChanged(
                    rawTitle = currentOfflineTitle,
                    rawArtist = currentOfflineArtist,
                    isPlaying = isPlaying,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    isOffline = true,
                    videoId = currentOfflineVideoId
                )
            } else {
                store.onPlaybackProgress(positionMs, durationMs, isOffline = true)
            }
            null
        }
    }

    fun onOfflinePlaybackProgress(positionMs: Long, durationMs: Long) {
        mutateOrEnqueue {
            store.onPlaybackProgress(
                positionMs = positionMs,
                durationMs = durationMs,
                isOffline = true
            )
            null
        }
    }

    fun onOfflinePlayerStopped() {
        mutateOrEnqueue {
            currentOfflineTitle = ""
            currentOfflineArtist = ""
            currentOfflineVideoId = ""
            store.onPlaybackStopped(isOffline = true)
            null
        }
    }

    fun recordAdsSkipped(count: Int, durationSeconds: Int): AdStatsSnapshot {
        synchronized(lock) {
            if (isLoaded) {
                return store.recordAdsSkipped(count, durationSeconds).also {
                    persistIfDirtyLocked()
                }
            }
            pendingPreInitOps.add {
                store.recordAdsSkipped(count, durationSeconds)
                null
            }
            val safeCount = count.coerceAtLeast(0)
            val safeSeconds = if (durationSeconds > 0) durationSeconds else safeCount * ListeningStatsStore.FALLBACK_AD_SECONDS
            val current = store.getAdStatsSnapshot()
            return current.copy(
                totalAdsSkipped = current.totalAdsSkipped + safeCount,
                totalAdSecondsSaved = current.totalAdSecondsSaved + safeSeconds,
                weeklyAdsSkipped = current.weeklyAdsSkipped + safeCount,
                weeklyAdSecondsSaved = current.weeklyAdSecondsSaved + safeSeconds
            )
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
            return store.getSummary(window = window, topLimit = topLimit)
        }
    }

    fun getSmartAutoDownloadMode(): SmartAutoDownloadMode {
        synchronized(lock) {
            return store.getSmartAutoDownloadMode()
        }
    }

    fun setSmartAutoDownloadMode(mode: SmartAutoDownloadMode) {
        mutateOrEnqueue {
            store.setSmartAutoDownloadMode(mode)
            null
        }
    }

    fun markAutoDownloadPromptShown(trackKey: String) {
        mutateOrEnqueue {
            store.markAutoDownloadPromptShown(trackKey)
            null
        }
    }

    fun dismissAutoDownloadForTrack(trackKey: String) {
        mutateOrEnqueue {
            store.dismissAutoDownloadForTrack(trackKey)
            null
        }
    }

    fun clearListeningHistory(includeAdStats: Boolean = false) {
        mutateOrEnqueue {
            store.clearListeningHistory(includeAdStats = includeAdStats)
            null
        }
    }

    fun flushAndPersist() {
        mutateOrEnqueue {
            store.flush()
            null
        }
    }

    suspend fun flushAndPersistSync() {
        awaitInitialized()
        synchronized(lock) {
            store.flush()
            persistIfDirtyLocked()
        }
        persistMutex.withLock {
            drainPendingSnapshotsLocked()
        }
    }

    suspend fun reloadFromRepository() {
        awaitInitialized()
        persistMutex.withLock {
            drainPendingSnapshotsLocked()
            val baseVersion = latestVersion.get()
            val refreshed = withContext(ioDispatcher) {
                repository.exportStatsSnapshot()
            }
            synchronized(lock) {
                if (latestVersion.get() == baseVersion) {
                    store.restoreSnapshot(refreshed)
                    store.markPersisted()
                    pendingSnapshot.set(null)
                    persistedVersion.set(baseVersion)
                }
            }
        }
    }

    fun shutdown(flushSync: Boolean = true) {
        if (!isShutDown.compareAndSet(false, true)) return
        val finalSnapshot: ListeningStatsStore.PersistSnapshot? = synchronized(lock) {
            pendingPreInitOps.clear()
            if (!flushSync || !isLoaded) {
                pendingSnapshot.set(null)
                return@synchronized null
            }
            store.flush()
            val hasUnpersistedSnapshot = persistedVersion.get() < latestVersion.get() ||
                pendingSnapshot.get() != null
            val needsWrite = store.isDirty || hasUnpersistedSnapshot
            pendingSnapshot.set(null)
            if (needsWrite) {
                store.captureSnapshot().also { store.markPersisted() }
            } else {
                null
            }
        }
        if (finalSnapshot != null) {
            val done = CountDownLatch(1)
            persistScope.launch(NonCancellable) {
                try {
                    persistMutex.withLock {
                        repository.saveSnapshot(finalSnapshot)
                        persistedVersion.set(latestVersion.get())
                    }
                } catch (_: Throwable) {
                } finally {
                    done.countDown()
                }
            }
            try {
                done.await(SHUTDOWN_FLUSH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        persistScope.cancel()
    }

    fun updateOfflineTrackTitle(rawTitle: String) {
        updateOfflineTrackMetadata(rawTitle = rawTitle, rawArtist = "", videoId = "")
    }

    private fun mutateOrEnqueue(block: () -> (() -> Unit)?): (() -> Unit)? {
        synchronized(lock) {
            if (isLoaded) {
                val callback = block()
                persistIfDirtyLocked()
                return callback
            }
            if (!isShutDown.get()) {
                pendingPreInitOps.add(block)
            }
            return null
        }
    }

    private fun notifyAutoDownloadCandidate(
        candidate: AutoDownloadCandidate,
        mode: SmartAutoDownloadMode
    ) {
        onAutoDownloadSuggested?.invoke(candidate, mode)
    }

    private fun persistIfDirtyLocked() {
        if (!isLoaded || !store.isDirty || isShutDown.get()) return
        val snapshot = store.captureSnapshot()
        store.markPersisted()
        val version = latestVersion.incrementAndGet()
        pendingSnapshot.set(VersionedSnapshot(version, snapshot))
        schedulePersistIfNeeded()
    }

    private fun schedulePersistIfNeeded() {
        if (isShutDown.get()) return
        if (persistScheduled.compareAndSet(false, true)) {
            persistScope.launch {
                try {
                    persistMutex.withLock {
                        drainPendingSnapshotsLocked()
                    }
                } finally {
                    persistScheduled.set(false)
                    if (!isShutDown.get() && pendingSnapshot.get() != null) {
                        schedulePersistIfNeeded()
                    }
                }
            }
        }
    }

    private suspend fun drainPendingSnapshotsLocked() {
        while (!isShutDown.get()) {
            val item = pendingSnapshot.getAndSet(null) ?: break
            repository.saveSnapshot(item.snapshot)
            persistedVersion.set(item.version)
        }
    }

    companion object {
        private const val STATS_PREFS_NAME = "ytm_listening_stats"
        private const val LEGACY_PREFS_NAME = "ytm_prefs"
        private const val SHUTDOWN_FLUSH_TIMEOUT_MS = 500L
    }
}
