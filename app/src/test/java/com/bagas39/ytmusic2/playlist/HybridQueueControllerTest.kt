package com.bagas39.ytmusic2.playlist

import com.bagas39.ytmusic2.data.local.db.PlaylistTrackEntity
import com.bagas39.ytmusic2.player.RepeatMode
import kotlin.random.Random
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HybridQueueControllerTest {

    private fun onlineTrack(
        entryId: Long,
        title: String,
        videoId: String,
        sortOrder: Int = 0
    ): PlaylistTrackEntity = PlaylistTrackEntity(
        entryId = entryId,
        playlistId = "pl-1",
        trackId = "t-$entryId",
        canonicalKey = "artist::$title",
        sourceType = PlaylistTrackEntity.SOURCE_ONLINE,
        title = title,
        artist = "Artist",
        videoId = videoId,
        sortOrder = sortOrder
    )

    private fun offlineTrack(
        entryId: Long,
        title: String,
        path: String,
        sortOrder: Int = 0
    ): PlaylistTrackEntity = PlaylistTrackEntity(
        entryId = entryId,
        playlistId = "pl-1",
        trackId = "t-$entryId",
        canonicalKey = "artist::$title",
        sourceType = PlaylistTrackEntity.SOURCE_OFFLINE,
        title = title,
        artist = "Artist",
        localFilePath = path,
        sortOrder = sortOrder
    )

    @Test
    fun mixedOnlineOfflineTransitions_nextPreviousAndStaleEndedGuards() = runTest(UnconfinedTestDispatcher()) {
        val available = setOf("/music/off1.mp3")
        val controller = HybridQueueController(fileExists = { it in available })
        val events = mutableListOf<HybridQueueEvent>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            controller.events.collect { events.add(it) }
        }

        val items = listOf(
            onlineTrack(1L, "Online One", "AAAAAAAAAAA", 0),
            offlineTrack(2L, "Offline One", "/music/off1.mp3", 1),
            onlineTrack(3L, "Online Two", "CCCCCCCCCCC", 2)
        )

        controller.startQueue("pl-1", "Campuran", items, startIndex = 0)
        assertTrue(controller.state.value.isActive)
        assertEquals(0, controller.state.value.currentIndex)
        assertTrue(events.last() is HybridQueueEvent.PlayOnlineTrack)
        assertEquals("AAAAAAAAAAA", (events.last() as HybridQueueEvent.PlayOnlineTrack).videoId)

        // Stale ended event from a different videoId must be ignored.
        controller.onOnlineTrackEnded("ZZZZZZZZZZZ")
        assertEquals(0, controller.state.value.currentIndex)

        // Matching ended advances Online -> Offline.
        controller.onOnlineTrackEnded("AAAAAAAAAAA")
        assertEquals(1, controller.state.value.currentIndex)
        assertTrue(events.last() is HybridQueueEvent.PlayOfflineTrack)
        assertEquals("/music/off1.mp3", (events.last() as HybridQueueEvent.PlayOfflineTrack).filePath)

        // Stale offline ended event must be ignored.
        controller.onOfflineTrackEnded("/music/other.mp3")
        assertEquals(1, controller.state.value.currentIndex)

        // Matching offline ended advances Offline -> Online.
        controller.onOfflineTrackEnded("/music/off1.mp3")
        assertEquals(2, controller.state.value.currentIndex)
        assertTrue(events.last() is HybridQueueEvent.PlayOnlineTrack)
        assertEquals("CCCCCCCCCCC", (events.last() as HybridQueueEvent.PlayOnlineTrack).videoId)

        // Previous walks Online -> Offline -> Online.
        controller.previous()
        assertEquals(1, controller.state.value.currentIndex)
        assertTrue(events.last() is HybridQueueEvent.PlayOfflineTrack)

        controller.previous()
        assertEquals(0, controller.state.value.currentIndex)
        assertTrue(events.last() is HybridQueueEvent.PlayOnlineTrack)

        // Previous at start in RepeatMode.OFF stays at 0 and re-emits track 0.
        controller.previous()
        assertEquals(0, controller.state.value.currentIndex)
        assertTrue(events.last() is HybridQueueEvent.PlayOnlineTrack)

        // Advance to end and confirm QueueFinished in RepeatMode.OFF.
        controller.next()
        controller.next()
        controller.next()
        assertFalse(controller.state.value.isActive)
        assertEquals(-1, controller.state.value.currentIndex)
        assertEquals(HybridQueueEvent.QueueFinished, events.last())

        job.cancel()
    }

    @Test
    fun shuffleAndRepeatModes_behaveDeterministically() = runTest(UnconfinedTestDispatcher()) {
        val controller = HybridQueueController(
            fileExists = { true },
            random = Random(42)
        )
        val events = mutableListOf<HybridQueueEvent>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            controller.events.collect { events.add(it) }
        }

        val items = listOf(
            onlineTrack(1L, "T1", "11111111111", 0),
            offlineTrack(2L, "T2", "/m/2.mp3", 1),
            onlineTrack(3L, "T3", "33333333333", 2),
            offlineTrack(4L, "T4", "/m/4.mp3", 3)
        )

        assertTrue(controller.toggleShuffle())
        assertEquals(RepeatMode.ALL, controller.cycleRepeatMode())

        controller.startQueue("pl-1", "Shuffle Mix", items, startIndex = 2)
        // Anchor track must start first even when shuffle is active.
        assertEquals(2, controller.state.value.currentIndex)

        val visited = mutableListOf(controller.state.value.currentIndex)
        repeat(3) {
            controller.next()
            visited.add(controller.state.value.currentIndex)
        }
        assertEquals(setOf(0, 1, 2, 3), visited.toSet())

        // RepeatMode.ALL wraps cleanly back to the first shuffled item.
        controller.next()
        assertEquals(2, controller.state.value.currentIndex)

        // RepeatMode.ONE replays same track on auto-completion, but manual next() advances.
        assertEquals(RepeatMode.ONE, controller.cycleRepeatMode())
        events.clear()
        controller.onOnlineTrackEnded("33333333333")
        assertEquals(2, controller.state.value.currentIndex)
        assertEquals(1, events.size)
        assertTrue(events.single() is HybridQueueEvent.PlayOnlineTrack)

        controller.next()
        assertEquals(visited[1], controller.state.value.currentIndex)

        // Toggle back to OFF repeat.
        assertEquals(RepeatMode.OFF, controller.cycleRepeatMode())
        job.cancel()
    }

    @Test
    fun missingOfflineAndInvalidOnline_skipSafelyAndStopWithoutInfiniteLoopAcrossAllRepeatModes() =
        runTest(UnconfinedTestDispatcher()) {
            val available = mutableSetOf("/music/present.mp3")
            val controller = HybridQueueController(fileExists = { it in available })
            val events = mutableListOf<HybridQueueEvent>()
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                controller.events.collect { events.add(it) }
            }

            val mixedWithMissing = listOf(
                offlineTrack(1L, "Missing 1", "/music/missing1.mp3", 0),
                onlineTrack(2L, "Bad VideoId", "short", 1),
                offlineTrack(3L, "Present", "/music/present.mp3", 2),
                offlineTrack(4L, "Missing 2", "/music/missing2.mp3", 3)
            )

            controller.startQueue("pl-1", "Skip Test", mixedWithMissing, startIndex = 0)
            assertTrue(controller.state.value.isActive)
            assertEquals(2, controller.state.value.currentIndex)
            assertEquals(2, events.count { it is HybridQueueEvent.TrackSkippedMissingFile })
            assertTrue(events.last() is HybridQueueEvent.PlayOfflineTrack)

            // Test every repeat mode when ALL files disappear mid-queue: must terminate in <= items.size steps.
            available.clear()
            listOf(RepeatMode.OFF, RepeatMode.ALL, RepeatMode.ONE).forEach { mode ->
                events.clear()
                val allMissing = listOf(
                    offlineTrack(10L, "Gone A", "/m/a.mp3", 0),
                    offlineTrack(11L, "Gone B", "/m/b.mp3", 1),
                    onlineTrack(12L, "Bad Vid", "invalid", 2)
                )
                while (controller.state.value.repeatMode != mode) {
                    controller.cycleRepeatMode()
                }
                controller.startQueue("pl-missing", "Missing All", allMissing, startIndex = 0)
                assertFalse("Queue must stop for mode=$mode", controller.state.value.isActive)
                assertNull(controller.state.value.currentTrack)
                assertEquals(
                    "Must emit skip per missing item only once for mode=$mode",
                    allMissing.size,
                    events.count { it is HybridQueueEvent.TrackSkippedMissingFile }
                )
                assertTrue(events.last() is HybridQueueEvent.QueueStoppedAllMissing)
            }

            // Start with 1 valid track in RepeatMode.ONE, then delete it before completion -> must stop cleanly.
            available.add("/m/only.mp3")
            while (controller.state.value.repeatMode != RepeatMode.ONE) {
                controller.cycleRepeatMode()
            }
            events.clear()
            val single = listOf(
                offlineTrack(20L, "Only", "/m/only.mp3", 0),
                offlineTrack(21L, "Also Gone", "/m/gone.mp3", 1)
            )
            controller.startQueue("pl-one", "One Mode", single, startIndex = 0)
            assertTrue(controller.state.value.isActive)

            events.clear()
            available.clear()
            controller.onOfflineTrackEnded("/m/only.mp3")
            assertFalse(controller.state.value.isActive)
            assertEquals(2, events.count { it is HybridQueueEvent.TrackSkippedMissingFile })
            assertTrue(events.last() is HybridQueueEvent.QueueStoppedAllMissing)

            job.cancel()
        }

    @Test
    fun syncQueueItems_tracksReorderAndStopsWhenEmptied() = runTest(UnconfinedTestDispatcher()) {
        val controller = HybridQueueController(fileExists = { true })
        val events = mutableListOf<HybridQueueEvent>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            controller.events.collect { events.add(it) }
        }

        val t1 = onlineTrack(1L, "One", "11111111111", 0)
        val t2 = onlineTrack(2L, "Two", "22222222222", 1)
        val t3 = offlineTrack(3L, "Three", "/m/3.mp3", 2)

        controller.startQueue("pl-1", "Sync Mix", listOf(t1, t2, t3), startIndex = 1)
        assertEquals(2L, controller.state.value.currentTrack?.entryId)

        // Reorder so entry 2 moves to index 0.
        controller.syncQueueItems("pl-1", listOf(t2, t3, t1))
        assertEquals(0, controller.state.value.currentIndex)
        assertEquals(2L, controller.state.value.currentTrack?.entryId)

        // Advancing now must follow the new order (t3).
        controller.next()
        assertEquals(3L, controller.state.value.currentTrack?.entryId)

        // Unrelated playlist sync must be ignored.
        controller.syncQueueItems("other-pl", emptyList())
        assertTrue(controller.state.value.isActive)

        // Emptying active playlist finishes the queue cleanly.
        controller.syncQueueItems("pl-1", emptyList())
        assertFalse(controller.state.value.isActive)
        assertEquals(HybridQueueEvent.QueueFinished, events.last())

        job.cancel()
    }

    @Test
    fun syncQueueItems_whenActiveTrackRemoved_advancesToNextValidOrFinishes() = runTest(UnconfinedTestDispatcher()) {
        val available = mutableSetOf("/m/off_ok.mp3")
        val controller = HybridQueueController(fileExists = { it in available })
        val events = mutableListOf<HybridQueueEvent>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            controller.events.collect { events.add(it) }
        }

        val t1 = onlineTrack(1L, "Removed Playing", "11111111111", 0)
        val t2Missing = offlineTrack(2L, "Missing", "/m/missing.mp3", 1)
        val t3 = onlineTrack(3L, "Next Valid", "33333333333", 2)

        controller.startQueue("pl-1", "Removal Test", listOf(t1, t2Missing, t3), startIndex = 0)
        events.clear()

        // Deleting currently playing t1 must skip missing t2 and immediately emit PlayOnlineTrack(t3).
        controller.syncQueueItems("pl-1", listOf(t2Missing, t3))
        assertTrue(controller.state.value.isActive)
        assertEquals(1, controller.state.value.currentIndex)
        assertEquals(3L, controller.state.value.currentTrack?.entryId)
        assertTrue(events.any { it is HybridQueueEvent.TrackSkippedMissingFile && it.track.entryId == 2L })
        assertTrue(events.last() is HybridQueueEvent.PlayOnlineTrack)
        assertEquals("33333333333", (events.last() as HybridQueueEvent.PlayOnlineTrack).videoId)

        // Ending t3 now finishes cleanly (previously would stall because currentTrack didn't match).
        events.clear()
        controller.onOnlineTrackEnded("33333333333")
        assertFalse(controller.state.value.isActive)
        assertEquals(HybridQueueEvent.QueueFinished, events.last())

        // Deleting the last track in RepeatMode.OFF finishes the queue.
        val t4 = offlineTrack(4L, "Last", "/m/off_ok.mp3", 1)
        controller.startQueue("pl-2", "End Delete", listOf(t3, t4), startIndex = 1)
        events.clear()
        controller.syncQueueItems("pl-2", listOf(t3))
        assertFalse(controller.state.value.isActive)
        assertEquals(HybridQueueEvent.QueueFinished, events.last())

        // Deleting the last track in RepeatMode.ALL wraps to the remaining valid track.
        assertEquals(RepeatMode.ALL, controller.cycleRepeatMode())
        controller.startQueue("pl-3", "Wrap Delete", listOf(t3, t4), startIndex = 1)
        events.clear()
        controller.syncQueueItems("pl-3", listOf(t3))
        assertTrue(controller.state.value.isActive)
        assertEquals(0, controller.state.value.currentIndex)
        assertTrue(events.last() is HybridQueueEvent.PlayOnlineTrack)

        // Deleting the active track when remaining items are all missing stops with QueueStoppedAllMissing.
        events.clear()
        controller.syncQueueItems("pl-3", listOf(t2Missing))
        assertFalse(controller.state.value.isActive)
        assertTrue(events.any { it is HybridQueueEvent.TrackSkippedMissingFile })
        assertTrue(events.last() is HybridQueueEvent.QueueStoppedAllMissing)

        job.cancel()
    }
}
