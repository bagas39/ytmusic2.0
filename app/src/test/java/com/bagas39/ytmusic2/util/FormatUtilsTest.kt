package com.bagas39.ytmusic2.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class FormatUtilsTest {

    @Test
    fun testFormatDurationZeroAndNegative() {
        assertEquals("00:00", FormatUtils.formatDuration(0))
        assertEquals("00:00", FormatUtils.formatDuration(-500))
    }

    @Test
    fun testFormatDurationMinutesSeconds() {
        assertEquals("00:05", FormatUtils.formatDuration(5000))
        assertEquals("01:05", FormatUtils.formatDuration(65000))
        assertEquals("12:34", FormatUtils.formatDuration((12 * 60 + 34) * 1000))
    }

    @Test
    fun testFormatDurationHours() {
        assertEquals("1:00:00", FormatUtils.formatDuration(3600 * 1000))
        assertEquals("1:05:09", FormatUtils.formatDuration((3600 + 309) * 1000))
    }

    @Test
    fun testFormatFileSizeMb() {
        val bytes = 1024L * 1024L * 5
        val formatted = FormatUtils.formatFileSizeMb(bytes)
        // Format could use comma or period depending on locale, verify MB is present
        assertTrue(formatted.contains("5") && formatted.endsWith("MB"))
    }

    @Test
    fun testFormatDurationLongBoundsAndZero() {
        assertEquals("00:00", FormatUtils.formatDuration(-500L))
        assertEquals("00:00", FormatUtils.formatDuration(0L))
        assertEquals("600:00:00", FormatUtils.formatDuration(25L * 24 * 3600 * 1000))
    }

    @Test
    fun testFormatFileSizeMbNegativeClamped() {
        assertEquals("0.0 MB", FormatUtils.formatFileSizeMb(-1024L))
    }

    @Test
    fun testFormattingUsesLocaleUsUnderNonLatinLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            assertEquals("01:05", FormatUtils.formatDuration(65_000L))
            assertEquals("1:05:09", FormatUtils.formatDuration((3600L + 309L) * 1000L))
            assertEquals("1.5 MB", FormatUtils.formatFileSizeMb((1.5 * 1024 * 1024).toLong()))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
