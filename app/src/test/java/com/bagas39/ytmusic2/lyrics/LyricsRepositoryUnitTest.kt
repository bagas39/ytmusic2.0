package com.bagas39.ytmusic2.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LyricsRepositoryUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun sanitizeTitleAndArtistHandlesEnDashAndVerticalVideo() {
        val (title, artist) = LyricsMatcher.sanitizeTitleAndArtist(
            rawTitle = ".Feast – Berselancar ⧸ Kami Belum Tentu (Vertical Video) (Official Music Video)",
            rawArtist = ""
        )

        assertEquals(".Feast", artist)
        assertEquals("Berselancar ⧸ Kami Belum Tentu", title)
    }

    @Test
    fun extractTitleSearchVariantsSplitsDualTrackWithoutBreakingCompactSlashes() {
        val dualVariants = LyricsMatcher.extractTitleSearchVariants("Berselancar ⧸ Kami Belum Tentu")
        assertEquals(
            listOf("Berselancar ⧸ Kami Belum Tentu", "Berselancar", "Kami Belum Tentu"),
            dualVariants
        )

        val spaceSlashVariants = LyricsMatcher.extractTitleSearchVariants("Pemakaman / Berita Kehilangan")
        assertEquals(
            listOf("Pemakaman / Berita Kehilangan", "Pemakaman", "Berita Kehilangan"),
            spaceSlashVariants
        )

        val bandSlashVariants = LyricsMatcher.extractTitleSearchVariants("AC/DC Tribute")
        assertEquals(listOf("AC/DC Tribute"), bandSlashVariants)
    }

    @Test
    fun scoreCandidateMetadataPrefersExactDurationOverStudioMismatchAndCorruptDuration() {
        val normTitle = LyricsMatcher.normalizeForMatch("Kami Belum Tentu")
        val normArtist = LyricsMatcher.normalizeForMatch(".Feast")
        val targetDurationSec = 236.82

        val verticalVideoScore = LyricsMatcher.scoreCandidateMetadata(
            normTrack = normTitle,
            normArtist = normArtist,
            candidateDurationSec = 236.0,
            normTargetTitle = normTitle,
            normTargetArtist = normArtist,
            targetDurationSec = targetDurationSec
        )
        val studioScore = LyricsMatcher.scoreCandidateMetadata(
            normTrack = normTitle,
            normArtist = normArtist,
            candidateDurationSec = 233.0,
            normTargetTitle = normTitle,
            normTargetArtist = normArtist,
            targetDurationSec = targetDurationSec
        )
        val corruptShortScore = LyricsMatcher.scoreCandidateMetadata(
            normTrack = normTitle,
            normArtist = normArtist,
            candidateDurationSec = 4.0,
            normTargetTitle = normTitle,
            normTargetArtist = normArtist,
            targetDurationSec = targetDurationSec
        )

        assertTrue(verticalVideoScore > studioScore)
        assertTrue(studioScore > corruptShortScore)
    }

    @Test
    fun durationTagRoundTripStaysTransparentToLrcParser() {
        val sample = "[00:49.42] Tiang masih berdiri\n[03:49.61] (Namun kami belum tentu!)"
        val stamped = LyricsMatcher.formatLrcWithDurationTag(sample, 236821L)

        assertEquals(236821L, LyricsMatcher.extractDurationTagMs(stamped))
        val reStamped = LyricsMatcher.formatLrcWithDurationTag(stamped, 236000L)
        assertEquals(236000L, LyricsMatcher.extractDurationTagMs(reStamped))

        val parsed = LrcParser.parse(stamped)
        assertEquals(2, parsed.size)
        assertEquals(49420L, parsed[0].timeMs)
        assertEquals("Tiang masih berdiri", parsed[0].text)
        assertEquals(229610L, parsed[1].timeMs)
        assertEquals("(Namun kami belum tentu!)", parsed[1].text)
    }

    @Test
    fun scoreSyncedLineCadencePenalizesAnomalousEarlyFirstLineJump() {
        val erratic = listOf(
            LyricLine(41280L, "Tiang masih berdiri"),
            LyricLine(51490L, "Bendera makin tinggi"),
            LyricLine(53900L, "Berkibar tiap pagi"),
            LyricLine(55930L, "Dimakan matahari"),
            LyricLine(58460L, "Merah makin memudar")
        )
        val clean = listOf(
            LyricLine(49420L, "Tiang masih berdiri"),
            LyricLine(51590L, "Bendera makin tinggi"),
            LyricLine(53930L, "Berkibar tiap pagi"),
            LyricLine(56150L, "Dimakan matahari"),
            LyricLine(58440L, "Merah makin memudar")
        )

        assertTrue(LyricsMatcher.scoreSyncedLineCadence(clean) > LyricsMatcher.scoreSyncedLineCadence(erratic))
    }

    @Test
    fun sanitizeTitleAndArtistSplitsFeatInArtistBeforeStrippingAndCleansParenFeat() {
        val (title1, artist1) = LyricsMatcher.sanitizeTitleAndArtist(
            rawTitle = "Daft Punk feat. Pharrell Williams - Get Lucky",
            rawArtist = ""
        )
        assertEquals("Get Lucky", title1)
        assertEquals("Daft Punk", artist1)

        val (title2, artist2) = LyricsMatcher.sanitizeTitleAndArtist(
            rawTitle = "Calvin Harris (ft. Frank Ocean) - Slide (feat. Migos) [ft. Offset]",
            rawArtist = ""
        )
        assertEquals("Slide", title2)
        assertEquals("Calvin Harris", artist2)

        val (title3, artist3) = LyricsMatcher.sanitizeTitleAndArtist(
            rawTitle = "Get Lucky (feat. Pharrell Williams)",
            rawArtist = "Daft Punk [ft. Nile Rodgers]"
        )
        assertEquals("Get Lucky", title3)
        assertEquals("Daft Punk", artist3)
    }

    @Test
    fun sanitizeTitleAndArtistStripsYtmBylineBullets() {
        val (title1, artist1) = LyricsMatcher.sanitizeTitleAndArtist(
            rawTitle = "Midnight City",
            rawArtist = "M83 • Hurry Up, We're Dreaming • 2011"
        )
        assertEquals("Midnight City", title1)
        assertEquals("M83", artist1)

        val (title2, artist2) = LyricsMatcher.sanitizeTitleAndArtist(
            rawTitle = "Some Single",
            rawArtist = "Artist Name · Single"
        )
        assertEquals("Some Single", title2)
        assertEquals("Artist Name", artist2)
    }

    @Test
    fun titlesMatchRejectsShortSubstringCollisionsButAllowsExactAndWordBoundary() {
        assertFalse(LyricsMatcher.titlesMatch("go", "gold"))
        assertFalse(LyricsMatcher.titlesMatch("gold", "go"))
        assertFalse(LyricsMatcher.titlesMatch("a", "amazing"))
        assertFalse(LyricsMatcher.titlesMatch("sun", "sunflower"))

        assertTrue(LyricsMatcher.titlesMatch("go", "go"))
        assertTrue(LyricsMatcher.titlesMatch("go", "let it go"))
        assertTrue(LyricsMatcher.titlesMatch("gold", "gold rush"))
    }

    @Test
    fun lrclibCandidateScoringRejectsUnrelatedTitleAndLowScoreMismatchedArtist() {
        val normTargetTitle = LyricsMatcher.normalizeForMatch("Get Lucky")
        val normTargetArtist = LyricsMatcher.normalizeForMatch("Daft Punk")

        val unrelatedTitle = LyricsMatcher.normalizeForMatch("Completely Different Song")
        val unrelatedScore = LyricsMatcher.scoreCandidateMetadata(
            normTrack = unrelatedTitle,
            normArtist = normTargetArtist,
            candidateDurationSec = 248.0,
            normTargetTitle = normTargetTitle,
            normTargetArtist = normTargetArtist,
            targetDurationSec = 248.0
        )
        assertFalse(
            LyricsMatcher.shouldAcceptLrclibCandidate(
                normTrack = unrelatedTitle,
                normTargetTitle = normTargetTitle,
                score = unrelatedScore,
                minScore = 20
            )
        )

        val wrongArtist = LyricsMatcher.normalizeForMatch("Other Cover Band")
        val mismatchedArtistScore = LyricsMatcher.scoreCandidateMetadata(
            normTrack = normTargetTitle,
            normArtist = wrongArtist,
            candidateDurationSec = 270.0,
            normTargetTitle = normTargetTitle,
            normTargetArtist = normTargetArtist,
            targetDurationSec = 248.0
        )
        assertTrue(mismatchedArtistScore < 55)
        assertFalse(
            LyricsMatcher.shouldAcceptLrclibCandidate(
                normTrack = normTargetTitle,
                normTargetTitle = normTargetTitle,
                score = mismatchedArtistScore,
                minScore = 55
            )
        )

        val exactScore = LyricsMatcher.scoreCandidateMetadata(
            normTrack = normTargetTitle,
            normArtist = normTargetArtist,
            candidateDurationSec = 248.0,
            normTargetTitle = normTargetTitle,
            normTargetArtist = normTargetArtist,
            targetDurationSec = 248.0
        )
        assertTrue(
            LyricsMatcher.shouldAcceptLrclibCandidate(
                normTrack = normTargetTitle,
                normTargetTitle = normTargetTitle,
                score = exactScore,
                minScore = 20
            )
        )
    }

    @Test
    fun localLyricsIsolationDeleteAndMemoryCacheEvictionRespectArtist() {
        val lyricsDir = tempFolder.newFolder("lyrics")
        val downloadDir = tempFolder.newFolder("downloads")

        val artistALrc = File(lyricsDir, "Artist A - Same Title.lrc").apply {
            writeText("[00:01.00]Artist A line")
        }
        val artistBLrc = File(lyricsDir, "Artist B - Same Title.lrc").apply {
            writeText("[00:01.00]Artist B line")
        }
        val artistlessLrc = File(lyricsDir, "Same Title.lrc").apply {
            writeText("[00:01.00]Artistless line")
        }
        val artistBAudio = File(downloadDir, "Artist B - Same Title.mp3").apply {
            writeText("dummy")
        }
        val artistCAudio = File(downloadDir, "Artist C - Same Title.mp3").apply {
            writeText("dummy")
        }

        assertTrue(LyricsRepository.hasLocalLyricsFiles(artistBAudio, lyricsDir))
        assertFalse(LyricsRepository.hasLocalLyricsFiles(artistCAudio, lyricsDir))

        val artistBKey = LyricsMatcher.buildCacheKey("Same Title", "Artist B", 180_000L)
        val sameTitleArtistAKey = LyricsMatcher.buildCacheKey("Same Title", "Artist A", 180_000L)
        val unrelatedKey = LyricsMatcher.buildCacheKey("Other Track", "Artist A", 200_000L)
        val dummyResult = LyricsResult("Same Title", "Artist B", true, listOf(LyricLine(1000L, "Artist B line")), "")
        LyricsRepository.putCachedLyrics(artistBKey, dummyResult)
        LyricsRepository.putCachedLyrics(sameTitleArtistAKey, dummyResult.copy(artist = "Artist A"))
        LyricsRepository.putCachedLyrics(unrelatedKey, dummyResult.copy(title = "Other Track", artist = "Artist A"))

        try {
            assertTrue(LyricsRepository.deleteLocalLyricsFiles(artistBAudio, lyricsDir))
            assertFalse(artistBLrc.exists())
            assertTrue(artistALrc.exists())
            assertTrue(artistlessLrc.exists())
            assertFalse(LyricsRepository.hasLocalLyricsFiles(artistBAudio, lyricsDir))

            val keysAfterDelete = LyricsRepository.memoryCacheKeysSnapshot()
            assertFalse(keysAfterDelete.contains(artistBKey))
            assertTrue(keysAfterDelete.contains(sameTitleArtistAKey))
            assertTrue(keysAfterDelete.contains(unrelatedKey))

            LyricsRepository.putCachedLyrics(artistBKey, dummyResult)
            LyricsRepository.evictMemoryCacheForTrack("Same Title", "Artist B")
            val keysAfterExplicitEvict = LyricsRepository.memoryCacheKeysSnapshot()
            assertFalse(keysAfterExplicitEvict.contains(artistBKey))
            assertTrue(keysAfterExplicitEvict.contains(sameTitleArtistAKey))
            assertTrue(keysAfterExplicitEvict.contains(unrelatedKey))

            val onlineMismatch = LyricsRepository.findLocalLrcFileInDirs(
                title = "Same Title",
                artist = "Artist B",
                offlineFile = null,
                lyricsDir = lyricsDir,
                downloadDir = downloadDir
            )
            assertNull(onlineMismatch)

            val onlineBlankArtist = LyricsRepository.findLocalLrcFileInDirs(
                title = "Same Title",
                artist = "",
                offlineFile = null,
                lyricsDir = lyricsDir,
                downloadDir = downloadDir
            )
            assertNull(onlineBlankArtist)

            val onlineExactArtist = LyricsRepository.findLocalLrcFileInDirs(
                title = "Same Title",
                artist = "Artist A",
                offlineFile = null,
                lyricsDir = lyricsDir,
                downloadDir = downloadDir
            )
            assertNotNull(onlineExactArtist)
            assertEquals(artistALrc.absolutePath, onlineExactArtist?.absolutePath)
        } finally {
            LyricsRepository.evictMemoryCacheForTrack("Same Title", "Artist B")
            LyricsRepository.evictMemoryCacheForTrack("Other Track", "Artist A")
        }
    }

    @Test
    fun isNeteaseWordTimingMarkupRejectsRawWordTimingStrings() {
        assertTrue(LyricsRepository.isNeteaseWordTimingMarkup("[123,456]word(0,100)timing"))
        assertTrue(LyricsRepository.isNeteaseWordTimingMarkup("[ti:Title]\n[1000,250]hello"))
        assertFalse(LyricsRepository.isNeteaseWordTimingMarkup("[00:12.34]Standard synced line"))
        assertFalse(LyricsRepository.isNeteaseWordTimingMarkup("Plain lyric line without brackets"))
    }

    @Test
    fun sanitizedTitleAndArtistMatchesLocalLrcFileWhenOnline() {
        val lyricsDir = tempFolder.newFolder("lyrics_online_sanitized")
        val downloadDir = tempFolder.newFolder("downloads_online_sanitized")
        val expectedLrc = File(lyricsDir, "Daft Punk - Get Lucky.lrc").apply {
            writeText("[00:10.00]Like the legend of the phoenix")
        }

        val (cleanTitle, cleanArtist) = LyricsMatcher.sanitizeTitleAndArtist(
            rawTitle = "Daft Punk - Get Lucky (Official Video)",
            rawArtist = ""
        )
        assertEquals("Get Lucky", cleanTitle)
        assertEquals("Daft Punk", cleanArtist)

        val found = LyricsRepository.findLocalLrcFileInDirs(
            title = cleanTitle,
            artist = cleanArtist,
            offlineFile = null,
            lyricsDir = lyricsDir,
            downloadDir = downloadDir
        )
        assertNotNull(found)
        assertEquals(expectedLrc.absolutePath, found?.absolutePath)
    }

    @Test
    fun saveLrcToFileReturnsFalseWhenTargetIsDirectory() {
        val dirTarget = tempFolder.newFolder("existing_dir_target")
        assertFalse(LyricsRepository.saveLrcToFile("[00:01.00]Test line", dirTarget))
        assertTrue(dirTarget.isDirectory)
    }

    @Test
    fun looseTitleWithWrongArtistDurationMatchIsRejectedAtMinScore70() {
        val normTrack = LyricsMatcher.normalizeForMatch("Homestay")
        val normArtist = LyricsMatcher.normalizeForMatch("Random Indie Band")
        val normTargetTitle = LyricsMatcher.normalizeForMatch("Stay")
        val normTargetArtist = LyricsMatcher.normalizeForMatch("The Kid LAROI")

        val score = LyricsMatcher.scoreCandidateMetadata(
            normTrack = normTrack,
            normArtist = normArtist,
            candidateDurationSec = 141.0,
            normTargetTitle = normTargetTitle,
            normTargetArtist = normTargetArtist,
            targetDurationSec = 141.0
        )
        assertEquals(65, score)
        assertFalse(
            LyricsMatcher.shouldAcceptLrclibCandidate(
                normTrack = normTrack,
                normTargetTitle = normTargetTitle,
                score = score,
                minScore = 70
            )
        )
    }

    @Test
    fun offlineDirectoryFallbackDoesNotLeakArtistlessLrcAndArtistsMatchGuardsShortNames() {
        val lyricsDir = tempFolder.newFolder("lyrics_offline_iso")
        val downloadDir = tempFolder.newFolder("downloads_offline_iso")
        File(lyricsDir, "Same Title.lrc").apply {
            writeText("[00:01.00]Artist A artistless line")
        }
        val artistBAudio = File(downloadDir, "Artist B - Same Title.mp3").apply {
            writeText("dummy")
        }

        val leaked = LyricsRepository.findLocalLrcFileInDirs(
            title = "Same Title",
            artist = "Artist B",
            offlineFile = artistBAudio,
            lyricsDir = lyricsDir,
            downloadDir = downloadDir
        )
        assertNull(leaked)

        assertFalse(LyricsMatcher.artistsMatch("opium", "iu"))
        assertFalse(LyricsMatcher.artistsMatch("calvin harris", "v"))
        assertFalse(LyricsMatcher.artistsMatch("fantasia", "sia"))
        assertTrue(LyricsMatcher.artistsMatch("iu feat suga", "iu"))
        assertTrue(LyricsMatcher.artistsMatch("the lantis", "lantis"))
    }

    @Test
    fun selectParsedLyricsFallsBackToPlainWhenSyncedIsEmptyOrUnparseable() {
        val plainOnly = LyricsRepository.selectParsedLyrics(
            synced = "",
            plain = "Line one\nLine two"
        )
        assertTrue(plainOnly != null)
        assertFalse(plainOnly!!.first)
        assertEquals(2, plainOnly.second.size)
        assertEquals("Line one\nLine two", plainOnly.third)

        val unparseableSynced = LyricsRepository.selectParsedLyrics(
            synced = "[ti:Test]\n[ar:Artist]",
            plain = "Fallback line"
        )
        assertTrue(unparseableSynced != null)
        assertFalse(unparseableSynced!!.first)
        assertEquals("Fallback line", unparseableSynced.third)

        val validSynced = LyricsRepository.selectParsedLyrics(
            synced = "[00:05.00]Synced line",
            plain = "Plain line"
        )
        assertTrue(validSynced != null)
        assertTrue(validSynced!!.first)
        assertEquals("[00:05.00]Synced line", validSynced.third)
    }

    @Test
    fun evictMemoryCacheForTrackFallsBackToRawTitleWhenSanitizedTitleIsBlank() {
        val rawTitle = "[Live]"
        val key = LyricsRepository.buildCacheKey(rawTitle, "")
        val dummy = LyricsResult(
            title = rawTitle,
            artist = "",
            isSynced = false,
            lines = listOf(LyricLine(0L, "Live line")),
            rawLrc = "Live line"
        )
        LyricsRepository.putCachedLyrics(key, dummy)
        try {
            assertTrue(LyricsRepository.memoryCacheKeysSnapshot().contains(key))
            LyricsRepository.evictMemoryCacheForTrack(rawTitle)
            assertFalse(LyricsRepository.memoryCacheKeysSnapshot().contains(key))
        } finally {
            LyricsRepository.evictMemoryCacheForTrack(rawTitle)
        }
    }

    @Test
    fun companionAndLegacyLrcFilesOmitsLegacyPathWhenAudioParentIsNull() {
        val lyricsDir = tempFolder.newFolder("lyrics_no_parent")
        val relativeAudio = File("song.mp3")
        assertNull(relativeAudio.parentFile)

        val candidates = LyricsRepository.companionAndLegacyLrcFiles(relativeAudio, lyricsDir)
        assertEquals(listOf(File(lyricsDir, "song.lrc").absolutePath), candidates.map { it.absolutePath })
    }
}
