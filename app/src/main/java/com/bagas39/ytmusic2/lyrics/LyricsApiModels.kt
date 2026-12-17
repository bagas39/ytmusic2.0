package com.bagas39.ytmusic2.lyrics

import kotlinx.serialization.Serializable

/**
 * Endpoints used by [LyricsRemoteClient] across the four fallback lyrics providers.
 * Parameterized for deterministic local [okhttp3.mockwebserver.MockWebServer] unit tests.
 */
internal data class LyricsEndpoints(
    val lrclibSearchUrl: String = "https://lrclib.net/api/search",
    val neteaseSearchUrl: String = "https://music.163.com/api/search/get",
    val neteaseLyricUrl: String = "https://music.163.com/api/song/lyric",
    val kugouSearchUrl: String = "https://lyrics.kugou.com/search",
    val kugouDownloadUrl: String = "https://lyrics.kugou.com/download",
    val lyricsOvhBaseUrl: String = "https://api.lyrics.ovh/v1"
)

@Serializable
internal data class LrclibTrackDto(
    val trackName: String? = null,
    val artistName: String? = null,
    val duration: Double? = null,
    val syncedLyrics: String? = null,
    val plainLyrics: String? = null
)

@Serializable
internal data class NeteaseArtistDto(
    val name: String? = null
)

@Serializable
internal data class NeteaseSongDto(
    val id: Long? = null,
    val name: String? = null,
    val artists: List<NeteaseArtistDto>? = null,
    val duration: Double? = null
)

@Serializable
internal data class NeteaseSearchResultDto(
    val songs: List<NeteaseSongDto>? = null
)

@Serializable
internal data class NeteaseSearchResponseDto(
    val result: NeteaseSearchResultDto? = null
)

@Serializable
internal data class NeteaseLyricBodyDto(
    val lyric: String? = null
)

@Serializable
internal data class NeteaseLyricResponseDto(
    val lrc: NeteaseLyricBodyDto? = null,
    val klyric: NeteaseLyricBodyDto? = null
)

@Serializable
internal data class KugouCandidateDto(
    val id: String? = null,
    val accesskey: String? = null,
    val song: String? = null,
    val singer: String? = null,
    val duration: Double? = null
)

@Serializable
internal data class KugouSearchResponseDto(
    val candidates: List<KugouCandidateDto>? = null
)

@Serializable
internal data class KugouDownloadResponseDto(
    val content: String? = null
)

@Serializable
internal data class LyricsOvhResponseDto(
    val lyrics: String? = null
)
