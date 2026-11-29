package com.bagas39.ytmusic2.stats

enum class SmartAutoDownloadMode(val displayName: String) {
    SUGGEST("Tawarkan Unduhan"),
    AUTO("Unduh Otomatis"),
    OFF("Nonaktif");

    companion object {
        fun fromName(name: String?): SmartAutoDownloadMode {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: SUGGEST
        }
    }
}

enum class StatsTimeWindow(val displayName: String, val durationMs: Long?) {
    LAST_7_DAYS("7 Hari Terakhir", 7L * 24L * 60L * 60L * 1000L),
    ALL_TIME("Semua Waktu", null)
}

data class TrackStatEntry(
    val trackKey: String,
    val title: String,
    val artist: String,
    val lastVideoId: String = "",
    val playCount: Int = 0,
    val totalListenMs: Long = 0L,
    val lastPlayedAtMs: Long = 0L,
    val autoDownloadDismissed: Boolean = false,
    val lastAutoDownloadPromptAtMs: Long = 0L
)

data class ArtistStatEntry(
    val artistKey: String,
    val artist: String,
    val playCount: Int,
    val totalListenMs: Long,
    val uniqueTrackCount: Int
)

data class PlayEventRecord(
    val trackKey: String,
    val title: String,
    val artist: String,
    val timestampMs: Long,
    val listenMs: Long,
    val countedPlay: Boolean,
    val isOffline: Boolean
)

data class AdSkipEventRecord(
    val timestampMs: Long,
    val count: Int,
    val durationSeconds: Int
)

data class AdStatsSnapshot(
    val totalAdsSkipped: Int,
    val totalAdSecondsSaved: Int,
    val weeklyAdsSkipped: Int,
    val weeklyAdSecondsSaved: Int
)

data class AutoDownloadCandidate(
    val trackKey: String,
    val videoId: String,
    val title: String,
    val artist: String,
    val playCount: Int
)

data class ListeningStatsSummary(
    val window: StatsTimeWindow,
    val totalListenMs: Long,
    val totalPlays: Int,
    val uniqueTracksCount: Int,
    val uniqueArtistsCount: Int,
    val topTracks: List<TrackStatEntry>,
    val topArtists: List<ArtistStatEntry>,
    val adsSkipped: Int,
    val adSecondsSaved: Int,
    val allTimeTotalListenMs: Long,
    val allTimeTotalPlays: Int,
    val allTimeAdsSkipped: Int,
    val allTimeAdSecondsSaved: Int,
    val smartAutoDownloadMode: SmartAutoDownloadMode,
    val smartAutoDownloadThreshold: Int
)

object ListeningStatsFormatter {

    fun formatListenDuration(totalMs: Long): String {
        if (totalMs <= 0L) return "0 menit"
        if (totalMs < 60_000L) {
            val seconds = (totalMs / 1000L).coerceAtLeast(1L)
            return "$seconds detik"
        }
        if (totalMs < 3_600_000L) {
            val minutes = totalMs / 60_000L
            return "$minutes menit"
        }
        val hours = totalMs / 3_600_000L
        val remMinutes = (totalMs % 3_600_000L) / 60_000L
        return if (remMinutes > 0L) {
            "$hours jam $remMinutes menit"
        } else {
            "$hours jam"
        }
    }

    fun formatCompactSeconds(totalSeconds: Int): String {
        val safe = totalSeconds.coerceAtLeast(0)
        if (safe < 60) return "${safe}d"
        val hours = safe / 3600
        val minutes = (safe % 3600) / 60
        val seconds = safe % 60
        return when {
            hours > 0 -> "${hours}j ${minutes}m"
            seconds > 0 -> "${minutes}m ${seconds}d"
            else -> "${minutes}m"
        }
    }
}
