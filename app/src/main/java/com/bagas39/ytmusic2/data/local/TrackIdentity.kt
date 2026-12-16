package com.bagas39.ytmusic2.data.local

import com.bagas39.ytmusic2.lyrics.LyricsMatcher
import java.util.UUID

/**
 * Pure-JVM canonical track identity helper ensuring online streams and offline files
 * resolve to the same canonical key and UUID track identifier.
 */
object TrackIdentity {

    private val PLACEHOLDER_TITLES = setOf(
        "youtube music",
        "memutar file offline",
        "siap memutar",
        "tidak ada lagu yang diputar"
    )

    data class NormalizedTrackIdentity(
        val canonicalKey: String,
        val title: String,
        val artist: String
    )

    fun normalizeTrack(rawTitle: String, rawArtist: String): NormalizedTrackIdentity? {
        val trimmedRaw = rawTitle.trim()
        if (trimmedRaw.isBlank()) return null
        if (trimmedRaw.lowercase() in PLACEHOLDER_TITLES) return null

        val strippedArtist = rawArtist
            .substringBefore("•")
            .substringBefore("·")
            .trim()
        val (sanitizedTitle, sanitizedArtist) = LyricsMatcher.sanitizeTitleAndArtist(
            rawTitle = trimmedRaw,
            rawArtist = strippedArtist
        )
        val finalTitle = sanitizedTitle.ifBlank { trimmedRaw }.trim()
        if (finalTitle.lowercase() in PLACEHOLDER_TITLES) return null

        val normTitle = LyricsMatcher.normalizeForMatch(finalTitle)
        if (normTitle.isEmpty()) return null

        val finalArtist = sanitizedArtist.trim()
        val normArtist = LyricsMatcher.normalizeForMatch(finalArtist)
        val canonicalKey = if (normArtist.isNotEmpty()) {
            "$normArtist::$normTitle"
        } else {
            "::$normTitle"
        }
        return NormalizedTrackIdentity(
            canonicalKey = canonicalKey,
            title = finalTitle,
            artist = finalArtist
        )
    }

    fun newTrackId(): String = UUID.randomUUID().toString()

    fun isUnknownArtist(artist: String): Boolean {
        val trimmed = artist.trim()
        if (trimmed.isEmpty()) return true
        return trimmed.equals("YouTube Music", ignoreCase = true) ||
            trimmed.equals("Offline", ignoreCase = true) ||
            trimmed.startsWith("Offline (", ignoreCase = true) ||
            trimmed.equals("Lagu Offline", ignoreCase = true)
    }
}
