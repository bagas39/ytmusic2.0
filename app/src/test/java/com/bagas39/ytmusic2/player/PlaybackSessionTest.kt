package com.bagas39.ytmusic2.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSessionTest {

    private class FakeOnlinePort : OnlinePlaybackPort {
        val actions = mutableListOf<String>()
        var lastSeekMs: Long? = null
        var captureCount = 0

        override fun playPrevious() { actions.add("prev") }
        override fun playNext() { actions.add("next") }
        override fun resume() { actions.add("resume") }
        override fun togglePlayPause() { actions.add("toggle") }
        override fun pause() { actions.add("pause") }
        override fun seekTo(positionMs: Long) { lastSeekMs = positionMs; actions.add("seek:$positionMs") }
        override fun captureCurrentSong() { captureCount++ }
    }

    private class FakeOfflinePort : OfflinePlaybackPort {
        override var isOfflineActive: Boolean = false
        override var isPlaying: Boolean = false
        override var currentPositionMs: Long = 0L
        override var currentDurationMs: Long = 0L
        override var currentTrack: OfflineTrackSnapshot? = null

        val actions = mutableListOf<String>()
        val duckStates = mutableListOf<Boolean>()
        var lastSeekMs: Long? = null

        override fun playPrevious() { actions.add("prev") }
        override fun playNext() { actions.add("next") }
        override fun resume() { isPlaying = true; actions.add("resume") }
        override fun togglePlayPause() { isPlaying = !isPlaying; actions.add("toggle") }
        override fun pause() { isPlaying = false; actions.add("pause") }
        override fun stop() { isOfflineActive = false; isPlaying = false; actions.add("stop") }
        override fun seekTo(positionMs: Long) { lastSeekMs = positionMs; currentPositionMs = positionMs; actions.add("seek:$positionMs") }
        override fun setDucked(ducked: Boolean) { duckStates.add(ducked) }
    }

    private class FakePlatformPort : PlaybackPlatformPort {
        var nowMs: Long = 10_000L
        var grantFocus: Boolean = true
        var callActive: Boolean = false
        var nonMediaActive: Boolean = false
        var globalMediaActive: Boolean = false
        var screenInteractive: Boolean = true
        var playbackSpeed: Float = 1.0f

        var focusRequestCount = 0
        var focusAbandonCount = 0
        val notifications = mutableListOf<PlaybackNotificationPayload>()

        override fun elapsedRealtimeMs(): Long = nowMs
        override fun requestAudioFocus(): Boolean {
            focusRequestCount++
            return grantFocus
        }
        override fun abandonAudioFocus() { focusAbandonCount++ }
        override fun isCallAudioActive(): Boolean = callActive
        override fun isNonMediaAudioActive(): Boolean = nonMediaActive
        override fun isGlobalMediaAudioActive(): Boolean = globalMediaActive
        override fun isScreenInteractive(): Boolean = screenInteractive
        override fun currentPlaybackSpeed(): Float = playbackSpeed
        override fun emitNotification(payload: PlaybackNotificationPayload) {
            notifications.add(payload)
        }
    }

    private fun sampleOfflineTrack(
        title: String = "Evaluasi",
        index: Int = 1,
        size: Int = 5,
        isPlaying: Boolean = true,
        positionMs: Long = 45_000L,
        durationMs: Long = 200_000L
    ) = OfflineTrackSnapshot(
        title = title,
        filePath = "/music/$title.mp3",
        playlistIndex = index,
        playlistSize = size,
        isPlaying = isPlaying,
        positionMs = positionMs,
        durationMs = durationMs
    )

    private fun createHarness(): Triple<PlaybackSession, Triple<FakeOnlinePort, FakeOfflinePort, FakePlatformPort>, Unit> {
        val online = FakeOnlinePort()
        val offline = FakeOfflinePort()
        val platform = FakePlatformPort()
        val session = PlaybackSession(online, offline, platform)
        return Triple(session, Triple(online, offline, platform), Unit)
    }

    @Test
    fun offlineSwitchGraceWindowSuppressesStaleOnlinePlayingThenAllowsTakeoverAfter2500ms() {
        val (session, ports, _) = createHarness()
        val (online, offline, platform) = ports

        var playInvoked = false
        val started = session.startOfflinePlayback {
            playInvoked = true
            offline.isOfflineActive = true
            offline.isPlaying = true
            offline.currentTrack = sampleOfflineTrack()
        }
        assertTrue(started)
        assertTrue(playInvoked)
        assertEquals(listOf("pause"), online.actions)
        assertEquals(1, platform.focusRequestCount)
        assertTrue(session.isCallOrOfflineBlocking())

        platform.nowMs += 1_500L
        val staleOutcome = session.onOnlineStateChanged(
            OnlineTrackSnapshot(title = "Stale Web Track", artist = "Hindia", isPlaying = true, durationMs = 180_000L)
        )
        assertFalse(staleOutcome.activeOnline)
        assertFalse(staleOutcome.switchedFromOffline)
        assertTrue(offline.isOfflineActive)
        assertEquals(0, platform.notifications.size)

        platform.nowMs += 1_000L // total +2500ms
        val takeoverOutcome = session.onOnlineStateChanged(
            OnlineTrackSnapshot(title = "New Web Track", artist = "Feast", isPlaying = true, positionMs = 1_000L, durationMs = 210_000L)
        )
        assertTrue(takeoverOutcome.activeOnline)
        assertTrue(takeoverOutcome.switchedFromOffline)
        assertTrue(offline.actions.contains("stop"))
        assertFalse(session.hasAudioFocus)
        assertEquals("New Web Track", platform.notifications.last().title)
    }

    @Test
    fun startOfflinePlaybackAbortsGracefullyWhenAudioFocusDenied() {
        val (session, ports, _) = createHarness()
        val (online, offline, platform) = ports
        platform.grantFocus = false

        var playInvoked = false
        val started = session.startOfflinePlayback { playInvoked = true }
        assertFalse(started)
        assertFalse(playInvoked)
        assertEquals(listOf("pause"), online.actions)
        assertFalse(session.isCallOrOfflineBlocking())
        assertFalse(offline.isOfflineActive)
    }

    @Test
    fun onlinePlaybackAbandonsStaleAppAudioFocus() {
        val (session, ports, _) = createHarness()
        val (_, _, platform) = ports

        assertTrue(session.requestAudioFocus())
        assertTrue(session.hasAudioFocus)

        val outcome = session.onOnlineStateChanged(
            OnlineTrackSnapshot(title = "Online Song", artist = "Artist", isPlaying = true, durationMs = 150_000L)
        )
        assertTrue(outcome.activeOnline)
        assertFalse(session.hasAudioFocus)
        assertEquals(1, platform.focusAbandonCount)
    }

    @Test
    fun offlineTrackPreparedPauseAndLossTransientThenGainRestoresPlaybackUnlessUserExplicitlyPaused() {
        val (session, ports, _) = createHarness()
        val (_, offline, platform) = ports

        session.startOfflinePlayback {
            offline.isOfflineActive = true
            offline.isPlaying = false // Still preparing while offlineStartPending = true
        }
        // Simulate transient focus loss while MediaPlayer is still preparing (offlineStartPending = true)
        session.onAudioFocusChanged(AudioFocusChange.LOSS_TRANSIENT)
        assertFalse(session.hasAudioFocus)

        // Gain restores only once prepare completes / offline active
        session.onAudioFocusChanged(AudioFocusChange.GAIN)
        assertTrue(session.hasAudioFocus)
        assertTrue(offline.actions.contains("resume"))

        // Once prepared, explicit pause clears resume-on-gain even if transient loss occurs afterward
        assertTrue(session.onOfflineTrackPrepared(sampleOfflineTrack(isPlaying = true)))
        offline.actions.clear()
        session.handlePause()
        session.onAudioFocusChanged(AudioFocusChange.LOSS_TRANSIENT)
        session.onAudioFocusChanged(AudioFocusChange.GAIN)
        assertFalse("Explicit handlePause must prevent auto-resume on GAIN", offline.actions.contains("resume"))

        // Permanent loss clears resume intent and pauses offline playback
        offline.isPlaying = true
        session.onAudioFocusChanged(AudioFocusChange.LOSS)
        assertFalse(session.hasAudioFocus)
        assertEquals("pause", offline.actions.last())
    }

    @Test
    fun duckingLowersVolumeAndGainRestoresVolume() {
        val (session, ports, _) = createHarness()
        val (_, offline, _) = ports

        session.onAudioFocusChanged(AudioFocusChange.LOSS_TRANSIENT_CAN_DUCK)
        assertTrue(session.isAudioDucked)
        session.onAudioFocusChanged(AudioFocusChange.GAIN)
        assertFalse(session.isAudioDucked)
        assertEquals(listOf(true, false), offline.duckStates)
    }

    @Test
    fun externalAudioBlockingRespectsCallsOfflineNonMediaForegroundAndScreenOffRules() {
        val (session, ports, _) = createHarness()
        val (_, offline, platform) = ports

        // Foreground active -> ignore global media (Chromium self-playback), allow non-media/call
        session.setActivityVisible(true)
        platform.globalMediaActive = true
        assertFalse(session.isExternalAudioBlocking())

        platform.nonMediaActive = true
        assertTrue(session.isExternalAudioBlocking())
        platform.nonMediaActive = false

        // Screen off -> ignore global media so background Watchdog keeps reviving
        session.setActivityVisible(false)
        platform.screenInteractive = false
        assertFalse(session.isExternalAudioBlocking())

        // Background + screen interactive + global media active -> external audio blocks Watchdog
        platform.screenInteractive = true
        assertTrue(session.isExternalAudioBlocking())

        // Call active or offline active always blocks
        platform.globalMediaActive = false
        platform.callActive = true
        assertTrue(session.isExternalAudioBlocking())
        platform.callActive = false

        offline.isOfflineActive = true
        assertTrue(session.isExternalAudioBlocking())
    }

    @Test
    fun sleepTimerExpiryFreezesNotificationUntilResumeOrNewTrack() {
        val (session, ports, _) = createHarness()
        val (online, offline, platform) = ports

        session.onOnlineStateChanged(
            OnlineTrackSnapshot(
                title = "Sekuat Hatimu",
                artist = "Last Child",
                artworkUrl = "https://img/cover.jpg",
                isPlaying = true,
                positionMs = 60_000L,
                durationMs = 240_000L
            )
        )
        session.onSleepTimerExpired()
        assertEquals(listOf("pause"), online.actions)
        val expiryNotif = platform.notifications.last()
        assertEquals("Sekuat Hatimu", expiryNotif.title)
        assertEquals("Timer tidur selesai", expiryNotif.artist)
        assertFalse(expiryNotif.isPlaying)
        assertTrue(session.activePlaybackState().isSleepTimerPauseSuppressed)

        // Trailing pause & speed change must NOT overwrite "Timer tidur selesai"
        val countBefore = platform.notifications.size
        session.onOnlineStateChanged(
            OnlineTrackSnapshot(title = "Sekuat Hatimu", artist = "Last Child", isPlaying = false, positionMs = 60_000L, durationMs = 240_000L)
        )
        session.onPlaybackSpeedChanged(1.25f)
        assertEquals(countBefore, platform.notifications.size)

        // Switching track clears suppression and emits new notification
        session.onOnlineStateChanged(
            OnlineTrackSnapshot(title = "Evaluasi", artist = "Hindia", isPlaying = false, durationMs = 180_000L)
        )
        assertFalse(session.activePlaybackState().isSleepTimerPauseSuppressed)
        assertEquals("Evaluasi", platform.notifications.last().title)

        // Offline track prepared with denied focus pauses cleanly and notifies when unsuppressed
        platform.grantFocus = false
        session.onSleepTimerExpired()
        offline.isOfflineActive = true
        offline.isPlaying = true
        val prepPlaying = session.onOfflineTrackPrepared(sampleOfflineTrack(isPlaying = true))
        assertFalse(prepPlaying)
    }

    @Test
    fun notificationDeduplicatesUnchangedStatesAndSyncsSpeedWhenPlaying() {
        val (session, ports, _) = createHarness()
        val (_, offline, platform) = ports

        offline.isOfflineActive = true
        offline.isPlaying = true
        val track = sampleOfflineTrack(title = "Rumah ke Rumah", index = 0, size = 3, durationMs = 220_000L)
        offline.currentTrack = track
        offline.currentPositionMs = 10_000L
        offline.currentDurationMs = 220_000L

        assertTrue(session.onOfflineTrackPrepared(track))
        assertEquals(1, platform.notifications.size)
        assertEquals("Offline (1/3)", platform.notifications.single().artist)

        // Same metadata without forceUpdate is deduplicated
        session.onOfflinePlaybackStateChanged(isPlaying = true, track = track)
        assertEquals(1, platform.notifications.size)

        // Speed change updates active notification
        platform.playbackSpeed = 1.25f
        session.onPlaybackSpeedChanged(1.25f)
        assertEquals(2, platform.notifications.size)
        assertEquals(1.25f, platform.notifications.last().playbackSpeed)
    }

    @Test
    fun handleSeekToClampsNegativeAndRoutesToActiveSource() {
        val (session, ports, _) = createHarness()
        val (online, offline, platform) = ports

        session.onOnlineStateChanged(
            OnlineTrackSnapshot(title = "Online", artist = "Band", isPlaying = true, durationMs = 120_000L)
        )
        val onlineSeek = session.handleSeekTo(-500L)
        assertFalse(onlineSeek.isOffline)
        assertEquals(0L, onlineSeek.positionMs)
        assertEquals(0L, online.lastSeekMs)

        offline.isOfflineActive = true
        offline.isPlaying = true
        offline.currentDurationMs = 200_000L
        offline.currentTrack = sampleOfflineTrack(index = -1, size = 0)
        val offlineSeek = session.handleSeekTo(90_000L)
        assertTrue(offlineSeek.isOffline)
        assertEquals(90_000L, offlineSeek.positionMs)
        assertEquals(90_000L, offline.lastSeekMs)
        assertEquals("Lagu Offline", platform.notifications.last().artist)
    }

    @Test
    fun offlineStopEmitsOnlineIdleFallbackAndCapturesCurrentSong() {
        val (session, ports, _) = createHarness()
        val (online, offline, platform) = ports

        session.onOnlineTitleDetected("Bitterlove")
        offline.isOfflineActive = true
        session.onOfflinePlayerStopped()
        assertEquals(1, online.captureCount)
        assertEquals("Bitterlove", platform.notifications.last().title)
        assertEquals("Siap memutar", platform.notifications.last().artist)
        assertFalse(platform.notifications.last().isPlaying)

        // Blank online title uses idle fallback
        session.onOnlineTitleDetected("")
        session.onOfflinePlayerStopped()
        assertEquals("YouTube Music", platform.notifications.last().title)
        assertEquals("Tidak ada lagu yang diputar", platform.notifications.last().artist)
    }

    @Test
    fun destroyStopsAudioBlockingAndSuppressesFurtherNotifications() {
        val (session, ports, _) = createHarness()
        val (online, _, platform) = ports

        session.requestAudioFocus()
        session.destroy()
        assertTrue(session.isCallOrOfflineBlocking())
        assertTrue(session.isExternalAudioBlocking())
        assertEquals(1, platform.focusAbandonCount)

        val beforeCount = platform.notifications.size
        session.onOfflinePlayerStopped()
        assertEquals(beforeCount, platform.notifications.size)
        assertEquals(0, online.captureCount)
    }

    @Test
    fun transportControlsRouteBetweenOfflineAndOnlinePorts() {
        val (session, ports, _) = createHarness()
        val (online, offline, _) = ports

        session.handlePrevious()
        session.handlePlay()
        session.handlePlayPause()
        session.handlePause()
        session.handleNext()
        assertEquals(listOf("prev", "resume", "toggle", "pause", "next"), online.actions)

        offline.isOfflineActive = true
        session.handlePrevious()
        session.handlePlay()
        session.handlePlayPause()
        session.handlePause()
        session.handleNext()
        assertEquals(listOf("prev", "resume", "toggle", "pause", "next"), offline.actions)
    }
}
