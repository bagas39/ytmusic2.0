package com.bagas39.ytmusic2.ambient

import com.bagas39.ytmusic2.lyrics.LrcParser
import com.bagas39.ytmusic2.lyrics.LyricsResult

data class BurnInOffsetDp(
    val xDp: Float,
    val yDp: Float
)

/**
 * Deterministic low-amplitude pixel-shift schedule to distribute AMOLED subpixel wear.
 */
object AmbientBurnInCalculator {
    const val SHIFT_INTERVAL_MS = 45_000L
    const val MAX_OFFSET_X_DP = 8f
    const val MAX_OFFSET_Y_DP = 12f

    private val OFFSETS = listOf(
        BurnInOffsetDp(0f, 0f),
        BurnInOffsetDp(6f, -8f),
        BurnInOffsetDp(-7f, -5f),
        BurnInOffsetDp(8f, 6f),
        BurnInOffsetDp(-5f, 10f),
        BurnInOffsetDp(4f, -11f),
        BurnInOffsetDp(-8f, 4f),
        BurnInOffsetDp(5f, 9f),
        BurnInOffsetDp(-6f, -9f)
    )

    fun offsetForStep(step: Int): BurnInOffsetDp {
        return OFFSETS[Math.floorMod(step, OFFSETS.size)]
    }
}

sealed interface AmbientLyricDisplay {
    data object NoTrack : AmbientLyricDisplay
    data object Loading : AmbientLyricDisplay
    data class SyncedIntro(val upcomingLine: String) : AmbientLyricDisplay
    data class ActiveLine(val text: String, val isSynced: Boolean) : AmbientLyricDisplay
    data class Unavailable(val canRetry: Boolean) : AmbientLyricDisplay
}

object AmbientLyricResolver {
    fun resolve(
        trackTitle: String,
        lyricsResult: LyricsResult?,
        isLoading: Boolean,
        isNotFound: Boolean,
        currentPositionMs: Long,
        durationMs: Long
    ): AmbientLyricDisplay {
        if (trackTitle.isBlank()) {
            return AmbientLyricDisplay.NoTrack
        }
        if (isLoading && lyricsResult == null) {
            return AmbientLyricDisplay.Loading
        }
        if (lyricsResult != null && lyricsResult.lines.isNotEmpty()) {
            if (lyricsResult.isSynced) {
                val idx = LrcParser.findActiveLineIndex(
                    lyricsResult.lines,
                    currentPositionMs.coerceAtLeast(0L)
                )
                if (idx >= 0) {
                    for (i in idx downTo 0) {
                        val candidate = lyricsResult.lines[i].text.trim()
                        if (candidate.isNotEmpty()) {
                            return AmbientLyricDisplay.ActiveLine(candidate, isSynced = true)
                        }
                    }
                }
                val firstLine = lyricsResult.lines
                    .firstOrNull { it.text.isNotBlank() }
                    ?.text
                    ?.trim()
                    .orEmpty()
                return if (firstLine.isEmpty()) {
                    AmbientLyricDisplay.Unavailable(canRetry = false)
                } else {
                    AmbientLyricDisplay.SyncedIntro(firstLine)
                }
            } else {
                val nonBlank = lyricsResult.lines
                    .map { it.text.trim() }
                    .filter { it.isNotBlank() }
                if (nonBlank.isEmpty()) {
                    return AmbientLyricDisplay.Unavailable(canRetry = false)
                }
                if (durationMs > 0L) {
                    val ratio = (currentPositionMs.coerceAtLeast(0L).toDouble() / durationMs.toDouble())
                        .coerceIn(0.0, 0.9999)
                    val idx = (ratio * nonBlank.size).toInt().coerceIn(0, nonBlank.lastIndex)
                    return AmbientLyricDisplay.ActiveLine(nonBlank[idx], isSynced = false)
                }
                return AmbientLyricDisplay.ActiveLine(nonBlank.first(), isSynced = false)
            }
        }
        if (isNotFound) {
            return AmbientLyricDisplay.Unavailable(canRetry = true)
        }
        return AmbientLyricDisplay.Unavailable(canRetry = false)
    }
}
