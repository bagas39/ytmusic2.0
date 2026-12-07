package com.bagas39.ytmusic2.util

import com.bagas39.ytmusic2.downloader.SongDownloader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileUtilsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun testIsAudioValidExtensions() {
        assertTrue(FileUtils.isAudio("song.mp3"))
        assertTrue(FileUtils.isAudio("song.m4a"))
        assertTrue(FileUtils.isAudio("song.webm"))
        assertTrue(FileUtils.isAudio("song.opus"))
        assertTrue(FileUtils.isAudio("song.aac"))
        assertTrue(FileUtils.isAudio("song.ogg"))
        assertTrue(FileUtils.isAudio("song.flac"))
        assertTrue(FileUtils.isAudio("song.wav"))
    }

    @Test
    fun testIsAudioCaseInsensitive() {
        assertTrue(FileUtils.isAudio("SONG.MP3"))
        assertTrue(FileUtils.isAudio("Track.M4A"))
        assertTrue(FileUtils.isAudio("Audio.FLAC"))
    }

    @Test
    fun testIsAudioInvalidExtensions() {
        assertFalse(FileUtils.isAudio("video.mp4"))
        assertFalse(FileUtils.isAudio("document.pdf"))
        assertFalse(FileUtils.isAudio("archive.zip"))
        assertFalse(FileUtils.isAudio("image.png"))
        assertFalse(FileUtils.isAudio("no_extension"))
        assertFalse(FileUtils.isAudio(""))
    }

    @Test
    fun findCompanionCoverFilePrefersWebpAndResolvesSupportedImageFormats() {
        val coversDir = tempFolder.newFolder("covers_formats")

        val fallback = FileUtils.findCompanionCoverFile(coversDir, "Missing Track")
        assertEquals("Missing Track.jpg", fallback.name)

        val pngOnly = File(coversDir, "Png Track.png").apply { writeText("png") }
        assertEquals(pngOnly.name, FileUtils.findCompanionCoverFile(coversDir, "Png Track").name)

        val jpegOnly = File(coversDir, "Jpeg Track.jpeg").apply { writeText("jpeg") }
        assertEquals(jpegOnly.name, FileUtils.findCompanionCoverFile(coversDir, "Jpeg Track").name)

        val jpgOnly = File(coversDir, "Jpg Track.jpg").apply { writeText("jpg") }
        assertEquals(jpgOnly.name, FileUtils.findCompanionCoverFile(coversDir, "Jpg Track").name)

        File(coversDir, "Multi Track.jpg").writeText("jpg")
        File(coversDir, "Multi Track.png").writeText("png")
        val webpPreferred = File(coversDir, "Multi Track.webp").apply { writeText("webp") }
        assertEquals(webpPreferred.name, FileUtils.findCompanionCoverFile(coversDir, "Multi Track").name)
    }

    @Test
    fun moveStrayThumbnailsSkipsActiveTempsAndMovesCompletedThumbnailsAtomically() {
        val downloadDir = tempFolder.newFolder("downloads")
        val coversDir = tempFolder.newFolder("covers_move")

        val activePartThumb = File(downloadDir, "Active Part.webp").apply { writeText("part-thumb") }
        File(downloadDir, "Active Part.mp3.part").writeText("partial")

        val activeYtdlThumb = File(downloadDir, "Active Ytdl.jpg").apply { writeText("ytdl-thumb") }
        File(downloadDir, "Active Ytdl.webm.ytdl").writeText("ytdl")

        val activeTempThumb = File(downloadDir, "Active Temp.png").apply { writeText("temp-thumb") }
        File(downloadDir, "Active Temp.m4a.temp").writeText("temp")

        val completedThumb = File(downloadDir, "Finished Track.webp").apply { writeText("new-webp-data") }
        val existingTarget = File(coversDir, "Overwrite Track.jpg").apply { writeText("old-cover") }
        val overwriteThumb = File(downloadDir, "Overwrite Track.jpg").apply { writeText("fresh-cover") }
        val audioFile = File(downloadDir, "Finished Track.mp3").apply { writeText("audio") }

        FileUtils.moveStrayThumbnails(downloadDir, coversDir)

        assertTrue(activePartThumb.exists())
        assertTrue(activeYtdlThumb.exists())
        assertTrue(activeTempThumb.exists())
        assertFalse(File(coversDir, activePartThumb.name).exists())
        assertFalse(File(coversDir, activeYtdlThumb.name).exists())
        assertFalse(File(coversDir, activeTempThumb.name).exists())

        assertFalse(completedThumb.exists())
        val movedCompleted = File(coversDir, "Finished Track.webp")
        assertTrue(movedCompleted.exists())
        assertEquals("new-webp-data", movedCompleted.readText())

        assertFalse(overwriteThumb.exists())
        assertTrue(existingTarget.exists())
        assertEquals("fresh-cover", existingTarget.readText())

        assertTrue(audioFile.exists())
        val leftoverTempOrBackup = coversDir.listFiles()?.filter {
            it.name.endsWith(".tmp") || it.name.endsWith(".bak")
        }.orEmpty()
        assertTrue("Unexpected leftover temp/backup files: $leftoverTempOrBackup", leftoverTempOrBackup.isEmpty())
    }

    @Test
    fun stripPromoSuffixPreservesMusicalVariantsAndStripsPromoNoise() {
        assertEquals("song (official remix)", SongDownloader.stripPromoSuffix("Song (Official Remix)"))
        assertEquals("song (official live)", SongDownloader.stripPromoSuffix("Song (Official Live)"))
        assertEquals("song (official acoustic)", SongDownloader.stripPromoSuffix("Song (Official Acoustic)"))

        val base = SongDownloader.stripPromoSuffix("Song")
        assertEquals(base, SongDownloader.stripPromoSuffix("Song (Official Audio)"))
        assertEquals(base, SongDownloader.stripPromoSuffix("Song (Official Video)"))
        assertEquals(base, SongDownloader.stripPromoSuffix("Song (Official Music Video)"))
        assertEquals(base, SongDownloader.stripPromoSuffix("Song (Lyrics)"))
        assertEquals(base, SongDownloader.stripPromoSuffix("Song (Visualizer)"))

        assertFalse(SongDownloader.stripPromoSuffix("Song (Official Remix)") == base)
        assertFalse(
            SongDownloader.stripPromoSuffix("Song (Official Remix)") ==
                SongDownloader.stripPromoSuffix("Song (Official Audio)")
        )
    }

    @Test
    fun findMatchingAudioFileRespectsVariantsAndArtistTitleFormats() {
        val dir = tempFolder.newFolder("library")
        val remixFile = File(dir, "Artist - Song (Official Remix).mp3").apply { writeText("remix") }
        val legacyTitleFile = File(dir, "Legacy Hit (Official Audio).m4a").apply { writeText("legacy") }
        val artistTitleFile = File(dir, "Daft Punk - Get Lucky.opus").apply { writeText("daft") }
        val coverOnly = File(dir, "Artist - Song.webp").apply { writeText("cover") }

        val files = listOf(remixFile, legacyTitleFile, artistTitleFile, coverOnly)

        assertNull(SongDownloader.findMatchingAudioFile(files, "Song", "Artist"))
        assertNull(SongDownloader.findMatchingAudioFile(files, "Song (Official Audio)", "Artist"))

        val matchedRemix = SongDownloader.findMatchingAudioFile(files, "Song (Official Remix)", "Artist")
        assertNotNull(matchedRemix)
        assertEquals(remixFile.name, matchedRemix?.name)

        val matchedLegacy = SongDownloader.findMatchingAudioFile(files, "Legacy Hit", "Unknown Artist")
        assertNotNull(matchedLegacy)
        assertEquals(legacyTitleFile.name, matchedLegacy?.name)

        val matchedArtistTitle = SongDownloader.findMatchingAudioFile(files, "Get Lucky (Lyrics)", "Daft Punk")
        assertNotNull(matchedArtistTitle)
        assertEquals(artistTitleFile.name, matchedArtistTitle?.name)

        assertNull(SongDownloader.findMatchingAudioFile(files, "Get Lucky", "Other Artist"))

        val legacySameTitle = File(dir, "Get Lucky.mp3").apply { writeText("legacy-daft") }
        val preferredArtistFile = SongDownloader.findMatchingAudioFile(
            listOf(legacySameTitle, artistTitleFile),
            "Get Lucky",
            "Daft Punk"
        )
        assertEquals(artistTitleFile.name, preferredArtistFile?.name)
    }

    @Test
    fun buildOutputTemplateFormatsCleanAndBlankArtistAndDetectsTempFiles() {
        assertEquals(
            "Daft Punk - %(title)s.%(ext)s",
            SongDownloader.buildOutputTemplate("Get Lucky", "Daft Punk")
        )
        assertEquals(
            "%(title)s.%(ext)s",
            SongDownloader.buildOutputTemplate("Get Lucky", "")
        )
        assertEquals(
            "%(title)s.%(ext)s",
            SongDownloader.buildOutputTemplate("Get Lucky", "   ")
        )
        assertEquals(
            "%(title)s.%(ext)s",
            SongDownloader.buildOutputTemplate("Daft Punk - Get Lucky", "Daft Punk")
        )
        assertEquals(
            "100%% Pure - %(title)s.%(ext)s",
            SongDownloader.buildOutputTemplate("Track", "100% Pure")
        )

        assertTrue(SongDownloader.isTempDownloadFile("track.mp3.part"))
        assertTrue(SongDownloader.isTempDownloadFile("track.webm.ytdl"))
        assertTrue(SongDownloader.isTempDownloadFile("track.temp"))
        assertTrue(SongDownloader.isTempDownloadFile("track.temp.m4a"))
        assertFalse(SongDownloader.isTempDownloadFile("track.mp3"))
        assertFalse(SongDownloader.isTempDownloadFile("track.webp"))
    }

    @Test
    fun artistPrefixHandlesInvalidCharsAndTrailingDots() {
        assertEquals(
            "%(title)s.%(ext)s",
            SongDownloader.buildOutputTemplate("AC/DC - Back In Black", "AC/DC")
        )
        assertEquals(
            "AC DC - %(title)s.%(ext)s",
            SongDownloader.buildOutputTemplate("Back In Black", "AC/DC")
        )
        assertEquals(
            "%(title)s.%(ext)s",
            SongDownloader.buildOutputTemplate("N.E.R.D. - Lapdance", "N.E.R.D.")
        )
        assertEquals(
            "N.E.R.D - %(title)s.%(ext)s",
            SongDownloader.buildOutputTemplate("Lapdance", "N.E.R.D.")
        )

        val dir = tempFolder.newFolder("special_artists")
        val acdcFile = File(dir, "AC DC - Back In Black.mp3").apply { writeText("acdc") }
        val nerdPrefixedFile = File(dir, "N.E.R.D. - Lapdance.mp3").apply { writeText("nerd1") }
        val nerdSanitizedFile = File(dir, "N.E.R.D - Rockstar.m4a").apply { writeText("nerd2") }

        val files = listOf(acdcFile, nerdPrefixedFile, nerdSanitizedFile)

        assertEquals(
            acdcFile.name,
            SongDownloader.findMatchingAudioFile(files, "AC/DC - Back In Black", "AC/DC")?.name
        )
        assertEquals(
            acdcFile.name,
            SongDownloader.findMatchingAudioFile(files, "Back In Black", "AC/DC")?.name
        )
        assertEquals(
            nerdPrefixedFile.name,
            SongDownloader.findMatchingAudioFile(files, "N.E.R.D. - Lapdance", "N.E.R.D.")?.name
        )
        assertEquals(
            nerdSanitizedFile.name,
            SongDownloader.findMatchingAudioFile(files, "Rockstar", "N.E.R.D.")?.name
        )
    }

    @Test
    fun sanitizesLeadingDotsSpacesYtmBylinesDoubleArtistAndHdPromoSuffix() {
        assertEquals("Artist", SongDownloader.sanitizeFilenameComponent("../Artist"))
        assertEquals("Artist", SongDownloader.sanitizeFilenameComponent("Artist/.."))
        assertEquals("Daft Punk", SongDownloader.extractPrimaryArtist("Daft Punk • Random Access Memories • 2013"))
        assertEquals("Daft Punk - %(title)s.%(ext)s", SongDownloader.buildOutputTemplate("Get Lucky", "Daft Punk • Random Access Memories • 2013"))
        assertEquals("song", SongDownloader.stripPromoSuffix("Song (Official Audio HD)"))

        val dir = tempFolder.newFolder("double_artist")
        val doubled = File(dir, "Daft Punk - Daft Punk - Get Lucky.mp3").apply { writeText("mp3") }
        val matched = SongDownloader.findMatchingAudioFile(listOf(doubled), "Get Lucky", "Daft Punk • 2013")
        assertNotNull(matched)
        assertEquals(doubled.name, matched?.name)
    }

    @Test
    fun moveStrayThumbnailsCleansStaleAlternateCoverExtensions() {
        val dlDir = tempFolder.newFolder("dl_cover_replace")
        val coversDir = tempFolder.newFolder("covers_replace")
        val staleWebp = File(coversDir, "Artist - Track.webp").apply { writeText("old-webp") }
        File(dlDir, "Artist - Track.jpg").apply { writeText("new-jpg") }

        FileUtils.moveStrayThumbnails(dlDir, coversDir)

        assertFalse(staleWebp.exists())
        val currentCover = FileUtils.findCompanionCoverFile(coversDir, "Artist - Track")
        assertEquals("Artist - Track.jpg", currentCover?.name)
    }
}
