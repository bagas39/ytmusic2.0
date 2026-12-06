package com.bagas39.ytmusic2.webview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtmWebManagerScriptTest {

    @Test
    fun buildBypassScriptUsesEs5CompatibleSyntaxOnly() {
        listOf(false, true).forEach { dataSaver ->
            val script = YtmWebManager.buildBypassScript(dataSaver)
            assertFalse("ES5 script must not contain async function", script.contains("async function"))
            assertFalse("ES5 script must not contain arrow functions", script.contains("=>"))
            assertTrue(
                "Data saver flag must be injected properly",
                script.contains("window._ytmDataSaver = $dataSaver;")
            )
        }
    }

    @Test
    fun endedHandlerDefersAutoNextAndRespectsGuards() {
        val script = YtmWebManager.buildBypassScript(false)
        assertTrue(script.contains("window._ytmEndedFallbackTimer = setTimeout("))
        assertTrue(script.contains("cancelPendingEndedFallback"))
        assertTrue(script.contains("window._ytmLastAdEndedTs"))
        assertTrue(script.contains("playerBar.getAttribute('repeat-mode') === 'ONE'"))

        val endedStart = script.indexOf("v.addEventListener('ended', function() {")
        val timerStart = script.indexOf("window._ytmEndedFallbackTimer = setTimeout(", endedStart)
        assertTrue(endedStart >= 0 && timerStart > endedStart)
        val syncEndedBody = script.substring(endedStart, timerStart)
        assertFalse(
            "ended listener must not click nextBtn synchronously",
            syncEndedBody.contains("nextBtn.click()")
        )
    }

    @Test
    fun pauseWatchdogAndRevivePlaybackGuardAgainstTrackEndAndTransitions() {
        val script = YtmWebManager.buildBypassScript(false)
        assertTrue(script.contains("function isTrackAtEnd(v)"))
        assertTrue(script.contains("if (v && isTrackAtEnd(v)) return;"))
        assertTrue(script.contains("if (isTrackAtEnd(v) || isAdActive() || window._ytmAdSkipping) return;"))
        assertTrue(script.contains("!isTrackAtEnd(v) && !inTrackTransition && !isAdActive() && !window._ytmAdSkipping"))
        assertTrue(script.contains("window._ytmVisibilityPatched"))
    }
}
