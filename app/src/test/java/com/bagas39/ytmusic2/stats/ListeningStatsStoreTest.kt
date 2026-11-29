package com.bagas39.ytmusic2.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningStatsStoreTest {

    @Test
    fun shortSkipDoesNotCountAsPlayWhileSustainedListenCountsOnce() {
        var nowMs = 1_000_000L
        val store = ListeningStatsStore(clockMs = { nowMs })

        store.onTrackStateChanged("Taruh", "Nadin Amizah", true, 0L, 240_000L, false, "vid1")
        nowMs += 8_000L
        store.onPlaybackProgress(8_000L, 240_000L, false)
        // Ganti ke lagu lain sebelum mencapai ambang 15 detik
        store.onTrackStateChanged("Sorai", "Nadin Amizah", true, 0L, 260_000L, false, "vid2")
        assertEquals(0, store.getTrackPlayCount("Taruh", "Nadin Amizah"))

        // Putar Sorai melewati 15 detik dalam dua langkah
        nowMs += 8_000L
        store.onPlaybackProgress(8_000L, 260_000L, false)
        nowMs += 8_000L
        store.onPlaybackProgress(16_000L, 260_000L, false)
        // Tick tambahan tidak boleh menggandakan play count di siklus yang sama
        nowMs += 8_000L
        store.onPlaybackProgress(24_000L, 260_000L, false)
        store.flush()

        assertEquals(1, store.getTrackPlayCount("Sorai", "Nadin Amizah"))
        val summary = store.getSummary(StatsTimeWindow.LAST_7_DAYS)
        assertEquals(1, summary.totalPlays)
        assertEquals(32_000L, summary.totalListenMs)
    }

    @Test
    fun shortTrackUsesHalfDurationThresholdWithFiveSecondFloor() {
        var nowMs = 2_000_000L
        val store = ListeningStatsStore(clockMs = { nowMs })

        store.onTrackStateChanged("Intro", "Artist A", true, 0L, 12_000L, false, "short1")
        nowMs += 4_000L
        store.onPlaybackProgress(4_000L, 12_000L, false)
        assertEquals(0, store.getTrackPlayCount("Intro", "Artist A"))

        nowMs += 2_500L
        store.onPlaybackProgress(6_500L, 12_000L, false)
        assertEquals(1, store.getTrackPlayCount("Intro", "Artist A"))
    }

    @Test
    fun pausesAndSeekJumpsDoNotInflateListenDuration() {
        var nowMs = 3_000_000L
        val store = ListeningStatsStore(clockMs = { nowMs })

        store.onTrackStateChanged("Hindia - Evaluasi", "", true, 0L, 200_000L, false, "vidEval")
        nowMs += 5_000L
        // Seek jauh ke depan hanya dalam 5 detik wall-clock
        store.onPlaybackProgress(170_000L, 200_000L, false)
        // Jeda selama 30 detik tidak boleh menambah durasi dengar
        store.onTrackStateChanged("Hindia - Evaluasi", "", false, 170_000L, 200_000L, false, "vidEval")
        nowMs += 30_000L
        store.onPlaybackProgress(170_000L, 200_000L, false)

        assertEquals(0, store.getTrackPlayCount("Hindia - Evaluasi", ""))
        val summary = store.getSummary(StatsTimeWindow.ALL_TIME)
        assertEquals(5_000L, summary.totalListenMs)
        assertEquals(0, summary.totalPlays)
    }

    @Test
    fun repeatOneLoopCountsSecondPlayWhenRestartedNearEnd() {
        var nowMs = 4_000_000L
        val store = ListeningStatsStore(clockMs = { nowMs })

        store.onTrackStateChanged("Sekuat Hatimu", "Last Child", true, 0L, 100_000L, false, "vidLoop")
        nowMs += 8_000L
        store.onPlaybackProgress(8_000L, 100_000L, false)
        nowMs += 8_000L
        store.onPlaybackProgress(16_000L, 100_000L, false)
        assertEquals(1, store.getTrackPlayCount("Sekuat Hatimu", "Last Child"))

        // Posisi lagu mendekati akhir (> 70%) lalu berulang ke awal (<= 5s)
        nowMs += 8_000L
        store.onPlaybackProgress(82_000L, 100_000L, false)
        nowMs += 3_000L
        store.onPlaybackProgress(1_000L, 100_000L, false)
        nowMs += 8_000L
        store.onPlaybackProgress(9_000L, 100_000L, false)
        nowMs += 8_000L
        store.onPlaybackProgress(17_000L, 100_000L, false)

        assertEquals(2, store.getTrackPlayCount("Sekuat Hatimu", "Last Child"))
    }

    @Test
    fun weeklySummaryExcludesEventsOlderThanSevenDaysWhileAllTimeRetainsThem() {
        val dayMs = 24L * 60L * 60L * 1000L
        var nowMs = 1_700_000_000_000L
        val store = ListeningStatsStore(clockMs = { nowMs })

        // 10 hari lalu (di luar jendela 7 hari, masih dalam retensi 30 hari)
        store.onTrackStateChanged("Old Song", "Artist Lama", true, 0L, 180_000L, false, "oldVid")
        nowMs += 8_000L
        store.onPlaybackProgress(8_000L, 180_000L, false)
        nowMs += 8_000L
        store.onPlaybackProgress(16_000L, 180_000L, false)
        store.onPlaybackStopped(false)

        // Hari ini (+10 hari)
        nowMs += 10L * dayMs
        store.onTrackStateChanged("New Song", "Artist Baru", true, 0L, 180_000L, false, "newVid")
        nowMs += 8_000L
        store.onPlaybackProgress(8_000L, 180_000L, false)
        nowMs += 8_000L
        store.onPlaybackProgress(16_000L, 180_000L, false)
        // Track tanpa nama artis hanya muncul di topTracks, tidak di topArtists
        store.onTrackStateChanged("Instrumental Unknown", "", true, 0L, 180_000L, true, "")
        nowMs += 8_000L
        store.onPlaybackProgress(8_000L, 180_000L, true)
        nowMs += 8_000L
        store.onPlaybackProgress(16_000L, 180_000L, true)
        store.onPlaybackStopped(true)

        val weekly = store.getSummary(StatsTimeWindow.LAST_7_DAYS, topLimit = 5)
        assertEquals(2, weekly.totalPlays)
        assertEquals(32_000L, weekly.totalListenMs)
        assertEquals(2, weekly.topTracks.size)
        assertEquals(1, weekly.topArtists.size)
        assertEquals("Artist Baru", weekly.topArtists.first().artist)

        val allTime = store.getSummary(StatsTimeWindow.ALL_TIME, topLimit = 5)
        assertEquals(3, allTime.totalPlays)
        assertEquals(48_000L, allTime.totalListenMs)
        assertEquals(3, allTime.topTracks.size)
        assertEquals(2, allTime.topArtists.size)
    }

    @Test
    fun smartAutoDownloadTriggersOnlyAfterThreePlaysAndHonorsCooldownAndDismiss() {
        val hourMs = 60L * 60L * 1000L
        var nowMs = 1_700_100_000_000L
        val store = ListeningStatsStore(clockMs = { nowMs })

        fun completeOnlinePlay(title: String, artist: String, videoId: String): AutoDownloadCandidate? {
            store.onTrackStateChanged(title, artist, true, 0L, 200_000L, false, videoId)
            nowMs += 8_000L
            store.onPlaybackProgress(8_000L, 200_000L, false)
            nowMs += 8_000L
            val candidate = store.onPlaybackProgress(16_000L, 200_000L, false)
            store.onPlaybackStopped(false)
            return candidate
        }

        // Putar ke-1, ke-2, ke-3 belum memicu
        assertNull(completeOnlinePlay("Dan", "Sheila On 7", "vidDan"))
        assertNull(completeOnlinePlay("Dan", "Sheila On 7", "vidDan"))
        assertNull(completeOnlinePlay("Dan", "Sheila On 7", "vidDan"))

        // Putar ke-4 (> 3 kali) memicu kandidat
        val fourthTrigger = completeOnlinePlay("Dan", "Sheila On 7", "vidDan")
        assertNotNull(fourthTrigger)
        assertEquals(4, fourthTrigger!!.playCount)
        assertEquals("vidDan", fourthTrigger.videoId)

        // Tandai prompt sudah tampil: cooldown 24 jam aktif
        store.markAutoDownloadPromptShown(fourthTrigger.trackKey)
        nowMs += 2L * hourMs
        assertNull(completeOnlinePlay("Dan", "Sheila On 7", "vidDan"))

        // Lewat 24 jam memicu lagi
        nowMs += 23L * hourMs
        val reTriggered = completeOnlinePlay("Dan", "Sheila On 7", "vidDan")
        assertNotNull(reTriggered)
        assertEquals(6, reTriggered!!.playCount)

        // Dismiss permanen untuk lagu tersebut
        store.dismissAutoDownloadForTrack(reTriggered.trackKey)
        nowMs += 25L * hourMs
        assertNull(completeOnlinePlay("Dan", "Sheila On 7", "vidDan"))

        // Mode OFF menonaktifkan kandidat untuk lagu baru
        store.setSmartAutoDownloadMode(SmartAutoDownloadMode.OFF)
        repeat(4) {
            assertNull(completeOnlinePlay("Sephia", "Sheila On 7", "vidSephia"))
        }

        // Mode offline tidak pernah memicu Smart Auto-Download
        store.setSmartAutoDownloadMode(SmartAutoDownloadMode.SUGGEST)
        repeat(4) {
            store.onTrackStateChanged("Lagu Lokal", "Artis", true, 0L, 200_000L, true, "")
            nowMs += 8_000L
            store.onPlaybackProgress(8_000L, 200_000L, true)
            nowMs += 8_000L
            assertNull(store.onPlaybackProgress(16_000L, 200_000L, true))
            store.onPlaybackStopped(true)
        }
    }

    @Test
    fun legacyAdTotalsSyncAndWeeklyAdTrackingWorkTogether() {
        var nowMs = 1_700_200_000_000L
        val store = ListeningStatsStore(clockMs = { nowMs })

        store.syncLegacyAdTotals(legacyAdsSkipped = 4, legacyAdSecondsSaved = 0)
        val initial = store.getAdStatsSnapshot()
        assertEquals(4, initial.totalAdsSkipped)
        assertEquals(60, initial.totalAdSecondsSaved)
        assertEquals(0, initial.weeklyAdsSkipped)

        nowMs += 10_000L
        val updated = store.recordAdsSkipped(count = 2, durationSeconds = 45)
        assertEquals(6, updated.totalAdsSkipped)
        assertEquals(105, updated.totalAdSecondsSaved)
        assertEquals(2, updated.weeklyAdsSkipped)
        assertEquals(45, updated.weeklyAdSecondsSaved)
    }

    @Test
    fun serializationRoundTripPreservesUnicodeEscapingAndIgnoresMalformedLines() {
        var nowMs = 1_700_300_000_000L
        val store = ListeningStatsStore(clockMs = { nowMs })
        store.setSmartAutoDownloadMode(SmartAutoDownloadMode.AUTO)

        store.onTrackStateChanged(
            rawTitle = ".Feast – Berselancar ⧸ Kami Belum Tentu\t\\Remix",
            rawArtist = ".Feast • Multi\nArtist",
            isPlaying = true,
            positionMs = 0L,
            durationMs = 236_000L,
            isOffline = false,
            videoId = "abc123XYZ01"
        )
        nowMs += 8_000L
        store.onPlaybackProgress(8_000L, 236_000L, false)
        nowMs += 8_000L
        store.onPlaybackProgress(16_000L, 236_000L, false)
        store.recordAdsSkipped(1, 20)
        store.flush()

        val serialized = store.serialize() + "\nCORRUPT_LINE\t123\nTRACK\tbad_short\n"
        val restored = ListeningStatsStore(clockMs = { nowMs + 1_000L })
        restored.restore(serialized)

        val summary = restored.getSummary(StatsTimeWindow.ALL_TIME)
        assertEquals(SmartAutoDownloadMode.AUTO, summary.smartAutoDownloadMode)
        assertEquals(1, summary.totalPlays)
        assertEquals(16_000L, summary.totalListenMs)
        assertEquals(1, summary.allTimeAdsSkipped)
        assertEquals(20, summary.allTimeAdSecondsSaved)
        assertEquals(1, summary.topTracks.size)
        assertTrue(summary.topTracks.first().title.contains("Berselancar"))
        assertEquals(".Feast", summary.topTracks.first().artist)
        assertEquals("abc123XYZ01", summary.topTracks.first().lastVideoId)

        // Ensure restore resets isDirty to false
        assertFalse(restored.isDirty)
    }

    @Test
    fun formatListenDurationFormatsSecondsMinutesAndHoursCleanly() {
        assertEquals("0 menit", ListeningStatsFormatter.formatListenDuration(0L))
        assertEquals("1 detik", ListeningStatsFormatter.formatListenDuration(400L))
        assertEquals("45 detik", ListeningStatsFormatter.formatListenDuration(45_000L))
        assertEquals("12 menit", ListeningStatsFormatter.formatListenDuration(12 * 60_000L))
        assertEquals("1 jam", ListeningStatsFormatter.formatListenDuration(3_600_000L))
        assertEquals("1 jam 30 menit", ListeningStatsFormatter.formatListenDuration(5_400_000L))
    }

    @Test
    fun formatCompactSecondsFormatsZeroSecondsMinutesAndHours() {
        assertEquals("0d", ListeningStatsFormatter.formatCompactSeconds(0))
        assertEquals("0d", ListeningStatsFormatter.formatCompactSeconds(-5))
        assertEquals("45d", ListeningStatsFormatter.formatCompactSeconds(45))
        assertEquals("1m 30d", ListeningStatsFormatter.formatCompactSeconds(90))
        assertEquals("2m", ListeningStatsFormatter.formatCompactSeconds(120))
        assertEquals("1j 1m", ListeningStatsFormatter.formatCompactSeconds(3660))
    }
}
