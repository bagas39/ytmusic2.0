package com.bagas39.ytmusic2.webview

/**
 * Provides strict ES5 WebView JavaScript commands for transport actions and seeking.
 */
internal object YtmMediaControlScripts {

    fun buildClickPreviousScript(): String {
        return """
            (function() {
                if (typeof window._ytmSkipToPreviousTrack === 'function') {
                    window._ytmSkipToPreviousTrack();
                    return;
                }
                window._ytmAudioFocusPaused = false;
                window._ytmPendingQualityResume = null;
                window._ytmUserIntentPlaying = true;
                window._ytmUnexpectedPauseStart = 0;
                window._ytmTrackTransitionUntil = Date.now() + 1500;
                if (typeof window._ytmCancelEndedFallback === 'function') {
                    window._ytmCancelEndedFallback();
                }
                var queue = document.querySelector('ytmusic-player-queue');
                if (queue) {
                    var items = queue.querySelectorAll('ytmusic-player-queue-item');
                    var selectedIdx = -1;
                    for (var q = 0; q < items.length; q++) {
                        if (items[q].hasAttribute('selected')) {
                            selectedIdx = q;
                            break;
                        }
                    }
                    if (selectedIdx > 0) {
                        var prevItem = items[selectedIdx - 1];
                        var clickTarget = prevItem.querySelector('.song-info, .song-title, a') || prevItem;
                        try { clickTarget.click(); } catch(e) {}
                        return;
                    }
                }
                var fsPrev = document.querySelector('ytmusic-player-controls .previous-button button, ytmusic-player-controls .previous-button');
                if (fsPrev) {
                    var v = document.querySelector('video');
                    if (v && v.currentTime > 0.5) v.currentTime = 0;
                    try { fsPrev.click(); } catch(e) {}
                    return;
                }
                var mp = document.getElementById('movie_player');
                if (mp && typeof mp.previousVideo === 'function') {
                    try {
                        var v2 = document.querySelector('video');
                        if (v2 && v2.currentTime > 0.5) v2.currentTime = 0;
                        mp.previousVideo();
                        return;
                    } catch(e) {}
                }
                var vFallback = document.querySelector('video');
                if (vFallback) vFallback.currentTime = 0;
            })();
        """.trimIndent()
    }

    fun buildClickPlayPauseScript(): String {
        return """
            (function() {
                var v = document.querySelector('video');
                var isCurrentlyPlaying = !!(v && !v.paused);
                window._ytmUserIntentPlaying = !isCurrentlyPlaying;
                if (!isCurrentlyPlaying) {
                    window._ytmAudioFocusPaused = false;
                    window._ytmUnexpectedPauseStart = 0;
                } else {
                    window._ytmTrackTransitionUntil = 0;
                    if (window._ytmReviveTimer200) {
                        clearTimeout(window._ytmReviveTimer200);
                        window._ytmReviveTimer200 = null;
                    }
                    if (window._ytmReviveTimer600) {
                        clearTimeout(window._ytmReviveTimer600);
                        window._ytmReviveTimer600 = null;
                    }
                    if (typeof window._ytmCancelEndedFallback === 'function') {
                        window._ytmCancelEndedFallback();
                    }
                }
                var btn = document.querySelector('#play-pause-button') || document.querySelector('.play-pause-button') || document.querySelector('#play-pause-button-mweb');
                if (btn) {
                    btn.click();
                } else if (v) {
                    isCurrentlyPlaying ? v.pause() : v.play();
                }
            })();
        """.trimIndent()
    }

    fun buildClickNextScript(): String {
        return """
            (function() {
                window._ytmAudioFocusPaused = false;
                window._ytmPendingQualityResume = null;
                window._ytmUserIntentPlaying = true;
                window._ytmUnexpectedPauseStart = 0;
                window._ytmTrackTransitionUntil = Date.now() + 1500;
                if (typeof window._ytmCancelEndedFallback === 'function') {
                    window._ytmCancelEndedFallback();
                }
                var b = document.querySelector('.next-button') || document.querySelector('#next-button');
                if (b) b.click();
            })();
        """.trimIndent()
    }

    fun buildPausePlaybackScript(): String {
        return """
            (function() {
                window._ytmUserIntentPlaying = false;
                window._ytmTrackTransitionUntil = 0;
                if (window._ytmReviveTimer200) {
                    clearTimeout(window._ytmReviveTimer200);
                    window._ytmReviveTimer200 = null;
                }
                if (window._ytmReviveTimer600) {
                    clearTimeout(window._ytmReviveTimer600);
                    window._ytmReviveTimer600 = null;
                }
                if (typeof window._ytmCancelEndedFallback === 'function') {
                    window._ytmCancelEndedFallback();
                }
                var v = document.querySelector('video');
                if (v) v.pause();
            })();
        """.trimIndent()
    }

    fun buildResumePlaybackScript(): String {
        return """
            (function() {
                window._ytmAudioFocusPaused = false;
                window._ytmUserIntentPlaying = true;
                window._ytmUnexpectedPauseStart = 0;
                var v = document.querySelector('video');
                if (v && v.paused) {
                    try { v.play(); } catch(e) {}
                }
                var mp = document.getElementById('movie_player');
                if (mp && typeof mp.playVideo === 'function') {
                    try { mp.playVideo(); } catch(e) {}
                }
            })();
        """.trimIndent()
    }

    fun buildSeekToScript(positionMs: Long): String {
        val safePositionMs = positionMs.coerceAtLeast(0L)
        val seconds = safePositionMs / 1000.0
        return """
            (function() {
                window._ytmPendingQualityResume = null;
                var v = document.querySelector('video');
                if (v && isFinite(v.duration)) {
                    v.currentTime = $seconds;
                    if (window.AndroidBridge && window.AndroidBridge.onPlaybackProgress) {
                        window.AndroidBridge.onPlaybackProgress($safePositionMs, Math.round(v.duration * 1000));
                    }
                }
            })();
        """.trimIndent()
    }
}
