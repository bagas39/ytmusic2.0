package com.bagas39.ytmusic2.webview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtmWebManagerScriptTest {

    @Test
    fun buildBypassScriptUsesEs5CompatibleSyntaxOnly() {
        listOf(false, true).forEach { dataSaver ->
            val script = YtmWebManager.buildBypassScript(
                dataSaver,
                hybridQueueActive = true,
                hybridSuppressOnline = true
            )
            assertFalse("ES5 script must not contain async function", script.contains("async function"))
            assertFalse("ES5 script must not contain arrow functions", script.contains("=>"))
            assertFalse(
                "ES5 script must not use let/const/async/await",
                Regex("\\b(let|const|async|await)\\b").containsMatchIn(script)
            )
            assertTrue(script.contains("var "))
            assertTrue(script.contains("function "))
            assertTrue("buildBypassScript must be wrapped in an IIFE", script.trimStart().startsWith("(function()"))
            assertTrue("buildBypassScript must close its IIFE", script.trimEnd().endsWith("})();"))
            assertTrue(
                "Data saver flag must be injected properly",
                script.contains("window._ytmDataSaver = $dataSaver;")
            )
            assertTrue(
                "Hybrid queue flag must be preserved in bypass script",
                script.contains("window._ytmHybridQueueActive = true;")
            )
            assertTrue(
                "Hybrid suppress online flag must be preserved in bypass script",
                script.contains("window._ytmHybridSuppressOnline = true;")
            )
        }
        val prepareScript = YtmWebManager.buildPrepareHybridOnlineTrackScript()
        assertFalse(Regex("\\b(let|const|async|await)\\b").containsMatchIn(prepareScript))
        assertFalse(prepareScript.contains("=>"))
        assertTrue(prepareScript.contains("window._ytmLastHybridEndedVid = '';"))
        assertTrue(prepareScript.contains("window._ytmHybridSuppressOnline = false;"))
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

    @Test
    fun bypassScriptHidesFeedAdSlotsInCssWithoutTriggeringIsAdActive() {
        val script = YtmWebManager.buildBypassScript(false)
        assertTrue(script.contains("ytd-ad-slot-renderer"))
        assertTrue(script.contains("ytmusic-ad-slot-renderer"))

        val isAdStart = script.indexOf("function isAdActive()")
        val isTrackEndStart = script.indexOf("function isTrackAtEnd(")
        assertTrue(isAdStart >= 0 && isTrackEndStart > isAdStart)
        val isAdBody = script.substring(isAdStart, isTrackEndStart)
        assertFalse(
            "isAdActive() must not treat feed ad slots as active video ads",
            isAdBody.contains("ytd-ad-slot-renderer") || isAdBody.contains("ytmusic-ad-slot-renderer")
        )
        assertTrue(isAdBody.contains(".ad-showing"))
        assertTrue(isAdBody.contains(".ad-interrupting"))
    }

    @Test
    fun bypassScriptScopesDismissPromosGuardsAudioFocusAndClicksPreviousOnce() {
        val script = YtmWebManager.buildBypassScript(false)

        val dismissStart = script.indexOf("function dismissPromos()")
        val prevStart = script.indexOf("window._ytmSkipToPreviousTrack")
        assertTrue(dismissStart >= 0 && prevStart > dismissStart)
        val dismissBody = script.substring(dismissStart, prevStart)
        assertFalse(
            "dismissPromos() must not use unscoped global Dismiss/Tutup selectors",
            dismissBody.contains("button[aria-label=\"Dismiss\"]") ||
                dismissBody.contains("button[aria-label=\"Tutup\"]")
        )
        assertFalse(
            "dismissPromos() must not blindly close all tp-yt-paper-dialog popups",
            dismissBody.contains("tp-yt-paper-dialog button[aria-label=")
        )
        assertTrue(dismissBody.contains("ytmusic-mealbar-promo-renderer"))
        assertTrue(dismissBody.contains("ytm-mealbar-promo-renderer"))
        assertTrue(dismissBody.contains("ytmusic-upsell-dialog-renderer"))
        assertTrue(dismissBody.contains("yt-dialog-view-model"))
        assertTrue(dismissBody.contains("yt-sheet-view-model"))
        assertTrue(dismissBody.contains("[role=\"dialog\"]"))
        assertTrue(dismissBody.contains("buka aplikasi"))
        assertTrue(dismissBody.contains("buka youtube music"))
        assertTrue(dismissBody.contains("beralih ke aplikasi"))
        assertTrue(script.contains("'opened', 'style', 'aria-hidden', 'hidden'"))

        val checkYouThereStart = script.indexOf("function checkYouThere()")
        assertTrue(checkYouThereStart > prevStart)
        val prevBody = script.substring(prevStart, checkYouThereStart)
        assertFalse(
            "_ytmSkipToPreviousTrack must dispatch a single click() without duplicate MouseEvent",
            prevBody.contains("new MouseEvent('click'")
        )

        assertTrue(script.contains("window._ytmAudioFocusPaused"))
        assertTrue(script.contains("function revivePlayback(reason, skipYouThereCheck, skipExternalMediaCheck)"))
        assertTrue(script.contains("if (!skipYouThereCheck && checkYouThere())"))
        assertTrue(script.contains("revivePlayback('you-there confirmed', true)"))
        assertTrue(script.contains("window._ytmFastSkipRaf"))
        assertTrue(script.contains("window._ytmLastYouThereTime"))
        assertTrue(script.contains("window._ytmAdObsTimer"))
        assertTrue(script.contains("function isCallAudioBlocking()"))
        assertTrue(script.contains("function isExternalAudioBlocking()"))
        assertTrue(script.contains("function yieldToExternalAudio()"))
        assertTrue(script.contains("pausedMs >= 700"))
        assertTrue(script.contains("var useCallOnlyCheck = (reason === 'you-there confirmed') || !!skipExternalMediaCheck;"))
        assertFalse(
            "ytm-miniplayer-fix-style must not re-hide #ytm-visualizer-overlay",
            script.contains("ytmusic-app-layout:not([player-page-open]) #ytm-visualizer-overlay")
        )
        assertFalse("WebView script must use ES5 loops instead of Array.from", script.contains("Array.from"))
        assertFalse("WebView script must use ES5 loops instead of .findIndex(", script.contains(".findIndex("))
        assertTrue(dismissBody.contains("upsellBtnRegex"))
        assertTrue(script.contains("function isElementActive(el, ignoreCssHidden)"))
        assertTrue(script.contains("e.ctrlKey || e.altKey || e.metaKey || e.repeat"))
        assertTrue(script.contains("isSelfPauseBtn"))
    }

    @Test
    fun actionScriptsUseIifeWrappingEs5SyntaxAndAudioFocusFlags() {
        val actionScripts = listOf(
            YtmWebManager.buildClickPreviousScript(),
            YtmWebManager.buildClickPlayPauseScript(),
            YtmWebManager.buildClickNextScript(),
            YtmWebManager.buildPausePlaybackScript(),
            YtmWebManager.buildResumePlaybackScript(),
            YtmWebManager.buildSeekToScript(12345L)
        )
        actionScripts.forEach { script ->
            assertTrue("Action script must start with IIFE", script.trimStart().startsWith("(function()"))
            assertTrue("Action script must close IIFE", script.trimEnd().endsWith("})();"))
            assertFalse("Action script must not use async function", script.contains("async function"))
            assertFalse("Action script must not use arrow functions", script.contains("=>"))
            assertFalse(
                "Action script must not use let/const/async/await",
                Regex("\\b(let|const|async|await)\\b").containsMatchIn(script)
            )
        }

        val prevScript = YtmWebManager.buildClickPreviousScript()
        assertFalse(
            "buildClickPreviousScript must call .click() once without duplicate MouseEvent",
            prevScript.contains("new MouseEvent('click'")
        )
        assertTrue(prevScript.contains(".click()"))

        val resumeScript = YtmWebManager.buildResumePlaybackScript()
        assertTrue(resumeScript.contains("window._ytmAudioFocusPaused = false;"))
        assertTrue(resumeScript.contains("window._ytmUserIntentPlaying = true;"))
    }

    @Test
    fun offlineErrorHtmlUsesAndroid7SafeCssWithoutGapOrInset() {
        val html = YtmWebManager.buildOfflineErrorHtml("net::<ERR>")
        assertFalse("Offline error HTML must not use CSS gap:", html.contains("gap:"))
        assertFalse("Offline error HTML must not use CSS inset:", html.contains("inset:"))
        assertTrue(html.contains("margin: 5px;"))
        assertTrue(html.contains("Detail: net::&lt;ERR&gt;"))
    }

    @Test
    fun audioFxScriptSuspendsContextOnPauseAndUsesEs5SyntaxOnly() {
        val script = com.bagas39.ytmusic2.audiofx.AudioFxManager.buildWebAudioFxScript(
            com.bagas39.ytmusic2.audiofx.AudioFxState(volumeNormalizerEnabled = true)
        )
        assertTrue(script.trimStart().startsWith("(function()"))
        assertTrue(script.trimEnd().endsWith("})();"))
        assertFalse("AudioFx script must not use async function", script.contains("async function"))
        assertFalse("AudioFx script must not use arrow functions", script.contains("=>"))
        assertFalse(
            "AudioFx script must not use let/const/async/await",
            Regex("\\b(let|const|async|await)\\b").containsMatchIn(script)
        )
        assertTrue(script.contains("ctx.suspend()"))
        assertTrue(script.contains("scheduleCtxSuspend(v)"))
        assertTrue(script.contains("cancelCtxSuspend()"))
    }
}
