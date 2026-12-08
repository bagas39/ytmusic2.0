package com.bagas39.ytmusic2.webview

/**
 * Generates ES5 Ad Shield interception scripts: player API payload sanitization
 * and DOM fallback fast ad skipping.
 */
internal object YtmAdInterceptionScript {

    fun buildFetchInterceptorJs(): String {
        return """
            // ES5 Promise syntax required for API 24 WebView.
            if (!window._hasPlayerFetchInterceptor && typeof window.fetch === 'function') {
                window._hasPlayerFetchInterceptor = true;
                var origFetch = window.fetch;
                window.fetch = function() {
                    var args = arguments;
                    var url = args[0];
                    var urlStr = (typeof url === 'string') ? url : (url && url.url ? url.url : '');
                    return origFetch.apply(this, args).then(function(response) {
                        try {
                            if (response && response.ok && urlStr.indexOf('/youtubei/v1/player') !== -1) {
                                var clone = response.clone();
                                return clone.json().then(function(data) {
                                    try {
                                        if (data && (data.adPlacements || data.playerAds || data.adSlots)) {
                                            (window._ytmStrippedPayloads = window._ytmStrippedPayloads || []).push({
                                                p: data.playerAds, a: data.adPlacements, s: data.adSlots
                                            });
                                            delete data.adPlacements;
                                            delete data.playerAds;
                                            delete data.adSlots;
                                            var newHeaders = new Headers(response.headers);
                                            newHeaders.delete('content-encoding');
                                            newHeaders.delete('content-length');
                                            return new Response(JSON.stringify(data), {
                                                status: response.status,
                                                statusText: response.statusText,
                                                headers: newHeaders
                                            });
                                        }
                                    } catch (e) {}
                                    return response;
                                }, function() {
                                    return response;
                                });
                            }
                        } catch (e) {}
                        return response;
                    });
                };
            }

            try {
                if (window.ytInitialPlayerResponse) {
                    if (window.ytInitialPlayerResponse.adPlacements || window.ytInitialPlayerResponse.playerAds || window.ytInitialPlayerResponse.adSlots) {
                        (window._ytmStrippedPayloads = window._ytmStrippedPayloads || []).push({
                            p: window.ytInitialPlayerResponse.playerAds,
                            a: window.ytInitialPlayerResponse.adPlacements,
                            s: window.ytInitialPlayerResponse.adSlots
                        });
                    }
                    delete window.ytInitialPlayerResponse.adPlacements;
                    delete window.ytInitialPlayerResponse.playerAds;
                    delete window.ytInitialPlayerResponse.adSlots;
                }
            } catch (e) {}
        """.trimIndent()
    }

    fun buildAdDetectionJs(): String {
        return """
            function isAdActive() {
                var player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                return !!(
                    document.querySelector('.ad-showing, .ad-interrupting, .ytp-ad-player-overlay') ||
                    (player && (player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting')))
                );
            }
        """.trimIndent()
    }

    fun buildFastSkipJs(): String {
        return """
            function skipAdsFast() {
                var player = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
                var isAd = isAdActive();
                var v = document.querySelector('video');

                if (isAd && v) {
                    var adId = (player && typeof player.getAdVideoId === 'function') ? (player.getAdVideoId() || '') : '';
                    var adSig = adId || (v.currentSrc || v.src || 'dom_ad');
                    var nowSkipTs = Date.now();
                    var minCooldown = (adSig === 'dom_ad') ? 2500 : 300;
                    var isNewAdPod = (adSig !== window._ytmLastAdSig) ||
                                     (window._ytmAdJumpedToEnd && window._ytmAdSawProgress && v.currentTime < 1.5 && (nowSkipTs - (window._ytmLastAdCountTs || 0) > minCooldown));
                    if (isNewAdPod) {
                        window._ytmLastAdSig = adSig;
                        window._ytmLastAdCountTs = nowSkipTs;
                        window._ytmAdJumpedToEnd = false;
                        window._ytmAdSawProgress = false;
                        var domDur = (isFinite(v.duration) && v.duration > 0) ? Math.round(v.duration) : 15;
                        (window._ytmStrippedPayloads = window._ytmStrippedPayloads || []).push({
                            domAd: true, dur: domDur
                        });
                    }
                    window._ytmAdSkipping = true;
                    window._ytmAdSkipTs = Date.now();
                    window._ytmLastAdEndedTs = Date.now();
                    v.muted = true;
                    try { v.playbackRate = 16.0; } catch (e) {}
                    if (isFinite(v.duration) && v.duration > 0) {
                        if (v.currentTime >= 2.0) {
                            window._ytmAdSawProgress = true;
                        }
                        try {
                            v.currentTime = v.duration;
                            window._ytmAdJumpedToEnd = true;
                        } catch (e) {}
                    }
                    if (player && typeof player.skipAd === 'function') {
                        try { player.skipAd(); } catch (e) {}
                    }
                    var skipBtn = document.querySelector('.ytp-ad-skip-button, .ytp-skip-ad-button, .ytp-ad-skip-button-modern, .ad-skip-button, .ytp-ad-skip-button-slot button, [id^="skip-button"], .ytp-ad-overlay-close-button');
                    if (skipBtn) {
                        try { skipBtn.click(); } catch (e) {}
                    }

                    if (!window._ytmFastSkipRaf) {
                        window._ytmFastSkipRaf = requestAnimationFrame(function() {
                            window._ytmFastSkipRaf = null;
                            skipAdsFast();
                        });
                    }
                } else {
                    window._ytmLastAdSig = '';
                    window._ytmAdJumpedToEnd = false;
                    window._ytmAdSawProgress = false;
                    if (window._ytmFastSkipRaf) {
                        cancelAnimationFrame(window._ytmFastSkipRaf);
                        window._ytmFastSkipRaf = null;
                    }
                    if (v && (window._ytmAdSkipping || v.playbackRate > 2.5)) {
                        window._ytmAdSkipping = false;
                        window._ytmAdSkipTs = 0;
                        v.muted = false;
                        if (typeof window._ytmSyncAudioFx === 'function') {
                            window._ytmSyncAudioFx();
                        }
                        var targetRate = (window._ytmAudioFx && typeof window._ytmAudioFx.speed === 'number')
                            ? window._ytmAudioFx.speed
                            : 1.0;
                        if (Math.abs((v.playbackRate || 1) - targetRate) > 0.005) {
                            try { v.playbackRate = targetRate; } catch (e) {}
                        }
                    }
                }
            }
        """.trimIndent()
    }
}
