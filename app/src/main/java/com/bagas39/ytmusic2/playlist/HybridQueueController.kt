package com.bagas39.ytmusic2.playlist

import com.bagas39.ytmusic2.data.local.db.PlaylistTrackEntity
import com.bagas39.ytmusic2.player.RepeatMode
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class HybridQueueState(
    val isActive: Boolean = false,
    val playlistId: String? = null,
    val playlistName: String = "",
    val items: List<PlaylistTrackEntity> = emptyList(),
    val currentIndex: Int = -1,
    val isShuffle: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF
) {
    val currentTrack: PlaylistTrackEntity?
        get() = if (isActive) items.getOrNull(currentIndex) else null
}

sealed interface HybridQueueEvent {
    data class PlayOnlineTrack(
        val track: PlaylistTrackEntity,
        val videoId: String,
        val index: Int
    ) : HybridQueueEvent

    data class PlayOfflineTrack(
        val track: PlaylistTrackEntity,
        val filePath: String,
        val index: Int
    ) : HybridQueueEvent

    data class TrackSkippedMissingFile(
        val track: PlaylistTrackEntity,
        val index: Int,
        val reason: String
    ) : HybridQueueEvent

    data object QueueFinished : HybridQueueEvent

    data class QueueStoppedAllMissing(
        val playlistName: String
    ) : HybridQueueEvent
}

/**
 * Pure-JVM state machine orchestrating mixed online YouTube Music and offline local file queues.
 * Guarantees bounded single-pass skipping across all repeat modes so missing offline files never
 * cause an infinite skip loop.
 */
class HybridQueueController(
    private val fileExists: (String) -> Boolean = { path ->
        try {
            val file = File(path)
            file.isFile && file.canRead()
        } catch (_: SecurityException) {
            false
        }
    },
    private val random: Random = Random.Default
) {

    private val lock = Any()
    private val _state = MutableStateFlow(HybridQueueState())
    val state: StateFlow<HybridQueueState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<HybridQueueEvent>(
        extraBufferCapacity = EVENT_BUFFER_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<HybridQueueEvent> = _events.asSharedFlow()

    private var playOrder: List<Int> = emptyList()

    fun startQueue(
        playlistId: String,
        playlistName: String,
        items: List<PlaylistTrackEntity>,
        startIndex: Int = 0
    ) {
        val pendingEvents = ArrayList<HybridQueueEvent>()
        synchronized(lock) {
            val current = _state.value
            if (items.isEmpty()) {
                playOrder = emptyList()
                _state.value = current.copy(
                    isActive = false,
                    playlistId = null,
                    playlistName = "",
                    items = emptyList(),
                    currentIndex = -1
                )
                return
            }

            val clampedStart = startIndex.coerceIn(0, items.lastIndex)
            val newOrder = buildPlayOrder(
                size = items.size,
                shuffle = current.isShuffle,
                anchorIndex = clampedStart
            )
            playOrder = newOrder
            val startOrderPos = newOrder.indexOf(clampedStart).coerceAtLeast(0)

            var foundIndex = -1
            for (step in 0 until items.size) {
                val candidateIdx = newOrder[(startOrderPos + step) % newOrder.size]
                val candidate = items[candidateIdx]
                val event = validateTrack(candidate, candidateIdx)
                if (event is HybridQueueEvent.TrackSkippedMissingFile) {
                    pendingEvents.add(event)
                } else {
                    foundIndex = candidateIdx
                    pendingEvents.add(event)
                    break
                }
            }

            if (foundIndex >= 0) {
                _state.value = current.copy(
                    isActive = true,
                    playlistId = playlistId,
                    playlistName = playlistName,
                    items = items,
                    currentIndex = foundIndex
                )
            } else {
                playOrder = emptyList()
                _state.value = current.copy(
                    isActive = false,
                    playlistId = playlistId,
                    playlistName = playlistName,
                    items = items,
                    currentIndex = -1
                )
                pendingEvents.add(HybridQueueEvent.QueueStoppedAllMissing(playlistName))
            }
        }
        emitAll(pendingEvents)
    }

    fun next() {
        advanceForward(fromAutoComplete = false)
    }

    fun previous() {
        val pendingEvents = ArrayList<HybridQueueEvent>()
        synchronized(lock) {
            val current = _state.value
            if (!current.isActive || current.items.isEmpty() || playOrder.isEmpty()) return

            val currentOrderPos = playOrder.indexOf(current.currentIndex).takeIf { it >= 0 } ?: 0
            val wrap = current.repeatMode != RepeatMode.OFF
            val maxSteps = if (wrap) playOrder.size else currentOrderPos

            var foundIndex = -1
            var checked = 0

            for (step in 1..maxSteps) {
                val candidatePos = if (wrap) {
                    (currentOrderPos - step + playOrder.size) % playOrder.size
                } else {
                    currentOrderPos - step
                }
                val candidateIdx = playOrder[candidatePos]
                val event = validateTrack(current.items[candidateIdx], candidateIdx)
                checked++
                if (event is HybridQueueEvent.TrackSkippedMissingFile) {
                    pendingEvents.add(event)
                } else {
                    foundIndex = candidateIdx
                    pendingEvents.add(event)
                    break
                }
            }

            if (foundIndex >= 0) {
                _state.value = current.copy(currentIndex = foundIndex)
            } else if (!wrap) {
                val curTrack = current.items.getOrNull(current.currentIndex)
                if (curTrack != null) {
                    val curEvent = validateTrack(curTrack, current.currentIndex)
                    if (curEvent is HybridQueueEvent.TrackSkippedMissingFile) {
                        pendingEvents.add(curEvent)
                        deactivateWithStoppedAllMissingLocked(current, pendingEvents)
                    } else {
                        pendingEvents.add(curEvent)
                    }
                } else {
                    deactivateFinishedLocked(current, pendingEvents)
                }
            } else if (checked >= current.items.size) {
                deactivateWithStoppedAllMissingLocked(current, pendingEvents)
            }
        }
        emitAll(pendingEvents)
    }

    fun onOnlineTrackEnded(videoId: String) {
        val shouldAdvance = synchronized(lock) {
            val current = _state.value
            val activeTrack = current.currentTrack ?: return@synchronized false
            if (activeTrack.sourceType != PlaylistTrackEntity.SOURCE_ONLINE) return@synchronized false
            val trimmed = videoId.trim()
            if (trimmed.isNotEmpty() && activeTrack.videoId != trimmed) return@synchronized false
            true
        }
        if (shouldAdvance) {
            advanceForward(fromAutoComplete = true)
        }
    }

    fun onOfflineTrackEnded(filePath: String) {
        val shouldAdvance = synchronized(lock) {
            val current = _state.value
            val activeTrack = current.currentTrack ?: return@synchronized false
            if (activeTrack.sourceType != PlaylistTrackEntity.SOURCE_OFFLINE) return@synchronized false
            val trimmed = filePath.trim()
            if (trimmed.isNotEmpty() && activeTrack.localFilePath != trimmed) return@synchronized false
            true
        }
        if (shouldAdvance) {
            advanceForward(fromAutoComplete = true)
        }
    }

    fun toggleShuffle(): Boolean {
        return synchronized(lock) {
            val current = _state.value
            val nextShuffle = !current.isShuffle
            if (current.items.isNotEmpty()) {
                val anchor = current.currentIndex.takeIf { current.isActive && it in current.items.indices }
                playOrder = buildPlayOrder(
                    size = current.items.size,
                    shuffle = nextShuffle,
                    anchorIndex = anchor
                )
            }
            _state.value = current.copy(isShuffle = nextShuffle)
            nextShuffle
        }
    }

    fun cycleRepeatMode(): RepeatMode {
        return synchronized(lock) {
            val current = _state.value
            val nextMode = when (current.repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
            _state.value = current.copy(repeatMode = nextMode)
            nextMode
        }
    }

    fun stop() {
        synchronized(lock) {
            val current = _state.value
            playOrder = emptyList()
            _state.value = current.copy(
                isActive = false,
                playlistId = null,
                playlistName = "",
                items = emptyList(),
                currentIndex = -1
            )
        }
    }

    fun syncQueueItems(playlistId: String, updatedItems: List<PlaylistTrackEntity>) {
        val pendingEvents = ArrayList<HybridQueueEvent>()
        synchronized(lock) {
            val current = _state.value
            if (!current.isActive || current.playlistId != playlistId) return

            if (updatedItems.isEmpty()) {
                deactivateFinishedLocked(current.copy(items = emptyList()), pendingEvents)
                return@synchronized
            }

            val prevTrack = current.items.getOrNull(current.currentIndex)
            val prevEntryId = prevTrack?.entryId ?: 0L
            val oldOrderPos = playOrder.indexOf(current.currentIndex)
                .takeIf { it >= 0 }
                ?: current.currentIndex.coerceAtLeast(0)

            val newOrder = if (!current.isShuffle) {
                updatedItems.indices.toList()
            } else {
                val oldEntryIdToOrder = LinkedHashMap<Long, Int>()
                playOrder.forEachIndexed { orderPos, idx ->
                    val entry = current.items.getOrNull(idx)
                    if (entry != null && entry.entryId != 0L) {
                        oldEntryIdToOrder[entry.entryId] = orderPos
                    }
                }
                val newIndexByEntryId = HashMap<Long, Int>(updatedItems.size)
                updatedItems.forEachIndexed { idx, entity ->
                    if (entity.entryId != 0L) {
                        newIndexByEntryId[entity.entryId] = idx
                    }
                }
                val retained = oldEntryIdToOrder.keys
                    .mapNotNull { newIndexByEntryId[it] }
                    .toMutableList()
                val retainedSet = retained.toHashSet()
                val appended = updatedItems.indices.filter { it !in retainedSet }
                retained.addAll(appended)
                if (retained.isEmpty()) updatedItems.indices.toList() else retained
            }

            val matchedIndex = if (prevEntryId != 0L) {
                updatedItems.indexOfFirst { it.entryId == prevEntryId }
            } else {
                current.currentIndex.coerceIn(0, updatedItems.lastIndex)
            }

            if (matchedIndex >= 0) {
                playOrder = newOrder
                _state.value = current.copy(
                    items = updatedItems,
                    currentIndex = matchedIndex
                )
            } else {
                val updatedState = current.copy(items = updatedItems)
                val wrap = updatedState.repeatMode != RepeatMode.OFF
                if (!wrap && oldOrderPos >= newOrder.size) {
                    deactivateFinishedLocked(updatedState, pendingEvents)
                    return@synchronized
                }
                val startOrderPos = oldOrderPos % newOrder.size
                val maxSteps = if (wrap) newOrder.size else (newOrder.size - startOrderPos)
                var foundIndex = -1
                var checked = 0

                for (step in 0 until maxSteps) {
                    val candidatePos = if (wrap) {
                        (startOrderPos + step) % newOrder.size
                    } else {
                        startOrderPos + step
                    }
                    val candidateIdx = newOrder[candidatePos]
                    val event = validateTrack(updatedItems[candidateIdx], candidateIdx)
                    checked++
                    if (event is HybridQueueEvent.TrackSkippedMissingFile) {
                        pendingEvents.add(event)
                    } else {
                        foundIndex = candidateIdx
                        pendingEvents.add(event)
                        break
                    }
                }

                if (foundIndex >= 0) {
                    playOrder = newOrder
                    _state.value = updatedState.copy(currentIndex = foundIndex)
                } else if (wrap || checked >= updatedItems.size) {
                    deactivateWithStoppedAllMissingLocked(updatedState, pendingEvents)
                } else {
                    deactivateFinishedLocked(updatedState, pendingEvents)
                }
            }
        }
        emitAll(pendingEvents)
    }

    private fun advanceForward(fromAutoComplete: Boolean) {
        val pendingEvents = ArrayList<HybridQueueEvent>()
        synchronized(lock) {
            val current = _state.value
            if (!current.isActive || current.items.isEmpty() || playOrder.isEmpty()) return

            var checked = 0
            val currentOrderPos = playOrder.indexOf(current.currentIndex).takeIf { it >= 0 } ?: 0

            if (fromAutoComplete && current.repeatMode == RepeatMode.ONE) {
                val curIdx = current.currentIndex.takeIf { it in current.items.indices } ?: playOrder[currentOrderPos]
                val curEvent = validateTrack(current.items[curIdx], curIdx)
                checked++
                if (curEvent is HybridQueueEvent.TrackSkippedMissingFile) {
                    pendingEvents.add(curEvent)
                } else {
                    pendingEvents.add(curEvent)
                    return@synchronized
                }
            }

            val wrap = current.repeatMode != RepeatMode.OFF
            val remainingToEnd = (playOrder.size - 1 - currentOrderPos).coerceAtLeast(0)
            val maxSteps = if (wrap) {
                (playOrder.size - checked).coerceAtLeast(0)
            } else {
                remainingToEnd
            }

            var foundIndex = -1
            for (step in 1..maxSteps) {
                val candidatePos = if (wrap) {
                    (currentOrderPos + step) % playOrder.size
                } else {
                    currentOrderPos + step
                }
                val candidateIdx = playOrder[candidatePos]
                val event = validateTrack(current.items[candidateIdx], candidateIdx)
                checked++
                if (event is HybridQueueEvent.TrackSkippedMissingFile) {
                    pendingEvents.add(event)
                } else {
                    foundIndex = candidateIdx
                    pendingEvents.add(event)
                    break
                }
            }

            if (foundIndex >= 0) {
                _state.value = current.copy(currentIndex = foundIndex)
            } else if (wrap || checked >= current.items.size) {
                deactivateWithStoppedAllMissingLocked(current, pendingEvents)
            } else {
                deactivateFinishedLocked(current, pendingEvents)
            }
        }
        emitAll(pendingEvents)
    }

    private fun deactivateFinishedLocked(
        current: HybridQueueState,
        pendingEvents: MutableList<HybridQueueEvent>
    ) {
        playOrder = emptyList()
        _state.value = current.copy(
            isActive = false,
            currentIndex = -1
        )
        pendingEvents.add(HybridQueueEvent.QueueFinished)
    }

    private fun deactivateWithStoppedAllMissingLocked(
        current: HybridQueueState,
        pendingEvents: MutableList<HybridQueueEvent>
    ) {
        playOrder = emptyList()
        _state.value = current.copy(
            isActive = false,
            currentIndex = -1
        )
        pendingEvents.add(HybridQueueEvent.QueueStoppedAllMissing(current.playlistName))
    }

    private fun validateTrack(track: PlaylistTrackEntity, index: Int): HybridQueueEvent {
        return when (track.sourceType) {
            PlaylistTrackEntity.SOURCE_ONLINE -> {
                val videoId = track.videoId.trim()
                if (VIDEO_ID_REGEX.matches(videoId)) {
                    HybridQueueEvent.PlayOnlineTrack(track = track, videoId = videoId, index = index)
                } else {
                    HybridQueueEvent.TrackSkippedMissingFile(
                        track = track,
                        index = index,
                        reason = "ID video online tidak valid"
                    )
                }
            }
            PlaylistTrackEntity.SOURCE_OFFLINE -> {
                val path = track.localFilePath.trim()
                if (path.isNotEmpty() && fileExists(path)) {
                    HybridQueueEvent.PlayOfflineTrack(track = track, filePath = path, index = index)
                } else {
                    HybridQueueEvent.TrackSkippedMissingFile(
                        track = track,
                        index = index,
                        reason = "File audio offline tidak ditemukan"
                    )
                }
            }
            else -> HybridQueueEvent.TrackSkippedMissingFile(
                track = track,
                index = index,
                reason = "Sumber lagu tidak dikenal"
            )
        }
    }

    private fun buildPlayOrder(size: Int, shuffle: Boolean, anchorIndex: Int?): List<Int> {
        if (size <= 0) return emptyList()
        if (!shuffle) return (0 until size).toList()

        val validAnchor = anchorIndex?.takeIf { it in 0 until size }
        val pool = (0 until size).filter { it != validAnchor }.toMutableList()
        pool.shuffle(random)
        return if (validAnchor != null) {
            listOf(validAnchor) + pool
        } else {
            pool
        }
    }

    private fun emitAll(eventsToEmit: List<HybridQueueEvent>) {
        for (event in eventsToEmit) {
            _events.tryEmit(event)
        }
    }

    companion object {
        private const val EVENT_BUFFER_CAPACITY = 128
        val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
    }
}
