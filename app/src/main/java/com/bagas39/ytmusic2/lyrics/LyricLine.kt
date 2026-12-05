package com.bagas39.ytmusic2.lyrics

// timeMs = -1L marks unsynced plain lyrics.
data class LyricLine(
    val timeMs: Long,
    val text: String
)

data class LyricsResult(
    val title: String,
    val artist: String,
    val isSynced: Boolean,
    val lines: List<LyricLine>,
    val rawLrc: String
)
