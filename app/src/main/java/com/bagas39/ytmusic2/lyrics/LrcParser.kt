package com.bagas39.ytmusic2.lyrics

object LrcParser {

    private val TIME_TAG_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val OFFSET_TAG_REGEX = Regex("""^\[offset:\s*([+-]?\d+)\s*]$""", RegexOption.IGNORE_CASE)
    private val METADATA_TAG_REGEX = Regex("""^\[[a-zA-Z]+:.*]$""")

    private data class RawLyricEntry(val rawMs: Long, val text: String)

    fun parse(rawLrc: String): List<LyricLine> {
        val sanitized = rawLrc.trimStart('\uFEFF')
        if (sanitized.isBlank()) return emptyList()

        var offsetMs = 0L
        val rawEntries = mutableListOf<RawLyricEntry>()

        // Pass 1 collects timed lines and resolves [offset:...] anywhere in the file (including bottom tags).
        sanitized.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach

            val offsetMatch = OFFSET_TAG_REGEX.matchEntire(line)
            if (offsetMatch != null) {
                offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
                return@forEach
            }

            val timeMatches = TIME_TAG_REGEX.findAll(line).toList()
            if (timeMatches.isEmpty()) {
                return@forEach
            }

            val lyricText = TIME_TAG_REGEX.replace(line, "").trim()
            if (lyricText.isEmpty()) return@forEach

            for (match in timeMatches) {
                val minutes = match.groupValues[1].toLongOrNull() ?: 0L
                val seconds = match.groupValues[2].toLongOrNull() ?: 0L
                val fractionRaw = match.groupValues[3]
                val millis = when (fractionRaw.length) {
                    0 -> 0L
                    1 -> (fractionRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fractionRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fractionRaw.take(3).toLongOrNull() ?: 0L
                }
                val rawMs = (minutes * 60L + seconds) * 1000L + millis
                rawEntries.add(RawLyricEntry(rawMs = rawMs, text = lyricText))
            }
        }

        // Standard LRC offset: +offset shifts lyrics earlier, -offset delays them.
        return rawEntries
            .map { entry ->
                LyricLine(
                    timeMs = (entry.rawMs - offsetMs).coerceAtLeast(0L),
                    text = entry.text
                )
            }
            .sortedBy { it.timeMs }
    }

    fun parsePlain(rawText: String): List<LyricLine> {
        val sanitized = rawText.trimStart('\uFEFF')
        if (sanitized.isBlank()) return emptyList()
        return sanitized.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !METADATA_TAG_REGEX.matches(it) }
            .map { LyricLine(timeMs = -1L, text = it) }
            .toList()
    }

    fun findActiveLineIndex(lines: List<LyricLine>, positionMs: Long): Int {
        if (lines.isEmpty() || positionMs < 0L) return -1
        return lines.indexOfLast { it.timeMs in 0L..positionMs }
    }
}
