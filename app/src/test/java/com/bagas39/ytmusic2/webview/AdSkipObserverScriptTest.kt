package com.bagas39.ytmusic2.webview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdSkipObserverScriptTest {

    @Test
    fun buildObserverScriptUsesEs5SyntaxAndDedupesPlayerVarsAndIdlessAds() {
        val script = AdSkipObserver.buildObserverScript()
        assertTrue(script.trimStart().startsWith("(function()"))
        assertTrue(script.trimEnd().endsWith("})();"))
        assertFalse("ES5 script must not use async function", script.contains("async function"))
        assertFalse("ES5 script must not use arrow functions", script.contains("=>"))
        assertFalse(
            "ES5 script must not use let/const/async/await",
            Regex("\\b(let|const|async|await)\\b").containsMatchIn(script)
        )
        assertTrue(script.contains("video_id=([\\w-]{11})"))
        assertTrue(script.contains("noid:"))
        assertTrue(script.contains("playerLegacyDesktopWatchAdsRenderer") || script.contains("instreamVideoAdRenderer"))
    }
}
