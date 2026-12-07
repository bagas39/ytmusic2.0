package com.bagas39.ytmusic2.util

import java.util.Locale

object FormatUtils {

    fun formatDuration(millis: Int): String = formatDuration(millis.toLong())

    fun formatDuration(millis: Long): String {
        val safeMillis = millis.coerceAtLeast(0L)
        if (safeMillis == 0L) return "00:00"
        val totalSeconds = safeMillis / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return if (minutes >= 60L) {
            val hours = minutes / 60L
            val remMinutes = minutes % 60L
            String.format(Locale.US, "%d:%02d:%02d", hours, remMinutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatFileSizeMb(bytes: Long): String {
        val safeBytes = bytes.coerceAtLeast(0L)
        return String.format(Locale.US, "%.1f MB", safeBytes / (1024.0 * 1024.0))
    }
}
