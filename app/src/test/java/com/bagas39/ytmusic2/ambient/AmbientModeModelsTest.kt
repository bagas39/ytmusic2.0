package com.bagas39.ytmusic2.ambient

import com.bagas39.ytmusic2.lyrics.LyricLine
import com.bagas39.ytmusic2.lyrics.LyricsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AmbientModeModelsTest {

    @Test
    fun offsetForStepStaysWithinBoundsAndChangesEveryStep() {
        val sequence = (-9..27).map { step -> AmbientBurnInCalculator.offsetForStep(step) }
        sequence.forEach { offset ->
            assertTrue(abs(offset.xDp) <= AmbientBurnInCalculator.MAX_OFFSET_X_DP)
            assertTrue(abs(offset.yDp) <= AmbientBurnInCalculator.MAX_OFFSET_Y_DP)
        }
        for (i in 1 until sequence.size) {
            assertNotEquals(sequence[i - 1], sequence[i])
        }
        val cycleLast = AmbientBurnInCalculator.offsetForStep(8)
        val cycleNext = AmbientBurnInCalculator.offsetForStep(9)
        assertEquals(AmbientBurnInCalculator.offsetForStep(0), cycleNext)
        assertNotEquals(cycleLast, cycleNext)
    }

    @Test
    fun resolveReturnsNoTrackWhenTrackTitleIsBlank() {
        val state = AmbientLyricResolver.resolve(
            trackTitle = "   ",
            lyricsResult = null,
            isLoading = false,
            isNotFound = false,
            currentPositionMs = 15_000L,
            durationMs = 180_000L
        )
        assertEquals(AmbientLyricDisplay.NoTrack, state)
    }

    @Test
    fun resolveReturnsLoadingWhileFetching() {
        val state = AmbientLyricResolver.resolve(
            trackTitle = "Nina",
            lyricsResult = null,
            isLoading = true,
            isNotFound = false,
            currentPositionMs = 0L,
            durationMs = 200_000L
        )
        assertEquals(AmbientLyricDisplay.Loading, state)
    }

    @Test
    fun resolveHandlesSyncedIntroAndActiveTimestampedLines() {
        val synced = LyricsResult(
            title = "Nina",
            artist = ".Feast",
            isSynced = true,
            lines = listOf(
                LyricLine(5_000L, "Baris pertama"),
                LyricLine(12_000L, "   "),
                LyricLine(20_000L, "Baris kedua")
            ),
            rawLrc = ""
        )

        val beforeFirst = AmbientLyricResolver.resolve(
            trackTitle = "Nina",
            lyricsResult = synced,
            isLoading = false,
            isNotFound = false,
            currentPositionMs = 1_500L,
            durationMs = 180_000L
        )
        assertEquals(AmbientLyricDisplay.SyncedIntro("Baris pertama"), beforeFirst)

        val duringBlankInterval = AmbientLyricResolver.resolve(
            trackTitle = "Nina",
            lyricsResult = synced,
            isLoading = false,
            isNotFound = false,
            currentPositionMs = 14_000L,
            durationMs = 180_000L
        )
        assertEquals(AmbientLyricDisplay.ActiveLine("Baris pertama", isSynced = true), duringBlankInterval)

        val secondLine = AmbientLyricResolver.resolve(
            trackTitle = "Nina",
            lyricsResult = synced,
            isLoading = false,
            isNotFound = false,
            currentPositionMs = 22_000L,
            durationMs = 180_000L
        )
        assertEquals(AmbientLyricDisplay.ActiveLine("Baris kedua", isSynced = true), secondLine)
    }

    @Test
    fun resolveEstimatesUnsyncedLineByPlaybackRatio() {
        val plain = LyricsResult(
            title = "Song",
            artist = "Artist",
            isSynced = false,
            lines = listOf(
                LyricLine(-1L, "Line 1"),
                LyricLine(-1L, "Line 2"),
                LyricLine(-1L, "Line 3"),
                LyricLine(-1L, "Line 4")
            ),
            rawLrc = ""
        )

        val midState = AmbientLyricResolver.resolve(
            trackTitle = "Song",
            lyricsResult = plain,
            isLoading = false,
            isNotFound = false,
            currentPositionMs = 55_000L,
            durationMs = 100_000L
        )
        assertEquals(AmbientLyricDisplay.ActiveLine("Line 3", isSynced = false), midState)

        val unknownDurationState = AmbientLyricResolver.resolve(
            trackTitle = "Song",
            lyricsResult = plain,
            isLoading = false,
            isNotFound = false,
            currentPositionMs = 10_000L,
            durationMs = 0L
        )
        assertEquals(AmbientLyricDisplay.ActiveLine("Line 1", isSynced = false), unknownDurationState)
    }

    @Test
    fun resolveReturnsRetryableUnavailableOnNotFound() {
        val notFound = AmbientLyricResolver.resolve(
            trackTitle = "Unknown",
            lyricsResult = null,
            isLoading = false,
            isNotFound = true,
            currentPositionMs = 0L,
            durationMs = 0L
        )
        assertEquals(AmbientLyricDisplay.Unavailable(canRetry = true), notFound)

        val idleWithoutResult = AmbientLyricResolver.resolve(
            trackTitle = "Unknown",
            lyricsResult = null,
            isLoading = false,
            isNotFound = false,
            currentPositionMs = 0L,
            durationMs = 0L
        )
        assertEquals(AmbientLyricDisplay.Unavailable(canRetry = false), idleWithoutResult)
    }

    @Test
    fun resolveReturnsUnavailableWhenSyncedLyricsHaveOnlyBlankLines() {
        val blankSynced = LyricsResult(
            title = "Instrumental",
            artist = "Artist",
            isSynced = true,
            lines = listOf(
                LyricLine(0L, ""),
                LyricLine(1_000L, "   ")
            ),
            rawLrc = ""
        )

        val stateAtStart = AmbientLyricResolver.resolve(
            trackTitle = "Instrumental",
            lyricsResult = blankSynced,
            isLoading = false,
            isNotFound = false,
            currentPositionMs = 0L,
            durationMs = 180_000L
        )
        assertEquals(AmbientLyricDisplay.Unavailable(canRetry = false), stateAtStart)

        val stateMidTrack = AmbientLyricResolver.resolve(
            trackTitle = "Instrumental",
            lyricsResult = blankSynced,
            isLoading = false,
            isNotFound = false,
            currentPositionMs = 2_000L,
            durationMs = 180_000L
        )
        assertEquals(AmbientLyricDisplay.Unavailable(canRetry = false), stateMidTrack)
    }
}
