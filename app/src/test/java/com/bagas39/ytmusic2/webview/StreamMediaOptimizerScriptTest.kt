package com.bagas39.ytmusic2.webview

import com.bagas39.ytmusic2.player.AudioQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamMediaOptimizerScriptTest {

    @Test
    fun audioQualityTiersExposeHonestLabelsAndFormatSpecs() {
        assertEquals("ba", AudioQuality.AUTO.ytDlpFormatSpec)
        assertEquals("ba[abr<=96]/ba", AudioQuality.LOW.ytDlpFormatSpec)
        assertEquals("ba[abr<=145]/ba", AudioQuality.NORMAL.ytDlpFormatSpec)
        assertEquals("ba", AudioQuality.HIGH.ytDlpFormatSpec)

        assertEquals("160K", AudioQuality.AUTO.ytDlpQuality)
        assertEquals("96K", AudioQuality.LOW.ytDlpQuality)
        assertEquals("128K", AudioQuality.NORMAL.ytDlpQuality)
        assertEquals("192K", AudioQuality.HIGH.ytDlpQuality)

        AudioQuality.entries.forEach { quality ->
            assertFalse(
                "Label for ${quality.name} must not mention 256",
                quality.bitrateLabel.contains("256")
            )
            assertFalse(
                "Label for ${quality.name} must not mention Premium",
                quality.bitrateLabel.contains("Premium", ignoreCase = true)
            )
        }
    }

    @Test
    fun buildOptimizerScriptUsesEs5SyntaxAndFiltersAdaptiveFormats() {
        AudioQuality.entries.forEach { quality ->
            val script = StreamMediaOptimizer.buildOptimizerScript(
                isDataSaverEnabled = false,
                isWindowFocused = true,
                audioQuality = quality,
                reloadCurrentStream = false
            )
            assertFalse("ES5 script must not use async function", script.contains("async function"))
            assertFalse("ES5 script must not use arrow functions", script.contains("=>"))
            assertFalse(
                "ES5 script must not use let/const/async/await",
                Regex("\\b(let|const|async|await)\\b").containsMatchIn(script)
            )
            assertTrue(script.contains("var "))
            assertTrue(script.contains("function "))
            assertTrue(script.contains("window._ytmAudioQuality = \"${quality.name}\";"))
            assertTrue(script.contains("selectAudioFormatsForQuality"))
            assertTrue(script.contains("window.ytInitialPlayerResponse"))
            assertTrue(script.contains("audioChannels"))
            assertTrue(script.contains("sawReload"))
            assertTrue(script.contains("curVid !== pending.vid"))
            assertTrue(Regex("if \\(false\\) \\{\\s+reloadCurrentTrackStream\\(\\);").containsMatchIn(script))
        }
    }

    @Test
    fun buildOptimizerScriptTriggersStreamReloadOnlyWhenRequested() {
        val noReload = StreamMediaOptimizer.buildOptimizerScript(
            isDataSaverEnabled = false,
            isWindowFocused = true,
            audioQuality = AudioQuality.HIGH,
            reloadCurrentStream = false
        )
        val withReload = StreamMediaOptimizer.buildOptimizerScript(
            isDataSaverEnabled = false,
            isWindowFocused = true,
            audioQuality = AudioQuality.HIGH,
            reloadCurrentStream = true
        )
        assertTrue(Regex("if \\(false\\) \\{\\s+reloadCurrentTrackStream\\(\\);").containsMatchIn(noReload))
        assertTrue(Regex("if \\(true\\) \\{\\s+reloadCurrentTrackStream\\(\\);").containsMatchIn(withReload))
    }

    @Test
    fun buildOptimizerScriptUsesAndroid7SafeCssAndPlayerUiStateSelector() {
        val script = StreamMediaOptimizer.buildOptimizerScript(
            isDataSaverEnabled = true,
            isWindowFocused = true,
            audioQuality = AudioQuality.AUTO,
            reloadCurrentStream = false
        )
        assertFalse("CSS must not use inset: shorthand", script.contains("inset:"))
        assertFalse("CSS must not use flexbox gap: property", script.contains("gap:"))
        assertTrue(script.contains("top: 0;"))
        assertTrue(script.contains("right: 0;"))
        assertTrue(script.contains("bottom: 0;"))
        assertTrue(script.contains("left: 0;"))
        assertTrue(script.contains("margin: 0 2.5px;"))
        assertTrue(
            script.contains(
                "ytmusic-app-layout:not([player-page-open]):not([player-ui-state=\"PLAYER_PAGE_OPEN\"]) #ytm-visualizer-overlay,"
            )
        )
        assertTrue(script.contains("box-shadow: 0 0 6px rgba(255, 77, 109, 0.72), 0 0 12px rgba(212, 0, 42, 0.45);"))
        assertTrue(script.contains("box-shadow: none !important;"))
    }

    @Test
    fun buildOptimizerScriptUsesSeparateObserverFlagsAndReloadExpiry() {
        val script = StreamMediaOptimizer.buildOptimizerScript(
            isDataSaverEnabled = true,
            isWindowFocused = true,
            audioQuality = AudioQuality.HIGH,
            reloadCurrentStream = false
        )
        assertTrue(script.contains("_ytmVizObsLayout"))
        assertTrue(script.contains("_ytmVizObsPage"))
        assertFalse(script.contains("_hasVisualizerObserver"))
        assertTrue(script.contains("ensureVisualizerObservers()"))
        assertTrue(script.contains("wasPlaying ? 15000 : 600000"))
        assertTrue(script.contains("curVid !== pending.vid"))
        assertTrue(script.contains("var canReload ="))
        assertTrue(script.contains("v.addEventListener('seeking'"))
        assertTrue(script.contains("isFinite(n) && n > 0"))
        assertTrue(script.contains("|| 999999999"))
        assertTrue(script.contains("document.body.contains(existing.parentElement)"))
        assertFalse("Android 7 WebView must not rely on Node.isConnected", script.contains(".isConnected"))
    }
}
