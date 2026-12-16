package com.bagas39.ytmusic2.player

/**
 * Coordinates CPU and Wi-Fi lock lifetimes with a transient-pause grace period so brief
 * track transitions or network buffering stalls do not let Android sleep mid-stream.
 */
internal class BackgroundLockController(
    private val gracePeriodMs: Long = DEFAULT_GRACE_PERIOD_MS,
    private val acquireLocks: () -> Unit,
    private val releaseLocks: () -> Unit,
    private val scheduleRelease: (delayMs: Long, action: () -> Unit) -> Unit,
    private val cancelScheduledRelease: () -> Unit
) {

    private var locksHeld: Boolean = false
    private var releaseScheduled: Boolean = false

    fun onPlaybackStateUpdated(isPlaying: Boolean) {
        if (isPlaying) {
            if (releaseScheduled) {
                releaseScheduled = false
                cancelScheduledRelease()
            }
            locksHeld = true
            acquireLocks()
        } else if (locksHeld && !releaseScheduled) {
            releaseScheduled = true
            scheduleRelease(gracePeriodMs) {
                releaseScheduled = false
                if (locksHeld) {
                    locksHeld = false
                    releaseLocks()
                }
            }
        }
    }

    fun onExplicitPauseOrStop() {
        if (releaseScheduled) {
            releaseScheduled = false
            cancelScheduledRelease()
        }
        locksHeld = false
        releaseLocks()
    }

    companion object {
        const val DEFAULT_GRACE_PERIOD_MS = 30_000L
    }
}
